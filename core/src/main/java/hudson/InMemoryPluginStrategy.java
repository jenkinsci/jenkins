/*
 * The MIT License
 *
 * Copyright (c) 2026, Jenkins contributors
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */

package hudson;

import com.google.common.cache.CacheBuilder;
import com.google.common.collect.Iterators;
import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import hudson.remoting.Which;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLDecoder;
import java.net.URLStreamHandler;
import java.net.spi.URLStreamHandlerProvider;
import java.nio.charset.StandardCharsets;
import java.security.CodeSigner;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarInputStream;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import jenkins.util.SystemProperties;
import jenkins.util.URLClassLoader2;
import org.kohsuke.MetaInfServices;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.LocaleDrivenResourceProvider;

/**
 * Loads packaged plugins into memory without creating an exploded plugin directory.
 * Select with {@code -Dhudson.PluginStrategy=hudson.InMemoryPluginStrategy}.
 * Linked plugins and directory archives (for example, from {@code hudson.bundled.plugins})
 * use the classic strategy.
 * Pre-existing exploded directories beside packaged plugins remain unused on disk.
 * The {@code hudson.InMemoryPluginStrategy.plugins} system property selects plugins by
 * manifest short name: {@code *} (the default) selects all, a comma-separated list
 * selects named plugins, and {@code !name} excludes a plugin regardless of order.
 * For example, {@code *,!bouncycastle-api} loads all other packaged plugins into memory.
 * A list containing only exclusions also selects all other plugins.
 *
 * <p>Resource URLs use a JDK URL stream handler provider when core is visible to the
 * system classloader. The executable WAR instead provides a parent-loaded dispatcher
 * with weak controller registrations. Other isolated servlet deployments without that
 * dispatcher fall back to classic loading, as do environments with an incompatible
 * URL handler or an existing URL factory that prevents dispatcher installation.
 *
 * <p>Archive contents occupy heap space. Plugins that require a filesystem path to a
 * bundled library or resource should use the classic strategy.
 * In particular, {@link Which#jarFile(Class)} cannot resolve in-memory class URLs, so
 * callers such as {@code ClasspathBuilder.addJarOf} require the plugin to be excluded
 * using {@code hudson.InMemoryPluginStrategy.plugins}.
 */
@Restricted(NoExternalUse.class)
public final class InMemoryPluginStrategy extends ClassicPluginStrategy {
    private static final boolean MULTI_RELEASE_ENABLED = !"false".equals(System.getProperty("jdk.util.jar.enableMultiRelease", "true"));
    private static final String CLASSES = "WEB-INF/classes/";
    private static final String LIB = "WEB-INF/lib/";
    private static final String URL_PREFIX = "jenkins-plugin:/";
    private static final String ARCHIVE_NAMESPACE = UUID.randomUUID().toString();
    private static final String ARCHIVE_PATH_PREFIX = "/" + ARCHIVE_NAMESPACE + "/";
    private static final AtomicLong NEXT_ID = new AtomicLong();
    private static final Map<String, Archive> ARCHIVES = CacheBuilder.newBuilder().weakValues().<String, Archive>build().asMap();

    private static final URLStreamHandler RESOURCE_HANDLER = new ResourceHandler();

    private static boolean protocolRegistered;

    private final PluginSelection selection;

    public InMemoryPluginStrategy(PluginManager pluginManager) {
        super(pluginManager);
        selection = PluginSelection.parse(SystemProperties.getString(InMemoryPluginStrategy.class.getName() + ".plugins", "*"));
        registerProtocol();
    }

    private static synchronized void registerProtocol() {
        if (!protocolRegistered) {
            try {
                // Only the launcher may own JVM-global state; servlet classloaders must remain unloadable.
                var dispatcher = Class.forName("executable.PluginResourceHandler", true, ClassLoader.getSystemClassLoader());
                dispatcher.getMethod("register", String.class, URLStreamHandler.class)
                        .invoke(null, ARCHIVE_NAMESPACE, RESOURCE_HANDLER);
            } catch (ClassNotFoundException e) {
                // Embedded controllers can use the JDK provider when core is on the system classpath.
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Could not register the parent-loaded jenkins-plugin URL dispatcher", e);
            }
            try {
                verifyProtocol();
            } catch (IOException e) {
                throw new IllegalStateException("The jenkins-plugin URL handler belongs to another core classloader "
                        + "or cannot resolve this controller's resources", e);
            }
            protocolRegistered = true;
        }
    }

