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
import hudson.model.Actionable;
import java.util.List;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * A {@link Detail} that shows a table in a dialog, such as the Docker images or the repositories a build used.
 *
 * <p>The details bar shows the detail's icon and display name. Clicking it opens a dialog, titled with the display
 * name, with a table of {@link #getColumns()} and {@link #getRows()}. The detail isn't shown when there are no rows.
 * Subclasses implement {@link #getColumns()}, {@link #computeRows()}, {@link #getIconClassName()} and
 * {@link #getDisplayName()}, and need no view of their own.
 *
 * <pre>
 * public class ImagesDetail extends TableDetail {
 *     public ImagesDetail(Run&lt;?, ?&gt; run) { super(run); }
 *     &#64;Override public List&lt;String&gt; getColumns() { return List.of("Image", "Tag"); }
 *     &#64;Override protected List&lt;List&lt;Cell&gt;&gt; computeRows() {
 *         return images().stream().map(i -&gt; List.of(Cell.link(i.name(), "docker/" + i.id()), Cell.of(i.tag()))).toList();
 *     }
 *     &#64;Override public String getIconClassName() { return "symbol-cube"; }
 *     &#64;Override public String getDisplayName() { return getRows().size() + " images"; }
 * }
 * </pre>
 *
 * @since TODO
 */
public abstract class TableDetail extends Detail {

    private List<List<Cell>> rows;

    protected TableDetail(@NonNull Actionable object) {
        super(object);
    }

    /**
     * @return the column headers
     */
    public abstract @NonNull List<String> getColumns();

    /**
     * Computes the rows, each with a cell per column. Called at most once per detail.
     */
    protected abstract @NonNull List<List<Cell>> computeRows();

    /**
     * @return the rows of the table, empty if the detail isn't shown
     */
    public final @NonNull List<List<Cell>> getRows() {
        if (rows == null) {
            rows = computeRows().stream().map(List::copyOf).toList();
        }
        return rows;
    }

    @Restricted(NoExternalUse.class)
    public @CheckForNull String getHref(@NonNull Cell cell) {
        String url = cell.url();
        return url == null ? null : LinkDetail.resolve(getObject(), url);
    }

    @Override
    public abstract @CheckForNull String getIconClassName();

    @Override
    public abstract @CheckForNull String getDisplayName();

    /**
     * A cell of a {@link TableDetail}.
     *
     * @param text the text of the cell
     * @param url where the cell links to, or {@code null}: absolute, relative to the Jenkins root URL if it starts with
     *            {@code /}, or else relative to the URL of the object the detail is shown for, as {@link LinkDetail}
     */
    public record Cell(@NonNull String text, @CheckForNull String url) {

        public static @NonNull Cell of(@NonNull String text) {
            return new Cell(text, null);
        }

        public static @NonNull Cell link(@NonNull String text, @NonNull String url) {
            return new Cell(text, url);
        }
    }
}
