/*
 * The MIT License
 *
 * Copyright (c) 2018, CloudBees, Inc.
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

package hudson.model;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.io.FileMatchers.aReadableFile;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.Functions;
import hudson.Util;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import jenkins.fingerprints.FileFingerprintStorage;
import jenkins.fingerprints.FingerprintStorage;
import jenkins.fingerprints.FingerprintStorageDescriptor;
import jenkins.fingerprints.GlobalFingerprintConfiguration;
import jenkins.model.FingerprintFacet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.LogRecorder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
public class FingerprintCleanupThreadTest {

    private static final Fingerprint.BuildPtr ptr = new Fingerprint.BuildPtr("fred", 23);
    private static Path tempDirectory;
    private static Path fpFile;

    private JenkinsRule jenkinsRule;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        jenkinsRule = rule;
    }

    @Test
    void testDoesNotLogUnimportantExcessiveLogMessage() throws IOException {
        createFolderStructure();
        TestTaskListener testTaskListener = new TestTaskListener();
        configureLocalTestStorage(new TestFingerprint(true));
        FingerprintCleanupThread cleanupThread = new FingerprintCleanupThread();
        cleanupThread.execute(testTaskListener);
        String logOutput = testTaskListener.outputStream.toString(Charset.defaultCharset());
        assertFalse(logOutput.contains("possibly trimming"), "Should not have logged unimportant, excessive message.");
    }

    @Test
    void testFingerprintFileIsEmpty() throws IOException {
        createFolderStructure();
        TestTaskListener testTaskListener = new TestTaskListener();
        configureLocalTestStorage(new TestFingerprint(false));
        FingerprintCleanupThread cleanupThread = new FingerprintCleanupThread();
        cleanupThread.execute(testTaskListener);
        String logOutput = testTaskListener.outputStream.toString(Charset.defaultCharset());
        assertFalse(fpFile.toFile().exists(), "Should have deleted obsolete file.");
    }

    @Test
    void testGetRecurrencePeriod() {
        FingerprintCleanupThread cleanupThread = new FingerprintCleanupThread();
        assertEquals(PeriodicWork.DAY, cleanupThread.getRecurrencePeriod(), "Wrong recurrence period.");
    }

    @Test
    void testNoFingerprintsDir() throws IOException {
        createTestDir();
        TestTaskListener testTaskListener = new TestTaskListener();
        configureLocalTestStorage(new TestFingerprint());
        FingerprintCleanupThread cleanupThread = new FingerprintCleanupThread();
        cleanupThread.execute(testTaskListener);
        String logOutput = testTaskListener.outputStream.toString(Charset.defaultCharset());
        assertTrue(logOutput.startsWith("Cleaned up 0 records"), "Should have done nothing.");
    }

    @Test
    void testBlockingFacetBlocksDeletion() throws IOException {
        createFolderStructure();
        TestTaskListener testTaskListener = new TestTaskListener();
        Fingerprint fp = new TestFingerprint(false);
        fp.facets.setOwner(Saveable.NOOP);
        TestFingperprintFacet facet = new TestFingperprintFacet(fp, System.currentTimeMillis(), true);
        fp.facets.add(facet);
        configureLocalTestStorage(fp);
        FingerprintCleanupThread cleanupThread = new FingerprintCleanupThread();
        cleanupThread.execute(testTaskListener);
        String logOutput = testTaskListener.outputStream.toString(Charset.defaultCharset());
        assertThat(logOutput, containsString("blocked deletion of"));
    }

    @Test
    void testUnblockedFacetsDontBlockDeletion() throws IOException {
        createFolderStructure();
        TestTaskListener testTaskListener = new TestTaskListener();
        Fingerprint fp = new TestFingerprint(false);
        fp.facets.setOwner(Saveable.NOOP);
        TestFingperprintFacet facet = new TestFingperprintFacet(fp, System.currentTimeMillis(), false);
        fp.facets.add(facet);
        configureLocalTestStorage(fp);
        FingerprintCleanupThread cleanupThread = new FingerprintCleanupThread();
        cleanupThread.execute(testTaskListener);
        assertThat(fpFile.toFile(), is(not(aReadableFile())));
    }

    @Test
    void testExternalStorageCleanupWithoutLocalFingerprints() throws IOException {
        createFolderStructure();
        TestTaskListener testTaskListener = new TestTaskListener();
        Fingerprint fingerprint = new TestFingerprint(false);
        configureExternalTestStorage();
        String fingerprintId = fingerprint.getHashString();

        fingerprint.save();
        assertThat(Fingerprint.load(fingerprintId), is(not(nullValue())));

        FingerprintCleanupThread cleanupThread = new FingerprintCleanupThread();
        cleanupThread.execute(testTaskListener);
        assertThat(Fingerprint.load(fingerprintId), is(nullValue()));
    }

    @Test
    void testExternalStorageCleanupWithLocalFingerprints() throws IOException {
        TestTaskListener testTaskListener = new TestTaskListener();

        String localFingerprintId = Util.getDigestOf("local");
        new Fingerprint((Run) null, "foo.jar", Util.fromHexString(localFingerprintId));

        configureExternalTestStorage();
        String externalFingerprintId = Util.getDigestOf("local");
        new Fingerprint((Run) null, "bar.jar", Util.fromHexString(externalFingerprintId));

        assertThat(Fingerprint.load(localFingerprintId), is(not(nullValue())));
        assertThat(Fingerprint.load(externalFingerprintId), is(not(nullValue())));

        FingerprintCleanupThread cleanupThread = new FingerprintCleanupThread();
        cleanupThread.execute(testTaskListener);

        assertThat(Fingerprint.load(localFingerprintId), is(nullValue()));
        assertThat(Fingerprint.load(externalFingerprintId), is(nullValue()));
    }

    @Test
    void shouldNotCleanFingerprintsWhenDisabled() throws IOException {
        GlobalFingerprintConfiguration.get().setFingerprintCleanupDisabled(true);

        TestTaskListener testTaskListener = new TestTaskListener();

        String localFingerprintId = Util.getDigestOf("local");
        new Fingerprint((Run) null, "foo.jar", Util.fromHexString(localFingerprintId));

        configureExternalTestStorage();
        String externalFingerprintId = Util.getDigestOf("local");
        new Fingerprint((Run) null, "bar.jar", Util.fromHexString(externalFingerprintId));

        assertThat(Fingerprint.load(localFingerprintId), is(not(nullValue())));
        assertThat(Fingerprint.load(externalFingerprintId), is(not(nullValue())));

        FingerprintCleanupThread cleanupThread = new FingerprintCleanupThread();
        cleanupThread.execute(testTaskListener);

        assertThat(Fingerprint.load(localFingerprintId), is(not(nullValue())));
        assertThat(Fingerprint.load(externalFingerprintId), is(not(nullValue())));
    }

    @Issue("https://github.com/jenkinsci/jenkins/issues/28243")
    @ParameterizedTest
    @CsvSource({"aa/11, bb/11, cc/11, 1", "aa/11, aa/22, aa/33, 2"})
    void continuesPastDirectoryDeletedDuringCleanup(String first, String second, String third, int depth) throws IOException {
        List<Path> files = createFingerprintFiles(first, second, third);
        Path fingerprintsPath = tempDirectory.resolve(FileFingerprintStorage.FINGERPRINTS_DIR_NAME);
        List<File> loaded = new ArrayList<>();
        FileFingerprintStorage storage = new TestFileFingerprintStorage(new TestFingerprint(false)) {
            @Override
            protected Fingerprint loadFingerprint(File fingerprintFile) {
                if (loaded.isEmpty()) {
                    Path other = files.stream().filter(f -> !f.equals(fingerprintFile.toPath())).findFirst().orElseThrow();
                    try {
                        Util.deleteRecursive(fingerprintsPath.resolve(fingerprintsPath.relativize(other).subpath(0, depth)).toFile());
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }
                loaded.add(fingerprintFile);
                return super.loadFingerprint(fingerprintFile);
            }
        };
        TestTaskListener testTaskListener = new TestTaskListener();
        storage.iterateAndCleanupFingerprints(testTaskListener);

        String logOutput = testTaskListener.outputStream.toString(Charset.defaultCharset());
        assertThat(logOutput, not(containsString("ERROR")));
        assertThat(logOutput, containsString("Cleaned up 2 records"));
        assertThat(loaded, hasSize(2));
        for (Path file : files) {
            assertFalse(Files.exists(file), file + " should have been cleaned up");
        }
    }

    @Issue("https://github.com/jenkinsci/jenkins/issues/28243")
    @ParameterizedTest
    @CsvSource({"'', 0", "aa, 1", "aa/11, 2"})
    void reportsDirectoryThatCannotBeListed(String dir, int cleanedUp) throws IOException {
        List<Path> files = createFingerprintFiles("aa/11", "aa/22", "bb/11");
        Path unlistable = tempDirectory.resolve(FileFingerprintStorage.FINGERPRINTS_DIR_NAME).resolve(dir);
        FileFingerprintStorage storage = new TestFileFingerprintStorage(new TestFingerprint(false));
        TestTaskListener testTaskListener = new TestTaskListener();
        try (LogRecorder logging = new LogRecorder().record(FileFingerprintStorage.class, Level.WARNING).capture(10);
                Closeable ignored = denyListing(unlistable)) {
            assumeTrue(unlistable.toFile().list() == null, "Permissions don't apply to this user");
            storage.iterateAndCleanupFingerprints(testTaskListener);
            assertThat(logging.getRecords(), is(empty()));
        }

        String logOutput = testTaskListener.outputStream.toString(Charset.defaultCharset());
        assertThat(logOutput, containsString("ERROR: Failed to list " + unlistable + System.lineSeparator()));
        assertThat(logOutput, containsString("Cleaned up " + cleanedUp + " records"));
        for (Path file : files) {
            assertEquals(file.startsWith(unlistable), Files.exists(file), file.toString());
        }
    }

    /**
     * Makes a directory unlistable until the result is closed.
     */
    private static Closeable denyListing(Path dir) throws IOException {
        if (!Functions.isWindows()) {
            assertTrue(dir.toFile().setReadable(false));
            return () -> assertTrue(dir.toFile().setReadable(true));
        }
        AclFileAttributeView view = Files.getFileAttributeView(dir, AclFileAttributeView.class);
        List<AclEntry> original = view.getAcl();
        List<AclEntry> acl = new ArrayList<>(original);
        acl.add(0, AclEntry.newBuilder()
                .setType(AclEntryType.DENY)
                .setPrincipal(view.getOwner())
                .setPermissions(AclEntryPermission.LIST_DIRECTORY)
                .build());
        view.setAcl(acl);
        return () -> view.setAcl(original);
    }

    private List<Path> createFingerprintFiles(String... dirs) throws IOException {
        createTestDir();
        Path fingerprintsPath = tempDirectory.resolve(FileFingerprintStorage.FINGERPRINTS_DIR_NAME);
        List<Path> files = new ArrayList<>();
        for (String dir : dirs) {
            Path file = Files.createDirectories(fingerprintsPath.resolve(dir)).resolve("0123456789012345678901234567.xml");
            files.add(Files.createFile(file));
        }
        return files;
    }

    private void configureLocalTestStorage(Fingerprint fingerprint) {
        GlobalFingerprintConfiguration.get().setStorage(new TestFileFingerprintStorage(fingerprint));
    }

    private void configureExternalTestStorage() {
        GlobalFingerprintConfiguration.get().setStorage(new TestExternalFingerprintStorage());
    }

    private void createFolderStructure() throws IOException {
        createTestDir();
        Path fingerprintsPath = tempDirectory.resolve(FileFingerprintStorage.FINGERPRINTS_DIR_NAME);
        Files.createDirectory(fingerprintsPath);
        Path aaDir = fingerprintsPath.resolve("aa");
        Files.createDirectory(aaDir);
        Path bbDir = aaDir.resolve("bb");
        Files.createDirectory(bbDir);
        fpFile = bbDir.resolve("0123456789012345678901234567.xml");
        Files.createFile(fpFile);
    }

    private void createTestDir() throws IOException {
        tempDirectory = Files.createTempDirectory(Paths.get("target"), "fpCleanupThreadTest");
        tempDirectory.toFile().deleteOnExit();
    }

    private static class TestTaskListener implements TaskListener {

        private final ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        private final PrintStream logStream = new PrintStream(outputStream, false, Charset.defaultCharset());

        @NonNull
        @Override
        public PrintStream getLogger() {
            return logStream;
        }

    }

    private static class TestFileFingerprintStorage extends FileFingerprintStorage {

        private Fingerprint fingerprintToLoad;

        TestFileFingerprintStorage(Fingerprint fingerprintToLoad) {
            this.fingerprintToLoad = fingerprintToLoad;
        }

        @Override
        protected Fingerprint getFingerprint(Fingerprint fp) {
            return new Fingerprint(ptr, "foo", Util.fromHexString(Util.getDigestOf("foo")));
        }

        @Override
        protected File getRootDir() {
            return tempDirectory.toFile();
        }

        @Override
        protected Fingerprint loadFingerprint(File fingerprintFile) {
            return fingerprintToLoad;
        }

        @Override
        public boolean isReady() {
            return fpFile.toFile().exists();
        }

        @Extension
        public static class DescriptorImpl extends FingerprintStorageDescriptor {

            @NonNull
            @Override
            public String getDisplayName() {
                return "TestFileFingerprintStorage";
            }

        }

    }

    public static final class TestFingperprintFacet extends FingerprintFacet {

        private boolean deletionBlocked;

        public TestFingperprintFacet(Fingerprint fingerprint, long timestamp, boolean deletionBlocked) {
            super(fingerprint, timestamp);
            this.deletionBlocked = deletionBlocked;
        }

        @Override public boolean isFingerprintDeletionBlocked() {
            return deletionBlocked;
        }

    }

    private static class TestFingerprint extends Fingerprint {

        private boolean isAlive = true;

        TestFingerprint() {
            super(ptr, "foo", Util.fromHexString(Util.getDigestOf("foo")));
        }

        TestFingerprint(boolean isAlive) {
            super(ptr, "foo", Util.fromHexString(Util.getDigestOf("foo")));
            this.isAlive = isAlive;
        }

        @Override
        public synchronized boolean isAlive() {
            return isAlive;
        }
    }

    public static class TestExternalFingerprintStorage extends FingerprintStorage {

        Map<String, Fingerprint> storage = new HashMap<>();

        @Override
        public void save(Fingerprint fp) {
            storage.put(fp.getHashString(), fp);
        }

        @Override
        public Fingerprint load(String id) {
            return storage.get(id);
        }

        @Override
        public void delete(String id) {
            storage.remove(id);
        }

        @Override
        public boolean isReady() {
            return !storage.isEmpty();
        }

        @Override
        public void iterateAndCleanupFingerprints(TaskListener taskListener) {
            for (Fingerprint fingerprint : storage.values()) {
                cleanFingerprint(fingerprint, taskListener);
            }
        }

        @Override
        protected Fingerprint getFingerprint(Fingerprint fp) {
            return new Fingerprint(ptr, "foo", Util.fromHexString(Util.getDigestOf("foo")));
        }

        @Extension
        public static class DescriptorImpl extends FingerprintStorageDescriptor {

            @NonNull
            @Override
            public String getDisplayName() {
                return "TestExternalFingerprintStorage";
            }

        }
    }
}
