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
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;

/**
 * Chooses the icon for a file where files are listed in the web UI, such as the artifacts of a build.
 *
 * <p>Implementations decide by the file's name and the content type it implies, such as {@code application/pdf}.
 * They don't read the file: listings may come from remote storage, and are shown without opening any file.
 * Files no implementation has an icon for keep the default document icon.
 *
 * @since 2.596
 */
public abstract class FileIconProvider implements ExtensionPoint {

    private static final Logger LOGGER = Logger.getLogger(FileIconProvider.class.getName());

    /**
     * The icon for a file.
     *
     * @param fileName the name of the file, without its folder, such as {@code report.pdf}
     * @param contentType the content type the servlet container gives for the name, or {@code null} if it doesn't know one
     * @return a symbol, such as {@code symbol-document-pdf plugin-example}, or {@code null} to leave the choice to others
     */
    public abstract @CheckForNull String getIcon(@NonNull String fileName, @CheckForNull String contentType);

    private static final Set<String> FAILED = ConcurrentHashMap.newKeySet();

    /**
     * The icon the first implementation chooses for a file.
     *
     * @param fileName the name of the file, without its folder
     * @return a symbol, or {@code null} for the default icon
     */
    public static @CheckForNull String iconFor(@NonNull String fileName) {
        ExtensionList<FileIconProvider> providers = ExtensionList.lookup(FileIconProvider.class);
        if (providers.isEmpty()) {
            return null;
        }
        String contentType = Jenkins.get().getServletContext().getMimeType(fileName);
        for (FileIconProvider provider : providers) {
            try {
                String icon = provider.getIcon(fileName, contentType);
                if (icon != null) {
                    return icon;
                }
            } catch (RuntimeException | LinkageError x) {
                // a listing asks for every file, so a broken provider is reported once
                // named by its class, as the provider's own methods may fail too
                String name = provider.getClass().getName();
                Level level = FAILED.add(name) ? Level.WARNING : Level.FINE;
                LOGGER.log(level, name + " failed to choose an icon for " + fileName, x);
            }
        }
        return null;
    }
}
