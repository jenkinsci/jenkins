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

package executable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import hudson.InMemoryPluginStrategy;
import hudson.PluginManager;
import java.io.FileNotFoundException;
import java.lang.ref.Reference;
import java.lang.ref.WeakReference;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.security.CodeSigner;
import java.util.List;
import java.util.Map;
import java.util.jar.Manifest;
import org.junit.jupiter.api.Test;

class PluginResourceHandlerTest {
    @Test
    void routesSeparateControllersWithIdenticalResourcePaths() throws Exception {
        var first = deploy("first", "first controller");
        var second = deploy("second", "second controller");
        try {
            assertEquals("first controller", read(new URL("jenkins-plugin:/first/1/plugin/probe.txt")));
            assertEquals("second controller", read(new URL("jenkins-plugin:/second/1/plugin/probe.txt")));
            assertThrows(FileNotFoundException.class, () -> read(new URL("jenkins-plugin:/unknown/1/plugin/probe.txt")));
        } finally {
            Reference.reachabilityFence(first);
            Reference.reachabilityFence(second);
        }
    }

    @Test
    void dispatcherDoesNotResolveHostsAndRejectsHostedResources() throws Exception {
        var controller = deploy("hostless", "controller resource");
        try {
            var path = "/hostless/1/plugin/probe.txt";
            var hosted = new URL("jenkins-plugin://127.0.0.1" + path);
            var alias = new URL("jenkins-plugin://127.000.0.1" + path);
            assertNotEquals(hosted, alias);
            assertNotEquals(hosted.hashCode(), alias.hashCode());
            for (var host : List.of("nonexistent.invalid", "localhost", "127.0.0.1")) {
                assertThrows(FileNotFoundException.class, () -> read(new URL("jenkins-plugin://" + host + path)));
            }
            assertEquals("controller resource", read(new URL("jenkins-plugin:" + path)));
        } finally {
            Reference.reachabilityFence(controller);
        }
    }

    @Test
    void cachedUrlsAndFactoryDoNotRetainUndeployedController() throws Exception {
        var reference = undeploy("retired");
        var cachedUrl = new URL("jenkins-plugin:/retired/1/plugin/probe.txt");
        for (var attempt = 0; attempt < 200 && reference.get() != null; attempt++) {
            System.gc();
            Thread.sleep(25);
        }
        assertNull(reference.get(), "The global factory or cached URL retained the controller classloader");
        assertThrows(FileNotFoundException.class, () -> read(cachedUrl));
        var replacement = deploy("replacement", "new deployment");
        try {
            assertEquals("new deployment", read(new URL("jenkins-plugin:/replacement/1/plugin/probe.txt")));
            assertThrows(FileNotFoundException.class, () -> read(cachedUrl));
        } finally {
            Reference.reachabilityFence(replacement);
        }
    }

    @Test
    void actualArchiveUrlsDoNotRetainUndeployedController() throws Exception {
        var retired = retireStrategy();
        for (var attempt = 0; attempt < 200 && retired.loader.get() != null; attempt++) {
            System.gc();
            Thread.sleep(25);
        }
        assertNull(retired.loader.get(), "Strategy-produced URLs retained the controller classloader");
        for (var url : retired.urls) {
            assertThrows(FileNotFoundException.class, () -> read(url));
        }
    }

    private RetiredController retireStrategy() throws Exception {
        var name = InMemoryPluginStrategy.class.getName();
        try (var core = new URLClassLoader(
                new URL[] {InMemoryPluginStrategy.class.getProtectionDomain().getCodeSource().getLocation()},
                getClass().getClassLoader()) {
            @Override
            protected Class<?> loadClass(String candidate, boolean resolve) throws ClassNotFoundException {
                if (candidate.equals(name) || candidate.startsWith(name + "$")) {
                    synchronized (getClassLoadingLock(candidate)) {
                        var type = findLoadedClass(candidate);
                        if (type == null) {
                            type = findClass(candidate);
                        }
                        if (resolve) {
                            resolveClass(type);
                        }
                        return type;
                    }
                }
                return super.loadClass(candidate, resolve);
            }
        }) {
            var type = core.loadClass(name);
            var strategy = type.getConstructor(PluginManager.class).newInstance(new Object[] {null});
            // Exercise the production archive's URL paths without initializing unrelated PluginWrapper framework caches.
            var resourceType = core.loadClass(name + "$Resource");
            var resourceConstructor = resourceType.getDeclaredConstructor(byte[].class, long.class, CodeSigner[].class);
            resourceConstructor.setAccessible(true);
            var resource = resourceConstructor.newInstance("library resource".getBytes(StandardCharsets.UTF_8), 1234567890000L, null);
            var archiveType = core.loadClass(name + "$Archive");
            var archiveConstructor = archiveType.getDeclaredConstructor(String.class, Map.class, Manifest.class, Manifest.class);
            archiveConstructor.setAccessible(true);
            var archive = archiveConstructor.newInstance("sample.jpi/WEB-INF/lib/probe.jar", Map.of("probe.txt", resource), null, null);
            try {
                var baseField = archiveType.getDeclaredField("base");
                baseField.setAccessible(true);
                var base = (URL) baseField.get(archive);
                var findResource = archiveType.getDeclaredMethod("findResource", String.class);
                findResource.setAccessible(true);
                var url = (URL) findResource.invoke(archive, "probe.txt");
                assertEquals("library resource", read(url));
                var connection = url.openConnection();
                assertEquals(16, connection.getContentLength());
                assertEquals(16L, connection.getContentLengthLong());
                assertEquals(1234567890000L, connection.getLastModified());
                return new RetiredController(new WeakReference<>(core), List.of(base, url, connection.getURL()));
            } finally {
                var close = archiveType.getDeclaredMethod("close");
                close.setAccessible(true);
                close.invoke(archive);
                Reference.reachabilityFence(strategy);
            }
        }
    }

    private static final class RetiredController {
        final WeakReference<ClassLoader> loader;
        final List<URL> urls;

        RetiredController(WeakReference<ClassLoader> loader, List<URL> urls) {
            this.loader = loader;
            this.urls = urls;
        }
    }

    private WeakReference<ClassLoader> undeploy(String namespace) throws Exception {
        return new WeakReference<>(deploy(namespace, "old deployment").getClass().getClassLoader());
    }

    private URLStreamHandler deploy(String namespace, String content) throws Exception {
        var name = ControllerResourceHandler.class.getName();
        try (var core = new URLClassLoader(
                new URL[] {ControllerResourceHandler.class.getProtectionDomain().getCodeSource().getLocation()},
                getClass().getClassLoader()) {
            @Override
            protected Class<?> loadClass(String candidate, boolean resolve) throws ClassNotFoundException {
                if (candidate.equals(name) || candidate.startsWith(name + "$")) {
                    synchronized (getClassLoadingLock(candidate)) {
                        var type = findLoadedClass(candidate);
                        if (type == null) {
                            type = findClass(candidate);
                        }
                        if (resolve) {
                            resolveClass(type);
                        }
                        return type;
                    }
                }
                return super.loadClass(candidate, resolve);
            }
        }) {
            var handler = (URLStreamHandler) core.loadClass(name).getConstructor(String.class).newInstance(content);
            PluginResourceHandler.register(namespace, handler);
            assertEquals(content, read(new URL("jenkins-plugin:/" + namespace + "/1/plugin/probe.txt")));
            return handler;
        }
    }

    private static String read(URL url) throws Exception {
        try (var stream = url.openStream()) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
