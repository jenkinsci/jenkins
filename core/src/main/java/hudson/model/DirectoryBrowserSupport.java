/*
 * The MIT License
 *
 * Copyright (c) 2004-2010, Sun Microsystems, Inc., Kohsuke Kawaguchi, Erik Ramfelt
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

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import hudson.FilePath;
import hudson.PluginWrapper;
import hudson.Util;
import io.jenkins.servlet.ServletExceptionWrapper;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletResponse;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PushbackInputStream;
import java.io.Serializable;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collection;
import java.util.Comparator;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringTokenizer;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import jenkins.agents.ControllerToAgentCallable;
import jenkins.model.Jenkins;
import jenkins.security.ResourceDomainConfiguration;
import jenkins.security.ResourceDomainRootAction;
import jenkins.security.csp.CspHeader;
import jenkins.util.FileIconProvider;
import jenkins.util.FileRenderer;
import jenkins.util.SystemProperties;
import jenkins.util.VirtualFile;
import net.sf.json.JSONArray;
import net.sf.json.JSONObject;
import org.apache.commons.io.input.BoundedInputStream;
import org.jenkins.ui.symbol.Symbol;
import org.jenkins.ui.symbol.SymbolRequest;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.HttpResponse;
import org.kohsuke.stapler.StaplerRequest;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse;
import org.kohsuke.stapler.StaplerResponse2;

/**
 * Has convenience methods to serve file system.
 *
 * <p>
 * This object can be used in a mix-in style to provide a directory browsing capability
 * to a {@link ModelObject}.
 *
 * @author Kohsuke Kawaguchi
 */
public final class DirectoryBrowserSupport implements HttpResponse {
    // escape hatch for SECURITY-904 to keep legacy behavior
    @SuppressFBWarnings(value = "MS_SHOULD_BE_FINAL", justification = "Accessible via System Groovy Scripts")
    public static boolean ALLOW_SYMLINK_ESCAPE = SystemProperties.getBoolean(DirectoryBrowserSupport.class.getName() + ".allowSymlinkEscape");

    @SuppressFBWarnings(value = "MS_SHOULD_BE_FINAL", justification = "Accessible via System Groovy Scripts")
    public static boolean ALLOW_TMP_DISPLAY = SystemProperties.getBoolean(DirectoryBrowserSupport.class.getName() + ".allowTmpEscape");

    private static final Pattern TMPDIR_PATTERN = Pattern.compile(".+@tmp/.*");

    public final ModelObject owner;

    public final String title;

    private final VirtualFile base;
    private final String icon;
    private final boolean serveDirIndex;
    private String indexFileName = "index.html";
    private Object explorer;

    private static final String TREE = "*tree*";

    private static final String DOWNLOAD = "*download*";

    /**
     * The most files and folders that {@code *tree*} lists at once.
     */
    @Restricted(NoExternalUse.class)
    @SuppressFBWarnings(value = "MS_SHOULD_BE_FINAL", justification = "Accessible via System Groovy Scripts")
    public static int TREE_LIMIT = SystemProperties.getInteger(DirectoryBrowserSupport.class.getName() + ".treeLimit", 10_000);

    @Restricted(NoExternalUse.class)
    public static final String CSP_PROPERTY_NAME = DirectoryBrowserSupport.class.getName() + ".CSP";

    /**
     * Keeps track of whether this has been registered from use via {@link ResourceDomainRootAction}.
     */
    private ResourceDomainRootAction.Token resourceToken;

    /**
     * @deprecated as of 1.297
     *      Use {@link #DirectoryBrowserSupport(ModelObject, FilePath, String, String, boolean)}
     */
    @Deprecated
    public DirectoryBrowserSupport(ModelObject owner, String title) {
        this(owner, (VirtualFile) null, title, null, false);
    }

    /**
     * @param owner
     *      The parent model object under which the directory browsing is added.
     * @param base
     *      The root of the directory that's bound to URL.
     * @param title
     *      Used in the HTML caption.
     * @param icon
     *      The icon file name, like "folder.gif"
     * @param serveDirIndex
     *      True to generate the directory index.
     *      False to serve "index.html"
     */
    public DirectoryBrowserSupport(ModelObject owner, FilePath base, String title, String icon, boolean serveDirIndex) {
        this(owner, base.toVirtualFile(), title, icon, serveDirIndex);
    }

    /**
     * @param owner
     *      The parent model object under which the directory browsing is added.
     * @param base
     *      The root of the directory that's bound to URL.
     * @param title
     *      Used in the HTML caption.
     * @param icon
     *      The icon file name, like "folder.gif"
     * @param serveDirIndex
     *      True to generate the directory index.
     *      False to serve "index.html"
     * @since 1.532
     */
    public DirectoryBrowserSupport(ModelObject owner, VirtualFile base, String title, String icon, boolean serveDirIndex) {
        this.owner = owner;
        this.base = base;
        this.title = title;
        this.icon = icon;
        this.serveDirIndex = serveDirIndex;
    }

