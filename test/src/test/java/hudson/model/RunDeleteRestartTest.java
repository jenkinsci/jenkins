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

package hudson.model;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.Util;
import hudson.init.InitMilestone;
import hudson.model.listeners.RunListener;
import java.io.File;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import jenkins.model.Jenkins;
import jenkins.util.Timer;
import jenkins.util.io.PathRemover;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.jvnet.hudson.test.junit.jupiter.JenkinsSessionExtension;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

class RunDeleteRestartTest {

    @RegisterExtension
    private final JenkinsSessionExtension sessions = new JenkinsSessionExtension();

    @Test
    void orphanedTempBuildDirCleanedUpSafelyOnRestart() throws Throwable {
        sessions.then(j -> {
            FreeStyleProject p = j.createFreeStyleProject("p");
            FreeStyleBuild b1 = j.buildAndAssertSuccess(p);
            final FreeStyleBuild b2 = j.buildAndAssertSuccess(p);
            final FreeStyleBuild b3 = j.buildAndAssertSuccess(p);
            final FreeStyleBuild b4 = j.buildAndAssertSuccess(p);
            final FreeStyleBuild b5 = j.buildAndAssertSuccess(p);

            final Path buildsDir = p.getBuildDir().toPath();

            // 1. Real Run#delete() post-move failure leaving build.xml intact and sidecar marker present
            File tmp1 = new File(p.getBuildDir(), "." + b1.getNumber());
            try (MockedStatic<Util> util = Mockito.mockStatic(Util.class, invocation -> {
                if ("deleteRecursive".equals(invocation.getMethod().getName())
                        && invocation.getArguments().length == 1
                        && tmp1.equals(invocation.getArgument(0))) {
                    throw new IOException("Simulated cleanup failure");
                }
                return invocation.callRealMethod();
            })) {
                assertThrows(IOException.class, b1::delete);
            }
            assertFalse(b1.getRootDir().exists());
            assertTrue(tmp1.isDirectory());
            assertTrue(Files.isRegularFile(tmp1.toPath().resolve("build.xml")));
            assertTrue(Files.isRegularFile(Run.tempDeleteMarkerFor(tmp1.toPath())));

            // 2. Real Run#delete() partial deletion where build.xml was already deleted before failing on another file
            File tmp2 = new File(p.getBuildDir(), "." + b2.getNumber());
            try (MockedStatic<Util> util = Mockito.mockStatic(Util.class, invocation -> {
                if ("deleteRecursive".equals(invocation.getMethod().getName())
                        && invocation.getArguments().length == 1
                        && tmp2.equals(invocation.getArgument(0))) {
                    Files.deleteIfExists(tmp2.toPath().resolve("build.xml"));
                    throw new IOException("Simulated partial cleanup failure after removing build.xml");
                }
                return invocation.callRealMethod();
            })) {
                assertThrows(IOException.class, b2::delete);
            }
            assertFalse(b2.getRootDir().exists());
            assertTrue(tmp2.isDirectory());
            assertFalse(Files.exists(tmp2.toPath().resolve("build.xml")));
            assertTrue(Files.isRegularFile(Run.tempDeleteMarkerFor(tmp2.toPath())));

            // 3. Pre-existing unmarked orphaned temp dir with build.xml (upgrade / crash before marker fallback)
            Path unmarkedTmp3 = buildsDir.resolve("." + b3.getNumber());
            Files.move(b3.getRootDir().toPath(), unmarkedTmp3);
            assertTrue(Files.isDirectory(unmarkedTmp3));
            assertFalse(Files.exists(Run.tempDeleteMarkerFor(unmarkedTmp3)));

            // 4. Stale temp dir and marker alongside a live build with the same number must not be touched
            Path siblingTmp4 = buildsDir.resolve("." + b4.getNumber());
            Files.createDirectories(siblingTmp4);
            Files.copy(b4.getRootDir().toPath().resolve("build.xml"), siblingTmp4.resolve("build.xml"));
            Path siblingMarker4 = Run.tempDeleteMarkerFor(siblingTmp4);
            Run.ensureDeleteMarker(siblingMarker4);

            // 5. Root dir already missing, unmarked temp dir present -> Run#delete() creates marker before partial failure
            Path tmp5 = buildsDir.resolve("." + b5.getNumber());
            Files.move(b5.getRootDir().toPath(), tmp5);
            assertFalse(Files.exists(Run.tempDeleteMarkerFor(tmp5)));
            File tmp5File = tmp5.toFile();
            try (MockedStatic<Util> util = Mockito.mockStatic(Util.class, invocation -> {
                if ("deleteRecursive".equals(invocation.getMethod().getName())
                        && invocation.getArguments().length == 1
                        && tmp5File.equals(invocation.getArgument(0))) {
                    Files.deleteIfExists(tmp5.resolve("build.xml"));
                    throw new IOException("Simulated partial cleanup failure on rootDir-missing branch");
                }
                return invocation.callRealMethod();
            })) {
                assertThrows(IOException.class, b5::delete);
            }
            assertTrue(Files.isDirectory(tmp5));
            assertFalse(Files.exists(tmp5.resolve("build.xml")));
            assertTrue(Files.isRegularFile(Run.tempDeleteMarkerFor(tmp5)));

            // 6. Stale orphan marker whose temp dir and build dir are both absent should be cleaned up
            Path orphanMarker88 = buildsDir.resolve(".88" + Run.TEMP_DELETE_MARKER_SUFFIX);
            Run.ensureDeleteMarker(orphanMarker88);

            // 7. Unrelated directory matching .<digits> without build.xml or marker must not be touched
            Path unrelatedNumeric = buildsDir.resolve(".99");
            Files.createDirectories(unrelatedNumeric);
            Files.writeString(unrelatedNumeric.resolve("notes.txt"), "keep", StandardCharsets.UTF_8);

            // 8. Non-numeric hidden directory containing build.xml (and marker) must not be touched
            Path unrelatedHidden = buildsDir.resolve(".notanumber");
            Files.createDirectories(unrelatedHidden);
            Files.writeString(unrelatedHidden.resolve("build.xml"), "<build/>", StandardCharsets.UTF_8);
            Path unrelatedHiddenMarker = buildsDir.resolve(".notanumber" + Run.TEMP_DELETE_MARKER_SUFFIX);
            Files.createFile(unrelatedHiddenMarker);

            // 9. Regular file matching .<digits> must not be touched
            Path regularFile = buildsDir.resolve(".6");
            Files.writeString(regularFile, "file", StandardCharsets.UTF_8);

            // 10. Non-regular marker directory must not authorize orphan deletion or be deleted itself
            Path dirMarkerTarget = buildsDir.resolve(".77");
            Files.createDirectories(dirMarkerTarget);
            Files.writeString(dirMarkerTarget.resolve("notes.txt"), "keep", StandardCharsets.UTF_8);
            Path dirMarker = buildsDir.resolve(".77" + Run.TEMP_DELETE_MARKER_SUFFIX);
            Files.createDirectories(dirMarker);

            // 11. Invalid marker directory must block deletion even when build.xml exists in .N
            Path invalidMarkerWithBuildXml = buildsDir.resolve(".78");
            Files.createDirectories(invalidMarkerWithBuildXml);
            Files.writeString(invalidMarkerWithBuildXml.resolve("build.xml"), "<build/>", StandardCharsets.UTF_8);
            Path invalidMarkerDir78 = buildsDir.resolve(".78" + Run.TEMP_DELETE_MARKER_SUFFIX);
            Files.createDirectories(invalidMarkerDir78);

            // 12. Invalid marker file content (garbage) must never authorize deletion
            Path badContentMarkerDir = buildsDir.resolve(".79");
            Files.createDirectories(badContentMarkerDir);
            Files.writeString(badContentMarkerDir.resolve("build.xml"), "<build/>", StandardCharsets.UTF_8);
            Path badContentMarker = buildsDir.resolve(".79" + Run.TEMP_DELETE_MARKER_SUFFIX);
            Files.writeString(badContentMarker, "not-a-jenkins-marker\n", StandardCharsets.UTF_8);

            // 13. Valid marker copied from another build number must never authorize deletion
            Path wrongBuildMarkerDir = buildsDir.resolve(".80");
            Files.createDirectories(wrongBuildMarkerDir);
            Files.writeString(wrongBuildMarkerDir.resolve("build.xml"), "<build/>", StandardCharsets.UTF_8);
            Path wrongBuildMarker = buildsDir.resolve(".80" + Run.TEMP_DELETE_MARKER_SUFFIX);
            Files.writeString(wrongBuildMarker, Run.TEMP_DELETE_MARKER_PREFIX + "999\n", StandardCharsets.UTF_8);

            // 14. Empty 0-byte marker must never authorize deletion (strict versioned marker format)
            Path emptyMarkerDir = buildsDir.resolve(".81");
            Files.createDirectories(emptyMarkerDir);
            Files.writeString(emptyMarkerDir.resolve("build.xml"), "<build/>", StandardCharsets.UTF_8);
            Path emptyMarker = buildsDir.resolve(".81" + Run.TEMP_DELETE_MARKER_SUFFIX);
            Files.createFile(emptyMarker);
        });

        sessions.then(j -> {
            assertTrue(Job.awaitPendingOrphanedTempCleanup(30, TimeUnit.SECONDS));
            FreeStyleProject p = j.jenkins.getItemByFullName("p", FreeStyleProject.class);
            assertNotNull(p);
            Path buildsDir = p.getBuildDir().toPath();

            assertFalse(Files.exists(buildsDir.resolve(".1")));
            assertFalse(Files.exists(buildsDir.resolve(".1" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertNull(p.getBuildByNumber(1));

            assertFalse(Files.exists(buildsDir.resolve(".2")));
            assertFalse(Files.exists(buildsDir.resolve(".2" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertNull(p.getBuildByNumber(2));

            // Unmarked .3 with regular build.xml must be preserved during automatic startup cleanup
            assertTrue(Files.isDirectory(buildsDir.resolve(".3")));
            assertTrue(Files.isRegularFile(buildsDir.resolve(".3").resolve("build.xml")));
            assertFalse(Files.exists(buildsDir.resolve(".3" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertNull(p.getBuildByNumber(3));

            assertFalse(Files.exists(buildsDir.resolve(".5")));
            assertFalse(Files.exists(buildsDir.resolve(".5" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertNull(p.getBuildByNumber(5));

            assertFalse(Files.exists(buildsDir.resolve(".88" + Run.TEMP_DELETE_MARKER_SUFFIX)));

            assertNotNull(p.getBuildByNumber(4));
            assertTrue(Files.isDirectory(buildsDir.resolve(".4")));
            assertTrue(Files.isRegularFile(buildsDir.resolve(".4" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertTrue(Files.isDirectory(buildsDir.resolve(".99")));
            assertTrue(Files.isDirectory(buildsDir.resolve(".notanumber")));
            assertTrue(Files.isRegularFile(buildsDir.resolve(".notanumber" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertTrue(Files.isRegularFile(buildsDir.resolve(".6")));
            assertTrue(Files.isDirectory(buildsDir.resolve(".77")));
            assertTrue(Files.isDirectory(buildsDir.resolve(".77" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertTrue(Files.isDirectory(buildsDir.resolve(".78")));
            assertTrue(Files.isRegularFile(buildsDir.resolve(".78").resolve("build.xml")));
            assertTrue(Files.isDirectory(buildsDir.resolve(".78" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertTrue(Files.isDirectory(buildsDir.resolve(".79")));
            assertTrue(Files.isRegularFile(buildsDir.resolve(".79").resolve("build.xml")));
            assertTrue(Files.isRegularFile(buildsDir.resolve(".79" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertTrue(Files.isDirectory(buildsDir.resolve(".80")));
            assertTrue(Files.isRegularFile(buildsDir.resolve(".80").resolve("build.xml")));
            assertTrue(Files.isRegularFile(buildsDir.resolve(".80" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertTrue(Files.isDirectory(buildsDir.resolve(".81")));
            assertTrue(Files.isRegularFile(buildsDir.resolve(".81").resolve("build.xml")));
            assertTrue(Files.isRegularFile(buildsDir.resolve(".81" + Run.TEMP_DELETE_MARKER_SUFFIX)));
        });

        // Second restart must remain idempotent
        sessions.then(j -> {
            assertTrue(Job.awaitPendingOrphanedTempCleanup(30, TimeUnit.SECONDS));
            FreeStyleProject p = j.jenkins.getItemByFullName("p", FreeStyleProject.class);
            assertNotNull(p);
            Path buildsDir = p.getBuildDir().toPath();

            assertFalse(Files.exists(buildsDir.resolve(".1")));
            assertFalse(Files.exists(buildsDir.resolve(".1" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertFalse(Files.exists(buildsDir.resolve(".2")));
            assertFalse(Files.exists(buildsDir.resolve(".2" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertTrue(Files.isDirectory(buildsDir.resolve(".3")));
            assertTrue(Files.isRegularFile(buildsDir.resolve(".3").resolve("build.xml")));
            assertFalse(Files.exists(buildsDir.resolve(".3" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertFalse(Files.exists(buildsDir.resolve(".5")));
            assertFalse(Files.exists(buildsDir.resolve(".5" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertFalse(Files.exists(buildsDir.resolve(".88" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertNull(p.getBuildByNumber(1));
            assertNull(p.getBuildByNumber(2));
            assertNull(p.getBuildByNumber(3));
            assertNull(p.getBuildByNumber(5));

            assertNotNull(p.getBuildByNumber(4));
            assertTrue(Files.isDirectory(buildsDir.resolve(".4")));
            assertTrue(Files.isRegularFile(buildsDir.resolve(".4" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertTrue(Files.isDirectory(buildsDir.resolve(".99")));
            assertTrue(Files.isDirectory(buildsDir.resolve(".notanumber")));
            assertTrue(Files.isRegularFile(buildsDir.resolve(".notanumber" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertTrue(Files.isRegularFile(buildsDir.resolve(".6")));
            assertTrue(Files.isDirectory(buildsDir.resolve(".77")));
            assertTrue(Files.isDirectory(buildsDir.resolve(".77" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertTrue(Files.isDirectory(buildsDir.resolve(".78")));
            assertTrue(Files.isRegularFile(buildsDir.resolve(".78").resolve("build.xml")));
            assertTrue(Files.isDirectory(buildsDir.resolve(".78" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertTrue(Files.isDirectory(buildsDir.resolve(".79")));
            assertTrue(Files.isRegularFile(buildsDir.resolve(".79").resolve("build.xml")));
            assertTrue(Files.isRegularFile(buildsDir.resolve(".79" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertTrue(Files.isDirectory(buildsDir.resolve(".80")));
            assertTrue(Files.isRegularFile(buildsDir.resolve(".80").resolve("build.xml")));
            assertTrue(Files.isRegularFile(buildsDir.resolve(".80" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertTrue(Files.isDirectory(buildsDir.resolve(".81")));
            assertTrue(Files.isRegularFile(buildsDir.resolve(".81").resolve("build.xml")));
            assertTrue(Files.isRegularFile(buildsDir.resolve(".81" + Run.TEMP_DELETE_MARKER_SUFFIX)));
        });
    }

    @Test
    void startupRecoveryRejectsSymlinkMarkerAndPreservesBackup() throws Throwable {
        sessions.then(j -> {
            FreeStyleProject p = j.createFreeStyleProject("sym-marker");
            j.buildAndAssertSuccess(p);
            Path buildsDir = p.getBuildDir().toPath();
            Path tmp = buildsDir.resolve(".1");
            Files.move(p.getBuildByNumber(1).getRootDir().toPath(), tmp);
            Path validTarget = Files.createTempFile(j.jenkins.getRootDir().toPath(), "valid-marker-", ".tmp");
            Files.writeString(validTarget, Run.TEMP_DELETE_MARKER_PREFIX + "1\n", StandardCharsets.UTF_8);
            Path symlinkMarker = Run.tempDeleteMarkerFor(tmp);
            try {
                Files.createSymbolicLink(symlinkMarker, validTarget);
            } catch (UnsupportedOperationException | IOException e) {
                Assumptions.assumeTrue(false, "Filesystem does not permit creating symlinks in this environment: " + e.getMessage());
            }
        });

        sessions.then(j -> {
            assertTrue(Job.awaitPendingOrphanedTempCleanup(30, TimeUnit.SECONDS));
            FreeStyleProject p = j.jenkins.getItemByFullName("sym-marker", FreeStyleProject.class);
            assertNotNull(p);
            Path buildsDir = p.getBuildDir().toPath();
            Path tmp = buildsDir.resolve(".1");
            Path symlinkMarker = Run.tempDeleteMarkerFor(tmp);
            assertTrue(Files.isDirectory(tmp));
            assertTrue(Files.isRegularFile(tmp.resolve("build.xml")));
            assertTrue(Files.isSymbolicLink(symlinkMarker));
        });
    }

    @Test
    void startupRecoveryRetainsMarkerOnPartialFailureOfMarkedOrphan() throws Throwable {
        sessions.then(j -> {
            FreeStyleProject p = j.createFreeStyleProject("marked");
            j.buildAndAssertSuccess(p);
        });

        // Simulate partial deletion during startup recovery removing build.xml before failing.
        // Run directly on the test thread so Mockito's thread-local MockedStatic intercepts PathRemover deterministically.
        PathRemover failingRemover = Mockito.mock(PathRemover.class, invocation -> {
            if ("forceRemoveRecursive".equals(invocation.getMethod().getName())
                    && invocation.getArguments().length == 1
                    && invocation.getArgument(0) instanceof Path target
                    && ".1".equals(target.getFileName().toString())) {
                Files.deleteIfExists(target.resolve("build.xml"));
                throw new IOException("Simulated partial startup cleanup failure");
            }
            return invocation.callRealMethod();
        });
        sessions.then(j -> {
            assertTrue(Job.awaitPendingOrphanedTempCleanup(30, TimeUnit.SECONDS));
            FreeStyleProject p = j.jenkins.getItemByFullName("marked", FreeStyleProject.class);
            assertNotNull(p);
            Path buildsDir = p.getBuildDir().toPath();
            Path tmp = buildsDir.resolve(".1");
            Files.move(p.getBuildByNumber(1).getRootDir().toPath(), tmp);
            Run.ensureDeleteMarker(Run.tempDeleteMarkerFor(tmp));
            assertTrue(Files.isRegularFile(Run.tempDeleteMarkerFor(tmp)));
            Files.writeString(tmp.resolve("extra.txt"), "leftover", StandardCharsets.UTF_8);

            try (MockedStatic<PathRemover> remover = Mockito.mockStatic(PathRemover.class, invocation -> {
                if ("newSimpleRemover".equals(invocation.getMethod().getName())
                        && invocation.getArguments().length == 0) {
                    return failingRemover;
                }
                return invocation.callRealMethod();
            })) {
                Job.cleanupOrphanedTempBuildDirs(buildsDir, Set.of(".1"));
            }

            assertTrue(Files.isDirectory(tmp));
            assertFalse(Files.exists(tmp.resolve("build.xml")));
            assertTrue(Files.isRegularFile(Run.tempDeleteMarkerFor(tmp)));
        });

        // Next restart recognizes the retained sidecar marker via deferred recovery and finishes cleanup
        sessions.then(j -> {
            assertTrue(Job.awaitPendingOrphanedTempCleanup(30, TimeUnit.SECONDS));
            FreeStyleProject p = j.jenkins.getItemByFullName("marked", FreeStyleProject.class);
            assertNotNull(p);
            Path tmp = p.getBuildDir().toPath().resolve(".1");
            assertFalse(Files.exists(tmp));
            assertFalse(Files.exists(Run.tempDeleteMarkerFor(tmp)));
        });
    }

    @Test
    void startupRecoveryPreservesUnmarkedLegacyDirectoryOnDirectCall() throws Throwable {
        sessions.then(j -> {
            FreeStyleProject p = j.createFreeStyleProject("legacy-preserve");
            FreeStyleBuild b = j.buildAndAssertSuccess(p);
            Path buildsDir = p.getBuildDir().toPath();
            Path tmp = buildsDir.resolve("." + b.getNumber());
            Files.move(b.getRootDir().toPath(), tmp);
            Files.writeString(tmp.resolve("extra.txt"), "backup", StandardCharsets.UTF_8);
            assertFalse(Files.exists(Run.tempDeleteMarkerFor(tmp)));

            Job.cleanupOrphanedTempBuildDirs(buildsDir, Set.of("." + b.getNumber()));

            assertTrue(Files.isDirectory(tmp));
            assertTrue(Files.isRegularFile(tmp.resolve("build.xml")));
            assertTrue(Files.isRegularFile(tmp.resolve("extra.txt")));
            assertFalse(Files.exists(Run.tempDeleteMarkerFor(tmp)));
        });
    }

    @Test
    void leadingZeroTempDirAndMarkerRejectedByStartupCleanup() throws Throwable {
        sessions.then(j -> {
            FreeStyleProject p = j.createFreeStyleProject("leading-zero");
            Path buildsDir = p.getBuildDir().toPath();
            Files.createDirectories(buildsDir);
            Path leadingZeroDir = buildsDir.resolve(".01");
            Files.createDirectories(leadingZeroDir);
            Files.writeString(leadingZeroDir.resolve("build.xml"), "<build/>", StandardCharsets.UTF_8);
            Path leadingZeroMarker = buildsDir.resolve(".01" + Run.TEMP_DELETE_MARKER_SUFFIX);
            Files.writeString(leadingZeroMarker, Run.TEMP_DELETE_MARKER_PREFIX + "01\n", StandardCharsets.UTF_8);

            assertFalse(Run.isValidTempDeleteMarker(leadingZeroMarker));
            Job.cleanupOrphanedTempBuildDirs(buildsDir, Set.of(".01", ".01" + Run.TEMP_DELETE_MARKER_SUFFIX));

            assertTrue(Files.isDirectory(leadingZeroDir));
            assertTrue(Files.isRegularFile(leadingZeroDir.resolve("build.xml")));
            assertTrue(Files.isRegularFile(leadingZeroMarker));
        });
    }

    @Test
    void incompleteDeletionGuardDoesNotPinJenkinsKey() throws Throwable {
        WeakReference<Jenkins> jenkinsRef;
        // Register an incomplete deletion tied to a temporary Jenkins mock whose Run->Job->Jenkins
        // strong reference path would pin the WeakHashMap key if INCOMPLETE_DELETION_GUARDS held a strong Run.
        Path tempRoot = Files.createTempDirectory("jenkins-weak-gc-");
        try {
            jenkinsRef = registerIncompleteDeletionOnTemporaryJenkins(tempRoot);
            Mockito.framework().clearInlineMocks();
            for (int i = 0; i < 30 && jenkinsRef.get() != null; i++) {
                System.gc();
                if (jenkinsRef.get() != null) {
                    Thread.sleep(50);
                }
            }
            assertNull(jenkinsRef.get(), "Abandoned Jenkins key must not be strongly retained by incomplete-deletion guards");
        } finally {
            Util.deleteRecursive(tempRoot.toFile());
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static WeakReference<Jenkins> registerIncompleteDeletionOnTemporaryJenkins(Path tempRoot) throws Exception {
        Jenkins tempJenkins = Mockito.mock(Jenkins.class, Mockito.withSettings().stubOnly());
        Path buildsDir = tempRoot.resolve("builds");
        Path runDir = buildsDir.resolve("1");
        Files.createDirectories(runDir);
        Files.writeString(runDir.resolve("build.xml"), "<build/>", StandardCharsets.UTF_8);
        Path tmpDir = buildsDir.resolve(".1");

        RunMap<FreeStyleBuild> runMap = Mockito.mock(RunMap.class, Mockito.withSettings().stubOnly());
        FreeStyleProject job = Mockito.mock(FreeStyleProject.class, Mockito.withSettings().stubOnly());
        Mockito.when(job.getParent()).thenReturn(tempJenkins);
        Mockito.when(job.getBuildDir()).thenReturn(buildsDir.toFile());
        Mockito.when(job._getRuns()).thenReturn(runMap);

        FreeStyleBuild build = Mockito.spy(new FreeStyleBuild(job, runDir.toFile()) {
            @Override
            public void reload() {
                // Avoid XStream deserialization in isolated mock test.
            }
        });
        Mockito.doReturn(runDir.toFile()).when(build).getRootDir();
        Mockito.doReturn(false).when(build).isLogUpdated();
        Mockito.doReturn(job).when(build).getParent();

        try (MockedStatic<Jenkins> jenkinsMock = Mockito.mockStatic(Jenkins.class);
                MockedStatic<RunListener> listenerMock = Mockito.mockStatic(RunListener.class);
                MockedStatic<Util> utilMock = Mockito.mockStatic(Util.class, invocation -> {
                    if ("deleteRecursive".equals(invocation.getMethod().getName())
                            && invocation.getArguments().length == 1
                            && tmpDir.toFile().equals(invocation.getArgument(0))) {
                        throw new IOException("Simulated post-move failure");
                    }
                    return invocation.callRealMethod();
                })) {
            jenkinsMock.when(Jenkins::getInstanceOrNull).thenReturn(tempJenkins);
            listenerMock.when(() -> RunListener.fireDeleted(Mockito.any())).thenAnswer(inv -> null);
            assertThrows(IOException.class, build::delete);
            assertTrue(Run.hasIncompleteDeletion(buildsDir, 1));
        }
        return new WeakReference<>(tempJenkins);
    }

    @Test
    void startupRecoveryScansSymlinkedBuildsDir() throws Throwable {
        sessions.then(j -> {
            FreeStyleProject p = j.createFreeStyleProject("sym");
            FreeStyleBuild b = j.buildAndAssertSuccess(p);
            Path buildsDir = p.getBuildDir().toPath();
            Path realBuildsDir = Files.createTempDirectory(j.jenkins.getRootDir().toPath(), "real-builds-");
            Path tmp = realBuildsDir.resolve("." + b.getNumber());
            Files.move(b.getRootDir().toPath(), tmp);
            Run.ensureDeleteMarker(Run.tempDeleteMarkerFor(tmp));
            Util.deleteRecursive(buildsDir.toFile());
            try {
                Files.createSymbolicLink(buildsDir, realBuildsDir);
            } catch (UnsupportedOperationException | IOException e) {
                Assumptions.assumeTrue(false, "Filesystem does not permit creating symlinks in this environment: " + e.getMessage());
            }
            assertTrue(Files.isSymbolicLink(buildsDir));
        });

        sessions.then(j -> {
            assertTrue(Job.awaitPendingOrphanedTempCleanup(30, TimeUnit.SECONDS));
            FreeStyleProject p = j.jenkins.getItemByFullName("sym", FreeStyleProject.class);
            assertNotNull(p);
            Path buildsDir = p.getBuildDir().toPath();
            assertTrue(Files.isSymbolicLink(buildsDir));
            assertFalse(Files.exists(buildsDir.resolve(".1"), LinkOption.NOFOLLOW_LINKS));
            assertFalse(Files.exists(buildsDir.resolve(".1" + Run.TEMP_DELETE_MARKER_SUFFIX), LinkOption.NOFOLLOW_LINKS));
        });
    }

    @Test
    void deferredOrphanCleanupRecoversFromSubmitFailureAndCancelledTask() throws Throwable {
        sessions.then(j -> {
            FreeStyleProject p = j.createFreeStyleProject("recover");
            FreeStyleBuild b1 = j.buildAndAssertSuccess(p);
            final FreeStyleBuild b2 = j.buildAndAssertSuccess(p);
            Path buildsDir = p.getBuildDir().toPath();

            // 1. Submit failure must not lose pending entries or wedge orphanCleanupScheduled
            Path tmp1 = buildsDir.resolve("." + b1.getNumber());
            Files.move(b1.getRootDir().toPath(), tmp1);
            Run.ensureDeleteMarker(Run.tempDeleteMarkerFor(tmp1));

            Jenkins initJenkins = Mockito.mock(Jenkins.class);
            Mockito.when(initJenkins.getInitLevel()).thenReturn(InitMilestone.JOB_LOADED);
            ScheduledExecutorService rejectingExec = Mockito.mock(ScheduledExecutorService.class);
            Mockito.when(rejectingExec.isShutdown()).thenReturn(false);
            Mockito.when(rejectingExec.submit(Mockito.any(Runnable.class))).thenThrow(new RejectedExecutionException("Simulated rejection"));

            try (MockedStatic<Jenkins> jenkinsMock = Mockito.mockStatic(Jenkins.class);
                    MockedStatic<Timer> timerMock = Mockito.mockStatic(Timer.class)) {
                jenkinsMock.when(Jenkins::getInstanceOrNull).thenReturn(initJenkins);
                timerMock.when(Timer::get).thenReturn(rejectingExec);
                // Scheduling rejection must not throw or lose the queued candidate
                Job.recordOrphanedTempEntry(buildsDir, ".1");
            }
            assertTrue(Files.isDirectory(tmp1));

            // Subsequent await recovers cleanly on the real Timer executor and drains the pending entry
            assertTrue(Job.awaitPendingOrphanedTempCleanup(30, TimeUnit.SECONDS));
            assertFalse(Files.exists(tmp1));
            assertFalse(Files.exists(Run.tempDeleteMarkerFor(tmp1)));

            // 2. Cancelled queued task (e.g. shutdown dropping a task before execution) must recover cleanly
            Path tmp2 = buildsDir.resolve("." + b2.getNumber());
            Files.move(b2.getRootDir().toPath(), tmp2);
            Run.ensureDeleteMarker(Run.tempDeleteMarkerFor(tmp2));

            CompletableFuture<Void> cancelledFuture = new CompletableFuture<>();
            cancelledFuture.cancel(false);
            ScheduledExecutorService cancellingExec = Mockito.mock(ScheduledExecutorService.class);
            Mockito.when(cancellingExec.isShutdown()).thenReturn(false);
            Mockito.doReturn(cancelledFuture).when(cancellingExec).submit(Mockito.any(Runnable.class));

            try (MockedStatic<Jenkins> jenkinsMock = Mockito.mockStatic(Jenkins.class);
                    MockedStatic<Timer> timerMock = Mockito.mockStatic(Timer.class)) {
                jenkinsMock.when(Jenkins::getInstanceOrNull).thenReturn(initJenkins);
                timerMock.when(Timer::get).thenReturn(cancellingExec);
                Job.recordOrphanedTempEntry(buildsDir, ".2");
            }
            assertTrue(Files.isDirectory(tmp2));

            // Subsequent await detects the cancelled future / replaced executor and drains .2 cleanly
            assertTrue(Job.awaitPendingOrphanedTempCleanup(30, TimeUnit.SECONDS));
            assertFalse(Files.exists(tmp2));
            assertFalse(Files.exists(Run.tempDeleteMarkerFor(tmp2)));
        });
    }

    @Test
    void runMapInitializationLoadsBuildsWhenCleanupSchedulingIsRejected() throws Throwable {
        sessions.then(j -> {
            FreeStyleProject p = j.createFreeStyleProject("reject-init");
            FreeStyleBuild b1 = j.buildAndAssertSuccess(p);
            FreeStyleBuild b2 = j.buildAndAssertSuccess(p);
            Path buildsDir = p.getBuildDir().toPath();
            Path tmp2 = buildsDir.resolve("." + b2.getNumber());
            Files.move(b2.getRootDir().toPath(), tmp2);
            Run.ensureDeleteMarker(Run.tempDeleteMarkerFor(tmp2));

            // Create a fresh builds dir view via RunMap while Timer rejects submissions
            Path lazyDir = Files.createTempDirectory(j.jenkins.getRootDir().toPath(), "lazy-reject-");
            Path live1 = lazyDir.resolve("1");
            Files.createDirectories(live1);
            Files.copy(b1.getRootDir().toPath().resolve("build.xml"), live1.resolve("build.xml"));
            Path orphan2 = lazyDir.resolve(".2");
            Files.createDirectories(orphan2);
            Files.writeString(orphan2.resolve("build.xml"), "<build/>", StandardCharsets.UTF_8);
            Run.ensureDeleteMarker(Run.tempDeleteMarkerFor(orphan2));

            ScheduledExecutorService rejectingExec = Mockito.mock(ScheduledExecutorService.class);
            Mockito.when(rejectingExec.isShutdown()).thenReturn(false);
            Mockito.when(rejectingExec.submit(Mockito.any(Runnable.class))).thenThrow(new RejectedExecutionException("shutdown"));

            RunMap<FreeStyleBuild> map;
            try (MockedStatic<Timer> timerMock = Mockito.mockStatic(Timer.class)) {
                timerMock.when(Timer::get).thenReturn(rejectingExec);
                map = new RunMap<>(lazyDir.toFile(), new RunMap.Constructor<FreeStyleBuild>() {
                    @Override
                    public FreeStyleBuild create(File dir) throws IOException {
                        return new FreeStyleBuild(p, dir);
                    }

                    @Override
                    public Class<FreeStyleBuild> getBuildClass() {
                        return FreeStyleBuild.class;
                    }
                });
            }

            // Build history must still be discovered despite rejected scheduling
            assertTrue(map.runExists(1));
            assertNotNull(map.getByNumber(1));
            // Orphan remains recoverable once scheduling works again
            assertTrue(Files.isDirectory(orphan2));
            assertTrue(Job.awaitPendingOrphanedTempCleanup(30, TimeUnit.SECONDS));
            assertFalse(Files.exists(orphan2));
            assertFalse(Files.exists(Run.tempDeleteMarkerFor(orphan2)));
        });
    }

    @Test
    void lazyBuildsDirScanAfterCompletedDiscoversOrphansOnceAndRespectsActiveDeletion() throws Throwable {
        sessions.then(j -> {
            assertTrue(j.jenkins.getInitLevel() == InitMilestone.COMPLETED);
            FreeStyleProject p = j.createFreeStyleProject("lazy-after-completed");
            FreeStyleBuild b1 = j.buildAndAssertSuccess(p);

            Path lazyDir = Files.createTempDirectory(j.jenkins.getRootDir().toPath(), "lazy-completed-");
            Path live1 = lazyDir.resolve("1");
            Files.createDirectories(live1);
            Files.copy(b1.getRootDir().toPath().resolve("build.xml"), live1.resolve("build.xml"));
            Path orphan2 = lazyDir.resolve(".2");
            Files.createDirectories(orphan2);
            Files.writeString(orphan2.resolve("build.xml"), "<build/>", StandardCharsets.UTF_8);
            Run.ensureDeleteMarker(Run.tempDeleteMarkerFor(orphan2));

            RunMap.Constructor<FreeStyleBuild> cons = new RunMap.Constructor<>() {
                @Override
                public FreeStyleBuild create(File dir) throws IOException {
                    return new FreeStyleBuild(p, dir);
                }

                @Override
                public Class<FreeStyleBuild> getBuildClass() {
                    return FreeStyleBuild.class;
                }
            };

            // First RunMap initialization after InitMilestone.COMPLETED must discover and clean .2
            RunMap<FreeStyleBuild> first = new RunMap<>(lazyDir.toFile(), cons);
            assertTrue(first.runExists(1));
            assertTrue(Job.awaitPendingOrphanedTempCleanup(30, TimeUnit.SECONDS));
            assertFalse(Files.exists(orphan2));
            assertFalse(Files.exists(Run.tempDeleteMarkerFor(orphan2)));

            // Second RunMap initialization / reload on the same directory must NOT re-scan and schedule cleanup
            Path orphan3 = lazyDir.resolve(".3");
            Files.createDirectories(orphan3);
            Files.writeString(orphan3.resolve("build.xml"), "<build/>", StandardCharsets.UTF_8);
            Run.ensureDeleteMarker(Run.tempDeleteMarkerFor(orphan3));
            first.purgeCache();
            new RunMap<>(lazyDir.toFile(), cons);
            assertTrue(Job.awaitPendingOrphanedTempCleanup(30, TimeUnit.SECONDS));
            assertTrue(Files.isDirectory(orphan3));

            // Orphan cleanup must skip an entry while a deletion operation is actively running on it
            Path activeDir = Files.createTempDirectory(j.jenkins.getRootDir().toPath(), "lazy-active-");
            Path activeOrphan = activeDir.resolve(".5");
            Files.createDirectories(activeOrphan);
            Files.writeString(activeOrphan.resolve("build.xml"), "<build/>", StandardCharsets.UTF_8);
            Run.ensureDeleteMarker(Run.tempDeleteMarkerFor(activeOrphan));
            assertTrue(Run.tryBeginOrphanTempCleanup(activeOrphan));
            try {
                Job.cleanupOrphanedTempBuildDirs(activeDir, Set.of(".5"));
                assertTrue(Files.isDirectory(activeOrphan));
                assertTrue(Files.isRegularFile(Run.tempDeleteMarkerFor(activeOrphan)));
            } finally {
                Run.endOrphanTempCleanup(activeOrphan);
            }
            Job.cleanupOrphanedTempBuildDirs(activeDir, Set.of(".5"));
            assertFalse(Files.exists(activeOrphan));
            assertFalse(Files.exists(Run.tempDeleteMarkerFor(activeOrphan)));
        });
    }

    @Test
    void enqueueOrphanedTempEntryIsAtomicWithDrainerRemoval() throws Throwable {
        sessions.then(j -> {
            Path dir = Files.createTempDirectory(j.jenkins.getRootDir().toPath(), "atomic-orphan-");
            int producers = 4;
            int perProducer = 250;
            int total = producers * perProducer;
            List<String> drained = Collections.synchronizedList(new ArrayList<>());
            CountDownLatch start = new CountDownLatch(1);
            AtomicBoolean producersDone = new AtomicBoolean();
            ExecutorService pool = Executors.newFixedThreadPool(producers + 2);
            try {
                List<Future<?>> futures = new ArrayList<>();
                for (int p = 0; p < producers; p++) {
                    final int base = p * perProducer + 1;
                    futures.add(pool.submit(() -> {
                        try {
                            start.await(10, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new RuntimeException(e);
                        }
                        for (int i = 0; i < perProducer; i++) {
                            Job.enqueueOrphanedTempEntry(dir, "." + (base + i));
                        }
                    }));
                }
                List<Future<?>> drainerFutures = new ArrayList<>();
                for (int d = 0; d < 2; d++) {
                    drainerFutures.add(pool.submit(() -> {
                        try {
                            start.await(10, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new RuntimeException(e);
                        }
                        while (true) {
                            boolean wasDone = producersDone.get();
                            Set<String> batch = Job.removePendingOrphanedTempEntries(dir);
                            if (batch != null) {
                                drained.addAll(batch);
                            } else if (wasDone) {
                                break;
                            } else {
                                Thread.onSpinWait();
                            }
                        }
                    }));
                }
                start.countDown();
                for (Future<?> f : futures) {
                    f.get(30, TimeUnit.SECONDS);
                }
                producersDone.set(true);
                for (Future<?> f : drainerFutures) {
                    f.get(30, TimeUnit.SECONDS);
                }
            } finally {
                pool.shutdownNow();
            }
            Set<String> remaining = Job.removePendingOrphanedTempEntries(dir);
            if (remaining != null) {
                drained.addAll(remaining);
            }
            assertTrue(drained.size() == total, "Expected " + total + " unique entries drained, got " + drained.size());
        });
    }
}
