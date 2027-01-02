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
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import jenkins.util.URLClassLoader2;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class InMemoryPluginSigningTest {
    private static Path keyStore;

    @TempDir
    Path home;

    @BeforeAll
    static void createKeys(@TempDir Path keys) throws Exception {
        keyStore = keys.resolve("signers.p12");
        for (var alias : new String[] {"first", "second"}) {
            tool("keytool", "-genkeypair", "-alias", alias, "-keyalg", "EC", "-groupname", "secp256r1",
                    "-dname", "CN=" + alias, "-validity", "3650", "-keystore", keyStore.toString(),
                    "-storetype", "PKCS12", "-storepass", "test-password", "-noprompt");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"plain", "index-first", "index-after-manifest"})
    void verifiesSignedLibraryAndPreservesCodeSigners(String layout) throws Exception {
        var library = signedLibrary(layout);
        var archive = plugin(Map.of("WEB-INF/lib/first.jar", library));
        var wrapper = new InMemoryPluginStrategy(mock(PluginManager.class)).createPluginWrapper(archive.toFile());
        try {
            var type = ((URLClassLoader2) wrapper.classLoader).findClass(SignedOne.class.getName());
            var signers = type.getProtectionDomain().getCodeSource().getCodeSigners();
            assertNotNull(signers);
            assertEquals(1, signers.length);
            var signedFile = home.resolve("verified.jar");
            Files.write(signedFile, library);
            try (var jar = new JarFile(signedFile.toFile(), true)) {
                var entry = jar.getJarEntry(classFile(SignedOne.class));
                try (var stream = jar.getInputStream(entry)) {
                    stream.readAllBytes();
                }
                assertArrayEquals(entry.getCodeSigners(), signers);
            }
        } finally {
            wrapper.releaseClassLoader();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"plain", "index-first", "index-after-manifest"})
    void rejectsTamperedSignedEntry(String layout) throws Exception {
        var entries = entries(signedLibrary(layout));
        var bytes = entries.get(classFile(SignedOne.class)).clone();
        bytes[bytes.length - 1] ^= 1;
        entries.put(classFile(SignedOne.class), bytes);
        var archive = plugin(Map.of("WEB-INF/lib/tampered.jar", zip(entries)));
        assertThrows(SecurityException.class,
                () -> new InMemoryPluginStrategy(mock(PluginManager.class)).createPluginWrapper(archive.toFile()));
    }

    @Test
    void rejectsDifferentlySignedClassesInSamePackage() throws Exception {
        var archive = plugin(Map.of(
                "WEB-INF/lib/first.jar", signedLibrary("first", SignedOne.class),
                "WEB-INF/lib/second.jar", signedLibrary("second", SignedTwo.class)));
        var wrapper = new InMemoryPluginStrategy(mock(PluginManager.class)).createPluginWrapper(archive.toFile());
        try {
            var loader = (URLClassLoader2) wrapper.classLoader;
            assertNotNull(loader.findClass(SignedOne.class.getName()));
            assertThrows(SecurityException.class, () -> loader.findClass(SignedTwo.class.getName()));
        } finally {
            wrapper.releaseClassLoader();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void rejectsSigningMetadataAfterContentOrWithoutManifest(boolean includeManifest) throws Exception {
        var original = entries(signedLibrary("first", SignedOne.class));
        var reordered = new LinkedHashMap<String, byte[]>();
        if (includeManifest) {
            reordered.put(JarFile.MANIFEST_NAME, original.get(JarFile.MANIFEST_NAME));
        }
        reordered.put(classFile(SignedOne.class), original.get(classFile(SignedOne.class)));
        original.forEach((name, bytes) -> {
            if (!name.equals(JarFile.MANIFEST_NAME)) {
                reordered.putIfAbsent(name, bytes);
            }
        });
        var archive = plugin(Map.of("WEB-INF/lib/reordered.jar", zip(reordered)));
        var failure = assertThrows(IOException.class,
                () -> new InMemoryPluginStrategy(mock(PluginManager.class)).createPluginWrapper(archive.toFile()));
        assertTrue(failure.getMessage().contains("Unsupported signing metadata order"), failure::toString);
    }

    @ParameterizedTest
    @ValueSource(strings = {"META-INF/LICENSE.txt", "META-INF/versions/9/probe.txt"})
    void rejectsSigningMetadataAfterOtherMetaInfContent(String content) throws Exception {
        var original = entries(signedLibrary("first", SignedOne.class));
        var reordered = new LinkedHashMap<String, byte[]>();
        reordered.put(JarFile.MANIFEST_NAME, original.get(JarFile.MANIFEST_NAME));
        reordered.put(content, "content".getBytes(UTF_8));
        original.forEach(reordered::putIfAbsent);
        var archive = plugin(Map.of("WEB-INF/lib/reordered.jar", zip(reordered)));
        var failure = assertThrows(IOException.class,
                () -> new InMemoryPluginStrategy(mock(PluginManager.class)).createPluginWrapper(archive.toFile()));
        assertTrue(failure.getMessage().contains("Unsupported signing metadata order"), failure::toString);
    }

    private byte[] signedLibrary(String layout) throws Exception {
        var library = signedLibrary("first", SignedOne.class);
        if (layout.equals("plain")) {
            return library;
        }
        if (layout.equals("index-first")) {
            var indexed = home.resolve("indexed.jar");
            Files.write(indexed, library);
            tool("jar", "-i", indexed.toString());
            var indexedBytes = Files.readAllBytes(indexed);
            assertEquals("META-INF/INDEX.LIST", entries(indexedBytes).keySet().iterator().next());
            return indexedBytes;
        }
        var original = entries(library);
        var reordered = new LinkedHashMap<String, byte[]>();
        reordered.put(JarFile.MANIFEST_NAME, original.get(JarFile.MANIFEST_NAME));
        reordered.put("META-INF/INDEX.LIST", "JarIndex-Version: 1.0\n\nindexed.jar\nhudson\n".getBytes(UTF_8));
        original.forEach(reordered::putIfAbsent);
        return zip(reordered);
    }

    private byte[] signedLibrary(String alias, Class<?> type) throws Exception {
        var file = home.resolve(UUID.randomUUID() + ".jar");
        try (var stream = type.getClassLoader().getResourceAsStream(classFile(type))) {
            Files.write(file, jar(Map.of(classFile(type), stream.readAllBytes())));
        }
        tool("jarsigner", "-keystore", keyStore.toString(), "-storepass", "test-password", file.toString(), alias);
        return Files.readAllBytes(file);
    }

    private Path plugin(Map<String, byte[]> files) throws Exception {
        var file = home.resolve("sample.jpi");
        Files.write(file, jar(files));
        return file;
    }

    private static String classFile(Class<?> type) {
        return type.getName().replace('.', '/') + ".class";
    }

    private static byte[] jar(Map<String, byte[]> files) throws IOException {
        var manifest = new Manifest();
        manifest.getMainAttributes().putValue("Manifest-Version", "1.0");
        manifest.getMainAttributes().putValue("Short-Name", "sample");
        manifest.getMainAttributes().putValue("Plugin-Version", "1.0");
        manifest.getMainAttributes().putValue("Jenkins-Version", "2.999");
        var bytes = new ByteArrayOutputStream();
        try (var jar = new JarOutputStream(bytes, manifest)) {
            for (var entry : files.entrySet()) {
                jar.putNextEntry(new JarEntry(entry.getKey()));
                jar.write(entry.getValue());
                jar.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static Map<String, byte[]> entries(byte[] bytes) throws IOException {
        var entries = new LinkedHashMap<String, byte[]>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                entries.put(entry.getName(), zip.readAllBytes());
            }
        }
        return entries;
    }

    private static byte[] zip(Map<String, byte[]> entries) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (var entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static void tool(String name, String... args) throws Exception {
        var executable = name + (System.getProperty("os.name").startsWith("Windows") ? ".exe" : "");
        var command = new ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin", executable).toString());
        command.addAll(Arrays.asList(args));
        var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        var output = new String(process.getInputStream().readAllBytes(), UTF_8);
        assertEquals(0, process.waitFor(), output);
    }

    public static final class SignedOne {}

    public static final class SignedTwo {}
}