    @SuppressFBWarnings(value = "URLCONNECTION_SSRF_FD",
            justification = "Opens only a generated in-memory URL in this controller's random namespace, without user input")
    private static void verifyProtocol() throws IOException {
        var expected = ARCHIVE_NAMESPACE.getBytes(StandardCharsets.UTF_8);
        var probe = new Archive("protocol-probe", Map.of("owner", new Resource(expected, 0, null)), null, null);
        // A permanent handler from another deployment must not select that deployment's archive registry.
        try (var stream = URI.create(probe.base.toExternalForm() + "owner").toURL().openStream()) {
            if (!Arrays.equals(expected, stream.readAllBytes())) {
                throw new IOException("The jenkins-plugin URL handler resolved another controller's resource");
            }
        } finally {
            probe.close();
        }
    }

    private record PluginSelection(boolean all, Set<String> included, Set<String> excluded) {
        static PluginSelection parse(String value) {
            var included = new HashSet<String>();
            var excluded = new HashSet<String>();
            var all = false;
            for (var token : value.split(",", -1)) {
                var entry = token.trim();
                if (entry.equals("*")) {
                    all = true;
                    continue;
                }
                var exclude = entry.startsWith("!");
                var name = exclude ? entry.substring(1) : entry;
                if (!name.matches("[A-Za-z0-9_.-]+")) {
                    throw new IllegalArgumentException("Invalid hudson.InMemoryPluginStrategy.plugins entry: " + token);
                }
                (exclude ? excluded : included).add(name);
            }
            return new PluginSelection(all || included.isEmpty(), Set.copyOf(included), Set.copyOf(excluded));
        }

        boolean includes(String shortName) {
            return (all || included.contains(shortName)) && !excluded.contains(shortName);
        }
    }

    @Override
    public PluginWrapper createPluginWrapper(File archive) throws IOException {
        if (isLinked(archive) || archive.isDirectory()) {
            return super.createPluginWrapper(archive);
        }

        Manifest manifest;
        Map<String, Resource> resources = new HashMap<>();
        Map<String, Resource> classes = new HashMap<>();
        List<Archive> classpath = new ArrayList<>();
        Archive outer = null;
        try {
            try (JarFile jar = new JarFile(archive, false)) {
                manifest = jar.getManifest();
                if (manifest == null) {
                    throw new IOException("Plugin installation failed. No manifest in " + archive);
                }
                if (!selection.includes(PluginWrapper.computeShortName(manifest, archive.getName()))) {
                    return super.createPluginWrapper(archive);
                }
                checkArchiveName(archive, manifest);
                Enumeration<JarEntry> entries = jar.entries();
                while (entries.hasMoreElements()) {
                    JarEntry entry = entries.nextElement();
                    String name = entry.getName();
                    Resource resource;
                    try (InputStream in = jar.getInputStream(entry)) {
                        resource = new Resource(in.readAllBytes(), entry.getTime(), null);
                    }
                    if (name.startsWith(LIB) && name.endsWith(".jar") && name.indexOf('/', LIB.length()) < 0) {
                        checkClassPathEntry(name.substring(LIB.length()), manifest.getMainAttributes());
                        classpath.add(readLibrary(archive.getName() + "/" + name, resource, name.equals(LIB + "classes.jar") ? manifest : null));
                    } else {
                        resources.put(name, resource);
                        if (name.startsWith(CLASSES) && name.length() > CLASSES.length()) {
                            classes.put(name.substring(CLASSES.length()), resource);
                        }
                    }
                }
            } catch (IOException e) {
                throw new IOException("Failed to load " + archive + ": " + e.getMessage(), e);
            }
            if (!classes.isEmpty()) {
                classpath.addFirst(new Archive(archive.getName() + "/WEB-INF/classes", classes, null, manifest));
            }
            var pluginResources = new Archive(archive.getName(), resources, null, null);
            outer = pluginResources;
            boolean pluginFirst = Boolean.parseBoolean(manifest.getMainAttributes().getValue("PluginFirstClassLoader"));
            return createPluginWrapper(archive, manifest, pluginResources.base, classpath.isEmpty(),
                    (name, parent) -> new MemoryClassLoader(name, parent, pluginFirst, classpath, pluginResources));
        } catch (IOException | RuntimeException | Error e) {
            if (outer != null) {
                outer.close();
            }
            classpath.forEach(Archive::close);
            throw e;
        }
    }

