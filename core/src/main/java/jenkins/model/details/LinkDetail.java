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

package jenkins.model.details;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Util;
import hudson.model.Actionable;
import hudson.model.Computer;
import hudson.model.Item;
import hudson.model.Label;
import hudson.model.Queue;
import hudson.model.Run;
import hudson.slaves.Cloud;
import java.net.URI;
import java.net.URISyntaxException;
import org.kohsuke.stapler.Stapler;
import org.kohsuke.stapler.StaplerRequest2;

/**
 * A {@link Detail} with an icon and a text that links somewhere, such as an external dashboard or a report of the
 * object it is shown for.
 *
 * <p>The link can be absolute ({@code https://sonar.example.com/…}), start with {@code /} to be relative to the
 * Jenkins root URL, or be relative to the URL of the object, such as {@code htmlreports/Coverage/} for a job,
 * like {@link hudson.model.Action#getUrlName()}. A relative link needs an object with a URL: an {@link Item}, a
 * {@link Run}, a {@link Computer}, a {@link Label}, a {@link Cloud} or a {@link Queue.Item}. For any other object, the
 * detail has no link.
 *
 * <pre>
 * return List.of(new LinkDetail(run, "symbol-analytics", "Build scan", scanUrl));
 * </pre>
 *
 * @since TODO
 */
public class LinkDetail extends Detail {

    private final String iconClassName;
    private final String displayName;
    private final String href;

    /**
     * @param object the object the detail is shown for
     * @param iconClassName the icon, such as {@code symbol-document-text}
     * @param displayName the text of the link
     * @param href where the detail links to: absolute, relative to the Jenkins root URL if it starts with {@code /},
     *             or else relative to the URL of {@code object}, if it has one, see {@link LinkDetail}
     */
    public LinkDetail(@NonNull Actionable object, @NonNull String iconClassName, @NonNull String displayName, @NonNull String href) {
        super(object);
        this.iconClassName = iconClassName;
        this.displayName = displayName;
        this.href = href;
    }

    @Override
    public @NonNull String getIconClassName() {
        return iconClassName;
    }

    @Override
    public @NonNull String getDisplayName() {
        return displayName;
    }

    @Override
    public @CheckForNull String getLink() {
        return resolve(getObject(), href);
    }

    /**
     * Resolves a link the way {@link LinkDetail} does, to be used as an {@code href} in the current request.
     */
    static @CheckForNull String resolve(@NonNull Actionable object, @NonNull String href) {
        try {
            if (new URI(href).isAbsolute()) {
                return href;
            }
        } catch (URISyntaxException e) {
            return null;
        }
        StaplerRequest2 request = Stapler.getCurrentRequest2();
        String contextPath = request != null ? request.getContextPath() : "";
        if (href.startsWith("/")) {
            return contextPath + href;
        }
        String url = urlOf(object);
        return url == null ? null : Util.ensureEndsWith(contextPath + "/" + url, "/") + href;
    }

    private static @CheckForNull String urlOf(Actionable object) {
        if (object instanceof Item item) {
            return item.getUrl();
        }
        if (object instanceof Run<?, ?> run) {
            return run.getUrl();
        }
        if (object instanceof Computer computer) {
            return computer.getUrl();
        }
        if (object instanceof Label label) {
            return label.getUrl();
        }
        if (object instanceof Cloud cloud) {
            return cloud.getUrl();
        }
        if (object instanceof Queue.Item item) {
            return item.getUrl();
        }
        return null;
    }
}
