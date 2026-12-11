package hudson.util;

import static hudson.Util.fixEmpty;

import hudson.FilePath;
import hudson.Util;
import java.io.File;
import java.io.FileFilter;
import java.io.IOException;
import java.io.Serializable;
import java.nio.file.Files;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.apache.tools.ant.DirectoryScanner;
import org.apache.tools.ant.Project;
import org.apache.tools.ant.types.FileSet;
import org.apache.tools.ant.types.selectors.SelectorUtils;

/**
 * Visits a directory and its contents and pass them to the {@link FileVisitor}.
 *
 * A {@link DirScanner} encapsulates the logic of how it filters files in the directory. It is also remotable.
 *
 * @since 1.343
 * @see FileVisitor
 */
public abstract class DirScanner implements Serializable {
    /**
     * Scans the given directory and pass files onto the given visitor.
     */
    public abstract void scan(File dir, FileVisitor visitor) throws IOException;

    /**
     * @since 1.532
     */
    protected final void scanSingle(File f, String relative, FileVisitor visitor) throws IOException {
        if (visitor.understandsSymlink()) {
            String target;
            try {
                target = Util.resolveSymlink(f);
            } catch (IOException x) { // JENKINS-13202
                target = null;
            }
            if (target != null) {
                visitor.visitSymlink(f, target, relative);
                return;
            }
        }
        visitor.visit(f, relative);
    }

    /**
     * Options understood by {@link Glob}, next to the standard {@link OpenOption}s it accepts.
     * @since TODO
     */
    public enum GlobOption implements OpenOption {
        /**
         * Together with {@link java.nio.file.LinkOption#NOFOLLOW_LINKS}, reports each symlink that matches the
         * patterns, including links to directories, through {@link FileVisitor#visitSymlink} instead of leaving it
         * out. Without this option, links that are not followed are not reported at all.
         * Has no effect when links are followed, or when the visitor does not
         * {@linkplain FileVisitor#understandsSymlink understand symlinks}.
         */
        REPORT_SYMLINKS
    }

    /**
     * Scans everything recursively.
     * <p>Note that all file paths are prefixed by the name of the root directory.
     * For example, when scanning a directory {@code /tmp/dir} containing a file {@code file},
     * the {@code relativePath} sent to the {@link FileVisitor} will be {@code dir/file}.
     */
    public static class Full extends DirScanner {
        private void scan(File f, String path, FileVisitor visitor) throws IOException {
            if (f.canRead()) {
                scanSingle(f, path + f.getName(), visitor);
                if (f.isDirectory()) {
                    for (File child : f.listFiles())
                        scan(child, path + f.getName() + '/', visitor);
                }
            }
        }

        @Override
        public void scan(File dir, FileVisitor visitor) throws IOException {
            scan(dir, "", visitor);
        }

        private static final long serialVersionUID = 1L;
    }

    /**
     * Scans by filtering things out from {@link FileFilter}.
     * <p>An initial basename is prepended as with {@link Full}.
     */
    public static class Filter extends Full {
        private final FileFilter filter;

        public Filter(FileFilter filter) {
            this.filter = filter;
        }

        @Override
        public void scan(File dir, FileVisitor visitor) throws IOException {
            super.scan(dir, visitor.with(filter));
        }

        private static final long serialVersionUID = 1L;
    }

    /**
     * Scans by using Ant GLOB syntax.
     * <p>An initial basename is prepended as with {@link Full} <strong>if the includes and excludes are blank</strong>.
     * Otherwise there is no prepended path. So for example when scanning a directory {@code /tmp/dir} containing a file {@code file},
     * the {@code relativePath} sent to the {@link FileVisitor} will be {@code dir/file} if {@code includes} is blank
     * but {@code file} if it is {@code **}. (This anomaly is historical.)
     */
    public static class Glob extends DirScanner {
        private final String includes, excludes;

        private boolean useDefaultExcludes = true;
        private OpenOption[] openOptions;

