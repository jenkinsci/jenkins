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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * A {@link Detail} that lists related items, such as upstream builds or the jobs a seed job generated, in a dialog.
 *
 * <p>The details bar shows the detail's icon and display name, such as "2 upstream builds". Clicking it opens a
 * dialog, titled with the display name, listing {@link #getItems()} with their icons, each linking to its item.
 * The detail isn't shown when there are no items. Subclasses implement {@link #computeItems()},
 * {@link #getIconClassName()} and {@link #getDisplayName()}, and need no view of their own.
 *
 * <pre>
 * public class GeneratedJobsDetail extends RelatedItemsDetail {
 *     public GeneratedJobsDetail(Job&lt;?, ?&gt; seed) { super(seed); }
 *     &#64;Override protected List&lt;RelatedItem&gt; computeItems() {
 *         return generatedJobs().stream().filter(j -&gt; j.hasPermission(Item.READ)).map(RelatedItem::of).toList();
 *     }
 *     &#64;Override public String getIconClassName() { return "symbol-jobs"; }
 *     &#64;Override public String getDisplayName() { return getItems().size() + " generated jobs"; }
 * }
 * </pre>
 *
 * <p>Return it from a {@link DetailFactory} like any other detail.
 *
 * @since TODO
 */
public abstract class RelatedItemsDetail extends Detail {

    private List<RelatedItem> items;

    protected RelatedItemsDetail(@NonNull Actionable object) {
        super(object);
    }

    /**
     * Computes the entries to list, in order. Only include items the current user can see.
     * Called at most once per detail.
     */
    protected abstract @NonNull List<RelatedItem> computeItems();

    /**
     * @return the entries listed in the dialog, empty if the detail isn't shown
     */
    public final @NonNull List<RelatedItem> getItems() {
        if (items == null) {
            items = List.copyOf(computeItems());
        }
        return items;
    }

    /**
     * Whether there is nothing to list, so the detail isn't shown.
     * Called when the page is rendered, while {@link #getItems()} is called only when the dialog opens:
     * override it, and {@link #getDisplayName()}, when computing the entries is expensive.
     *
     * @return {@code true} if there are no entries
     */
    public boolean isEmpty() {
        return getItems().isEmpty();
    }

    /**
     * The entries grouped by {@link RelatedItem#getSection()}: entries without a section first, under a {@code null}
     * key, then each section in the order it first appears.
     */
    @Restricted(NoExternalUse.class)
    public @NonNull List<Map.Entry<String, List<RelatedItem>>> getSections() {
        Map<String, List<RelatedItem>> sections = new LinkedHashMap<>();
        sections.put(null, new ArrayList<>());
        for (RelatedItem item : getItems()) {
            sections.computeIfAbsent(item.getSection(), k -> new ArrayList<>()).add(item);
        }
        return sections.entrySet().stream().filter(e -> !e.getValue().isEmpty()).toList();
    }

    @Override
    public abstract @CheckForNull String getIconClassName();

    @Override
    public abstract @CheckForNull String getDisplayName();
}