    private static Archive readLibrary(String name, Resource library, Manifest outerManifest) throws IOException {
        Map<String, Resource> entries = new HashMap<>();
        Manifest manifest;
        try (JarInputStream in = new JarInputStream(library.open())) {
            manifest = in.getManifest();
            boolean seenContent = false;
            for (JarEntry entry; (entry = in.getNextJarEntry()) != null; ) {
                if (manifest == null) {
                    manifest = in.getManifest();
                }
                String path = entry.getName();
                String upper = path.toUpperCase(Locale.ROOT);
                if (upper.startsWith("META-INF/") && upper.indexOf('/', "META-INF/".length()) < 0
                        && (upper.endsWith(".SF") || upper.endsWith(".RSA") || upper.endsWith(".DSA")
                            || upper.endsWith(".EC") || upper.startsWith("META-INF/SIG-"))) {
                    // JarInputStream requires signing metadata before the payload for verification.
                    if (manifest == null || seenContent) {
                        throw new IOException("Unsupported signing metadata order in " + name);
                    }
                } else if (!entry.isDirectory() && !upper.equals(JarFile.MANIFEST_NAME) && !upper.equals("META-INF/INDEX.LIST")) {
                    seenContent = true;
                }
                byte[] bytes = in.readAllBytes();
                entries.put(path, new Resource(bytes, entry.getTime(), entry.getCodeSigners()));
            }
            if (manifest == null) {
                manifest = in.getManifest();
            }
        }
        // JarInputStream consumes a leading directory and manifest, including after an index.
        try (var in = new ZipInputStream(library.open())) {
            for (ZipEntry entry; (entry = in.getNextEntry()) != null; ) {
                var path = entry.getName();
                if (path.equalsIgnoreCase("META-INF/") || path.equalsIgnoreCase(JarFile.MANIFEST_NAME)
                        || path.equalsIgnoreCase("META-INF/INDEX.LIST")) {
                    entries.putIfAbsent(path, new Resource(in.readAllBytes(), entry.getTime(), null));
                } else {
                    break;
                }
            }
        }
        if (manifest == null) {
            for (var entry : entries.entrySet()) {
                if (entry.getKey().equalsIgnoreCase(JarFile.MANIFEST_NAME)) {
                    manifest = new Manifest(entry.getValue().open());
                    break;
                }
            }
        }
        return new Archive(name, entries, manifest, outerManifest == null ? manifest : outerManifest);
    }

    /**
     * Returns the main attributes used to identify this class's code source to the Remoting class filter.
     */
    @Restricted(NoExternalUse.class)
    public static @CheckForNull Attributes getCodeSourceAttributes(Class<?> type) {
        if (type.getClassLoader() instanceof MemoryClassLoader loader) {
            CodeSource source = type.getProtectionDomain().getCodeSource();
            if (source != null) {
                for (Archive archive : loader.classpath) {
                    if (source.getLocation() == archive.base && archive.codeSourceManifest != null) {
                        return new Attributes(archive.codeSourceManifest.getMainAttributes());
                    }
                }
            }
        }
        return null;
    }

    private record Resource(byte[] bytes, long lastModified, CodeSigner[] signers) {
        InputStream open() {
            return new ByteArrayInputStream(bytes);
        }
    }

    private static final class Archive {
        private volatile Map<String, Resource> entries;
        private final Manifest manifest;
        private final Manifest codeSourceManifest;
        private final boolean multiRelease;
        private final String id;
        private final String path;
        private final URL base;

