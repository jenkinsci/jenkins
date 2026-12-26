/*
 * The MIT License
 *
 * Copyright (c) 2004-2009, Sun Microsystems, Inc., Kohsuke Kawaguchi, Jorg Heymans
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
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.isA;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.BulkChange;
import hudson.ExtensionList;
import hudson.FilePath;
import hudson.Functions;
import hudson.Launcher;
import hudson.Util;
import hudson.XmlFile;
import hudson.model.listeners.RunListener;
import hudson.model.listeners.SaveableListener;
import hudson.remoting.Callable;
import hudson.tasks.ArtifactArchiver;
import hudson.tasks.BuildTrigger;
import hudson.tasks.Builder;
import hudson.tasks.Fingerprinter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import jenkins.model.ArtifactManager;
import jenkins.model.ArtifactManagerConfiguration;
import jenkins.model.ArtifactManagerFactory;
import jenkins.model.ArtifactManagerFactoryDescriptor;
import jenkins.model.Jenkins;
import jenkins.model.Tab;
import jenkins.model.dashboard.RecentRuns;
import jenkins.model.details.KeptForeverDetail;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import jenkins.util.VirtualFile;
import net.sf.json.JSONArray;
import net.sf.json.JSONObject;
import org.htmlunit.FailingHttpStatusCodeException;
import org.htmlunit.HttpMethod;
import org.htmlunit.ScriptResult;
import org.htmlunit.WebRequest;
import org.htmlunit.html.HtmlForm;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.SleepBuilder;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.kohsuke.stapler.DataBoundConstructor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

@Tag("SmokeTest")
@WithJenkins
class RunTest  {

    private static final Logger LOGGER = Logger.getLogger(RunTest.class.getName());

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    @Issue("JENKINS-17935")
    @Test
    void getDynamicInvisibleTransientAction() throws Exception {
        TransientBuildActionFactory.all().add(0, new TransientBuildActionFactory() {
            @Override public Collection<? extends Action> createFor(Run target) {
                return Collections.singleton(new Action() {
                    @Override public String getDisplayName() {
                        return "Test";
                    }

                    @Override public String getIconFileName() {
                        return null;
                    }

                    @Override public String getUrlName() {
                        return null;
                    }
                });
            }
        });
        j.buildAndAssertSuccess(j.createFreeStyleProject("stuff"));
        j.createWebClient().assertFails("job/stuff/1/nonexistent", HttpURLConnection.HTTP_NOT_FOUND);
    }

    @Issue("JENKINS-40281")
    @Test
    void getBadgeActions() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild b = j.buildAndAssertSuccess(p);
        assertEquals(0, b.getBadgeActions().size());
        assertTrue(b.canToggleLogKeep());
        b.keepLog();
        assertEquals(0, b.getBadgeActions().size());
        assertEquals("symbol-lock-closed", new KeptForeverDetail(b).getIconClassName());
    }

    @Issue("JENKINS-51819")
    @Test
    void deleteArtifactsCustom() throws Exception {
        ArtifactManagerConfiguration.get().getArtifactManagerFactories().add(new Mgr.Factory());
        FreeStyleProject p = j.createFreeStyleProject();
        j.jenkins.getWorkspaceFor(p).child("f").write("", null);
        p.getPublishersList().add(new ArtifactArchiver("f"));
        FreeStyleBuild b = j.buildAndAssertSuccess(p);
        b.delete();
        assertTrue(Mgr.deleted.get());
        assertTrue(ExtensionList.lookupSingleton(SaveableListenerImpl.class).deleted);
    }

    @Test
    void retryDeleteAfterFailure() throws Exception {
        FailOnceMgr.failNextDelete.set(true);
        FailOnceMgr.deleted.set(false);
        ArtifactManagerConfiguration.get().getArtifactManagerFactories().add(new FailOnceMgr.Factory());
        FreeStyleProject p = j.createFreeStyleProject();
        j.jenkins.getWorkspaceFor(p).child("f").write("", null);
        p.getPublishersList().add(new ArtifactArchiver("f"));
        FreeStyleBuild b = j.buildAndAssertSuccess(p);

        assertThrows(IOException.class, b::delete);
        assertFalse(FailOnceMgr.deleted.get());
        assertNotNull(p.getBuildByNumber(b.getNumber()));
        assertTrue(b.getRootDir().isDirectory());

        b.delete();
        assertTrue(FailOnceMgr.deleted.get());
        assertNull(p.getBuildByNumber(b.getNumber()));
        assertFalse(b.getRootDir().exists());
    }

    @Test
    void retryDeleteAfterMoveFailure() throws Exception {
        assumeTrue(Functions.isWindows(), "Windows file locking prevents moving a directory with an open file");
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild b = j.buildAndAssertSuccess(p);
        File rootDir = b.getRootDir();
        File lockedFile = new File(rootDir, "build.xml");

        try (FileInputStream ignored = new FileInputStream(lockedFile)) {
            assertThrows(IOException.class, b::delete);
            assertTrue(rootDir.isDirectory());
            assertNotNull(p.getBuildByNumber(b.getNumber()));
        }

        b.delete();
        assertFalse(rootDir.exists());
        assertNull(p.getBuildByNumber(b.getNumber()));
    }

    @Test
    void retryDeleteCleansUpTempDirAfterCleanupFailure() throws Exception {
        assumeTrue(Functions.isWindows(), "Windows file locking keeps the temporary directory non-deletable while open");
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild b = j.buildAndAssertSuccess(p);
        File rootDir = b.getRootDir();
        File tmpDir = new File(rootDir.getParentFile(), "." + rootDir.getName());
        Files.move(rootDir.toPath(), tmpDir.toPath());
        File lockedFile = new File(tmpDir, "build.xml");

        try (FileInputStream ignored = new FileInputStream(lockedFile)) {
            assertThrows(IOException.class, b::delete);
            assertTrue(tmpDir.isDirectory());
            assertNotNull(p.getBuildByNumber(b.getNumber()));
        }

        b.delete();
        assertFalse(tmpDir.exists());
        assertNull(p.getBuildByNumber(b.getNumber()));
    }

    @Test
    void concurrentDeleteDoesNotOverlap() throws Exception {
        BlockingDeleteListener.calls.set(0);
        BlockingDeleteListener.failure.set(null);
        BlockingDeleteListener.started = new CountDownLatch(1);
        BlockingDeleteListener.proceed = new CountDownLatch(1);
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild b = j.buildAndAssertSuccess(p);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        Future<Void> first = null;
        Future<Void> second = null;
        try {
            first = executor.submit(() -> {
                b.delete();
                return null;
            });
            assertTrue(BlockingDeleteListener.started.await(10, TimeUnit.SECONDS));

            // Second concurrent delete must return early without invoking deletion listeners again
            second = executor.submit(() -> {
                b.delete();
                return null;
            });
            second.get(5, TimeUnit.SECONDS);
            assertEquals(1, BlockingDeleteListener.calls.get());

            BlockingDeleteListener.proceed.countDown();
            first.get(10, TimeUnit.SECONDS);
        } finally {
            BlockingDeleteListener.proceed.countDown();
            if (second != null && !second.isDone()) {
                second.cancel(true);
            }
            if (first != null && !first.isDone()) {
                first.cancel(true);
            }
            executor.shutdownNow();
            try {
                if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                    LOGGER.warning("Timed out waiting for concurrent delete test executor to terminate");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        Throwable callbackFailure = BlockingDeleteListener.failure.get();
        if (callbackFailure != null) {
            throw new AssertionError("BlockingDeleteListener.onDeleted failed", callbackFailure);
        }
        assertEquals(1, BlockingDeleteListener.calls.get());
        assertNull(p.getBuildByNumber(b.getNumber()));
    }

    @Test
    void deleteNotifiesListenersOnceAndUpdatesDerivedState() throws Exception {
        CountingRunListener.reset();
        CountingSaveableListener.reset();
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild b1 = j.buildAndAssertSuccess(p);
        FreeStyleBuild b2 = j.buildAndAssertSuccess(p);
        assertEquals(b2.getNumber(), p.getLastSuccessfulBuild().getNumber());
        assertEquals(List.of(b2), RecentRuns.get().getCompleted(10, p.getFullName()));

        b2.delete();
        assertEquals(1, CountingRunListener.calls.get());
        assertEquals(1, CountingSaveableListener.calls.get());
        assertFalse(CountingSaveableListener.fileExisted.get());
        assertNull(p.getBuildByNumber(b2.getNumber()));
        assertEquals(b1.getNumber(), p.getLastSuccessfulBuild().getNumber());
        assertEquals(List.of(b1), RecentRuns.get().getCompleted(10, p.getFullName()));

        // Calling delete again after success must not re-fire listeners
        b2.delete();
        assertEquals(1, CountingRunListener.calls.get());
        assertEquals(1, CountingSaveableListener.calls.get());
    }

    @Test
    void retryDeleteAfterFailureDoesNotNotifyListenersPrematurely() throws Exception {
        CountingRunListener.reset();
        CountingSaveableListener.reset();
        FailOnceMgr.failNextDelete.set(true);
        FailOnceMgr.deleted.set(false);
        ArtifactManagerConfiguration.get().getArtifactManagerFactories().add(new FailOnceMgr.Factory());
        FreeStyleProject p = j.createFreeStyleProject();
        j.jenkins.getWorkspaceFor(p).child("f").write("", null);
        p.getPublishersList().add(new ArtifactArchiver("f"));
        final FreeStyleBuild b1 = j.buildAndAssertSuccess(p);
        FreeStyleBuild b2 = j.buildAndAssertSuccess(p);

        assertThrows(IOException.class, b2::delete);
        // Pre-deletion RunListener fires once before deleteArtifacts(); SaveableListener & derived state wait for success
        assertEquals(1, CountingRunListener.calls.get());
        assertEquals(0, CountingSaveableListener.calls.get());
        assertNotNull(p.getBuildByNumber(b2.getNumber()));
        assertTrue(b2.getRootDir().isDirectory());
        assertEquals(b2.getNumber(), p.getLastSuccessfulBuild().getNumber());
        assertEquals(List.of(b2), RecentRuns.get().getCompleted(10, p.getFullName()));

        b2.delete();
        assertTrue(FailOnceMgr.deleted.get());
        assertEquals(1, CountingRunListener.calls.get());
        assertEquals(1, CountingSaveableListener.calls.get());
        assertFalse(CountingSaveableListener.fileExisted.get());
        assertNull(p.getBuildByNumber(b2.getNumber()));
        assertFalse(b2.getRootDir().exists());
        assertEquals(b1.getNumber(), p.getLastSuccessfulBuild().getNumber());
        assertEquals(List.of(b1), RecentRuns.get().getCompleted(10, p.getFullName()));
    }

    @Test
    void retryDeleteAfterPostMoveCleanupFailureCrossPlatform() throws Exception {
        CountingRunListener.reset();
        CountingSaveableListener.reset();
        FreeStyleProject p = j.createFreeStyleProject();
        final FreeStyleBuild b1 = j.buildAndAssertSuccess(p);
        FreeStyleBuild b2 = j.buildAndAssertSuccess(p);
        File rootDir = b2.getRootDir();
        File tmpDir = new File(rootDir.getParentFile(), "." + rootDir.getName());
        File markerFile = new File(rootDir.getParentFile(), "." + rootDir.getName() + Run.TEMP_DELETE_MARKER_SUFFIX);

        try (MockedStatic<Util> util = Mockito.mockStatic(Util.class, invocation -> {
            if ("deleteRecursive".equals(invocation.getMethod().getName())
                    && invocation.getArguments().length == 1
                    && tmpDir.equals(invocation.getArgument(0))) {
                throw new IOException("Simulated cleanup failure");
            }
            return invocation.callRealMethod();
        })) {
            assertThrows(IOException.class, b2::delete);
        }

        // First attempt fired pre-deletion RunListener once, moved rootDir to tmpDir, and created the sidecar marker before failing cleanup
        assertFalse(rootDir.exists());
        assertTrue(tmpDir.isDirectory());
        assertTrue(markerFile.isFile());
        assertNotNull(p.getBuildByNumber(b2.getNumber()));
        assertEquals(1, CountingRunListener.calls.get());
        assertEquals(0, CountingSaveableListener.calls.get());
        assertEquals(b2.getNumber(), p.getLastSuccessfulBuild().getNumber());
        assertEquals(List.of(b2), RecentRuns.get().getCompleted(10, p.getFullName()));

        // Retry cleans up tmpDir and its marker and finishes deleting the build
        b2.delete();
        assertFalse(rootDir.exists());
        assertFalse(tmpDir.exists());
        assertFalse(markerFile.exists());
        assertNull(p.getBuildByNumber(b2.getNumber()));
        assertEquals(1, CountingRunListener.calls.get());
        assertEquals(1, CountingSaveableListener.calls.get());
        assertFalse(CountingSaveableListener.fileExisted.get());
        assertEquals(b1.getNumber(), p.getLastSuccessfulBuild().getNumber());
        assertEquals(List.of(b1), RecentRuns.get().getCompleted(10, p.getFullName()));
    }

    @Test
    void deleteAbortsWhenMarkerIsNotRegularFile() throws Exception {
        CountingRunListener.reset();
        CountingSaveableListener.reset();
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild b = j.buildAndAssertSuccess(p);
        File rootDir = b.getRootDir();
        File tmpDir = new File(rootDir.getParentFile(), "." + rootDir.getName());
        File markerDir = new File(rootDir.getParentFile(), "." + rootDir.getName() + Run.TEMP_DELETE_MARKER_SUFFIX);
        Files.createDirectory(markerDir.toPath());

        IOException ex = assertThrows(IOException.class, b::delete);
        assertThat(ex.getMessage(), containsString("not a regular file"));
        // Marker validation failure must happen before moving rootDir so the build remains intact and accessible
        assertTrue(rootDir.isDirectory());
        assertTrue(new File(rootDir, "build.xml").isFile());
        assertFalse(tmpDir.exists());
        assertTrue(markerDir.isDirectory());
        assertNotNull(p.getBuildByNumber(b.getNumber()));
        assertEquals(1, CountingRunListener.calls.get());
        assertEquals(0, CountingSaveableListener.calls.get());

        // Removing the invalid marker allows retry to succeed cleanly
        Util.deleteRecursive(markerDir);
        b.delete();
        assertFalse(rootDir.exists());
        assertFalse(tmpDir.exists());
        assertFalse(markerDir.exists());
        assertNull(p.getBuildByNumber(b.getNumber()));
        assertEquals(1, CountingRunListener.calls.get());
        assertEquals(1, CountingSaveableListener.calls.get());
        assertFalse(CountingSaveableListener.fileExisted.get());
    }

    @Test
    void deleteAbortsBeforeMoveWhenMarkerIsInvalidFileOrSymlink() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild b1 = j.buildAndAssertSuccess(p);
        File rootDir1 = b1.getRootDir();
        File tmpDir1 = new File(rootDir1.getParentFile(), "." + rootDir1.getName());
        File marker1 = new File(rootDir1.getParentFile(), "." + rootDir1.getName() + Run.TEMP_DELETE_MARKER_SUFFIX);
        Files.writeString(marker1.toPath(), "corrupt-marker", StandardCharsets.UTF_8);

        IOException invalidContentEx = assertThrows(IOException.class, b1::delete);
        assertThat(invalidContentEx.getMessage(), containsString("invalid"));
        assertTrue(rootDir1.isDirectory());
        assertTrue(new File(rootDir1, "build.xml").isFile());
        assertFalse(tmpDir1.exists());
        assertTrue(marker1.isFile());

        Files.deleteIfExists(marker1.toPath());
        b1.delete();
        assertFalse(rootDir1.exists());
        assertNull(p.getBuildByNumber(b1.getNumber()));

        FreeStyleBuild b2 = j.buildAndAssertSuccess(p);
        File rootDir2 = b2.getRootDir();
        File tmpDir2 = new File(rootDir2.getParentFile(), "." + rootDir2.getName());
        Path marker2 = new File(rootDir2.getParentFile(), "." + rootDir2.getName() + Run.TEMP_DELETE_MARKER_SUFFIX).toPath();
        Path externalTarget = Files.createTempFile(j.jenkins.getRootDir().toPath(), "marker-target-", ".tmp");
        Files.writeString(externalTarget, Run.TEMP_DELETE_MARKER_PREFIX + b2.getNumber() + "\n", StandardCharsets.UTF_8);
        try {
            Files.createSymbolicLink(marker2, externalTarget);
        } catch (UnsupportedOperationException | IOException e) {
            Assumptions.assumeTrue(false, "Filesystem does not permit creating symlinks in this environment: " + e.getMessage());
        }

        IOException symlinkEx = assertThrows(IOException.class, b2::delete);
        assertThat(symlinkEx.getMessage(), containsString("not a regular file"));
        assertTrue(rootDir2.isDirectory());
        assertTrue(new File(rootDir2, "build.xml").isFile());
        assertFalse(tmpDir2.exists());
        assertTrue(Files.isSymbolicLink(marker2));
    }

    @Test
    void deleteAbortsBeforeMoveWhenMarkerCreationFails() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild b = j.buildAndAssertSuccess(p);
        File rootDir = b.getRootDir();
        File tmpDir = new File(rootDir.getParentFile(), "." + rootDir.getName());
        Path markerPath = new File(rootDir.getParentFile(), "." + rootDir.getName() + Run.TEMP_DELETE_MARKER_SUFFIX).toPath();

        try (MockedStatic<Files> files = Mockito.mockStatic(Files.class, invocation -> {
            if ("write".equals(invocation.getMethod().getName())
                    && invocation.getArguments().length >= 1
                    && markerPath.equals(invocation.getArgument(0))) {
                throw new IOException("Simulated marker creation failure");
            }
            return invocation.callRealMethod();
        })) {
            assertThrows(IOException.class, b::delete);
        }

        assertTrue(rootDir.isDirectory());
        assertTrue(new File(rootDir, "build.xml").isFile());
        assertFalse(tmpDir.exists());
        assertFalse(Files.exists(markerPath));
        assertNotNull(p.getBuildByNumber(b.getNumber()));
        // Save must still work because rootDir was never moved
        b.setDescription("after-marker-create-failure");
        assertEquals("after-marker-create-failure", b.getDescription());
    }

    @Test
    void deleteRemovesNewlyCreatedMarkerOnPreMoveFailureButPreservesExistingMarker() throws Exception {
        FailOnceMgr.failNextDelete.set(true);
        FailOnceMgr.deleted.set(false);
        ArtifactManagerConfiguration.get().getArtifactManagerFactories().add(new FailOnceMgr.Factory());
        FreeStyleProject p = j.createFreeStyleProject();
        j.jenkins.getWorkspaceFor(p).child("f").write("", null);
        p.getPublishersList().add(new ArtifactArchiver("f"));
        FreeStyleBuild b = j.buildAndAssertSuccess(p);
        File rootDir = b.getRootDir();
        Path markerPath = new File(rootDir.getParentFile(), "." + rootDir.getName() + Run.TEMP_DELETE_MARKER_SUFFIX).toPath();

        // Newly created marker is removed when artifact deletion fails before moving rootDir
        assertThrows(IOException.class, b::delete);
        assertTrue(rootDir.isDirectory());
        assertFalse(Files.exists(markerPath));

        // Pre-existing valid marker owned by another recovery operation must NOT be removed on pre-move failure
        Run.ensureDeleteMarker(markerPath);
        FailOnceMgr.failNextDelete.set(true);
        assertThrows(IOException.class, b::delete);
        assertTrue(rootDir.isDirectory());
        assertTrue(Files.isRegularFile(markerPath));

        // Retry with artifact deletion succeeding cleans up build and marker
        b.delete();
        assertFalse(rootDir.exists());
        assertFalse(Files.exists(markerPath));
        assertNull(p.getBuildByNumber(b.getNumber()));
    }

    @Test
    void deleteRemovesNewlyCreatedMarkerOnMoveFailureButPreservesExistingMarker() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild b = j.buildAndAssertSuccess(p);
        File rootDir = b.getRootDir();
        Path rootPath = rootDir.toPath();
        Path markerPath = new File(rootDir.getParentFile(), "." + rootDir.getName() + Run.TEMP_DELETE_MARKER_SUFFIX).toPath();

        try (MockedStatic<Files> files = Mockito.mockStatic(Files.class, invocation -> {
            if ("move".equals(invocation.getMethod().getName())
                    && invocation.getArguments().length >= 1
                    && rootPath.equals(invocation.getArgument(0))) {
                throw new IOException("Simulated move failure");
            }
            return invocation.callRealMethod();
        })) {
            assertThrows(IOException.class, b::delete);
        }
        assertTrue(rootDir.isDirectory());
        assertFalse(Files.exists(markerPath));

        Run.ensureDeleteMarker(markerPath);
        try (MockedStatic<Files> files = Mockito.mockStatic(Files.class, invocation -> {
            if ("move".equals(invocation.getMethod().getName())
                    && invocation.getArguments().length >= 1
                    && rootPath.equals(invocation.getArgument(0))) {
                throw new IOException("Simulated move failure");
            }
            return invocation.callRealMethod();
        })) {
            assertThrows(IOException.class, b::delete);
        }
        assertTrue(rootDir.isDirectory());
        assertTrue(Files.isRegularFile(markerPath));

        b.delete();
        assertFalse(rootDir.exists());
        assertFalse(Files.exists(markerPath));
    }

    @Test
    void retryDeleteWhenRootDirMissingAndTempDirPresent() throws Exception {
        CountingRunListener.reset();
        CountingSaveableListener.reset();
        FreeStyleProject p = j.createFreeStyleProject();
        final FreeStyleBuild b1 = j.buildAndAssertSuccess(p);
        FreeStyleBuild b2 = j.buildAndAssertSuccess(p);
        File rootDir = b2.getRootDir();
        File tmpDir = new File(rootDir.getParentFile(), "." + rootDir.getName());
        File markerFile = new File(rootDir.getParentFile(), "." + rootDir.getName() + Run.TEMP_DELETE_MARKER_SUFFIX);
        Files.move(rootDir.toPath(), tmpDir.toPath());

        // Invalid marker must abort cleanup and preserve tmpDir intact
        Files.createDirectory(markerFile.toPath());
        IOException ex = assertThrows(IOException.class, b2::delete);
        assertThat(ex.getMessage(), containsString("not a regular file"));
        assertTrue(tmpDir.isDirectory());
        assertTrue(new File(tmpDir, "build.xml").isFile());
        assertNotNull(p.getBuildByNumber(b2.getNumber()));
        assertEquals(1, CountingRunListener.calls.get());
        assertEquals(0, CountingSaveableListener.calls.get());

        // Once the invalid marker is gone, retry creates a valid marker, deletes tmpDir, and removes the marker
        Util.deleteRecursive(markerFile);
        b2.delete();
        assertFalse(tmpDir.exists());
        assertFalse(markerFile.exists());
        assertNull(p.getBuildByNumber(b2.getNumber()));
        assertEquals(1, CountingRunListener.calls.get());
        assertEquals(1, CountingSaveableListener.calls.get());
        assertFalse(CountingSaveableListener.fileExisted.get());
        assertEquals(b1.getNumber(), p.getLastSuccessfulBuild().getNumber());
        assertEquals(List.of(b1), RecentRuns.get().getCompleted(10, p.getFullName()));
    }

    @Test
    void retryDeleteWhenRootDirMissingAndTempDirPresentPartialFailure() throws Exception {
        CountingRunListener.reset();
        CountingSaveableListener.reset();
        FreeStyleProject p = j.createFreeStyleProject();
        final FreeStyleBuild b1 = j.buildAndAssertSuccess(p);
        FreeStyleBuild b2 = j.buildAndAssertSuccess(p);
        File rootDir = b2.getRootDir();
        File tmpDir = new File(rootDir.getParentFile(), "." + rootDir.getName());
        File markerFile = new File(rootDir.getParentFile(), "." + rootDir.getName() + Run.TEMP_DELETE_MARKER_SUFFIX);
        Files.move(rootDir.toPath(), tmpDir.toPath());
        assertFalse(markerFile.exists());

        try (MockedStatic<Util> util = Mockito.mockStatic(Util.class, invocation -> {
            if ("deleteRecursive".equals(invocation.getMethod().getName())
                    && invocation.getArguments().length == 1
                    && tmpDir.equals(invocation.getArgument(0))) {
                Files.deleteIfExists(tmpDir.toPath().resolve("build.xml"));
                throw new IOException("Simulated partial cleanup failure");
            }
            return invocation.callRealMethod();
        })) {
            assertThrows(IOException.class, b2::delete);
        }

        // Marker must have been created before recursive cleanup removed build.xml
        assertTrue(tmpDir.isDirectory());
        assertFalse(Files.exists(tmpDir.toPath().resolve("build.xml")));
        assertTrue(markerFile.isFile());
        assertNotNull(p.getBuildByNumber(b2.getNumber()));
        assertEquals(1, CountingRunListener.calls.get());
        assertEquals(0, CountingSaveableListener.calls.get());

        // Retry cleans up the partially deleted tmpDir and its sidecar marker
        b2.delete();
        assertFalse(tmpDir.exists());
        assertFalse(markerFile.exists());
        assertNull(p.getBuildByNumber(b2.getNumber()));
        assertEquals(1, CountingRunListener.calls.get());
        assertEquals(1, CountingSaveableListener.calls.get());
        assertFalse(CountingSaveableListener.fileExisted.get());
        assertEquals(b1.getNumber(), p.getLastSuccessfulBuild().getNumber());
        assertEquals(List.of(b1), RecentRuns.get().getCompleted(10, p.getFullName()));
    }

    @Test
    void retryDeleteAfterFailureAllowsConcurrentSubsequentDelete() throws Exception {
        BlockingRetryDeleteListener.reset();
        FailOnceMgr.failNextDelete.set(true);
        FailOnceMgr.deleted.set(false);
        ArtifactManagerConfiguration.get().getArtifactManagerFactories().add(new FailOnceMgr.Factory());
        FreeStyleProject p = j.createFreeStyleProject();
        j.jenkins.getWorkspaceFor(p).child("f").write("", null);
        p.getPublishersList().add(new ArtifactArchiver("f"));
        FreeStyleBuild b = j.buildAndAssertSuccess(p);
        File tmpDir = new File(b.getRootDir().getParentFile(), "." + b.getRootDir().getName());

        // First deletion fails in deleteArtifacts() after firing pre-delete RunListener once and must release isPendingDelete cleanly
        assertThrows(IOException.class, b::delete);
        assertNotNull(p.getBuildByNumber(b.getNumber()));
        assertEquals(1, BlockingRetryDeleteListener.calls.get());

        CountDownLatch cleanupStarted = new CountDownLatch(1);
        AtomicBoolean cleanupIntercepted = new AtomicBoolean();
        AtomicBoolean overlappingCompleted = new AtomicBoolean();
        AtomicReference<Throwable> callbackFailure = new AtomicReference<>();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<Void> overlapping = null;
        try {
            overlapping = executor.submit(() -> {
                if (!cleanupStarted.await(10, TimeUnit.SECONDS)) {
                    throw new AssertionError("Timed out waiting for retry cleanup to start");
                }
                // Overlapping delete while retry is cleaning up outside synchronized(this) must return early without re-firing listeners
                b.delete();
                return null;
            });
            final Future<Void> overlappingRef = overlapping;
            // Run b.delete() on the test thread so Mockito's thread-local MockedStatic intercepts deleteRecursive deterministically
            try (MockedStatic<Util> util = Mockito.mockStatic(Util.class, invocation -> {
                if ("deleteRecursive".equals(invocation.getMethod().getName())
                        && invocation.getArguments().length == 1
                        && tmpDir.equals(invocation.getArgument(0))) {
                    cleanupIntercepted.set(true);
                    cleanupStarted.countDown();
                    try {
                        overlappingRef.get(5, TimeUnit.SECONDS);
                        overlappingCompleted.set(true);
                    } catch (Throwable t) {
                        callbackFailure.compareAndSet(null, t);
                    }
                }
                return invocation.callRealMethod();
            })) {
                b.delete();
            }
        } finally {
            cleanupStarted.countDown();
            if (overlapping != null && !overlapping.isDone()) {
                overlapping.cancel(true);
            }
            executor.shutdownNow();
            try {
                if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                    LOGGER.warning("Timed out waiting for concurrent retry delete test executor to terminate");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        Throwable failure = callbackFailure.get();
        if (failure != null) {
            throw new AssertionError("Concurrent overlapping delete failed", failure);
        }
        assertTrue(cleanupIntercepted.get());
        assertTrue(overlappingCompleted.get());
        assertEquals(1, BlockingRetryDeleteListener.calls.get());
        assertTrue(FailOnceMgr.deleted.get());
        assertNull(p.getBuildByNumber(b.getNumber()));
    }

    @Test
    void doDeleteRetryFlowAndPermissions() throws Exception {
        FailOnceMgr.failNextDelete.set(true);
        FailOnceMgr.deleted.set(false);
        ArtifactManagerConfiguration.get().getArtifactManagerFactories().add(new FailOnceMgr.Factory());
        FreeStyleProject p = j.createFreeStyleProject("retry-job");
        j.jenkins.getWorkspaceFor(p).child("f").write("", null);
        p.getPublishersList().add(new ArtifactArchiver("f"));
        FreeStyleBuild b = j.buildAndAssertSuccess(p);

        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        MockAuthorizationStrategy auth = new MockAuthorizationStrategy();
        auth.grant(Jenkins.READ, Item.READ).everywhere().to("bob");
        auth.grant(Jenkins.READ, Item.READ, Run.DELETE).everywhere().to("alice");
        j.jenkins.setAuthorizationStrategy(auth);

        JenkinsRule.WebClient bob = j.createWebClient();
        bob.getOptions().setJavaScriptEnabled(false);
        bob.withBasicCredentials("bob");
        WebRequest bobReq = new WebRequest(URI.create(j.getURL() + b.getUrl() + "doDelete").toURL(), HttpMethod.POST);
        bob.addCrumb(bobReq);
        FailingHttpStatusCodeException forbidden = assertThrows(FailingHttpStatusCodeException.class, () -> bob.getPage(bobReq));
        assertEquals(HttpURLConnection.HTTP_FORBIDDEN, forbidden.getStatusCode());
        assertNotNull(p.getBuildByNumber(b.getNumber()));
        assertFalse(FailOnceMgr.deleted.get());

        JenkinsRule.WebClient alice = j.createWebClient();
        alice.getOptions().setJavaScriptEnabled(false);
        alice.withBasicCredentials("alice");
        WebRequest aliceReq = new WebRequest(URI.create(j.getURL() + b.getUrl() + "doDelete").toURL(), HttpMethod.POST);
        alice.addCrumb(aliceReq);
        HtmlPage retryPage = alice.getPage(aliceReq);
        assertEquals(HttpURLConnection.HTTP_OK, retryPage.getWebResponse().getStatusCode());
        assertThat(retryPage.getWebResponse().getContentAsString(), containsString("Simulated deletion failure"));
        assertNotNull(p.getBuildByNumber(b.getNumber()));
        assertFalse(FailOnceMgr.deleted.get());

        HtmlForm retryForm = retryPage.getForms().stream()
                .filter(f -> "doDelete".equals(f.getActionAttribute()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Expected Retry delete form posting to doDelete"));
        assertEquals("post", retryForm.getMethodAttribute().toLowerCase(Locale.ROOT));
        assertEquals("Retry delete", retryForm.getButtonByName("now").getTextContent().trim());
        WebRequest retryReq = new WebRequest(
                retryPage.getFullyQualifiedUrl(retryForm.getActionAttribute()),
                HttpMethod.valueOf(retryForm.getMethodAttribute().toUpperCase(Locale.ROOT)));
        alice.addCrumb(retryReq);
        HtmlPage afterRetry = alice.getPage(retryReq);
        assertEquals(URI.create(j.getURL() + p.getUrl()).toString(), afterRetry.getUrl().toString());
        assertTrue(FailOnceMgr.deleted.get());
        assertNull(p.getBuildByNumber(b.getNumber()));
        assertFalse(b.getRootDir().exists());
    }

    @Test
    void runListenerOnDeletedContractAndRetry() throws Exception {
        IndependentRunListener.reset();
        FreeStyleProject p = j.createFreeStyleProject();
        final FreeStyleBuild b1 = j.buildAndAssertSuccess(p);
        FreeStyleBuild b2 = j.buildAndAssertSuccess(p);
        final File rootDir = b2.getRootDir();
        final File tmpDir = new File(rootDir.getParentFile(), "." + rootDir.getName());

        try (MockedStatic<Util> util = Mockito.mockStatic(Util.class, invocation -> {
            if ("deleteRecursive".equals(invocation.getMethod().getName())
                    && invocation.getArguments().length == 1
                    && tmpDir.equals(invocation.getArgument(0))) {
                throw new IOException("Simulated cleanup failure");
            }
            return invocation.callRealMethod();
        })) {
            assertThrows(IOException.class, b2::delete);
        }

        // Pre-deletion RunListener runs once before disk move while files and parent attachment still exist.
        // Derived state (permalinks & RecentRuns) must not update until deletion completes.
        assertEquals(1, IndependentRunListener.calls.get());
        assertTrue(IndependentRunListener.rootDirExisted.get());
        assertTrue(IndependentRunListener.buildXmlExisted.get());
        assertFalse(IndependentRunListener.tmpDirExisted.get());
        assertTrue(IndependentRunListener.attachedToParent.get());
        assertEquals(b1.getNumber(), IndependentRunListener.previousBuildNumber.get());
        assertNotNull(p.getBuildByNumber(b2.getNumber()));
        assertEquals(b2.getNumber(), p.getLastSuccessfulBuild().getNumber());
        assertEquals(List.of(b2), RecentRuns.get().getCompleted(10, p.getFullName()));

        // Retry succeeds without re-firing RunListener.onDeleted, and now updates derived state
        b2.delete();
        assertEquals(1, IndependentRunListener.calls.get());
        assertNull(p.getBuildByNumber(b2.getNumber()));
        assertEquals(b1.getNumber(), p.getLastSuccessfulBuild().getNumber());
        assertEquals(List.of(b1), RecentRuns.get().getCompleted(10, p.getFullName()));

        // Subsequent delete call after completion must not re-fire RunListener
        b2.delete();
        assertEquals(1, IndependentRunListener.calls.get());
    }

    @Test
    void preMoveFailureReloadDoesNotPersistRunListenerGuard() throws Exception {
        PreMoveReloadListener.calls.set(0);
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild b = j.buildAndAssertSuccess(p);
        File rootDir = b.getRootDir();
        Path markerDir = new File(rootDir.getParentFile(), "." + rootDir.getName() + Run.TEMP_DELETE_MARKER_SUFFIX).toPath();
        Files.createDirectory(markerDir);

        assertThrows(IOException.class, b::delete);
        assertEquals(1, PreMoveReloadListener.calls.get());
        assertTrue(rootDir.isDirectory());

        // Reloading the build creates a fresh Run instance whose transient runDeleteListenersFired is false
        p.getLazyBuildMixIn()._getRuns().purgeCache();
        FreeStyleBuild reloaded = p.getBuildByNumber(b.getNumber());
        assertNotNull(reloaded);
        assertTrue(reloaded != b);

        Util.deleteRecursive(markerDir.toFile());
        reloaded.delete();
        assertEquals(2, PreMoveReloadListener.calls.get());
        assertNull(p.getBuildByNumber(b.getNumber()));
    }

    @Test
    void saveableListenerOnDeletedContractAndRetry() throws Exception {
        IndependentSaveableListener.reset();
        FreeStyleProject p = j.createFreeStyleProject();
        j.buildAndAssertSuccess(p);
        FreeStyleBuild b2 = j.buildAndAssertSuccess(p);
        final File rootDir = b2.getRootDir();
        final File tmpDir = new File(rootDir.getParentFile(), "." + rootDir.getName());

        try (MockedStatic<Util> util = Mockito.mockStatic(Util.class, invocation -> {
            if ("deleteRecursive".equals(invocation.getMethod().getName())
                    && invocation.getArguments().length == 1
                    && tmpDir.equals(invocation.getArgument(0))) {
                throw new IOException("Simulated cleanup failure");
            }
            return invocation.callRealMethod();
        })) {
            assertThrows(IOException.class, b2::delete);
        }

        // Failed post-move deletion must not notify SaveableListener
        assertEquals(0, IndependentSaveableListener.calls.get());
        assertNotNull(p.getBuildByNumber(b2.getNumber()));

        // Current ordering: SaveableListener.onDeleted runs after disk cleanup and after removeRunFromParent()
        b2.delete();
        assertEquals(1, IndependentSaveableListener.calls.get());
        assertFalse(IndependentSaveableListener.fileExisted.get());
        assertFalse(IndependentSaveableListener.rootDirExisted.get());
        assertFalse(IndependentSaveableListener.attachedToParent.get());
        assertNull(p.getBuildByNumber(b2.getNumber()));

        // Subsequent delete call after completion must not re-fire SaveableListener
        b2.delete();
        assertEquals(1, IndependentSaveableListener.calls.get());
    }

    @Test
    void staleTempMarkerRetainedIfCleanupLeavesTempDir() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild b = j.buildAndAssertSuccess(p);
        File rootDir = b.getRootDir();
        File tmpDir = new File(rootDir.getParentFile(), "." + rootDir.getName());
        File markerFile = new File(rootDir.getParentFile(), "." + rootDir.getName() + Run.TEMP_DELETE_MARKER_SUFFIX);
        Files.createDirectories(tmpDir.toPath());
        Files.copy(rootDir.toPath().resolve("build.xml"), tmpDir.toPath().resolve("build.xml"));
        Files.writeString(tmpDir.toPath().resolve("stale.txt"), "keep", StandardCharsets.UTF_8);

        try (MockedStatic<Util> util = Mockito.mockStatic(Util.class, invocation -> {
            if ("deleteRecursive".equals(invocation.getMethod().getName())
                    && invocation.getArguments().length == 1
                    && tmpDir.equals(invocation.getArgument(0))) {
                // Simulate cleanup returning without removing tmpDir
                return null;
            }
            return invocation.callRealMethod();
        })) {
            assertThrows(IOException.class, b::delete);
        }

        assertTrue(rootDir.isDirectory());
        assertTrue(tmpDir.isDirectory());
        assertTrue(markerFile.isFile());
        assertNotNull(p.getBuildByNumber(b.getNumber()));

        // Retry with real cleanup removes both stale tmpDir, marker, and build
        b.delete();
        assertFalse(rootDir.exists());
        assertFalse(tmpDir.exists());
        assertFalse(markerFile.exists());
        assertNull(p.getBuildByNumber(b.getNumber()));
    }

    @Test
    void deletePreservesUnrecognizedTempDirWhenRootDirMissing() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild b = j.buildAndAssertSuccess(p);
        File rootDir = b.getRootDir();
        File tmpDir = new File(rootDir.getParentFile(), "." + rootDir.getName());
        File markerFile = new File(rootDir.getParentFile(), "." + rootDir.getName() + Run.TEMP_DELETE_MARKER_SUFFIX);
        Util.deleteRecursive(rootDir);
        Files.createDirectories(tmpDir.toPath());
        Path notes = tmpDir.toPath().resolve("notes.txt");
        Files.writeString(notes, "keep-user-data", StandardCharsets.UTF_8);

        b.delete();
        assertNull(p.getBuildByNumber(b.getNumber()));
        assertTrue(Files.isDirectory(tmpDir.toPath()));
        assertTrue(Files.isRegularFile(notes));
        assertFalse(markerFile.exists());
    }

    @Test
    void deleteRefusesUnrecognizedStaleTempDirWhenRootDirExists() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild b = j.buildAndAssertSuccess(p);
        File rootDir = b.getRootDir();
        File tmpDir = new File(rootDir.getParentFile(), "." + rootDir.getName());
        File markerFile = new File(rootDir.getParentFile(), "." + rootDir.getName() + Run.TEMP_DELETE_MARKER_SUFFIX);
        Files.createDirectories(tmpDir.toPath());
        Path notes = tmpDir.toPath().resolve("notes.txt");
        Files.writeString(notes, "keep-user-data", StandardCharsets.UTF_8);

        IOException ex = assertThrows(IOException.class, b::delete);
        assertThat(ex.getMessage(), containsString("unrecognized"));
        assertTrue(rootDir.isDirectory());
        assertTrue(new File(rootDir, "build.xml").isFile());
        assertTrue(Files.isDirectory(tmpDir.toPath()));
        assertTrue(Files.isRegularFile(notes));
        assertFalse(markerFile.exists());
        assertNotNull(p.getBuildByNumber(b.getNumber()));
    }

    @Test
    void concurrentSaveCannotResurrectBuildDuringDeletion() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild b = j.buildAndAssertSuccess(p);
        File rootDir = b.getRootDir();
        File tmpDir = new File(rootDir.getParentFile(), "." + rootDir.getName());

        CountDownLatch cleanupStarted = new CountDownLatch(1);
        AtomicBoolean cleanupIntercepted = new AtomicBoolean();
        AtomicBoolean saveCompleted = new AtomicBoolean();
        AtomicReference<Throwable> cleanupFailure = new AtomicReference<>();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<Void> saveFuture = null;
        try {
            saveFuture = executor.submit(() -> {
                if (!cleanupStarted.await(10, TimeUnit.SECONDS)) {
                    throw new AssertionError("Timed out waiting for recursive cleanup to start");
                }
                // Save and description update during recursive cleanup must not block or recreate build.xml
                b.setDescription("resurrected-during-delete");
                b.save();
                return null;
            });
            final Future<Void> saveFutureRef = saveFuture;
            // Run b.delete() on the test thread so Mockito's thread-local MockedStatic intercepts deleteRecursive deterministically
            try (MockedStatic<Util> util = Mockito.mockStatic(Util.class, invocation -> {
                if ("deleteRecursive".equals(invocation.getMethod().getName())
                        && invocation.getArguments().length == 1
                        && tmpDir.equals(invocation.getArgument(0))) {
                    cleanupIntercepted.set(true);
                    cleanupStarted.countDown();
                    try {
                        saveFutureRef.get(5, TimeUnit.SECONDS);
                        saveCompleted.set(true);
                        assertFalse(rootDir.exists());
                        assertFalse(new File(rootDir, "build.xml").exists());
                    } catch (Throwable t) {
                        cleanupFailure.compareAndSet(null, t);
                    }
                }
                return invocation.callRealMethod();
            })) {
                b.delete();
            }
        } finally {
            cleanupStarted.countDown();
            if (saveFuture != null && !saveFuture.isDone()) {
                saveFuture.cancel(true);
            }
            executor.shutdownNow();
            try {
                if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                    LOGGER.warning("Timed out waiting for concurrent save/delete test executor to terminate");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        Throwable failure = cleanupFailure.get();
        if (failure != null) {
            throw new AssertionError("Cleanup phase failed", failure);
        }
        assertTrue(cleanupIntercepted.get());
        assertTrue(saveCompleted.get());

        // Post-delete save via stale reference must also not resurrect build.xml
        b.save();
        assertFalse(rootDir.exists());
        assertFalse(new File(rootDir, "build.xml").exists());
        assertNull(p.getBuildByNumber(b.getNumber()));
    }

    @Test
    void saveStillWorksAfterPreMoveDeleteFailureAndBlockedAfterPostMoveFailure() throws Exception {
        FailOnceMgr.failNextDelete.set(true);
        FailOnceMgr.deleted.set(false);
        ArtifactManagerConfiguration.get().getArtifactManagerFactories().add(new FailOnceMgr.Factory());
        FreeStyleProject p = j.createFreeStyleProject();
        j.jenkins.getWorkspaceFor(p).child("f").write("", null);
        p.getPublishersList().add(new ArtifactArchiver("f"));
        FreeStyleBuild b = j.buildAndAssertSuccess(p);
        File rootDir = b.getRootDir();
        File tmpDir = new File(rootDir.getParentFile(), "." + rootDir.getName());

        // Pre-move failure leaves rootDir intact, so subsequent save() must still succeed
        assertThrows(IOException.class, b::delete);
        b.setDescription("after-pre-move-failure");
        assertTrue(new File(rootDir, "build.xml").isFile());
        assertThat(Files.readString(rootDir.toPath().resolve("build.xml"), StandardCharsets.UTF_8), containsString("after-pre-move-failure"));

        // Post-move failure moves rootDir to tmpDir; subsequent save()/setDescription()/keepLog() must fail with IOException
        try (MockedStatic<Util> util = Mockito.mockStatic(Util.class, invocation -> {
            if ("deleteRecursive".equals(invocation.getMethod().getName())
                    && invocation.getArguments().length == 1
                    && tmpDir.equals(invocation.getArgument(0))) {
                throw new IOException("Simulated post-move cleanup failure");
            }
            return invocation.callRealMethod();
        })) {
            assertThrows(IOException.class, b::delete);
        }
        assertFalse(rootDir.exists());
        assertThrows(IOException.class, b::save);
        assertThrows(IOException.class, () -> b.setDescription("must-not-resurrect"));
        assertEquals("after-pre-move-failure", b.getDescription());
        assertThrows(IOException.class, () -> b.keepLog(true));
        assertFalse(b.isKeepLog());
        try (BulkChange bc = new BulkChange(b)) {
            b.setDescription("bulk-must-fail-on-commit");
            assertThrows(IOException.class, bc::commit);
        }
        assertFalse(rootDir.exists());
        assertFalse(new File(rootDir, "build.xml").exists());

        // Retry completes cleanup
        b.delete();
        assertFalse(rootDir.exists());
        assertFalse(tmpDir.exists());
        assertNull(p.getBuildByNumber(b.getNumber()));
        // Save after completed deletion remains a no-op and does not resurrect build.xml
        b.save();
        assertFalse(rootDir.exists());
        assertFalse(new File(rootDir, "build.xml").exists());
    }

    @Test
    void failedPostMoveDeletionRemainsReachableAcrossPurgeCacheAndRetry() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild b = j.buildAndAssertSuccess(p);
        File rootDir = b.getRootDir();
        File tmpDir = new File(rootDir.getParentFile(), "." + rootDir.getName());
        File markerFile = new File(rootDir.getParentFile(), "." + rootDir.getName() + Run.TEMP_DELETE_MARKER_SUFFIX);

        try (MockedStatic<Util> util = Mockito.mockStatic(Util.class, invocation -> {
            if ("deleteRecursive".equals(invocation.getMethod().getName())
                    && invocation.getArguments().length == 1
                    && tmpDir.equals(invocation.getArgument(0))) {
                throw new IOException("Simulated post-move cleanup failure");
            }
            return invocation.callRealMethod();
        })) {
            assertThrows(IOException.class, b::delete);
        }

        assertFalse(rootDir.exists());
        assertTrue(tmpDir.isDirectory());
        assertTrue(markerFile.isFile());

        // Simulate cache purge / soft-reference eviction
        p.getLazyBuildMixIn()._getRuns().purgeCache();
        assertTrue(p.getLazyBuildMixIn()._getRuns().incompleteDeletionNumbers().contains(b.getNumber()));
        FreeStyleBuild reloaded = p.getBuildByNumber(b.getNumber());
        assertNotNull(reloaded);
        assertEquals(b.getNumber(), reloaded.getNumber());

        // Retry via the looked-up build finishes deletion and clears incomplete tracking
        reloaded.delete();
        assertFalse(tmpDir.exists());
        assertFalse(markerFile.exists());
        assertFalse(p.getLazyBuildMixIn()._getRuns().incompleteDeletionNumbers().contains(b.getNumber()));
        assertNull(p.getBuildByNumber(b.getNumber()));
    }

    @Test
    void markerReplacedBetweenValidationAndCleanupAbortsWithoutDeletingTempDir() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild b = j.buildAndAssertSuccess(p);
        File rootDir = b.getRootDir();
        Path rootPath = rootDir.toPath();
        File tmpDir = new File(rootDir.getParentFile(), "." + rootDir.getName());
        Path markerPath = new File(rootDir.getParentFile(), "." + rootDir.getName() + Run.TEMP_DELETE_MARKER_SUFFIX).toPath();

        // Replace the validated marker with a directory immediately after Files.move succeeds
        try (MockedStatic<Files> files = Mockito.mockStatic(Files.class, invocation -> {
            if ("move".equals(invocation.getMethod().getName())
                    && invocation.getArguments().length >= 1
                    && rootPath.equals(invocation.getArgument(0))) {
                Object result = invocation.callRealMethod();
                Files.deleteIfExists(markerPath);
                Files.createDirectory(markerPath);
                return result;
            }
            return invocation.callRealMethod();
        })) {
            IOException ex = assertThrows(IOException.class, b::delete);
            assertThat(ex.getMessage(), containsString("not a regular file"));
        }

        // Temp directory must stay intact and build must stay reachable with save() failing
        assertFalse(rootDir.exists());
        assertTrue(tmpDir.isDirectory());
        assertTrue(Files.isDirectory(markerPath));
        assertTrue(p.getLazyBuildMixIn()._getRuns().incompleteDeletionNumbers().contains(b.getNumber()));
        assertThrows(IOException.class, b::save);

        // Once the invalid marker directory is removed, retry succeeds cleanly
        Util.deleteRecursive(markerPath.toFile());
        b.delete();
        assertFalse(tmpDir.exists());
        assertFalse(Files.exists(markerPath));
        assertFalse(p.getLazyBuildMixIn()._getRuns().incompleteDeletionNumbers().contains(b.getNumber()));
        assertNull(p.getBuildByNumber(b.getNumber()));
    }

    @Test
    void deleteSymlinkedBuildDirUnlinksWithoutFollowingTarget() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild b = j.buildAndAssertSuccess(p);
        Path rootDir = b.getRootDir().toPath();
        Path externalTarget = Files.createTempDirectory(j.jenkins.getRootDir().toPath(), "external-build-");
        Path sentinel = externalTarget.resolve("keep.txt");
        Files.writeString(sentinel, "preserve", StandardCharsets.UTF_8);
        Util.deleteRecursive(rootDir.toFile());
        try {
            Files.createSymbolicLink(rootDir, externalTarget);
        } catch (UnsupportedOperationException | IOException e) {
            Assumptions.assumeTrue(false, "Filesystem does not permit creating symlinks in this environment: " + e.getMessage());
        }

        b.delete();
        assertFalse(Files.exists(rootDir, java.nio.file.LinkOption.NOFOLLOW_LINKS));
        assertFalse(Files.exists(rootDir.resolveSibling("." + rootDir.getFileName()), java.nio.file.LinkOption.NOFOLLOW_LINKS));
        assertNull(p.getBuildByNumber(b.getNumber()));
        assertTrue(Files.isDirectory(externalTarget));
        assertTrue(Files.isRegularFile(sentinel));
    }

    @Test
    void concurrentSetDescriptionAndKeepLogDuringPreMoveFailureAreNotLost() throws Exception {
        FailOnceMgr.failNextDelete.set(true);
        FailOnceMgr.deleted.set(false);
        PreMoveListenerUpdater.reset();
        ArtifactManagerConfiguration.get().getArtifactManagerFactories().add(new FailOnceMgr.Factory());
        FreeStyleProject p = j.createFreeStyleProject();
        j.jenkins.getWorkspaceFor(p).child("f").write("", null);
        p.getPublishersList().add(new ArtifactArchiver("f"));
        FreeStyleBuild b = j.buildAndAssertSuccess(p);
        File rootDir = b.getRootDir();

        CountDownLatch listenerUpdated = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<Void> keepLogFuture = null;
        try {
            // Concurrent keepLog(true) during pre-move failure must persist once delete() releases the monitor
            keepLogFuture = executor.submit(() -> {
                if (!listenerUpdated.await(10, TimeUnit.SECONDS)) {
                    throw new AssertionError("Timed out waiting for pre-move listener");
                }
                b.keepLog(true);
                return null;
            });
            PreMoveListenerUpdater.onUpdated = listenerUpdated;
            assertThrows(IOException.class, b::delete);
            keepLogFuture.get(5, TimeUnit.SECONDS);
        } finally {
            listenerUpdated.countDown();
            if (keepLogFuture != null && !keepLogFuture.isDone()) {
                keepLogFuture.cancel(true);
            }
            executor.shutdownNow();
            try {
                if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                    LOGGER.warning("Timed out waiting for pre-move save test executor to terminate");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        Throwable listenerError = PreMoveListenerUpdater.failure.get();
        if (listenerError != null) {
            throw new AssertionError("PreMoveListenerUpdater failed", listenerError);
        }
        assertEquals("updated-in-listener", b.getDescription());
        assertTrue(b.isKeepLog());
        String xml = Files.readString(rootDir.toPath().resolve("build.xml"), StandardCharsets.UTF_8);
        assertThat(xml, containsString("updated-in-listener"));
        assertThat(xml, containsString("<keepLog>true</keepLog>"));

        // Clearing keepLog allows retry to succeed cleanly
        b.keepLog(false);
        b.delete();
        assertNull(p.getBuildByNumber(b.getNumber()));
        assertFalse(rootDir.exists());
    }

    @Test
    void classifyTempDirRejectsNonRegularBuildXmlAndInvalidMarker() throws Exception {
        Path base = Files.createTempDirectory(j.jenkins.getRootDir().toPath(), "classify-");

        // Regular directory with directory named build.xml -> UNRECOGNIZED
        Path dirBuildXml = base.resolve(".1");
        Files.createDirectories(dirBuildXml.resolve("build.xml"));
        assertFalse(Run.isValidBuildXml(dirBuildXml));
        assertEquals(Run.TempDirOwnership.UNRECOGNIZED, Run.classifyTempDir(dirBuildXml, Run.tempDeleteMarkerFor(dirBuildXml)));

        // Regular directory with regular build.xml and directory marker -> INVALID_MARKER
        Path invalidMarkerDir = base.resolve(".2");
        Files.createDirectories(invalidMarkerDir);
        Files.writeString(invalidMarkerDir.resolve("build.xml"), "<build/>", StandardCharsets.UTF_8);
        Files.createDirectories(Run.tempDeleteMarkerFor(invalidMarkerDir));
        assertEquals(Run.TempDirOwnership.INVALID_MARKER, Run.classifyTempDir(invalidMarkerDir, Run.tempDeleteMarkerFor(invalidMarkerDir)));

        // Regular directory with regular build.xml and no marker -> OWNED
        Path ownedDir = base.resolve(".3");
        Files.createDirectories(ownedDir);
        Files.writeString(ownedDir.resolve("build.xml"), "<build/>", StandardCharsets.UTF_8);
        assertTrue(Run.isValidBuildXml(ownedDir));
        assertEquals(Run.TempDirOwnership.OWNED, Run.classifyTempDir(ownedDir, Run.tempDeleteMarkerFor(ownedDir)));
    }

    @Test
    void classifyTempDirRejectsSymlinkedTempDirWithoutProbingTarget() throws Exception {
        Path base = Files.createTempDirectory(j.jenkins.getRootDir().toPath(), "classify-sym-");
        Path externalTarget = Files.createTempDirectory(base, "target-");
        Files.writeString(externalTarget.resolve("build.xml"), "<build/>", StandardCharsets.UTF_8);

        Path symlinkTmp = base.resolve(".1");
        Path brokenSymlinkTmp = base.resolve(".2");
        try {
            Files.createSymbolicLink(symlinkTmp, externalTarget);
            Files.createSymbolicLink(brokenSymlinkTmp, base.resolve("does-not-exist"));
        } catch (UnsupportedOperationException | IOException e) {
            Assumptions.assumeTrue(false, "Filesystem does not permit creating symlinks in this environment: " + e.getMessage());
        }

        assertFalse(Run.isValidBuildXml(symlinkTmp));
        assertEquals(Run.TempDirOwnership.UNRECOGNIZED, Run.classifyTempDir(symlinkTmp, Run.tempDeleteMarkerFor(symlinkTmp)));
        assertFalse(Run.isValidBuildXml(brokenSymlinkTmp));
        assertEquals(Run.TempDirOwnership.UNRECOGNIZED, Run.classifyTempDir(brokenSymlinkTmp, Run.tempDeleteMarkerFor(brokenSymlinkTmp)));
    }

    @TestExtension("deleteArtifactsCustom")
    public static class SaveableListenerImpl extends SaveableListener {
        boolean deleted;

        @Override
        public void onDeleted(Saveable o, XmlFile file) {
            deleted = true;
        }
    }

    @Issue("JENKINS-73835")
    @Test
    void buildsMayNotBeDeletedWhileRunning() throws Exception {
        var p = j.createFreeStyleProject();
        p.getBuildersList().add(new SleepBuilder(999999));
        var b = p.scheduleBuild2(0).waitForStart();
        var ex = assertThrows(IOException.class, b::delete);
        assertThat(ex.getMessage(), containsString("Unable to delete " + b + " because it is still running"));
        b.getExecutor().interrupt();
        j.waitForCompletion(b);
        b.delete(); // Works fine.
    }

    @Issue("SECURITY-1902")
    @Test
    void preventXssInBadgeTooltip() throws Exception {
        j.jenkins.setQuietPeriod(0);
        /*
         * The scenario to trigger is to have a build protected from deletion because of an upstream protected build.
         * Once we have that condition, we need to ensure the upstream project has a dangerous name
         */
        FreeStyleProject up = j.createFreeStyleProject("up");
        up.getBuildersList().add(new WriteFileStep());
        up.getPublishersList().add(new Fingerprinter("**/*"));

        FullNameChangingProject down = j.createProject(FullNameChangingProject.class, "down");
        down.getBuildersList().add(new WriteFileStep());
        down.getPublishersList().add(new Fingerprinter("**/*"));
        // protected field, we are in the same package
        down.keepDependencies = true;

        up.getPublishersList().add(new BuildTrigger(down.getFullName(), false));

        j.jenkins.rebuildDependencyGraph();

        FreeStyleBuild upBuild = j.buildAndAssertSuccess(up);
        j.waitUntilNoActivity();
        CustomBuild downBuild = down.getBuilds().getLastBuild();
        assertNotNull(downBuild, "The down build must exist, otherwise the up's one is not protected.");

        // updating the name before the build is problematic under Windows
        // so we are updating internal stuff manually
        String newName = "Down<img src=x onerror=alert(123)>Project";
        down.setVirtualName(newName);
        Fingerprint f = upBuild.getAction(Fingerprinter.FingerprintAction.class).getFingerprints().get("test.txt");
        f.add(newName, 1);

        // keeping the minimum to validate it's working and it's not exploitable as there are some modifications
        // like adding double quotes
        // Some test flakes due to JavaScript objects not yet available
        // Wait 2 seconds before checking the assertion
        Thread.sleep(2003);
        ensureXssIsPrevented(up, "Down", "<img");
    }

    private void ensureXssIsPrevented(FreeStyleProject upProject, String validationPart, String dangerousPart) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient();
        HtmlPage htmlPage = wc.goTo(upProject.getUrl());
        String tooltipIcon = "#jenkins-build-history .jenkins-item-list__item__description svg[tooltip]";
        for (int i = 0; i < 50 && htmlPage.querySelector(tooltipIcon) == null; i++) {
            wc.waitForBackgroundJavaScript(200);
        }

        // trigger the tooltip display
        htmlPage.executeJavaScript("document.querySelector('" + tooltipIcon + "')._tippy.show()");
        wc.waitForBackgroundJavaScript(500);
        ScriptResult result = htmlPage.executeJavaScript("document.querySelector('.tippy-content').innerHTML;");
        Object jsResult = result.getJavaScriptResult();
        assertThat(jsResult, instanceOf(String.class));
        String jsResultString = (String) jsResult;

        assertThat("The tooltip does not work as expected", jsResultString, containsString(validationPart));
        assertThat("XSS not prevented", jsResultString, not(containsString(dangerousPart)));
    }

    public static class WriteFileStep extends Builder {
        @Override
        public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener) throws InterruptedException, IOException {
            build.getWorkspace().child("test.txt").write("123", StandardCharsets.UTF_8.name());
            return true;
        }
    }

    public static class CustomBuild extends Build<FullNameChangingProject, CustomBuild> {
        @SuppressWarnings("checkstyle:redundantmodifier")
        public CustomBuild(FullNameChangingProject job) throws IOException {
            super(job);
        }
    }

    static class FullNameChangingProject extends Project<FullNameChangingProject, CustomBuild> implements TopLevelItem {
        private volatile String virtualName;

        FullNameChangingProject(ItemGroup parent, String name) {
            super(parent, name);
        }

        public void setVirtualName(String virtualName) {
            this.virtualName = virtualName;
        }

        @NonNull
        @Override
        public String getName() {
            return Objects.requireNonNullElseGet(virtualName, super::getName);
        }

        @Override
        protected Class<CustomBuild> getBuildClass() {
            return CustomBuild.class;
        }

        @Override
        public TopLevelItemDescriptor getDescriptor() {
            return (FreeStyleProject.DescriptorImpl) Jenkins.get().getDescriptorOrDie(getClass());
        }

        @TestExtension("preventXssInBadgeTooltip")
        public static class DescriptorImpl extends AbstractProjectDescriptor {

            @Override
            public FullNameChangingProject newInstance(ItemGroup parent, String name) {
                return new FullNameChangingProject(parent, name);
            }
        }
    }

    public static final class Mgr extends ArtifactManager {
        static final AtomicBoolean deleted = new AtomicBoolean();

        @Override public boolean delete() {
            return !deleted.getAndSet(true);
        }

        @Override public void onLoad(Run<?, ?> build) {}

        @Override public void archive(FilePath workspace, Launcher launcher, BuildListener listener, Map<String, String> artifacts) {}

        @Override public VirtualFile root() {
            return VirtualFile.forFile(Jenkins.get().getRootDir()); // irrelevant
        }

        public static final class Factory extends ArtifactManagerFactory {
            @SuppressWarnings("checkstyle:redundantmodifier") @DataBoundConstructor public Factory() {}

            @Override public ArtifactManager managerFor(Run<?, ?> build) {
                return new Mgr();
            }

            @TestExtension("deleteArtifactsCustom") public static final class DescriptorImpl extends ArtifactManagerFactoryDescriptor {}
        }
    }

    public static final class FailOnceMgr extends ArtifactManager {
        static final AtomicBoolean failNextDelete = new AtomicBoolean();
        static final AtomicBoolean deleted = new AtomicBoolean();

        @Override public boolean delete() throws IOException {
            if (failNextDelete.getAndSet(false)) {
                throw new IOException("Simulated deletion failure");
            }
            return !deleted.getAndSet(true);
        }

        @Override public void onLoad(Run<?, ?> build) {}

        @Override public void archive(FilePath workspace, Launcher launcher, BuildListener listener, Map<String, String> artifacts) {}

        @Override public VirtualFile root() {
            return VirtualFile.forFile(Jenkins.get().getRootDir());
        }

        public static final class Factory extends ArtifactManagerFactory {
            @SuppressWarnings("checkstyle:redundantmodifier") @DataBoundConstructor public Factory() {}

            @Override public ArtifactManager managerFor(Run<?, ?> build) {
                return new FailOnceMgr();
            }

            @TestExtension({
                "retryDeleteAfterFailure",
                "retryDeleteAfterFailureDoesNotNotifyListenersPrematurely",
                "retryDeleteAfterFailureAllowsConcurrentSubsequentDelete",
                "doDeleteRetryFlowAndPermissions",
                "saveStillWorksAfterPreMoveDeleteFailureAndBlockedAfterPostMoveFailure",
                "deleteRemovesNewlyCreatedMarkerOnPreMoveFailureButPreservesExistingMarker",
                "concurrentSetDescriptionAndKeepLogDuringPreMoveFailureAreNotLost"
            }) public static final class DescriptorImpl extends ArtifactManagerFactoryDescriptor {}
        }
    }

    @TestExtension({
        "deleteNotifiesListenersOnceAndUpdatesDerivedState",
        "retryDeleteAfterFailureDoesNotNotifyListenersPrematurely",
        "retryDeleteAfterPostMoveCleanupFailureCrossPlatform",
        "deleteAbortsWhenMarkerIsNotRegularFile",
        "retryDeleteWhenRootDirMissingAndTempDirPresent",
        "retryDeleteWhenRootDirMissingAndTempDirPresentPartialFailure"
    })
    public static final class CountingRunListener extends RunListener<Run<?, ?>> {
        static final AtomicInteger calls = new AtomicInteger();

        static void reset() {
            calls.set(0);
        }

        @Override
        public void onDeleted(Run<?, ?> r) {
            calls.incrementAndGet();
        }
    }

    @TestExtension({
        "deleteNotifiesListenersOnceAndUpdatesDerivedState",
        "retryDeleteAfterFailureDoesNotNotifyListenersPrematurely",
        "retryDeleteAfterPostMoveCleanupFailureCrossPlatform",
        "deleteAbortsWhenMarkerIsNotRegularFile",
        "retryDeleteWhenRootDirMissingAndTempDirPresent",
        "retryDeleteWhenRootDirMissingAndTempDirPresentPartialFailure"
    })
    public static final class CountingSaveableListener extends SaveableListener {
        static final AtomicInteger calls = new AtomicInteger();
        static final AtomicBoolean fileExisted = new AtomicBoolean();

        static void reset() {
            calls.set(0);
            fileExisted.set(false);
        }

        @Override
        public void onDeleted(Saveable o, XmlFile file) {
            if (o instanceof Run<?, ?>) {
                calls.incrementAndGet();
                fileExisted.set(file.exists());
            }
        }
    }

    @TestExtension("retryDeleteAfterFailureAllowsConcurrentSubsequentDelete")
    public static final class BlockingRetryDeleteListener extends RunListener<Run<?, ?>> {
        static final AtomicInteger calls = new AtomicInteger();

        static void reset() {
            calls.set(0);
        }

        @Override
        public void onDeleted(Run<?, ?> r) {
            calls.incrementAndGet();
        }
    }

    @TestExtension("runListenerOnDeletedContractAndRetry")
    public static final class IndependentRunListener extends RunListener<Run<?, ?>> {
        static final AtomicInteger calls = new AtomicInteger();
        static final AtomicBoolean rootDirExisted = new AtomicBoolean();
        static final AtomicBoolean buildXmlExisted = new AtomicBoolean();
        static final AtomicBoolean tmpDirExisted = new AtomicBoolean();
        static final AtomicBoolean attachedToParent = new AtomicBoolean();
        static final AtomicInteger previousBuildNumber = new AtomicInteger(-1);

        static void reset() {
            calls.set(0);
            rootDirExisted.set(false);
            buildXmlExisted.set(false);
            tmpDirExisted.set(false);
            attachedToParent.set(false);
            previousBuildNumber.set(-1);
        }

        @Override
        public void onDeleted(Run<?, ?> r) {
            calls.incrementAndGet();
            rootDirExisted.set(r.getRootDir().exists());
            buildXmlExisted.set(new File(r.getRootDir(), "build.xml").isFile());
            tmpDirExisted.set(new File(r.getRootDir().getParentFile(), "." + r.getRootDir().getName()).exists());
            attachedToParent.set(r.getParent().getBuildByNumber(r.getNumber()) == r);
            Run<?, ?> prev = r.getPreviousBuild();
            previousBuildNumber.set(prev != null ? prev.getNumber() : -1);
        }
    }

    @TestExtension("preMoveFailureReloadDoesNotPersistRunListenerGuard")
    public static final class PreMoveReloadListener extends RunListener<Run<?, ?>> {
        static final AtomicInteger calls = new AtomicInteger();

        @Override
        public void onDeleted(Run<?, ?> r) {
            calls.incrementAndGet();
        }
    }

    @TestExtension("saveableListenerOnDeletedContractAndRetry")
    public static final class IndependentSaveableListener extends SaveableListener {
        static final AtomicInteger calls = new AtomicInteger();
        static final AtomicBoolean fileExisted = new AtomicBoolean();
        static final AtomicBoolean rootDirExisted = new AtomicBoolean();
        static final AtomicBoolean attachedToParent = new AtomicBoolean();

        static void reset() {
            calls.set(0);
            fileExisted.set(false);
            rootDirExisted.set(false);
            attachedToParent.set(false);
        }

        @Override
        public void onDeleted(Saveable o, XmlFile file) {
            if (o instanceof Run<?, ?> r) {
                calls.incrementAndGet();
                fileExisted.set(file.exists());
                rootDirExisted.set(r.getRootDir().exists());
                attachedToParent.set(r.getParent().getBuildByNumber(r.getNumber()) == r);
            }
        }
    }

    @TestExtension("concurrentSetDescriptionAndKeepLogDuringPreMoveFailureAreNotLost")
    public static final class PreMoveListenerUpdater extends RunListener<Run<?, ?>> {
        static final AtomicReference<Throwable> failure = new AtomicReference<>();
        static volatile CountDownLatch onUpdated;

        static void reset() {
            failure.set(null);
            onUpdated = null;
        }

        @Override
        public void onDeleted(Run<?, ?> r) {
            try {
                r.setDescription("updated-in-listener");
            } catch (Throwable t) {
                failure.compareAndSet(null, t);
            } finally {
                CountDownLatch latch = onUpdated;
                if (latch != null) {
                    latch.countDown();
                }
            }
        }
    }

    @TestExtension("concurrentDeleteDoesNotOverlap")
    public static final class BlockingDeleteListener extends RunListener<Run<?, ?>> {
        static final AtomicInteger calls = new AtomicInteger();
        static final AtomicReference<Throwable> failure = new AtomicReference<>();
        static CountDownLatch started;
        static CountDownLatch proceed;

        @Override
        public void onDeleted(Run<?, ?> r) {
            calls.incrementAndGet();
            started.countDown();
            try {
                if (!proceed.await(10, TimeUnit.SECONDS)) {
                    failure.compareAndSet(null, new AssertionError("Timed out waiting to proceed from onDeleted"));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                failure.compareAndSet(null, new AssertionError("Interrupted while waiting to proceed from onDeleted", e));
            }
        }
    }

    @Test
    void slowArtifactManager() throws Exception {
        ArtifactManagerConfiguration.get().getArtifactManagerFactories().add(new SlowMgr.Factory());
        var p = j.createFreeStyleProject();
        j.jenkins.getWorkspaceFor(p).child("f").write("", null);
        p.getPublishersList().add(new ArtifactArchiver("f"));
        var b = j.buildAndAssertSuccess(p);
        assertThat(b.getArtifactManager(), isA(SlowMgr.class));
        var wc = j.createWebClient();
        wc.getOptions().setJavaScriptEnabled(false);
        wc.getPage(b);
        wc.getPage(p);
    }

    /**
     * Only tabs with icons should appear
     */
    @Test
    void getRunTabs() throws Exception {
        var project = j.createFreeStyleProject();
        var run = project.scheduleBuild2(0).get();
        run.addAction(new Tab(run) {
            @Override
            public String getIconFileName() {
                return "test";
            }

            @Override
            public String getDisplayName() {
                return "Test";
            }

            @Override
            public String getUrlName() {
                return "test";
            }
        });
        run.addAction(new Tab(run) {
            @Override
            public String getIconFileName() {
                return null;
            }

            @Override
            public String getDisplayName() {
                return "I do not appear";
            }

            @Override
            public String getUrlName() {
                return "doNotAppear";
            }
        });

        var response = run.getRunTabs();

        assertThat(response, hasSize(1));
        assertThat(response.getFirst().getDisplayName(), equalTo("Test"));
    }

    @Test
    void searchScopeSuggestsRunTabs() throws Exception {
        var project = j.createFreeStyleProject("my project");
        j.buildAndAssertSuccess(project);
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        User.getById("alice", true).addProperty(new UserExperimentalFlagsProperty(Map.of("new-build-page.flag", "true")));
        JenkinsRule.WebClient wc = j.createWebClient().login("alice");

        assertEquals(List.of("Overview"), names(scopedSearch(j.createWebClient(), "")));

        JSONArray all = scopedSearch(wc, "");
        assertThat(names(all), hasItems("Overview", "Console"));
        assertEquals("/job/my%20project/1/", findByName(all, "Overview").getString("url"));

        JSONArray filtered = scopedSearch(wc, "cons");
        assertEquals(List.of("Console"), names(filtered));
        String url = filtered.getJSONObject(0).getString("url");
        assertEquals("/job/my%20project/1/console", url);
        j.assertGoodStatus(wc.goTo(url.substring(1)));
    }

    private static JSONArray scopedSearch(JenkinsRule.WebClient wc, String query) throws Exception {
        return wc.getJSON("job/my%20project/1/search/suggest?scoped=true&query=" + query).getJSONObject().getJSONArray("suggestions");
    }

    private static List<String> names(JSONArray suggestions) {
        return suggestions.stream().map(o -> ((JSONObject) o).getString("name")).toList();
    }

    private static JSONObject findByName(JSONArray suggestions, String name) {
        return suggestions.stream().map(JSONObject.class::cast).filter(o -> name.equals(o.getString("name"))).findFirst().orElseThrow();
    }

    public static final class SlowMgr extends ArtifactManager {
        static final AtomicBoolean deleted = new AtomicBoolean();

        @Override public boolean delete() {
            return !deleted.getAndSet(true);
        }

        @Override public void onLoad(Run<?, ?> build) {}

        @Override public void archive(FilePath workspace, Launcher launcher, BuildListener listener, Map<String, String> artifacts) {
            LOGGER.info(() -> "Pretending to archive " + artifacts);
        }

        @Override public VirtualFile root() {
            return new VirtualFile() {
                @Override public <V> V run(Callable<V, IOException> callable) throws IOException {
                    LOGGER.info("Sleeping");
                    try {
                        Thread.sleep(Long.MAX_VALUE);
                    } catch (InterruptedException x) {
                        throw new IOException(x);
                    }
                    throw new IllegalStateException();
                }

                @Override public String getName() {
                    return "";
                }

                @Override public URI toURI() {
                    return URI.create("no://where");
                }

                @Override public VirtualFile getParent() {
                    return null;
                }

                @Override public boolean isDirectory() throws IOException {
                    return true;
                }

                @Override public boolean isFile() throws IOException {
                    return false;
                }

                @Override public boolean exists() throws IOException {
                    return true;
                }

                @Override public VirtualFile[] list() throws IOException {
                    return new VirtualFile[0];
                }

                @Override public VirtualFile child(String name) {
                    return null;
                }

                @Override public long length() throws IOException {
                    return 0;
                }

                @Override public long lastModified() throws IOException {
                    return 0;
                }

                @Override public boolean canRead() throws IOException {
                    return true;
                }

                @Override public InputStream open() throws IOException {
                    throw new FileNotFoundException();
                }
            };
        }

        public static final class Factory extends ArtifactManagerFactory {
            @SuppressWarnings("checkstyle:redundantmodifier") @DataBoundConstructor public Factory() {}

            @Override public ArtifactManager managerFor(Run<?, ?> build) {
                LOGGER.info(() -> "Picking manager for " + build);
                return new SlowMgr();
            }

            @TestExtension("slowArtifactManager") public static final class DescriptorImpl extends ArtifactManagerFactoryDescriptor {}
        }
    }

}
