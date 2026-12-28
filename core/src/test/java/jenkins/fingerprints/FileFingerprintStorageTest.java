/*
 * The MIT License
 *
 * Copyright (c) 2026 Jenkins contributors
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

package jenkins.fingerprints;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.model.Fingerprint;
import hudson.util.StreamTaskListener;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileFilter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.Issue;

class FileFingerprintStorageTest {

    private static final String OBSOLETE_FILE_NAME = "0123456789abcdef0123456789ab.xml";

    @TempDir
    private Path tempDir;

    @Issue("GH-28243")
    @Test
    void skipsUnreadableOuterDirectoryAndContinuesCleanup() throws IOException {
        Path fingerprints = tempDir.resolve(FileFingerprintStorage.FINGERPRINTS_DIR_NAME);
        Path unreadableOuter = Files.createDirectories(fingerprints.resolve("aa"));
        Path readableInner = Files.createDirectories(fingerprints.resolve("bb/cc"));
        Path obsoleteFile = Files.createFile(readableInner.resolve(OBSOLETE_FILE_NAME));

        StubStorage storage = new StubStorage(tempDir.toFile(), Set.of(unreadableOuter.toFile()));
        String output = runCleanup(storage);

        assertFalse(Files.exists(obsoleteFile));
        assertFalse(Files.exists(readableInner));
        assertTrue(Files.exists(unreadableOuter));
        assertTrue(output.contains("Failed to list directory " + unreadableOuter));
        assertTrue(output.contains("Cleaned up 1 records"));
    }

    @Issue("GH-28243")
    @Test
    void skipsUnreadableInnerDirectoryAndContinuesCleanup() throws IOException {
        Path fingerprints = tempDir.resolve(FileFingerprintStorage.FINGERPRINTS_DIR_NAME);
        Path outer = Files.createDirectories(fingerprints.resolve("aa"));
        Path unreadableInner = Files.createDirectories(outer.resolve("bb"));
        Path readableInner = Files.createDirectories(outer.resolve("cc"));
        Path obsoleteFile = Files.createFile(readableInner.resolve(OBSOLETE_FILE_NAME));

        StubStorage storage = new StubStorage(tempDir.toFile(), Set.of(unreadableInner.toFile()));
        String output = runCleanup(storage);

        assertFalse(Files.exists(obsoleteFile));
        assertFalse(Files.exists(readableInner));
        assertTrue(Files.exists(unreadableInner));
        assertTrue(Files.exists(outer));
        assertTrue(output.contains("Failed to list directory " + unreadableInner));
        assertTrue(output.contains("Cleaned up 1 records"));
    }

    @Issue("GH-28243")
    @Test
    void logsWarningWhenFingerprintsRootDirectoryCannotBeListed() throws IOException {
        Path fingerprints = Files.createDirectories(tempDir.resolve(FileFingerprintStorage.FINGERPRINTS_DIR_NAME));

        StubStorage storage = new StubStorage(tempDir.toFile(), Set.of(fingerprints.toFile()));
        String output = runCleanup(storage);

        assertTrue(output.contains("Failed to list directory " + fingerprints));
        assertTrue(output.contains("Cleaned up 0 records"));
    }

    @Issue("GH-28243")
    @Test
    void staysSilentWhenFingerprintsRootDirectoryDoesNotExist() throws IOException {
        StubStorage storage = new StubStorage(tempDir.toFile(), Set.of());
        String output = runCleanup(storage).trim();

        assertEquals("Cleaned up 0 records", output);
    }

    @Issue("GH-28243")
    @Test
    void skipsVanishedDirectoryWithoutWarning() throws IOException {
        Path fingerprints = tempDir.resolve(FileFingerprintStorage.FINGERPRINTS_DIR_NAME);
        Path vanishedOuter = fingerprints.resolve("aa");
        Path readableInner = Files.createDirectories(fingerprints.resolve("bb/cc"));
        Path obsoleteFile = Files.createFile(readableInner.resolve(OBSOLETE_FILE_NAME));

        StubStorage storage = new StubStorage(tempDir.toFile(), Set.of(vanishedOuter.toFile())) {
            @Override
            File[] listDirectory(File dir, FileFilter filter) {
                if (dir.equals(fingerprints.toFile())) {
                    return new File[] {vanishedOuter.toFile(), fingerprints.resolve("bb").toFile()};
                }
                return super.listDirectory(dir, filter);
            }
        };
        String output = runCleanup(storage);

        assertFalse(Files.exists(obsoleteFile));
        assertFalse(output.contains("Failed to list directory"));
        assertTrue(output.contains("Cleaned up 1 records"));
    }

    private static String runCleanup(FileFingerprintStorage storage) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (StreamTaskListener listener = new StreamTaskListener(out, StandardCharsets.UTF_8)) {
            storage.iterateAndCleanupFingerprints(listener);
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    private static class StubStorage extends FileFingerprintStorage {

        private final File rootDir;
        private final Set<File> unreadableDirs;

        StubStorage(File rootDir, Set<File> unreadableDirs) {
            this.rootDir = rootDir;
            this.unreadableDirs = unreadableDirs;
        }

        @Override
        protected File getRootDir() {
            return rootDir;
        }

        @Override
        protected Fingerprint loadFingerprint(File fingerprintFile) {
            return null;
        }

        @Override
        File[] listDirectory(File dir, FileFilter filter) {
            if (unreadableDirs.contains(dir)) {
                return null;
            }
            return super.listDirectory(dir, filter);
        }
    }
}