        Archive(String name, Map<String, Resource> entries, Manifest manifest, Manifest codeSourceManifest) throws IOException {
            this.entries = Map.copyOf(entries);
            this.manifest = manifest;
            this.codeSourceManifest = codeSourceManifest;
            multiRelease = MULTI_RELEASE_ENABLED && manifest != null && Boolean.parseBoolean(manifest.getMainAttributes().getValue(Attributes.Name.MULTI_RELEASE));
            id = Long.toString(NEXT_ID.incrementAndGet());
            path = ARCHIVE_PATH_PREFIX + id + "/" + name + "/";
            base = URI.create(URL_PREFIX + encodePath(path.substring(1))).toURL();
            ARCHIVES.put(id, this);
        }

        void close() {
            entries = Map.of();
            ARCHIVES.remove(id, this);
        }

        private static String encodePath(String path) throws MalformedURLException {
            try {
                return new URI(null, null, path, null).toASCIIString();
            } catch (URISyntaxException e) {
                throw new MalformedURLException(e.getMessage());
            }
        }

        String find(String name) {
            if (multiRelease && !name.startsWith("META-INF/")) {
                for (int version = JarFile.runtimeVersion().feature(); version >= 9; version--) {
                    String versioned = "META-INF/versions/" + version + "/" + name;
                    if (entries.containsKey(versioned)) {
                        return versioned;
                    }
                }
            }
            if (entries.containsKey(name)) {
                return name;
            }
            return entries.containsKey(name + "/") ? name + "/" : null;
        }

        URL findResource(String name) throws MalformedURLException {
            String entry = find(name);
            return entry == null ? null : new URL(base, encodePath(path + entry));
        }

        URLConnection openConnection(URL url) throws IOException {
            final String decoded;
            try {
                decoded = URLDecoder.decode(url.getPath().replace("+", "%2B"), StandardCharsets.UTF_8).replaceAll("/{2,}", "/");
            } catch (IllegalArgumentException e) {
                throw new MalformedURLException(url.toExternalForm());
            }
            Resource resource = decoded.startsWith(path) ? entries.get(decoded.substring(path.length())) : null;
            if (resource == null) {
                throw new FileNotFoundException(url.toExternalForm());
            }
            // Exposed connection URLs must use the launcher-owned dispatcher so cached URLs cannot retain core.
            return new URLConnection(new URL(url.toExternalForm())) {
                @Override
                public void connect() {
                    connected = true;
                }

                @Override
                public InputStream getInputStream() {
                    connect();
                    return resource.open();
                }

                @Override
                public long getContentLengthLong() {
                    return resource.bytes().length;
                }

                @Override
                public int getContentLength() {
                    return resource.bytes().length;
                }

                @Override
                public long getLastModified() {
                    return Math.max(0, resource.lastModified());
                }
            };
        }
    }

    /**
     * Makes archive URLs usable by consumers which reconstruct URLs from strings.
     */
    @MetaInfServices
    @Restricted(NoExternalUse.class)
    public static final class ProtocolProvider extends URLStreamHandlerProvider {
        @Override
        public URLStreamHandler createURLStreamHandler(String protocol) {
            return "jenkins-plugin".equals(protocol) ? RESOURCE_HANDLER : null;
        }
    }

    private static final class ResourceHandler extends URLStreamHandler {
        @Override
        protected InetAddress getHostAddress(URL url) {
            return null;
        }

        @Override
        protected URLConnection openConnection(URL url) throws IOException {
            if (url.getHost() != null && !url.getHost().isEmpty()) {
                throw new FileNotFoundException(url.toExternalForm());
            }
            var path = url.getPath();
            var separator = path.indexOf('/', ARCHIVE_PATH_PREFIX.length());
            var archive = path.startsWith(ARCHIVE_PATH_PREFIX) && separator > 0
                    ? ARCHIVES.get(path.substring(ARCHIVE_PATH_PREFIX.length(), separator)) : null;
            if (archive == null) {
                throw new FileNotFoundException(url.toExternalForm());
            }
            return archive.openConnection(url);
        }
    }

    /**
     * Reattaches the URL handler when Stapler looks up localized variants by URL string.
     */
    @MetaInfServices
    @Restricted(NoExternalUse.class)
    public static final class LocalizedResources extends LocaleDrivenResourceProvider {
        @Override
        public URL lookup(String url) {
            var prefix = URL_PREFIX + ARCHIVE_NAMESPACE + "/";
            if (url.startsWith(prefix)) {
                int separator = url.indexOf('/', prefix.length());
                if (separator > 0) {
                    Archive archive = ARCHIVES.get(url.substring(prefix.length(), separator));
                    if (archive != null) {
                        try {
                            return new URL(archive.base, url);
                        } catch (MalformedURLException e) {
                            return null;
                        }
                    }
                }
            }
            return null;
        }
    }

