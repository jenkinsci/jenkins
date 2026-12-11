/*
 * The MIT License
 *
 * Copyright (c) 2011, Christoph Thelen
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

package hudson.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.FilePath;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * @author Christoph Thelen
 */
class DirScannerTest {

    @TempDir
    private File tmpRule;

    @Test
    void globShouldUseDefaultExcludes() throws Exception {
        FilePath tmp = new FilePath(tmpRule);
        try {
            tmp.child(".gitignore").touch(0);
            FilePath git = tmp.child(".git");
            git.mkdirs();
            git.child("HEAD").touch(0);

            DirScanner glob1 = new DirScanner.Glob("**/*", null);
            DirScanner glob2 = new DirScanner.Glob("**/*", null, true);
            MatchingFileVisitor gitdir = new MatchingFileVisitor("HEAD");
            MatchingFileVisitor gitignore = new MatchingFileVisitor(".gitignore");

            glob1.scan(new File(tmp.getRemote()), gitdir);
            glob2.scan(new File(tmp.getRemote()), gitignore);

            assertFalse(gitdir.found);
            assertFalse(gitignore.found);
        } finally {
            tmp.deleteRecursive();
        }
    }

    @Test
    void globShouldIgnoreDefaultExcludesByRequest() throws Exception {
        FilePath tmp = new FilePath(tmpRule);
        try {
            tmp.child(".gitignore").touch(0);
            FilePath git = tmp.child(".git");
            git.mkdirs();
            git.child("HEAD").touch(0);

            DirScanner glob = new DirScanner.Glob("**/*", null, false);
            MatchingFileVisitor gitdir = new MatchingFileVisitor("HEAD");
            MatchingFileVisitor gitignore = new MatchingFileVisitor(".gitignore");

            glob.scan(new File(tmp.getRemote()), gitdir);
            glob.scan(new File(tmp.getRemote()), gitignore);

            assertTrue(gitdir.found);
            assertTrue(gitignore.found);
        } finally {
            tmp.deleteRecursive();
        }
    }

    /** Marks an entry reported as a regular file rather than a symlink. */
    private static final String FILE = "<file>";
    /** Names containing spaces must not be split like a list of patterns. */
    private static final String SPACED_FILE = "space dir/build output.zip";

    private static final String SPACED_LINK = "space dir/the link";

    private static final OpenOption[] FOLLOW = {};
    private static final OpenOption[] NO_FOLLOW = {LinkOption.NOFOLLOW_LINKS};
    private static final OpenOption[] NO_FOLLOW_REPORT = {LinkOption.NOFOLLOW_LINKS, DirScanner.GlobOption.REPORT_SYMLINKS};
    private static final OpenOption[] REPORT_ONLY = {DirScanner.GlobOption.REPORT_SYMLINKS};

