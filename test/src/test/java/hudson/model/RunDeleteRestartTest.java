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
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
            FreeStyleBuild b2 = j.buildAndAssertSuccess(p);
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
            Files.createFile(siblingMarker4);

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
            Files.createFile(orphanMarker88);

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
        });

        sessions.then(j -> {
            FreeStyleProject p = j.jenkins.getItemByFullName("p", FreeStyleProject.class);
            assertNotNull(p);
            Path buildsDir = p.getBuildDir().toPath();

            assertFalse(Files.exists(buildsDir.resolve(".1")));
            assertFalse(Files.exists(buildsDir.resolve(".1" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertNull(p.getBuildByNumber(1));

            assertFalse(Files.exists(buildsDir.resolve(".2")));
            assertFalse(Files.exists(buildsDir.resolve(".2" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertNull(p.getBuildByNumber(2));

            assertFalse(Files.exists(buildsDir.resolve(".3")));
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
        });

        // Second restart must remain idempotent
        sessions.then(j -> {
            FreeStyleProject p = j.jenkins.getItemByFullName("p", FreeStyleProject.class);
            assertNotNull(p);
            Path buildsDir = p.getBuildDir().toPath();

            assertFalse(Files.exists(buildsDir.resolve(".1")));
            assertFalse(Files.exists(buildsDir.resolve(".1" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertFalse(Files.exists(buildsDir.resolve(".2")));
            assertFalse(Files.exists(buildsDir.resolve(".2" + Run.TEMP_DELETE_MARKER_SUFFIX)));
            assertFalse(Files.exists(buildsDir.resolve(".3")));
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
        });
    }
}