    private static final class MemoryClassLoader extends URLClassLoader2 {
        static {
            registerAsParallelCapable();
        }

        private final boolean pluginFirst;
        private final Archive resources;
        private volatile List<Archive> classpath;

        MemoryClassLoader(String name, ClassLoader parent, boolean pluginFirst, List<Archive> classpath, Archive resources) {
            super(name, new URL[0], parent);
            this.pluginFirst = pluginFirst;
            this.resources = resources;
            this.classpath = List.copyOf(classpath);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!pluginFirst) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> type = findLoadedClass(name);
                if (type == null) {
                    try {
                        type = findClass(name);
                    } catch (ClassNotFoundException e) {
                        type = getParent().loadClass(name);
                    }
                }
                if (resolve) {
                    resolveClass(type);
                }
                return type;
            }
        }

        @Override
        public URL getResource(String name) {
            if (!pluginFirst) {
                return super.getResource(name);
            }
            URL resource = findResource(Objects.requireNonNull(name));
            return resource != null ? resource : getParent().getResource(name);
        }

        @Override
        public Enumeration<URL> getResources(String name) throws IOException {
            if (!pluginFirst) {
                return super.getResources(name);
            }
            return Iterators.asEnumeration(Iterators.concat(
                    findResources(Objects.requireNonNull(name)).asIterator(), getParent().getResources(name).asIterator()));
        }

        @Override
        public Class<?> findClass(String name) throws ClassNotFoundException {
            String path = name.replace('.', '/') + ".class";
            for (Archive archive : classpath) {
                String entry = archive.find(path);
                if (entry != null) {
                    Resource resource = archive.entries.get(entry);
                    if (resource == null) {
                        continue;
                    }
                    definePackage(name, archive);
                    byte[] bytes = resource.bytes();
                    return defineClass(name, bytes, 0, bytes.length, new CodeSource(archive.base, resource.signers()));
                }
            }
            return super.findClass(name);
        }

        private void definePackage(String className, Archive archive) {
            int separator = className.lastIndexOf('.');
            if (separator < 0) {
                return;
            }
            String name = className.substring(0, separator);
            Manifest manifest = archive.manifest == null ? new Manifest() : archive.manifest;
            Package pkg = getDefinedPackage(name);
            if (pkg == null) {
                try {
                    definePackage(name, manifest, archive.base);
                    return;
                } catch (IllegalArgumentException race) {
                    pkg = getDefinedPackage(name);
                    if (pkg == null) {
                        throw race;
                    }
                }
            }
            if (pkg.isSealed() ? !pkg.isSealed(archive.base) : isSealed(name, manifest)) {
                throw new SecurityException("Sealing violation for " + name);
            }
        }

        private static boolean isSealed(String name, Manifest manifest) {
            Attributes attributes = manifest.getAttributes(name.replace('.', '/') + "/");
            String sealed = attributes == null ? null : attributes.getValue(Attributes.Name.SEALED);
            return Boolean.parseBoolean(sealed == null ? manifest.getMainAttributes().getValue(Attributes.Name.SEALED) : sealed);
        }

        @Override
        public URL findResource(String name) {
            try {
                for (Archive archive : classpath) {
                    URL resource = archive.findResource(name);
                    if (resource != null) {
                        return resource;
                    }
                }
            } catch (MalformedURLException e) {
                return null;
            }
            return super.findResource(name);
        }

        @Override
        public Enumeration<URL> findResources(String name) throws IOException {
            List<URL> resources = new ArrayList<>();
            for (Archive archive : classpath) {
                URL resource = archive.findResource(name);
                if (resource != null) {
                    resources.add(resource);
                }
            }
            resources.addAll(Collections.list(super.findResources(name)));
            return Collections.enumeration(resources);
        }

        @Override
        public void close() throws IOException {
            var archives = classpath;
            classpath = List.of();
            resources.close();
            archives.forEach(Archive::close);
            super.close();
        }
    }
}