    @Override
    public void generateResponse(StaplerRequest2 req, StaplerResponse2 rsp, Object node) throws IOException, ServletException {
        if (!ResourceDomainConfiguration.isResourceRequest(req) && ResourceDomainConfiguration.isResourceDomainConfigured()) {
            resourceToken = ResourceDomainRootAction.get().getToken(this, req);
        }

        try {
            serveFile(req, rsp, base, icon, serveDirIndex);
        } catch (InterruptedException e) {
            throw new IOException("interrupted", e);
        }
    }

    /**
     * If the directory is requested but the directory listing is disabled, a file of this name
     * is served. By default it's "index.html".
     * @since 1.312
     */
    public void setIndexFileName(String fileName) {
        this.indexFileName = fileName;
    }

    /**
     * Shows folders with a page of the given object instead of the directory listing.
     *
     * <p>A request for a folder, that is the root or a URL ending with {@code /}, with no pattern in it,
     * is answered with the {@code index.jelly} view of the given object, with the folder's path
     * in the {@code path} request attribute, without reading the directory.
     * The page lists the folder by requesting {@code <folder>/*tree*}, which answers the files and folders
     * under it as JSON: all of them up to {@link #TREE_LIMIT}, or only its children with {@code ?recursive=false}.
     * Neither applies to requests served from the resource root URL.
     *
     * @param explorer the object with the page, or {@code null} for the directory listing
     */
    @Restricted(NoExternalUse.class)
    public void setExplorer(Object explorer) {
        this.explorer = explorer;
    }

    /**
     * Serves a file from the file system (Maps the URL to a directory in a file system.)
     *
     * @param icon
     *      The icon file name, like "folder-open.gif"
     * @param serveDirIndex
     *      True to generate the directory index.
     *      False to serve "index.html"
     * @deprecated as of 1.297
     *      Instead of calling this method explicitly, just return the {@link DirectoryBrowserSupport} object
     *      from the {@code doXYZ} method and let Stapler generate a response for you.
     */
    @Deprecated
    public void serveFile(StaplerRequest req, StaplerResponse rsp, FilePath root, String icon, boolean serveDirIndex) throws IOException, javax.servlet.ServletException, InterruptedException {
        try {
            serveFile(StaplerRequest.toStaplerRequest2(req), StaplerResponse.toStaplerResponse2(rsp), root.toVirtualFile(), icon, serveDirIndex);
        } catch (ServletException e) {
            throw ServletExceptionWrapper.fromJakartaServletException(e);
        }
    }

