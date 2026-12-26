/*
 * The MIT License
 *
 * Copyright (c) 2026, Jenkins project contributors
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

package jenkins.util;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.ExtensionList;
import hudson.ExtensionPoint;
import hudson.model.DirectoryBrowserSupport;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.io.InputStream;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;

/**
 * Renders files of some types as web pages, such as Markdown or AsciiDoc documents, where files are browsed in the web UI.
 *
 * <p>A file is rendered at {@code <file>/*render*} under a {@link DirectoryBrowserSupport}, such as the artifacts of a build,
 * whose explorer shows the rendered page when the file is opened.
 * Files are often written by builds, so they are untrusted: the page is served as files themselves are,
 * from the resource root URL if one is set up, otherwise with the {@link DirectoryBrowserSupport#CSP_PROPERTY_NAME}
 * Content-Security-Policy, which by default runs no scripts and loads only images and stylesheets from Jenkins.
 * Implementations should still escape what they don't mean to render, and limit how much of a large file they read.
 *
 * <p>The explorer shows the page in a frame that takes the color scheme of the Jenkins theme.
 * A page that declares {@code <meta name="color-scheme" content="light dark">}, and styles itself with system colors
 * or {@code prefers-color-scheme}, follows the theme; any other page is shown on a light background.
 *
 * @since 2.596
 */
public abstract class FileRenderer implements ExtensionPoint {

    private static final Logger LOGGER = Logger.getLogger(FileRenderer.class.getName());

    private static final Set<String> FAILED = ConcurrentHashMap.newKeySet();

    /**
     * Whether this renders a file, decided without reading it.
     *
     * @param fileName the name of the file, without its folder, such as {@code README.md}
     * @param contentType the content type the servlet container gives for the name, or {@code null} if it doesn't know one
     * @return true to render the file
     */
    public abstract boolean isApplicable(@NonNull String fileName, @CheckForNull String contentType);

    /**
     * Writes the page for a file, a complete HTML document.
     *
     * @param fileName the name of the file, without its folder, such as {@code README.md}
     * @param content the content of the file, opened with the checks that apply when the file itself is served,
     *                such as not following links out of the folder; closed by the caller. Only files up to a
     *                limit, 1 MiB by default, are rendered, and the stream ends there.
     * @param req the request
     * @param rsp the response, whose Content-Security-Policy is already set
     */
    public abstract void render(@NonNull String fileName, @NonNull InputStream content, @NonNull StaplerRequest2 req,
            @NonNull StaplerResponse2 rsp) throws IOException, ServletException;

    /**
     * The first implementation that renders a file.
     *
     * @param fileName the name of the file, without its folder
     * @return the renderer, or {@code null} if none renders the file
     */
    public static @CheckForNull FileRenderer of(@NonNull String fileName) {
        ExtensionList<FileRenderer> renderers = ExtensionList.lookup(FileRenderer.class);
        if (renderers.isEmpty()) {
            return null;
        }
        String contentType = Jenkins.get().getServletContext().getMimeType(fileName);
        for (FileRenderer renderer : renderers) {
            try {
                if (renderer.isApplicable(fileName, contentType)) {
                    return renderer;
                }
            } catch (RuntimeException | LinkageError x) {
                // a listing asks for every file, so a broken renderer is reported once, named by its class
                String name = renderer.getClass().getName();
                Level level = FAILED.add(name) ? Level.WARNING : Level.FINE;
                LOGGER.log(level, name + " failed to say whether it renders " + fileName, x);
            }
        }
        return null;
    }
}