        public Glob(String includes, String excludes) {
            this(includes, excludes, true, new OpenOption[0]);
        }

        public Glob(String includes, String excludes, boolean useDefaultExcludes) {
            this(includes, excludes, useDefaultExcludes, new OpenOption[0]);
        }

        /**
         * @param openOptions {@link java.nio.file.LinkOption#NOFOLLOW_LINKS} to not follow symlinks (they are then left
         *                    out, unless {@link GlobOption#REPORT_SYMLINKS} is also given)
         * @since 2.275 and 2.263.2
         */
        public Glob(String includes, String excludes, boolean useDefaultExcludes, OpenOption... openOptions) {
            this.includes = includes;
            this.excludes = excludes;
            this.useDefaultExcludes = useDefaultExcludes;
            this.openOptions = openOptions;
        }

        @Override
        public void scan(File dir, FileVisitor visitor) throws IOException {
            if (fixEmpty(includes) == null && excludes == null && !reportsSymlinks(visitor)) {
                // optimization, unless symlinks are not followed and reported: Full follows them
                new Full().scan(dir, visitor);
                return;
            }

            FileSet fs = Util.createFileSet(dir, includes == null ? "" : includes, excludes);
            fs.setFollowSymlinks(!FilePath.isNoFollowLink(openOptions));
            fs.setDefaultexcludes(useDefaultExcludes);

            if (dir.exists()) {
                DirectoryScanner ds = fs.getDirectoryScanner(new Project());
                for (String f : ds.getIncludedFiles()) {
                    File file = new File(dir, f);
                    scanSingle(file, f, visitor);
                }
                if (reportsSymlinks(visitor)) {
                    scanNotFollowedSymlinks(dir, fs, ds, visitor);
                }
            }
        }

        /** Whether symlinks are not followed, their reporting was requested, and the visitor can receive them. */
        private boolean reportsSymlinks(FileVisitor visitor) {
            return FilePath.isNoFollowLink(openOptions)
                    && Arrays.asList(openOptions).contains(GlobOption.REPORT_SYMLINKS)
                    && visitor.understandsSymlink();
        }

        /**
         * Reports the symlinks that Ant did not follow, and only real ones: a path reached through a symlink, such as
         * {@code link/file}, is not reported because it could lead outside of the scanned directory.
         * <p>Ant applies the excludes (default ones included) to the links it lists, but it also lists links to
         * directories that merely could hold an included file. It also skips an include without wildcard when it does
         * not resolve (dangling link, link to itself, cycle), so those includes are looked up here. Hence includes and
         * excludes are checked again against each link.
         */
        private void scanNotFollowedSymlinks(File dir, FileSet fs, DirectoryScanner ds, FileVisitor visitor)
                throws IOException {
            // Not normalized: with a scan root such as link/.., the dot segments must keep their filesystem meaning
            Path base = dir.getAbsoluteFile().toPath();
            if (Util.isSymlink(base)) {
                return; // Ant does not scan a symlinked base directory: nothing is reported relative to it
            }
            Project project = fs.getProject();
            String[] includePatterns = normalize(
                    fs.mergePatterns(project).getIncludePatterns(project), new String[] {SelectorUtils.DEEP_TREE_MATCH});
            String[] excludePatterns = normalize(fs.mergePatterns(project).getExcludePatterns(project), new String[0]);
            if (useDefaultExcludes) {
                excludePatterns = Stream.concat(
                                Arrays.stream(excludePatterns),
                                Arrays.stream(normalize(DirectoryScanner.getDefaultExcludes(), new String[0])))
                        .toArray(String[]::new);
            }
            // sorted: stable output, and the scanner keeps its links in a set
            Set<String> candidates = new TreeSet<>(Arrays.asList(ds.getNotFollowedSymlinks()));
            Map<Path, Set<String>> listings = new HashMap<>();
            for (String pattern : includePatterns) {
                String literal = literalPrefix(pattern);
                if (literal == null) {
                    continue;
                }
                // only "." segments are dropped: ".." could skip a symlink and change what the path denotes
                Path relative = Path.of(literal).normalize();
                if (existsWithExactCase(base, relative, listings)) {
                    candidates.add(base.resolve(relative).toString());
                }
            }
            for (String candidate : candidates) {
                Path link = Path.of(candidate);
                if (!isSymlinkBelow(base, link)) {
                    continue;
                }
                String relative = base.relativize(link).toString();
                if (matchesAny(includePatterns, relative) && !matchesAny(excludePatterns, relative)) {
                    scanSingle(link.toFile(), relative, visitor);
                }
            }
        }