    private void serveFile(StaplerRequest2 req, StaplerResponse2 rsp, VirtualFile root, String icon, boolean serveDirIndex) throws IOException, ServletException, InterruptedException {
        String path = getPath(req);
        String slashedPath = path.replace('\\', '/');
        if (slashedPath.contains("/../") || slashedPath.endsWith("/..")) {
            // don't serve anything other than files in the artifacts dir
            rsp.sendError(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }

        // split the path to the base directory portion "abc/def/ghi" which doesn't include any wildcard,
        // and the GLOB portion "**/*.xml" (the rest)
        StringBuilder _base = new StringBuilder();
        StringBuilder _rest = new StringBuilder();
        int restSize = -1; // number of ".." needed to go back to the 'base' level.
        boolean zip = false;  // if we are asked to serve a zip file bundle
        boolean plain = false; // if asked to serve a plain text directory listing
        boolean tree = false; // if the explorer asks for a listing
        boolean explorable = explorer != null && !ResourceDomainConfiguration.isResourceRequest(req);
        if (explorable && req.getRequestURI().endsWith("/")
                && !asksForAction(path)) {
            // a folder of the explorer, whose page is rendered without reading the files, so without telling
            // whether a * or ? in its path is part of a name or a pattern: patterns are served without the slash
            req.setAttribute("path", Arrays.stream(path.split("/")).filter(s -> !s.isEmpty()).collect(Collectors.joining("/")));
            req.getView(explorer, "index.jelly").forward(req, rsp);
            return;
        }
        {
            boolean inBase = true;
            StringTokenizer pathTokens = new StringTokenizer(path, "/");
            while (pathTokens.hasMoreTokens()) {
                String pathElement = pathTokens.nextToken();
                if (explorable && pathElement.equals(TREE) && !pathTokens.hasMoreTokens() && !req.getRequestURI().endsWith("/")) {
                    // reserved even when an artifact has that name, so that the explorer can always list;
                    // with a slash, it is a folder of the explorer
                    tree = true;
                    break;
                }
                // Treat * and ? as wildcard unless they match a literal filename
                if ((pathElement.contains("?") || pathElement.contains("*"))
                        && inBase && !root.child((!_base.isEmpty() ? _base + "/" : "") + pathElement).exists())
                    inBase = false;
                if (pathElement.equals("*zip*")) {
                    // the expected syntax is foo/bar/*zip*/bar.zip
                    // the last 'bar.zip' portion is to causes browses to set a good default file name.
                    // so the 'rest' portion ends here.
                    zip = true;
                    break;
                }
                if (pathElement.equals("*plain*")) {
                    plain = true;
                    break;
                }

                StringBuilder sb = inBase ? _base : _rest;
                if (!sb.isEmpty())   sb.append('/');
                sb.append(pathElement);
                if (!inBase)
                    restSize++;
            }
        }
        restSize = Math.max(restSize, 0);
        String base = _base.toString();
        String rest = _rest.toString();

        boolean explore = explorable && !zip && !plain;
        if (explore && !tree && rest.isEmpty() && (base.isEmpty() || req.getRequestURI().endsWith("/"))) {
            if (!req.getRequestURI().endsWith("/")) {
                // relative links on the page are resolved against the folder
                StringBuffer url = req.getRequestURL().append('/');
                if (req.getQueryString() != null) {
                    url.append('?').append(req.getQueryString());
                }
                rsp.sendRedirect2(url.toString());
                return;
            }
            req.setAttribute("path", base);
            req.getView(explorer, "index.jelly").forward(req, rsp);
            return;
        }

        // this is the base file/directory
        VirtualFile baseFile;
        if (base.isEmpty()) {
            baseFile = root;
        } else {
            boolean isAbsolute = root.run(new IsAbsolute(base));
            if (isAbsolute) {
                LOGGER.info(() -> "SECURITY-2481 The path provided in the URL (" + base + ") is absolute and thus is refused.");
                rsp.sendError(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            baseFile = root.child(base);
        }

        if (baseFile.hasSymlink(getOpenOptions()) || hasTmpDir(baseFile, base, getOpenOptions())) {
            rsp.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        if (tree && rest.isEmpty()) {
            serveTree(req, rsp, baseFile, base.isEmpty());
            return;
        }
        if (baseFile.isDirectory()) {
            if (zip) {
                rsp.setContentType("application/zip");
                String includes, prefix;
                if (rest == null || rest.isBlank()) {
                    includes = "**";
                    // JENKINS-19947, JENKINS-61473: traditional behavior is to prepend the directory name
                    prefix = baseFile.getName();
                } else {
                    includes = rest;
                    prefix = "";
                }
                baseFile.zip(rsp.getOutputStream(), includes, null, true, prefix, getOpenOptions());
                return;
            }
            if (plain) {
                rsp.setContentType("text/plain;charset=UTF-8");
                try (OutputStream os = rsp.getOutputStream()) {
                    for (VirtualFile kid : baseFile.list(getOpenOptions())) {
                        os.write(kid.getName().getBytes(StandardCharsets.UTF_8));
                        if (kid.isDirectory()) {
                            os.write('/');
                        }
                        os.write('\n');
                    }
                    os.flush();
                }
                return;
            }

            if (rest.isEmpty()) {
                // if the target page to be displayed is a directory and the path doesn't end with '/', redirect
                StringBuffer reqUrl = req.getRequestURL();
                if (reqUrl.charAt(reqUrl.length() - 1) != '/') {
                    reqUrl.append('/');
                    if (req.getQueryString() != null) {
                        // such as the explorer's search
                        reqUrl.append('?').append(req.getQueryString());
                    }
                    rsp.sendRedirect2(reqUrl.toString());
                    return;
                }
            }

            List<List<Path>> glob = null;
            boolean patternUsed = !rest.isEmpty();
            boolean containsSymlink = false;
            boolean containsTmpDir = false;
                if (patternUsed) {
                // the rest is Ant glob pattern
                glob = patternScan(baseFile, rest, createBackRef(restSize));
            } else
            if (serveDirIndex) {
                // serve directory index
                var result = baseFile.run(new BuildChildPaths(baseFile, req.getLocale(), getOpenOptions()));
                glob = toEncodedPaths(result.entries);
                containsSymlink = result.containsSymLink;
                containsTmpDir = result.containsTmpDir;
            }

            if (glob != null) {
                // serve glob
                req.setAttribute("it", this);
                List<Path> parentPaths = buildParentPath(base, restSize);
                req.setAttribute("parentPath", parentPaths);
                req.setAttribute("backPath", createBackRef(restSize));
                req.setAttribute("topPath", createBackRef(parentPaths.size() + restSize));
                req.setAttribute("files", glob);
                req.setAttribute("icon", icon);
                req.setAttribute("path", path);
                req.setAttribute("pattern", rest);
                req.setAttribute("dir", baseFile);
                req.setAttribute("showSymlinkWarning", containsSymlink);
                req.setAttribute("showTmpDirWarning", containsTmpDir);
                if (ResourceDomainConfiguration.isResourceRequest(req)) {
                    req.getView(this, "plaindir.jelly").forward(req, rsp);
                } else {
                    req.getView(this, "dir.jelly").forward(req, rsp);
                }
                return;
            }

            // convert a directory service request to a single file service request by serving
            // 'index.html'
            baseFile = baseFile.child(indexFileName);
        }

        //serve a single file
        if (!baseFile.exists()) {
            rsp.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }

        boolean view = rest.equals("*view*");
        boolean download = rest.equals(DOWNLOAD);

        if (rest.equals("*fingerprint*")) {
            try (InputStream fingerprintInput = baseFile.open()) {
                rsp.forward(Jenkins.get().getFingerprint(Util.getDigestOf(fingerprintInput)), "/", req);
            }
            return;
        }

        if (rest.equals(RENDER)) {
            FileRenderer renderer = FileRenderer.of(baseFile.getName());
            if (renderer == null) {
                rsp.sendError(HttpServletResponse.SC_NOT_FOUND);
            } else if (resourceToken != null) {
                // untrusted content, like the file itself
                rsp.sendRedirect(302, ResourceDomainRootAction.get().getRedirectUrl(resourceToken, req.getRestOfPath()));
            } else if (baseFile.length() > RENDER_LIMIT) {
                // rendered on the controller, so only files that are small enough
                rsp.sendError(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
            } else {
                // opened like a file that is served, so links are followed only as the options allow
                InputStream opened;
                try {
                    opened = baseFile.open(getOpenOptions());
                } catch (IOException ioe) {
                    rsp.sendError(HttpServletResponse.SC_NOT_FOUND);
                    return;
                }
                // never more than the limit, whatever the file grew to
                try (InputStream in = BoundedInputStream.builder().setInputStream(opened).setMaxCount(RENDER_LIMIT).get()) {
                    setFileCsp(req, rsp);
                    renderer.render(baseFile.getName(), in, req, rsp);
                }
            }
            return;
        }

        URL external = baseFile.toExternalURL();
        if (external != null) {
            // or this URL could be emitted directly from dir.jelly
            // though we would prefer to delay toExternalURL calls unless and until needed
            rsp.sendRedirect2(external.toExternalForm());
            return;
        }

        long lastModified = baseFile.lastModified();
        long length = baseFile.length();

        if (LOGGER.isLoggable(Level.FINE))
            LOGGER.fine("Serving " + baseFile + " with lastModified=" + lastModified + ", length=" + length);

        if (download) {
            if (resourceToken != null) {
                rsp.sendRedirect(302, ResourceDomainRootAction.get().getRedirectUrl(resourceToken, req.getRestOfPath()));
                return;
            }
            InputStream in;
            try {
                in = baseFile.open(getOpenOptions());
            } catch (IOException ioe) {
                rsp.sendError(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            // saved, never shown, whichever origin serves it
            rsp.setHeader("Content-Disposition", attachment(baseFile.getName()));
            rsp.serveFile(req, in, lastModified, -1, length, "mime-type:application/octet-stream");
            return;
        }

        if (view) {
            if (isBinaryType(baseFile.getName())) {
                // shown as text it would be unreadable, so serve the file itself: the URL without its *view* segment,
                // however that segment is encoded
                Matcher suffix = LAST_SEGMENT.matcher(req.getRequestURL());
                if (suffix.find()) {
                    rsp.sendRedirect2(suffix.replaceFirst(""));
                } else {
                    rsp.sendError(HttpServletResponse.SC_UNSUPPORTED_MEDIA_TYPE);
                }
                return;
            }

            InputStream in;
            try {
                in = baseFile.open(getOpenOptions());
            } catch (IOException ioe) {
                rsp.sendError(HttpServletResponse.SC_NOT_FOUND);
                return;
            }

            PushbackInputStream head = new PushbackInputStream(in, SNIFF_BYTES);
            boolean binary;
            try {
                binary = isBinaryContent(head);
            } catch (IOException | RuntimeException e) {
                head.close();
                throw e;
            }
            in = head;
            if (binary) {
                // content of a type the name doesn't tell, which could be anything: downloaded, never shown
                rsp.setHeader("Content-Disposition", attachment(baseFile.getName()));
                rsp.serveFile(req, in, lastModified, -1, length, "mime-type:application/octet-stream");
                return;
            }

            rsp.setHeader("Content-Disposition", "inline; filename=" + baseFile.getName());

            // pseudo file name to let the Stapler set text/plain; ensure charset for non-ASCII text
            rsp.serveFile(req, in, lastModified, -1, length, "mime-type:text/plain;charset=UTF-8");
        } else {
            if (resourceToken != null) {
                // redirect to second domain
                rsp.sendRedirect(302, ResourceDomainRootAction.get().getRedirectUrl(resourceToken, req.getRestOfPath()));
            } else {
                setFileCsp(req, rsp);
                InputStream in;
                try {
                    in = baseFile.open(getOpenOptions());
                } catch (IOException ioe) {
                    rsp.sendError(HttpServletResponse.SC_NOT_FOUND);
                    return;
                }
                String fileName = baseFile.getName();
                String mimeType = Jenkins.get().getServletContext().getMimeType(fileName);
                if (mimeType != null && mimeType.startsWith("text/")) {
                    // include charset=UTF-8 for text files to prevent browser encoding guessing
                    rsp.serveFile(req, in, lastModified, -1, length, "mime-type:" + mimeType + ";charset=UTF-8");
                } else {
                    rsp.serveFile(req, in, lastModified, -1, length, fileName);
                }
            }
        }
    }

    private record IsAbsolute(String fragment) implements ControllerToAgentCallable<Boolean, IOException> {
        @Override
        public Boolean call() throws IOException {
            return new File(fragment).isAbsolute();
        }
    }

    private boolean hasTmpDir(VirtualFile baseFile, String base, OpenOption[] openOptions) {
        if (FilePath.isTmpDir(baseFile.getName(), openOptions)) {
            return true;
        }
        return FilePath.isIgnoreTmpDirs(openOptions) && TMPDIR_PATTERN.matcher(base).matches();
    }

    private static final String RENDER = "*render*";

    /**
     * The largest file that plugins render, in bytes. Rendering reads the file on the controller.
     */
    @Restricted(NoExternalUse.class)
    @SuppressFBWarnings(value = "MS_SHOULD_BE_FINAL", justification = "Accessible via System Groovy Scripts")
    public static long RENDER_LIMIT = SystemProperties.getLong(DirectoryBrowserSupport.class.getName() + ".renderLimit", 1024L * 1024);

    /**
     * Sets the Content-Security-Policy for files, which are untrusted, when they are served from the main domain.
     */
    private static void setFileCsp(StaplerRequest2 req, StaplerResponse2 rsp) {
        if (!ResourceDomainConfiguration.isResourceRequest(req)) {
            // If we're serving this from the main domain, set CSP headers. These override the default CSP headers.
            String csp = SystemProperties.getString(CSP_PROPERTY_NAME, DEFAULT_CSP_VALUE);
            if (!csp.trim().isEmpty()) {
                // allow users to prevent sending this header by setting empty system property
                rsp.setHeader(CspHeader.ContentSecurityPolicy.getHeaderName(), csp);
            } else {
                // Clear the header value if configured by the user.
                rsp.setHeader(CspHeader.ContentSecurityPolicy.getHeaderName(), null);
            }
        }
    }

    private static final int SNIFF_BYTES = 8000;

    private static final Pattern LAST_SEGMENT = Pattern.compile("/[^/]+/?$");

    private static final Set<String> TEXT_APPLICATION_TYPES = Set.of(
            "application/json", "application/xml", "application/javascript", "application/x-javascript",
            "application/ecmascript", "application/x-sh", "application/x-csh", "application/yaml",
            "application/x-yaml", "application/toml", "application/sql", "application/x-tex", "application/x-latex",
            "application/xml-dtd", "application/rtf", "application/x-tcl");

    /**
     * Whether the servlet container knows the file's type by its name, and the type isn't text.
     * Files of unknown types aren't binary by this test.
     */
    @Restricted(NoExternalUse.class)
    public static boolean isBinaryType(String fileName) {
        String type = Jenkins.get().getServletContext().getMimeType(fileName);
        if (type == null) {
            return false;
        }
        type = type.toLowerCase(Locale.ROOT);
        return !(type.startsWith("text/") || type.endsWith("+xml") || type.endsWith("+json") || TEXT_APPLICATION_TYPES.contains(type));
    }

    private static boolean isImageType(String fileName) {
        String type = Jenkins.get().getServletContext().getMimeType(fileName);
        return type != null && type.toLowerCase(Locale.ROOT).startsWith("image/");
    }

    /**
     * Actions that the last segment of a path asks for, such as {@code *view*}.
     */
    private static final Set<String> FILE_ACTIONS = Set.of("*view*", "*fingerprint*", DOWNLOAD, RENDER);

    /**
     * Whether a path asks for something other than a file or folder: a zip or plain listing from any segment,
     * as the parser reads them, or another action from its last.
     */
    private static boolean asksForAction(String path) {
        List<String> segments = Arrays.stream(path.split("/")).filter(s -> !s.isEmpty()).toList();
        return segments.contains("*zip*") || segments.contains("*plain*")
                || !segments.isEmpty() && FILE_ACTIONS.contains(segments.get(segments.size() - 1));
    }

    /**
     * A {@code Content-Disposition} header that downloads a file under its own name, whatever characters it has.
     */
    static String attachment(String fileName) {
        StringBuilder ascii = new StringBuilder();
        for (char c : fileName.toCharArray()) {
            // the plain name for old clients: printable ASCII without the quote and backslash
            ascii.append(c < 0x20 || c > 0x7e || c == '"' || c == '\\' ? '_' : c);
        }
        String encoded = URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20").replace("*", "%2A");
        return "attachment; filename=\"" + ascii + "\"; filename*=UTF-8''" + encoded;
    }

    /**
     * Whether the start of the content has a NUL byte, which text files don't, as git decides.
     * What was read is pushed back.
     */
    private static boolean isBinaryContent(PushbackInputStream in) throws IOException {
        byte[] buffer = new byte[SNIFF_BYTES];
        int read = in.readNBytes(buffer, 0, buffer.length);
        in.unread(buffer, 0, read);
        for (int i = 0; i < read; i++) {
            if (buffer[i] == 0) {
                return true;
            }
        }
        return false;
    }

    private static void serveTree(StaplerRequest2 req, StaplerResponse2 rsp, VirtualFile dir, boolean root) throws IOException {
        boolean recursive = !"false".equals(req.getParameter("recursive"));
        // a folder's own children are listed in full, as the classic listing does
        int limit = recursive ? TREE_LIMIT : Integer.MAX_VALUE;
        Tree tree;
        if (dir.isDirectory()) {
            tree = dir.run(new ListTree(dir, recursive, limit, getOpenOptions()));
        } else if (root) {
            // stores may have no folder for a build without artifacts
            tree = new Tree(List.of(), false);
        } else {
            rsp.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        JSONArray entries = new JSONArray();
        boolean truncated = tree.truncated();
        // the explorer lists a truncated tree again folder by folder, so its icons would go unused
        boolean withIcons = !(recursive && tree.truncated());
        Map<String, String> icons = new HashMap<>();
        for (TreeEntry entry : tree.entries()) {
            // the listing may come from an agent or a storage plugin: only plain relative paths, and no more than asked for
            if (!isRelativePath(entry.path())) {
                continue;
            }
            if (entries.size() >= limit) {
                truncated = true;
                break;
            }
            JSONObject json = new JSONObject();
            json.put("path", entry.path());
            if (entry.folder()) {
                json.put("folder", true);
            } else {
                json.put("size", entry.size());
                json.put("modified", entry.lastModified());
                String name = entry.path().substring(entry.path().lastIndexOf('/') + 1);
                if (isImageType(name)) {
                    json.put("image", true);
                }
                if (isBinaryType(name)) {
                    json.put("binary", true);
                }
                if (entry.size() <= RENDER_LIMIT && FileRenderer.of(name) != null) {
                    json.put("render", true);
                }
                String icon = withIcons ? FileIconProvider.iconFor(name) : null;
                // a symbol that isn't there is left out, so the file gets the generic icon
                if (icon != null && !icons.computeIfAbsent(icon, DirectoryBrowserSupport::symbol).isEmpty()) {
                    json.put("icon", icon);
                }
            }
            entries.add(json);
        }
        JSONObject json = new JSONObject();
        json.put("recursive", recursive);
        json.put("truncated", truncated);
        json.put("limit", TREE_LIMIT);
        json.put("entries", entries);
        // each icon once, however many files use it
        icons.values().removeIf(String::isEmpty);
        json.put("icons", icons);
        rsp.setHeader("Cache-Control", "no-cache, private");
        rsp.setContentType("application/json;charset=UTF-8");
        try (OutputStream out = rsp.getCompressedOutputStream(req)) {
            out.write(json.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    @Restricted(NoExternalUse.class)
    static boolean isRelativePath(String path) {
        if (path == null || path.isEmpty() || path.indexOf('\\') >= 0) {
            return false;
        }
        for (String segment : path.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                return false;
            }
        }
        return true;
    }

    /**
     * The markup of a symbol, or an empty string when there is no such symbol. Only symbols that exist are looked up
     * with {@link Symbol}, which caches every name it is asked for.
     */
    private static String symbol(String icon) {
        try {
            SymbolRequest request = new SymbolRequest.Builder().withRaw(icon).build();
            String plugin = request.getPluginName();
            ClassLoader loader;
            if (plugin == null || plugin.isBlank() || plugin.equals("core")) {
                // the namespace of Jenkins’ own symbols, as Symbol reads it
                loader = Symbol.class.getClassLoader();
            } else {
                PluginWrapper wrapper = Jenkins.get().getPluginManager().getPlugin(plugin);
                loader = wrapper == null ? null : wrapper.classLoader;
            }
            if (loader == null || loader.getResource("images/symbols/" + request.getName() + ".svg") == null) {
                LOGGER.fine(() -> "No symbol " + icon);
                return "";
            }
            return Symbol.get(request);
        } catch (RuntimeException x) {
            LOGGER.log(Level.WARNING, "Could not load the icon " + icon, x);
            return "";
        }
    }

    private record TreeEntry(String path, boolean folder, long size, long lastModified) implements Serializable {}

    private record Tree(List<TreeEntry> entries, boolean truncated) implements Serializable {}

    /**
     * Lists a folder in one call, so that {@link VirtualFile#run} implementations can read remote storage in bulk.
     */
    private record ListTree(VirtualFile dir, boolean recursive, int limit, OpenOption[] openOptions) implements ControllerToAgentCallable<Tree, IOException> {
        @Override
        public Tree call() throws IOException {
            List<TreeEntry> entries = new ArrayList<>();
            boolean truncated = list(dir, "", entries);
            return new Tree(entries, truncated);
        }

        /**
         * @return whether the limit was reached before everything was listed
         */
        private boolean list(VirtualFile folder, String prefix, List<TreeEntry> entries) throws IOException {
            VirtualFile[] kids = folder.list(openOptions);
            Arrays.sort(kids, Comparator.comparing(VirtualFile::getName));
            List<VirtualFile> folders = new ArrayList<>();
            for (VirtualFile kid : kids) {
                if (entries.size() >= limit) {
                    return true;
                }
                String path = prefix + kid.getName();
                if (kid.isDirectory()) {
                    entries.add(new TreeEntry(path, true, 0, 0));
                    folders.add(kid);
                } else {
                    entries.add(new TreeEntry(path, false, kid.length(), kid.lastModified()));
                }
            }
            if (recursive) {
                for (VirtualFile sub : folders) {
                    if (list(sub, prefix + sub.getName() + "/", entries)) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    private String getPath(StaplerRequest2 req) {
        String path = req.getRestOfPath();
        if (path.isEmpty())
            path = "/";
        return path;
    }

    /**
     * Builds a list of {@link Path} that represents ancestors
     * from a string like "/foo/bar/zot".
     */
    private List<Path> buildParentPath(String pathList, int restSize) {
        List<Path> r = new ArrayList<>();
        StringTokenizer tokens = new StringTokenizer(pathList, "/");
        int total = tokens.countTokens();
        int current = 1;
        while (tokens.hasMoreTokens()) {
            String token = tokens.nextToken();
            r.add(new Path(createBackRef(total - current + restSize), token, true, 0, true, 0));
            current++;
        }
        return r;
    }

    private static String createBackRef(int times) {
        if (times == 0)    return "./";
        return "../".repeat(times);
    }

    /**
     * Represents information about one file or folder.
     * @param href Relative URL to this path from the current page.
     * @param title Name of this path. Just the file name portion.
     * @param size File size, or null if this is not a file.
     * @param isReadable If the current user can read the file.
     * @param lastModified For a file, the last modified timestamp.
     */
    public record Path(String href, String title, boolean isFolder, long size, boolean isReadable, long lastModified) implements Serializable {

        // JavaBeans-style getters still perhaps used by dir.jelly etc.

        public boolean isFolder() {
            return isFolder;
        }

        public boolean isReadable() {
            return isReadable;
        }

        public String getHref() {
            return href;
        }

        public String getTitle() {
            return title;
        }

        public String getIconName() {
            if (isReadable)
                return isFolder ? "folder.svg" : "document.svg";
            else
                return isFolder ? "folder-delete.svg" : "document-delete.svg";
        }

        public String getIconClassName() {
            if (isReadable)
                return isFolder ? "icon-folder" : "icon-document";
            else
                return isFolder ? "icon-folder-delete" : "icon-document-delete";
        }

        public long getSize() {
            return size;
        }

        /**
         *
         * @return A long value representing the time the file was last modified, measured in milliseconds since
         * the epoch (00:00:00 GMT, January 1, 1970), or 0L if is not possible to obtain the times.
         * @since 2.127
         */
        public long getLastModified() {
            return lastModified;
        }

        /**
         *
         * @return A Calendar representing the time the file was last modified, it lastModified is 0L
         * it will return 00:00:00 GMT, January 1, 1970.
         * @since 2.127
         */
        @Restricted(NoExternalUse.class)
        public Calendar getLastModifiedAsCalendar() {
            final Calendar cal = new GregorianCalendar();
            cal.setTimeInMillis(lastModified);
            return cal;
        }

        public static Path createNotReadableVersionOf(Path that) {
            return new Path(that.href, that.title, that.isFolder, that.size, false, that.lastModified);
        }

    }

    private record FileComparator(Collator collator) implements Comparator<VirtualFile> {
        @Override
        public int compare(VirtualFile lhs, VirtualFile rhs) {
            // directories first, files next
            int r = dirRank(lhs) - dirRank(rhs);
            if (r != 0) return r;
            // otherwise alphabetical
            return this.collator.compare(lhs.getName(), rhs.getName());
        }

        private int dirRank(VirtualFile f) {
            try {
            if (f.isDirectory())     return 0;
            else                    return 1;
            } catch (IOException ex) {
                return 0;
            }
        }
    }

    private record ChildEntry(String name, boolean isFolder, long size, boolean isReadable, long lastModified) implements Serializable {}

    private record BuildChildPathsResult(List<List<ChildEntry>> entries, boolean containsSymLink, boolean containsTmpDir) implements Serializable {}

    private record BuildChildPaths(VirtualFile cur, Locale locale, OpenOption[] openOptions) implements ControllerToAgentCallable<BuildChildPathsResult, IOException> {
        @Override public BuildChildPathsResult call() throws IOException {
            return new BuildChildPathsResult(listChildEntries(cur, locale), cur.containsSymLinkChild(openOptions), cur.containsTmpDirChild(openOptions));
        }
    }

    private static List<List<ChildEntry>> listChildEntries(VirtualFile cur, Locale locale) throws IOException {
            List<List<ChildEntry>> r = new ArrayList<>();

            VirtualFile[] files = cur.list(getOpenOptions());
                Arrays.sort(files, new FileComparator(Collator.getInstance(locale)));

                for (VirtualFile f : files) {
                    ChildEntry entry = new ChildEntry(f.getName(), f.isDirectory(), f.length(), f.canRead(), f.lastModified());
                    if (!f.isDirectory()) {
                        r.add(List.of(entry));
                    } else {
                        // find all empty intermediate directory
                        List<ChildEntry> l = new ArrayList<>();
                        l.add(entry);
                        while (true) {
                            // files that don't start with '.' qualify for 'meaningful files', nor SCM related files
                            List<VirtualFile> sub = new ArrayList<>();
                            for (VirtualFile vf : f.list(getOpenOptions())) {
                                String name = vf.getName();
                                if (!name.startsWith(".") && !name.equals("CVS") && !name.equals(".svn")) {
                                    sub.add(vf);
                                }
                            }
                            if (sub.size() != 1 || !sub.getFirst().isDirectory())
                                break;
                            f = sub.getFirst();
                            l.add(new ChildEntry(f.getName(), true, f.length(), f.canRead(), f.lastModified()));
                        }
                        r.add(l);
                    }
                }

            return r;
    }

    private static List<List<Path>> toEncodedPaths(List<List<ChildEntry>> entries) {
        List<List<Path>> r = new ArrayList<>(entries.size());
        for (List<ChildEntry> entryChain : entries) {
            List<Path> l = new ArrayList<>(entryChain.size());
            StringBuilder href = new StringBuilder();
            boolean first = true;
            for (ChildEntry entry : entryChain) {
                if (!first) {
                    href.append('/');
                }
                href.append(Util.rawEncode(entry.name()));
                first = false;
                l.add(new Path(href.toString(), entry.name(), entry.isFolder(), entry.size(), entry.isReadable(), entry.lastModified()));
            }
            r.add(l);
        }
        return r;
    }

    /**
     * Runs ant GLOB against the current {@link FilePath} and returns matching
     * paths.
     * @param baseRef String like "../../../" that cancels the 'rest' portion. Can be "./"
     */
    private static List<List<Path>> patternScan(VirtualFile baseDir, String pattern, String baseRef) throws IOException {
            Collection<String> files = baseDir.list(pattern, null, /* TODO what is the user expectation? */true, getOpenOptions());

            if (!files.isEmpty()) {
                List<List<Path>> r = new ArrayList<>(files.size());
                for (String match : files) {
                    List<Path> file = buildPathList(baseDir, baseDir.child(match), baseRef);
                    r.add(file);
                }
                return r;
            }

            return null;
        }

        /**
         * Builds a path list from the current workspace directory down to the specified file path.
         */
        private static List<Path> buildPathList(VirtualFile baseDir, VirtualFile filePath, String baseRef) throws IOException {
            List<Path> pathList = new ArrayList<>();
            StringBuilder href = new StringBuilder(baseRef);

            buildPathList(baseDir, filePath, pathList, href);
            return pathList;
        }

        /**
         * Builds the path list and href recursively top-down.
         */
        private static void buildPathList(VirtualFile baseDir, VirtualFile filePath, List<Path> pathList, StringBuilder href) throws IOException {
            VirtualFile parent = filePath.getParent();
            if (!baseDir.equals(parent)) {
                buildPathList(baseDir, parent, pathList, href);
            }

            href.append(Util.rawEncode(filePath.getName()));
            if (filePath.isDirectory()) {
                href.append("/");
            }

            Path path = new Path(href.toString(), filePath.getName(), filePath.isDirectory(), filePath.length(), filePath.canRead(), filePath.lastModified());
            pathList.add(path);
        }

    private static OpenOption[] getOpenOptions() {
            List<OpenOption> options = new ArrayList<>();
            if (!ALLOW_SYMLINK_ESCAPE) {
                options.add(LinkOption.NOFOLLOW_LINKS);
            }
            if (!ALLOW_TMP_DISPLAY) {
                options.add(FilePath.DisplayOption.IGNORE_TMP_DIRS);
            }
        return options.toArray(new OpenOption[0]);
    }

    private static final Logger LOGGER = Logger.getLogger(DirectoryBrowserSupport.class.getName());

    @Restricted(NoExternalUse.class)
    public static final String DEFAULT_CSP_VALUE = "sandbox allow-same-origin; default-src 'none'; img-src 'self'; style-src 'self';";
}
