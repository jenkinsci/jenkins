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

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSigner;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import jenkins.util.URLClassLoader2;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.kohsuke.stapler.LocaleDrivenResourceProvider;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class InMemoryPluginStrategyTest {
    @TempDir
    private Path home;

    @Test
    void loadsClassesAndResourcesWithoutExploding() throws Exception {
        Manifest manifest = pluginManifest("sample");
        manifest.getMainAttributes().putValue("PluginFirstClassLoader", "true");
        Manifest libraryManifest = pluginManifest("sample");
        libraryManifest.getMainAttributes().putValue("Multi-Release", "true");
        libraryManifest.getMainAttributes().putValue("Implementation-Version", "1.2");
        libraryManifest.getMainAttributes().putValue("Sealed", "true");
        var packageAttributes = new Attributes();
        packageAttributes.putValue("Implementation-Title", "package title");
        libraryManifest.getEntries().put("hudson/", packageAttributes);
        for (var index = 0; index < 1000; index++) {
            var entry = new Attributes();
            entry.putValue("SHA-256-Digest", "digest");
            libraryManifest.getEntries().put("signed-entry-" + index, entry);
        }
        Path archive = home.resolve("sample.jpi");
        String className = InMemoryPluginStrategyTest.class.getName();
        String classFile = className.replace('.', '/') + ".class";
        Files.write(archive, jar(manifest, Map.of(
                "WEB-INF/lib/sample.jar", jar(libraryManifest, Map.of(
                        classFile, classBytes(classFile),
                        "resource.properties", "base".getBytes(UTF_8),
                        "META-INF/versions/9/resource.properties", "versioned".getBytes(UTF_8))),
                "assets/hello world+#.txt", "static".getBytes(UTF_8),
                "assets/hello world.txt", "space".getBytes(UTF_8),
                "assets/hello_fr.txt", "localized".getBytes(UTF_8),
                "WEB-INF/licenses.xml", "<licenses/>".getBytes(UTF_8))));
        PluginManager manager = mock(PluginManager.class);
        Path workDir = home.resolve("work");
        when(manager.getWorkDir()).thenReturn(workDir.toFile());

        PluginWrapper wrapper = new InMemoryPluginStrategy(manager).createPluginWrapper(archive.toFile());
        try {
            assertEquals("sample", wrapper.getShortName());
            Class<?> type = wrapper.classLoader.loadClass(className);
            assertSame(wrapper.classLoader, type.getClassLoader());
            assertEquals("1.2", type.getPackage().getImplementationVersion());
            assertTrue(type.getPackage().isSealed(type.getProtectionDomain().getCodeSource().getLocation()));
            assertEquals(libraryManifest.getMainAttributes(), InMemoryPluginStrategy.getCodeSourceAttributes(type));
            var attributes = InMemoryPluginStrategy.getCodeSourceAttributes(type);
            attributes.putValue("Short-Name", "mutated");
            assertEquals("sample", InMemoryPluginStrategy.getCodeSourceAttributes(type).getValue("Short-Name"));
            assertEquals("package title", type.getPackage().getImplementationTitle());
            assertEquals("versioned", read(wrapper.classLoader.getResource("resource.properties")));
            assertEquals("static", read(new URL(wrapper.baseResourceURL, "./assets/hello%20world+%23.txt")));
            assertEquals("space", read(new URL(wrapper.baseResourceURL, "assets/hello world.txt")));
            assertEquals("<licenses/>", read(new URL(wrapper.baseResourceURL, "WEB-INF/licenses.xml")));
            assertThrows(FileNotFoundException.class,
                    () -> read(new URL(wrapper.baseResourceURL, "WEB-INF/lib/sample.jar")));
            LocaleDrivenResourceProvider localizedResources = ServiceLoader.load(LocaleDrivenResourceProvider.class)
                    .stream().filter(p -> p.type() == InMemoryPluginStrategy.LocalizedResources.class)
                    .findFirst().orElseThrow().get();
            assertEquals("localized", read(localizedResources.lookup(
                    new URL(wrapper.baseResourceURL, "./assets/hello_fr.txt").toExternalForm())));
            assertThrows(FileNotFoundException.class, () -> read(new URL(wrapper.baseResourceURL, "missing")));
            assertFalse(Files.exists(workDir));
            try (var files = Files.list(home)) {
                assertEquals(List.of(archive), files.toList());
            }
        } finally {
            wrapper.releaseClassLoader();
        }
        assertNull(wrapper.classLoader.getResource("resource.properties"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "false", "force"})
    void honorsJdkMultiReleaseSetting(String setting) throws Exception {
        var manifest = pluginManifest("library");
        manifest.getMainAttributes().putValue("Multi-Release", "true");
        var library = home.resolve("multi-release.jar");
        Files.write(library, jar(manifest, Map.of(
                "probe.txt", "base".getBytes(UTF_8),
                "META-INF/versions/9/probe.txt", "versioned".getBytes(UTF_8))));
        var output = home.resolve("fork.log");
        var command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Djdk.util.jar.enableMultiRelease=" + setting,
                "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                MultiReleaseProbe.class.getName(), library.toString()));
        var process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            assertTrue(process.waitFor(60, TimeUnit.SECONDS), "Multi-release probe timed out");
            assertEquals(0, process.exitValue(), () -> {
                try {
                    return Files.readString(output);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } finally {
            process.destroyForcibly();
        }
    }

    public static final class MultiReleaseProbe {
        public static void main(String[] args) throws Exception {
            new InMemoryPluginStrategy(null);
            var resourceType = Class.forName("hudson.InMemoryPluginStrategy$Resource");
            var constructor = resourceType.getDeclaredConstructor(byte[].class, long.class, CodeSigner[].class);
            constructor.setAccessible(true);
            var resource = constructor.newInstance(Files.readAllBytes(Path.of(args[0])), 0L, null);
            var readLibrary = InMemoryPluginStrategy.class.getDeclaredMethod("readLibrary", String.class, resourceType, Manifest.class);
            readLibrary.setAccessible(true);
            var archive = readLibrary.invoke(null, "multi-release.jar", resource, null);
            var findResource = archive.getClass().getDeclaredMethod("findResource", String.class);
            findResource.setAccessible(true);
            try (var classic = new URLClassLoader(new URL[] {Path.of(args[0]).toUri().toURL()}, null)) {
                assertEquals(read(classic.getResource("probe.txt")), read((URL) findResource.invoke(archive, "probe.txt")));
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void loadsLegacyClassesAndRespectsDelegationOrderAndDisabledMarker(boolean pluginFirst) throws Exception {
        PluginManager manager = mock(PluginManager.class);
        InMemoryPluginStrategy strategy = new InMemoryPluginStrategy(manager);
        Manifest dependencyManifest = pluginManifest("dependency");
        Path dependency = home.resolve("dependency.jpi");
        Files.write(dependency, jar(dependencyManifest, Map.of("WEB-INF/classes/config.txt", "dependency".getBytes(UTF_8))));

        Manifest pluginManifest = pluginManifest("legacy");
        pluginManifest.getMainAttributes().putValue("Plugin-Dependencies", "dependency:1.0");
        pluginManifest.getMainAttributes().putValue("PluginFirstClassLoader", Boolean.toString(pluginFirst));
        Path archive = home.resolve("legacy.jpi");
        String className = getClass().getName();
        String classFile = className.replace('.', '/') + ".class";
        Files.write(archive, jar(pluginManifest, Map.of(
                "WEB-INF/classes/config.txt", "legacy".getBytes(UTF_8),
                "WEB-INF/classes/" + classFile, classBytes(classFile))));
        Files.createFile(home.resolve("legacy.jpi.disabled"));

        PluginWrapper parent = strategy.createPluginWrapper(dependency.toFile());
        when(manager.getPlugin("dependency")).thenReturn(parent);
        PluginWrapper wrapper = strategy.createPluginWrapper(archive.toFile());
        try {
            assertFalse(wrapper.isActive());
            ClassLoader expectedLoader = pluginFirst ? wrapper.classLoader : getClass().getClassLoader();
            assertSame(expectedLoader, wrapper.classLoader.loadClass(className).getClassLoader());
            assertSame(String.class, wrapper.classLoader.loadClass(String.class.getName()));
            String first = pluginFirst ? "legacy" : "dependency";
            String second = pluginFirst ? "dependency" : "legacy";
            assertEquals(first, read(wrapper.classLoader.getResource("config.txt")));
            var resources = wrapper.classLoader.getResources("config.txt");
            assertEquals(first, read(resources.nextElement()));
            assertEquals(second, read(resources.nextElement()));
            assertFalse(resources.hasMoreElements());
            assertFalse(Files.exists(home.resolve("legacy")));
            assertFalse(Files.exists(home.resolve("dependency")));
        } finally {
            wrapper.releaseClassLoader();
            parent.releaseClassLoader();
        }
    }

    @ParameterizedTest
    @CsvSource({
        "*, true, true",
        "'*,!sample', false, true",
        "' !sample ', false, true",
        "sample, true, false",
        "'sample,other', true, true",
        "'sample,!sample', false, false",
        "'!sample,*', false, true",
        "'other, !sample', false, true"
    })
    void selectsPluginsByManifestShortName(String selection, boolean sampleInMemory, boolean otherInMemory) throws Exception {
        var property = "hudson.InMemoryPluginStrategy.plugins";
        var previous = System.getProperty(property);
        System.setProperty(property, selection);
        try {
            var manager = mock(PluginManager.class);
            var work = home.resolve("work");
            when(manager.getWorkDir()).thenReturn(work.toFile());
            var strategy = new InMemoryPluginStrategy(manager);
            assertSelectedStrategy(strategy, "sample", "renamed.jpi", sampleInMemory);
            assertSelectedStrategy(strategy, "other", "other.jpi", otherInMemory);
        } finally {
            if (previous == null) {
                System.clearProperty(property);
            } else {
                System.setProperty(property, previous);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "sample,", "!", "!*", "sam*ple", "sample other"})
    void rejectsMalformedSelection(String selection) {
        var property = "hudson.InMemoryPluginStrategy.plugins";
        var previous = System.getProperty(property);
        System.setProperty(property, selection);
        try {
            assertThrows(IllegalArgumentException.class, () -> new InMemoryPluginStrategy(mock(PluginManager.class)));
        } finally {
            if (previous == null) {
                System.clearProperty(property);
            } else {
                System.setProperty(property, previous);
            }
        }
    }

    @Test
    void rejectsProtocolOwnedByAnotherCoreClassLoader() throws Exception {
        var archive = home.resolve("sample.jpi");
        Files.write(archive, jar(pluginManifest("sample"), Map.of("probe.txt", "first controller".getBytes(UTF_8))));
        var wrapper = new InMemoryPluginStrategy(mock(PluginManager.class)).createPluginWrapper(archive.toFile());
        try {
            for (var deployment = 0; deployment < 2; deployment++) {
                try (var core = new URLClassLoader(
                        new URL[] {InMemoryPluginStrategy.class.getProtectionDomain().getCodeSource().getLocation()},
                        getClass().getClassLoader()) {
                    @Override
                    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                        if (name.equals(InMemoryPluginStrategy.class.getName())
                                || name.startsWith(InMemoryPluginStrategy.class.getName() + "$")) {
                            synchronized (getClassLoadingLock(name)) {
                                var type = findLoadedClass(name);
                                if (type == null) {
                                    type = findClass(name);
                                }
                                if (resolve) {
                                    resolveClass(type);
                                }
                                return type;
                            }
                        }
                        return super.loadClass(name, resolve);
                    }
                }) {
                    var strategy = core.loadClass(InMemoryPluginStrategy.class.getName());
                    assertSame(core, strategy.getClassLoader());
                    var failure = assertThrows(InvocationTargetException.class,
                            () -> strategy.getConstructor(PluginManager.class).newInstance(mock(PluginManager.class)));
                    assertTrue(failure.getCause() instanceof IllegalStateException, failure::toString);
                    assertTrue(failure.getCause().getMessage().contains("another core classloader"), failure::toString);
                }
            }
            assertEquals("first controller", read(new URL(wrapper.baseResourceURL.toExternalForm() + "probe.txt")));
        } finally {
            wrapper.releaseClassLoader();
        }
    }

    @Test
    void resolvesStringUrlsAndReleasesArchivesRetainedByWrapperAndCodeSource() throws Exception {
        var archive = home.resolve("sample.jpi");
        var classFile = getClass().getName().replace('.', '/') + ".class";
        Files.write(archive, jar(pluginManifest("sample"), Map.of(
                "WEB-INF/lib/sample.jar", jar(pluginManifest("sample"), Map.of(
                        classFile, classBytes(classFile), "probe.txt", "library".getBytes(UTF_8))),
                "probe.txt", "outer".getBytes(UTF_8))));
        var wrapper = new InMemoryPluginStrategy(mock(PluginManager.class)).createPluginWrapper(archive.toFile());
        var outer = new URL(wrapper.baseResourceURL, "probe.txt");
        var library = wrapper.classLoader.getResource("probe.txt");
        var type = ((URLClassLoader2) wrapper.classLoader).findClass(getClass().getName());
        var codeSource = type.getProtectionDomain().getCodeSource().getLocation();
        try {
            assertEquals("outer", read(new URL(outer.toExternalForm())));
            assertEquals("outer", read(new URL(wrapper.baseResourceURL.toExternalForm() + "/probe.txt")));
            assertEquals("library", read(new URL(library.toExternalForm())));
        } finally {
            wrapper.releaseClassLoader();
        }
        assertThrows(FileNotFoundException.class, () -> read(outer));
        assertThrows(FileNotFoundException.class, () -> read(library));
        assertThrows(FileNotFoundException.class, () -> read(new URL(codeSource, "probe.txt")));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void preservesLeadingMetaInfDirectory(boolean hasManifest) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("META-INF/"));
            zip.closeEntry();
            if (hasManifest) {
                zip.putNextEntry(new ZipEntry(JarFile.MANIFEST_NAME));
                pluginManifest("library").write(zip);
                zip.closeEntry();
            }
            zip.putNextEntry(new ZipEntry("probe.txt"));
            zip.write("library".getBytes(UTF_8));
            zip.closeEntry();
        }
        var archive = home.resolve("sample.jpi");
        Files.write(archive, jar(pluginManifest("sample"), Map.of("WEB-INF/lib/library.jar", bytes.toByteArray())));
        var wrapper = new InMemoryPluginStrategy(mock(PluginManager.class)).createPluginWrapper(archive.toFile());
        try {
            assertEquals("", read(((URLClassLoader2) wrapper.classLoader).findResource("META-INF/")));
        } finally {
            wrapper.releaseClassLoader();
        }
    }

    @Test
    void usesOuterManifestOnlyForClassesJarClassFilterIdentity() throws Exception {
        var libraryManifest = new Manifest();
        libraryManifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        libraryManifest.getMainAttributes().putValue("Implementation-Version", "library-version");
        var archive = home.resolve("sample.jpi");
        var classFile = getClass().getName().replace('.', '/') + ".class";
        Files.write(archive, jar(pluginManifest("sample"), Map.of("WEB-INF/lib/classes.jar",
                jar(libraryManifest, Map.of(classFile, classBytes(classFile))))));
        var wrapper = new InMemoryPluginStrategy(mock(PluginManager.class)).createPluginWrapper(archive.toFile());
        try {
            var type = ((URLClassLoader2) wrapper.classLoader).findClass(getClass().getName());
            assertEquals("sample", InMemoryPluginStrategy.getCodeSourceAttributes(type).getValue("Short-Name"));
            assertEquals("library-version", type.getPackage().getImplementationVersion());
        } finally {
            wrapper.releaseClassLoader();
        }
    }

    @ParameterizedTest
    @CsvSource({
        "index-first, META-INF/MANIFEST.MF",
        "index-after-directory, META-INF/MANIFEST.MF",
        "trailing, meta-inf/manifest.mf",
        "trailing, Meta-Inf/Manifest.Mf"
    })
    void preservesIndexedAndNonLeadingLibraryManifests(String layout, String manifestPath) throws Exception {
        var manifest = pluginManifest("library");
        manifest.getMainAttributes().putValue("Multi-Release", "true");
        manifest.getMainAttributes().putValue("Implementation-Version", "indexed-version");
        manifest.getMainAttributes().putValue("Sealed", "true");
        var manifestBytes = new ByteArrayOutputStream();
        manifest.write(manifestBytes);
        var classFile = getClass().getName().replace('.', '/') + ".class";
        var entries = new LinkedHashMap<String, byte[]>();
        if (layout.equals("index-after-directory")) {
            entries.put("META-INF/", new byte[0]);
        }
        if (layout.startsWith("index")) {
            entries.put("META-INF/INDEX.LIST", "JarIndex-Version: 1.0\n\nlibrary.jar\nhudson\n".getBytes(UTF_8));
            entries.put(manifestPath, manifestBytes.toByteArray());
        }
        entries.put(classFile, classBytes(classFile));
        entries.put("probe.txt", "base".getBytes(UTF_8));
        entries.put("META-INF/versions/9/probe.txt", "versioned".getBytes(UTF_8));
        entries.put(manifestPath, manifestBytes.toByteArray());
        var archive = home.resolve("sample.jpi");
        Files.write(archive, jar(pluginManifest("sample"), Map.of("WEB-INF/lib/library.jar", zip(entries))));
        var wrapper = new InMemoryPluginStrategy(mock(PluginManager.class)).createPluginWrapper(archive.toFile());
        try {
            var loader = (URLClassLoader2) wrapper.classLoader;
            var type = loader.findClass(getClass().getName());
            assertEquals("indexed-version", type.getPackage().getImplementationVersion());
            assertTrue(type.getPackage().isSealed(type.getProtectionDomain().getCodeSource().getLocation()));
            assertEquals(manifest.getMainAttributes(), InMemoryPluginStrategy.getCodeSourceAttributes(type));
            assertEquals("versioned", read(loader.findResource("probe.txt")));
            assertEquals(manifestBytes.toString(UTF_8), read(loader.findResource(manifestPath)));
            if (!manifestPath.equals(JarFile.MANIFEST_NAME)) {
                assertNull(loader.findResource(JarFile.MANIFEST_NAME));
            }
        } finally {
            wrapper.releaseClassLoader();
        }
    }

    @Test
    void resourceUrlsDoNotResolveHostsAndRejectHostedResources() throws Exception {
        var archive = home.resolve("sample.jpi");
        Files.write(archive, jar(pluginManifest("sample"), Map.of("probe.txt", "outer".getBytes(UTF_8))));
        var wrapper = new InMemoryPluginStrategy(mock(PluginManager.class)).createPluginWrapper(archive.toFile());
        try {
            var handler = new InMemoryPluginStrategy.ProtocolProvider().createURLStreamHandler("jenkins-plugin");
            var path = wrapper.baseResourceURL.getPath() + "probe.txt";
            var hosted = new URL(null, "jenkins-plugin://127.0.0.1" + path, handler);
            var alias = new URL(null, "jenkins-plugin://127.000.0.1" + path, handler);
            // Both spellings resolve to the same address; URL equality must compare them without resolution.
            assertNotEquals(hosted, alias);
            assertNotEquals(hosted.hashCode(), alias.hashCode());
            for (var host : List.of("nonexistent.invalid", "localhost", "127.0.0.1")) {
                assertThrows(FileNotFoundException.class,
                        () -> read(new URL(null, "jenkins-plugin://" + host + path, handler)));
            }
            assertEquals("outer", read(new URL(wrapper.baseResourceURL, "probe.txt")));
        } finally {
            wrapper.releaseClassLoader();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"classpath-rejected", "invalid-manifest"})
    void releasesEarlierLibrariesWhenLoadingFails(String failureMode) throws Exception {
        var strategy = new InMemoryPluginStrategy(mock(PluginManager.class));
        var registryField = InMemoryPluginStrategy.class.getDeclaredField("ARCHIVES");
        registryField.setAccessible(true);
        var registry = (Map<?, ?>) registryField.get(null);
        var before = Map.copyOf(registry);
        var files = new LinkedHashMap<String, byte[]>();
        files.put("WEB-INF/lib/first.jar", jar(pluginManifest("library"), Map.of("probe.txt", "library".getBytes(UTF_8))));
        if (failureMode.equals("classpath-rejected")) {
            files.put("WEB-INF/lib/jenkins-test-harness.jar", new byte[0]);
        } else {
            files.put("WEB-INF/lib/broken.jar", zip(Map.of(JarFile.MANIFEST_NAME, "invalid manifest\n".getBytes(UTF_8))));
        }
        var archive = home.resolve("sample.jpi");
        Files.write(archive, jar(pluginManifest("sample"), files));
        Class<? extends Exception> failureType = failureMode.equals("classpath-rejected") ? IllegalStateException.class : IOException.class;
        assertThrows(failureType, () -> strategy.createPluginWrapper(archive.toFile()));
        assertTrue(before.keySet().containsAll(registry.keySet()), "A failed load left registered archives behind");
    }

    private static byte[] zip(Map<String, byte[]> files) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (var file : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(file.getKey()));
                zip.write(file.getValue());
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private void assertSelectedStrategy(InMemoryPluginStrategy strategy, String shortName, String fileName, boolean inMemory) throws Exception {
        var archive = home.resolve(fileName);
        Files.write(archive, jar(pluginManifest(shortName), Map.of("assets/probe.txt", "selected".getBytes(UTF_8))));
        var wrapper = strategy.createPluginWrapper(archive.toFile());
        try {
            assertEquals(shortName, wrapper.getShortName());
            assertEquals(inMemory ? "jenkins-plugin" : "file", wrapper.baseResourceURL.getProtocol());
            assertEquals("selected", read(new URL(wrapper.baseResourceURL, "assets/probe.txt")));
            assertEquals(!inMemory, Files.exists(home.resolve("work").resolve(fileName.replace(".jpi", ""))));
        } finally {
            wrapper.releaseClassLoader();
        }
    }

    private static byte[] classBytes(String classFile) throws IOException {
        try (InputStream in = InMemoryPluginStrategyTest.class.getClassLoader().getResourceAsStream(classFile)) {
            return in.readAllBytes();
        }
    }

    private static Manifest pluginManifest(String shortName) {
        Manifest manifest = new Manifest();
        Attributes attributes = manifest.getMainAttributes();
        attributes.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        attributes.putValue("Short-Name", shortName);
        attributes.putValue("Plugin-Version", "1.0");
        attributes.putValue("Jenkins-Version", "2.500");
        return manifest;
    }

    private static byte[] jar(Manifest manifest, Map<String, byte[]> files) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (JarOutputStream jar = new JarOutputStream(bytes, manifest)) {
            for (var file : files.entrySet()) {
                jar.putNextEntry(new JarEntry(file.getKey()));
                jar.write(file.getValue());
                jar.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static String read(URL url) throws IOException {
        try (InputStream in = url.openStream()) {
            return new String(in.readAllBytes(), UTF_8);
        }
    }
}