        /**
         * Whether the path is a symlink strictly inside the base directory, reached without going through another
         * symlink (or NTFS junction).
         */
        private static boolean isSymlinkBelow(Path base, Path link) {
            if (!link.startsWith(base) || link.equals(base)) {
                return false;
            }
            for (Path parent = link.getParent(); parent != null && !parent.equals(base); parent = parent.getParent()) {
                if (Util.isSymlink(parent)) {
                    return false;
                }
            }
            return Files.isSymbolicLink(link);
        }

        private static boolean matchesAny(String[] patterns, String relative) {
            return Arrays.stream(patterns).anyMatch(pattern -> SelectorUtils.matchPath(pattern, relative));
        }

        private static boolean hasParentSegment(String pattern) {
            for (Path element : Path.of(pattern)) {
                if ("..".equals(element.toString())) {
                    return true;
                }
            }
            return false;
        }

        private static boolean hasWildcards(String pattern) {
            return pattern.indexOf('*') >= 0 || pattern.indexOf('?') >= 0;
        }

        /**
         * The path an include looks up literally: the pattern itself when it has no wildcard, or the part before a
         * trailing {@code /**} components, which also match that path alone. {@code null} when there is none, or when it has
         * a {@code ..} segment.
         */
        private static String literalPrefix(String pattern) {
            String deepSuffix = File.separator + SelectorUtils.DEEP_TREE_MATCH;
            String literal = pattern;
            while (literal.endsWith(deepSuffix)) {
                literal = literal.substring(0, literal.length() - deepSuffix.length());
            }
            return literal.isEmpty() || hasWildcards(literal) || hasParentSegment(literal) ? null : literal;
        }

        /**
         * Whether each name of the relative path is spelled exactly like a directory entry, like Ant's own lookup, since
         * a case-insensitive filesystem would accept another spelling. Does not go through symlinks.
         */
        private static boolean existsWithExactCase(Path base, Path relative, Map<Path, Set<String>> listings) {
            Path current = base;
            for (Path name : relative) {
                if (!listings.computeIfAbsent(current, Glob::entries).contains(name.toString())) {
                    return false;
                }
                current = current.resolve(name);
            }
            return true;
        }

        /** The names in the directory, none when it is a symlink or cannot be read. Listed once per scan. */
        private static Set<String> entries(Path directory) {
            String[] names = Util.isSymlink(directory) ? null : directory.toFile().list();
            return names == null ? Set.of() : new HashSet<>(Arrays.asList(names));
        }

        /** The patterns normalized like Ant's {@code DirectoryScanner} does, or the fallback when there are none. */
        private static String[] normalize(String[] patterns, String[] fallback) {
            if (patterns == null || patterns.length == 0) {
                return fallback;
            }
            return Arrays.stream(patterns)
                    .map(pattern -> pattern.replace('/', File.separatorChar).replace('\\', File.separatorChar))
                    .map(pattern -> pattern.endsWith(File.separator) ? pattern + SelectorUtils.DEEP_TREE_MATCH : pattern)
                    .toArray(String[]::new);
        }

        private static final long serialVersionUID = 1L;
    }

    private static final long serialVersionUID = 1L;
}
