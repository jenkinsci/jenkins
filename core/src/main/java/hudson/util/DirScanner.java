package hudson.util;

import static hudson.Util.fixEmpty;

import hudson.FilePath;
import hudson.Util;
import java.io.File;
import java.io.FileFilter;
import java.io.IOException;
import java.io.Serializable;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.util.Arrays;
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
            if (fixEmpty(includes) == null && excludes == null && !reportsSymlinks()) {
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

        /** Whether symlinks are not followed and their reporting was requested. */
        private boolean reportsSymlinks() {
            return FilePath.isNoFollowLink(openOptions) && Arrays.asList(openOptions).contains(GlobOption.REPORT_SYMLINKS);
        }

        private boolean reportsSymlinks(FileVisitor visitor) {
            return reportsSymlinks() && visitor.understandsSymlink();
        }

        /**
         * Reports the symlinks that Ant did not follow. Ant already applies the excludes (default ones included) to
         * them, but also lists links to directories that merely could hold an included file, so the includes are
         * checked against the link itself.
         */
        private void scanNotFollowedSymlinks(File dir, FileSet fs, DirectoryScanner ds, FileVisitor visitor)
                throws IOException {
            Path base = dir.getAbsoluteFile().toPath();
            String[] includePatterns = includePatterns(fs);
            String[] links = ds.getNotFollowedSymlinks();
            Arrays.sort(links); // stable output, the scanner keeps them in a set
            for (String link : links) {
                Path linkPath = Path.of(link);
                if (linkPath.equals(base)) {
                    continue; // the scan root itself is a symlink: there is nothing to report relative to it
                }
                String relative = base.relativize(linkPath).toString();
                if (Arrays.stream(includePatterns).anyMatch(pattern -> SelectorUtils.matchPath(pattern, relative))) {
                    scanSingle(linkPath.toFile(), relative, visitor);
                }
            }
        }

        /** The include patterns of the file set, normalized like Ant's {@code DirectoryScanner} does. */
        private static String[] includePatterns(FileSet fs) {
            String[] patterns = fs.mergePatterns(fs.getProject()).getIncludePatterns(fs.getProject());
            if (patterns == null || patterns.length == 0) {
                return new String[] {SelectorUtils.DEEP_TREE_MATCH};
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