    static Stream<Arguments> symlinkCases() {
        Map<String, String> allWithoutLinks = map("foo", FILE, "DIR2/bar", FILE, SPACED_FILE, FILE);
        Map<String, String> allWithLinks = map(
                "foo", FILE,
                "DIR2/bar", FILE,
                "DIR/foo-link", "../foo",
                "DIR/DIR2-link", "../DIR2",
                "baz-link", "DIR2/bar",
                "dangling-link", "missing",
                SPACED_FILE, FILE,
                SPACED_LINK, "build output.zip");
        return Stream.of(
                Arguments.of("NOFOLLOW_LINKS alone leaves links out", "**", null, true, NO_FOLLOW, true, allWithoutLinks),
                Arguments.of("REPORT_SYMLINKS reports every link", "**", null, true, NO_FOLLOW_REPORT, true, allWithLinks),
                Arguments.of(
                        "narrow include",
                        "DIR/**",
                        null,
                        true,
                        NO_FOLLOW_REPORT,
                        true,
                        map("DIR/foo-link", "../foo", "DIR/DIR2-link", "../DIR2")),
                Arguments.of(
                        "a link to a directory is not reported when its own name does not match",
                        "**/bar",
                        null,
                        true,
                        NO_FOLLOW_REPORT,
                        true,
                        map("DIR2/bar", FILE)),
                Arguments.of(
                        "link to a directory matched by name",
                        "DIR/DIR2-link",
                        null,
                        true,
                        NO_FOLLOW_REPORT,
                        true,
                        map("DIR/DIR2-link", "../DIR2")),
                Arguments.of(
                        "excludes apply to links",
                        "**",
                        "DIR/**",
                        true,
                        NO_FOLLOW_REPORT,
                        true,
                        map(
                                "foo", FILE,
                                "DIR2/bar", FILE,
                                "baz-link", "DIR2/bar",
                                "dangling-link", "missing",
                                SPACED_FILE, FILE,
                                SPACED_LINK, "build output.zip")),
                Arguments.of(
                        "default excludes apply to links",
                        "**",
                        null,
                        true,
                        NO_FOLLOW_REPORT,
                        true,
                        allWithLinks),
                Arguments.of(
                        "without default excludes a link in .git is reported",
                        ".git/**",
                        null,
                        false,
                        NO_FOLLOW_REPORT,
                        true,
                        map(".git/config", FILE, ".git/config-link", "../foo")),
                Arguments.of(
                        "with default excludes nothing in .git is reported",
                        ".git/**",
                        null,
                        true,
                        NO_FOLLOW_REPORT,
                        true,
                        map()),
                Arguments.of(
                        "REPORT_SYMLINKS has no effect without NOFOLLOW_LINKS",
                        "DIR/**",
                        null,
                        true,
                        REPORT_ONLY,
                        true,
                        map("DIR/foo-link", "../foo", "DIR/DIR2-link/bar", FILE)),
                Arguments.of("blank includes mean everything", "", null, true, NO_FOLLOW_REPORT, true, allWithLinks),
                Arguments.of("null includes mean everything", null, null, true, NO_FOLLOW_REPORT, true, allWithLinks),
                Arguments.of(
                        "blank includes with an exclude",
                        "",
                        "DIR/**,space dir/**",
                        true,
                        NO_FOLLOW_REPORT,
                        true,
                        map("foo", FILE, "DIR2/bar", FILE, "baz-link", "DIR2/bar", "dangling-link", "missing")),
                Arguments.of(
                        "blank includes keep using the full scan for a visitor that does not understand symlinks",
                        "",
                        null,
                        true,
                        NO_FOLLOW_REPORT,
                        false,
                        null),
                Arguments.of(
                        "null includes keep using the full scan for a visitor that does not understand symlinks",
                        null,
                        null,
                        true,
                        NO_FOLLOW_REPORT,
                        false,
                        null),
                Arguments.of(
                        "blank includes without NOFOLLOW_LINKS keep using the full scan",
                        "",
                        null,
                        true,
                        REPORT_ONLY,
                        true,
                        null),
                Arguments.of(
                        "include with spaces in the path",
                        SPACED_FILE,
                        null,
                        true,
                        NO_FOLLOW_REPORT,
                        true,
                        map(SPACED_FILE, FILE)),
                Arguments.of(
                        "spaces around commas are trimmed, a link name may contain spaces",
                        "foo , " + SPACED_LINK,
                        null,
                        true,
                        NO_FOLLOW_REPORT,
                        true,
                        map("foo", FILE, SPACED_LINK, "build output.zip")),
                Arguments.of(
                        "exclude of a link with spaces in its name",
                        "space dir/**",
                        SPACED_LINK,
                        true,
                        NO_FOLLOW_REPORT,
                        true,
                        map(SPACED_FILE, FILE)),
                Arguments.of(
                        "links are left out for a visitor that does not understand symlinks",
                        "**",
                        null,
                        true,
                        NO_FOLLOW_REPORT,
                        false,
                        allWithoutLinks));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("symlinkCases")
    @DisabledOnOs(OS.WINDOWS)
    void globShouldReportSymlinksOnRequest(
            String name,
            String includes,
            String excludes,
            boolean useDefaultExcludes,
            OpenOption[] options,
            boolean visitorUnderstandsSymlinks,
            Map<String, String> expected)
            throws Exception {
        File root = populateSymlinks();
        Map<String, String> actual = new TreeMap<>();

        new DirScanner.Glob(includes, excludes, useDefaultExcludes, options)
                .scan(root, new RecordingFileVisitor(actual, visitorUnderstandsSymlinks));

        if (expected == null) {
            // the full scan: paths are prefixed by the name of the root directory, directories are reported too
            assertTrue(actual.containsKey(root.getName()), name);
            assertTrue(actual.containsKey(root.getName() + "/DIR/DIR2-link/bar"), name + ": the link is followed");
            return;
        }
        assertEquals(new TreeMap<>(expected), actual, name);
    }

    private static final int LOOP_TIMEOUT_SECONDS = 30;

    /**
     * Includes without a wildcard are looked up by Ant one by one instead of being scanned for: they must neither
     * miss a link that does not resolve, nor reach through a link to something that is not itself a link.
     */
    static Stream<Arguments> literalIncludeCases() {
        return Stream.of(
                Arguments.of("dangling link", "dangling-link", null, true, map("dangling-link", "missing")),
                Arguments.of("link to itself", "self", null, true, map("self", "self")),
                Arguments.of("dangling link, trailing wildcard", "dangling-link/**", null, true, map("dangling-link", "missing")),
                Arguments.of("dangling link, repeated trailing wildcard", "dangling-link/**/**", null, true, map("dangling-link", "missing")),
                Arguments.of("dangling link, trailing wildcard and slash", "dangling-link/**/", null, true, map("dangling-link", "missing")),
                Arguments.of("link to itself, repeated trailing wildcard", "self/**/**", null, true, map("self", "self")),
                Arguments.of("link to itself, trailing wildcard", "self/**", null, true, map("self", "self")),
                Arguments.of("link to a directory, trailing wildcard", "linked/**", null, true, map("linked", "real")),
                Arguments.of("below a dangling link, trailing wildcard", "dangling-link/sub/**", null, true, map()),
                Arguments.of("wildcard in the prefix, found by Ant", "dangling-*/**", null, true, map("dangling-link", "missing")),
                Arguments.of("spelled with another case", "DANGLING-LINK", null, true, map()),
                Arguments.of("spelled with another case, trailing wildcard", "SELF/**", null, true, map()),
                Arguments.of("both spellings, reported once", "DANGLING-LINK,dangling-link", null, true, map("dangling-link", "missing")),
                Arguments.of("directory spelled with another case", ".GIT/dangling", null, false, map()),
                Arguments.of("links in a cycle", "ping,pong", null, true, map("ping", "pong", "pong", "ping")),
                Arguments.of(
                        "links and files mixed", "foo , dangling-link", null, true, map("foo", FILE, "dangling-link", "missing")),
                Arguments.of("excluded dangling link", "dangling-link", "dangling-link", true, map()),
                Arguments.of("dangling link under default excludes", ".git/dangling", null, true, map()),
                Arguments.of("dangling link under default excludes, not applied", ".git/dangling", null, false, map(".git/dangling", "missing")),
                Arguments.of("link to a directory outside the scan root", "escape", null, true, map("escape", "../outside")),
                Arguments.of("file below a link to a directory outside the scan root", "escape/secret.txt", null, true, map()),
                Arguments.of("link below a link to a directory outside the scan root", "escape/inner-link", null, true, map()),
                Arguments.of("file below a link to a directory inside the scan root", "linked/bar", null, true, map()),
                Arguments.of("wildcard below a link to a directory", "linked/*", null, true, map()),
                Arguments.of("include written with a dot segment", "./dangling-link", null, true, map()),
                Arguments.of("path leaving the scan root", "../outside/secret.txt", null, true, map()),
                Arguments.of("nothing at that path", "no-such-file", null, true, map()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("literalIncludeCases")
    @DisabledOnOs(OS.WINDOWS)
    @Timeout(value = LOOP_TIMEOUT_SECONDS, unit = TimeUnit.SECONDS)
    void globShouldReportLinksNamedByLiteralIncludesWithoutReachingThroughLinks(
            String name, String includes, String excludes, boolean useDefaultExcludes, Map<String, String> expected)
            throws Exception {
        Path parent = newDirectory();
        Path root = Files.createDirectories(parent.resolve("root"));
        Files.createDirectories(parent.resolve("outside"));
        Files.createFile(parent.resolve("outside/secret.txt"));
        Files.createSymbolicLink(parent.resolve("outside/inner-link"), Path.of("secret.txt"));
        Files.createDirectories(root.resolve("real"));
        Files.createDirectories(root.resolve(".git"));
        Files.createFile(root.resolve("foo"));
        Files.createFile(root.resolve("real/bar"));
        Files.createSymbolicLink(root.resolve("linked"), Path.of("real"));
        Files.createSymbolicLink(root.resolve("escape"), Path.of("../outside"));
        Files.createSymbolicLink(root.resolve("dangling-link"), Path.of("missing"));
        Files.createSymbolicLink(root.resolve("self"), Path.of("self"));
        Files.createSymbolicLink(root.resolve("ping"), Path.of("pong"));
        Files.createSymbolicLink(root.resolve("pong"), Path.of("ping"));
        Files.createSymbolicLink(root.resolve(".git/dangling"), Path.of("missing"));
        Map<String, String> actual = new TreeMap<>();

        new DirScanner.Glob(includes, excludes, useDefaultExcludes, NO_FOLLOW_REPORT)
                .scan(root.toFile(), new RecordingFileVisitor(actual, true));

        assertEquals(new TreeMap<>(expected), actual, name);
    }

    /** Without {@link DirScanner.GlobOption#REPORT_SYMLINKS} the scanner must behave exactly as it always did. */
    static Stream<Arguments> optOutCases() {
        Map<String, String> filesOnly = map("foo", FILE, "DIR2/bar", FILE, SPACED_FILE, FILE);
        List<Arguments> arguments = new ArrayList<>();
        // visitors that do and do not understand symlinks must get the same result when not opting in
        for (boolean understandsSymlinks : new boolean[] {true, false}) {
            arguments.add(Arguments.of(
                    "links not followed: every link is left out",
                    "**",
                    null,
                    NO_FOLLOW,
                    understandsSymlinks,
                    false,
                    filesOnly));
            arguments.add(Arguments.of(
                    "links followed (default): directory links are replaced by their content",
                    "**",
                    null,
                    FOLLOW,
                    understandsSymlinks,
                    false,
                    understandsSymlinks
                            ? map(
                                    "foo", FILE,
                                    "DIR2/bar", FILE,
                                    "DIR/DIR2-link/bar", FILE,
                                    "DIR/foo-link", "../foo",
                                    "baz-link", "DIR2/bar",
                                    "dangling-link", "missing",
                                    SPACED_FILE, FILE,
                                    SPACED_LINK, "build output.zip")
                            : map(
                                    "foo", FILE,
                                    "DIR2/bar", FILE,
                                    "DIR/DIR2-link/bar", FILE,
                                    "DIR/foo-link", FILE,
                                    "baz-link", FILE,
                                    "dangling-link", FILE,
                                    SPACED_FILE, FILE,
                                    SPACED_LINK, FILE)));
            arguments.add(Arguments.of(
                    "links not followed, narrow include: nothing is reported",
                    "DIR/**",
                    null,
                    NO_FOLLOW,
                    understandsSymlinks,
                    false,
                    map()));
            arguments.add(Arguments.of(
                    "links not followed, exclude",
                    "**",
                    "DIR/**,space dir/**",
                    NO_FOLLOW,
                    understandsSymlinks,
                    false,
                    map("foo", FILE, "DIR2/bar", FILE)));
            arguments.add(Arguments.of(
                    "links not followed, blank includes still use the full scan",
                    "",
                    null,
                    NO_FOLLOW,
                    understandsSymlinks,
                    true,
                    null));
            arguments.add(Arguments.of(
                    "links followed (default), blank includes still use the full scan",
                    "",
                    null,
                    FOLLOW,
                    understandsSymlinks,
                    true,
                    null));
        }
        return arguments.stream();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("optOutCases")
    @DisabledOnOs(OS.WINDOWS)
    void globShouldBehaveAsBeforeWithoutOptingIn(
            String name,
            String includes,
            String excludes,
            OpenOption[] options,
            boolean visitorUnderstandsSymlinks,
            boolean fullScan,
            Map<String, String> expected)
            throws Exception {
        File root = populateSymlinks();
        Map<String, String> actual = new TreeMap<>();

        new DirScanner.Glob(includes, excludes, true, options)
                .scan(root, new RecordingFileVisitor(actual, visitorUnderstandsSymlinks));

        if (fullScan) {
            // DirScanner.Full: paths are prefixed by the root directory name, and it descends into directory links
            assertTrue(actual.containsKey(root.getName()), name);
            assertTrue(actual.containsKey(root.getName() + "/DIR/DIR2-link/bar"), name + ": the link is followed");
            return;
        }
        assertEquals(new TreeMap<>(expected), actual, name);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("optOutLoopCases")
    @DisabledOnOs(OS.WINDOWS)
    @Timeout(value = LOOP_TIMEOUT_SECONDS, unit = TimeUnit.SECONDS)
    void globShouldLeaveRecursiveSymlinksOutWithoutOptingIn(
            String name, String includes, boolean visitorUnderstandsSymlinks, Map<String, String> expected)
            throws Exception {
        File root = populateRecursiveSymlinks();
        Map<String, String> actual = new TreeMap<>();

        new DirScanner.Glob(includes, null, true, NO_FOLLOW)
                .scan(root, new RecordingFileVisitor(actual, visitorUnderstandsSymlinks));

        assertEquals(new TreeMap<>(expected), actual, name);
    }

    static Stream<Arguments> optOutLoopCases() {
        return Stream.of(true, false)
                .flatMap(understandsSymlinks -> Stream.of(
                        Arguments.of("every loop is left out", "**", understandsSymlinks, map("foo", FILE)),
                        Arguments.of("loops in a directory are left out", "loop-dir/**", understandsSymlinks, map())));
    }

    static Stream<Arguments> recursiveSymlinkCases() {
        return Stream.of(
                Arguments.of(
                        "every kind of loop is reported as a link",
                        "**",
                        null,
                        map(
                                "foo", FILE,
                                "loop-dir/up", "..",
                                "self", "self",
                                "ping", "pong",
                                "pong", "ping")),
                Arguments.of("narrow include", "loop-dir/**", null, map("loop-dir/up", "..")),
                Arguments.of(
                        "excludes apply",
                        "**",
                        "ping,pong,self",
                        map("foo", FILE, "loop-dir/up", "..")),
                Arguments.of("a link to the parent directory by name", "loop-dir/up", null, map("loop-dir/up", "..")));
    }

    /** Links that point to a parent directory, to themselves or to each other must neither hang nor fail the scan. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("recursiveSymlinkCases")
    @DisabledOnOs(OS.WINDOWS)
    @Timeout(value = LOOP_TIMEOUT_SECONDS, unit = TimeUnit.SECONDS)
    void globShouldReportRecursiveSymlinksWithoutFollowingThem(
            String name, String includes, String excludes, Map<String, String> expected) throws Exception {
        File root = populateRecursiveSymlinks();
        Map<String, String> actual = new TreeMap<>();

        new DirScanner.Glob(includes, excludes, true, NO_FOLLOW_REPORT)
                .scan(root, new RecordingFileVisitor(actual, true));

        assertEquals(new TreeMap<>(expected), actual, name);
    }

    private File populateRecursiveSymlinks() throws IOException {
        Path root = newDirectory();
        Files.createDirectories(root.resolve("loop-dir"));
        Files.createFile(root.resolve("foo"));
        Files.createSymbolicLink(root.resolve("loop-dir/up"), Path.of(".."));
        Files.createSymbolicLink(root.resolve("self"), Path.of("self"));
        Files.createSymbolicLink(root.resolve("ping"), Path.of("pong"));
        Files.createSymbolicLink(root.resolve("pong"), Path.of("ping"));
        return root.toFile();
    }

    /** Ant does not scan a symlinked base directory, so nothing is reported, whatever the include is. */
    @ParameterizedTest(name = "include {0}")
    @ValueSource(strings = {"**", "DIR/**", "baz-link", "dangling-link", "DIR/foo-link", "DIR/DIR2-link", "foo"})
    @DisabledOnOs(OS.WINDOWS)
    void globShouldReportNothingWhenTheScanRootIsASymlink(String includes) throws Exception {
        File root = populateSymlinks();
        File link = Files.createSymbolicLink(newDirectory().resolve("root-link"), root.toPath())
                .toFile();
        Map<String, String> actual = new TreeMap<>();

        new DirScanner.Glob(includes, null, true, NO_FOLLOW_REPORT).scan(link, new RecordingFileVisitor(actual, true));

        assertEquals(map(), actual);
    }

    /** The scan root is a valid directory, written with dot segments: its links must be reported all the same. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("dottedRootCases")
    @DisabledOnOs(OS.WINDOWS)
    void globShouldReportSymlinksWhenTheScanRootHasDotSegments(
            String name, String includes, String rootSuffix, Map<String, String> expected) throws Exception {
        Path root = newDirectory();
        Files.createDirectories(root.resolve("sub"));
        Files.createDirectories(root.resolve("real"));
        Files.createFile(root.resolve("foo"));
        Files.createFile(root.resolve("real/bar"));
        Files.createSymbolicLink(root.resolve("linked"), Path.of("real"));
        Files.createSymbolicLink(root.resolve("dangling-link"), Path.of("missing"));
        Map<String, String> actual = new TreeMap<>();

        new DirScanner.Glob(includes, null, true, NO_FOLLOW_REPORT)
                .scan(new File(root.toFile(), rootSuffix), new RecordingFileVisitor(actual, true));

        assertEquals(new TreeMap<>(expected), actual, name);
    }

    static Stream<Arguments> dottedRootCases() {
        Map<String, String> everything =
                map("foo", FILE, "real/bar", FILE, "linked", "real", "dangling-link", "missing");
        return Stream.of(
                Arguments.of("current directory, every link", "**", ".", everything),
                Arguments.of("current directory, literal link", "dangling-link", ".", map("dangling-link", "missing")),
                Arguments.of("parent directory, every link", "**", "sub/..", everything),
                Arguments.of("parent directory, literal link", "linked", "sub/..", map("linked", "real")),
                Arguments.of("several dot segments", "**", "./sub/../.", everything));
    }

    /** {@code root/alias/..} denotes {@code outside} because alias is a symlink: it must not be read as {@code root}. */
    @ParameterizedTest(name = "include {0}")
    @ValueSource(strings = {"**", "item"})
    @DisabledOnOs(OS.WINDOWS)
    void globShouldKeepTheMeaningOfASymlinkBeforeDotDotInTheScanRoot(String includes) throws Exception {
        Path parent = newDirectory();
        Files.createDirectories(parent.resolve("root"));
        Files.createDirectories(parent.resolve("outside/child"));
        Files.createSymbolicLink(parent.resolve("root/alias"), Path.of("../outside/child"));
        Files.createSymbolicLink(parent.resolve("root/item"), Path.of("unrelated"));
        Files.createSymbolicLink(parent.resolve("outside/item"), Path.of("wanted"));
        Map<String, String> actual = new TreeMap<>();

        new DirScanner.Glob(includes, null, true, NO_FOLLOW_REPORT)
                .scan(new File(parent.toFile(), "root/alias/.."), new RecordingFileVisitor(actual, true));

        assertEquals(map("item", "wanted"), actual);
    }

    private File populateSymlinks() throws IOException {
        Path root = newDirectory();
        Files.createDirectories(root.resolve("DIR"));
        Files.createDirectories(root.resolve("DIR2"));
        Files.createDirectories(root.resolve(".git"));
        Files.createFile(root.resolve("foo"));
        Files.createFile(root.resolve("DIR2/bar"));
        Files.createFile(root.resolve(".git/config"));
        Files.createDirectories(root.resolve("space dir"));
        Files.createFile(root.resolve(SPACED_FILE));
        Files.createSymbolicLink(root.resolve(SPACED_LINK), Path.of("build output.zip"));
        Files.createSymbolicLink(root.resolve("DIR/foo-link"), Path.of("../foo"));
        Files.createSymbolicLink(root.resolve("DIR/DIR2-link"), Path.of("../DIR2"));
        Files.createSymbolicLink(root.resolve("baz-link"), Path.of("DIR2/bar"));
        Files.createSymbolicLink(root.resolve("dangling-link"), Path.of("missing"));
        Files.createSymbolicLink(root.resolve(".git/config-link"), Path.of("../foo"));
        return root.toFile();
    }

    private Path newDirectory() throws IOException {
        return Files.createTempDirectory(tmpRule.toPath(), "scan");
    }

    private static Map<String, String> map(String... keysAndValues) {
        Map<String, String> result = new TreeMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            result.put(keysAndValues[i], keysAndValues[i + 1]);
        }
        return result;
    }

    private static class RecordingFileVisitor extends FileVisitor {
        private final Map<String, String> seen;
        private final boolean understandsSymlink;

        RecordingFileVisitor(Map<String, String> seen, boolean understandsSymlink) {
            this.seen = seen;
            this.understandsSymlink = understandsSymlink;
        }

        @Override
        public boolean understandsSymlink() {
            return understandsSymlink;
        }

        @Override
        public void visit(File f, String relativePath) {
            seen.put(relativePath, FILE);
        }

        @Override
        public void visitSymlink(File link, String target, String relativePath) {
            seen.put(relativePath, target);
        }
    }

    private static class MatchingFileVisitor extends FileVisitor {

        public boolean found = false;

        public final String filename;

        MatchingFileVisitor(String filename) {
            this.filename = filename;
        }

        @Override
        public void visit(File f, String relativePath) {
            if (relativePath.endsWith(filename)) {
                found = true;
            }
        }
    }
}
