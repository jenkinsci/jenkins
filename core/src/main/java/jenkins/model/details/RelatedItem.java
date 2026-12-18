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
import hudson.Functions;
import hudson.model.BallColor;
import hudson.model.Item;
import hudson.model.Job;
import hudson.model.Run;
import hudson.model.TopLevelItem;
import hudson.model.User;
import org.jenkins.ui.icon.IconSpec;

/**
 * One entry in the dialog of a {@link RelatedItemsDetail}, such as an upstream build or a generated job.
 *
 * <p>Use {@link #of(Item)}, {@link #of(Run)} or {@link #of(User)} for items, builds and people, and the constructor
 * for anything else.
 * {@link #withDescription(String)} adds a line of secondary text and {@link #withSection(String)} puts the entry
 * under a heading.
 *
 * @since TODO
 */
public final class RelatedItem {

    private final String displayName;
    private final String url;
    private final String iconClassName;
    private final String iconDescription;
    private final String description;
    private final String section;
    private final boolean avatar;

    /**
     * @param displayName the text of the entry
     * @param url where the entry links to, relative to the Jenkins root URL like {@link Item#getUrl()};
     *            {@code null} for an entry that isn't a link
     * @param iconClassName the icon of the entry, such as {@code symbol-status-blue}; {@code null} for none
     */
    public RelatedItem(@NonNull String displayName, @CheckForNull String url, @CheckForNull String iconClassName) {
        this(displayName, url, iconClassName, null, null, null, false);
    }

    private RelatedItem(
            String displayName, String url, String iconClassName, String iconDescription, String description, String section, boolean avatar) {
        this.displayName = displayName;
        this.url = url;
        this.iconClassName = iconClassName;
        this.iconDescription = iconDescription;
        this.description = description;
        this.section = section;
        this.avatar = avatar;
    }

    /**
     * An entry for an item, linking to it, with the item's full display name and its status or type icon.
     * The caller checks that the current user can see the item.
     */
    public static @NonNull RelatedItem of(@NonNull Item item) {
        String iconDescription = item instanceof Job<?, ?> job ? job.getIconColor().getDescription() : null;
        return new RelatedItem(item.getFullDisplayName(), item.getUrl(), iconOf(item), iconDescription, null, null, false);
    }

    /**
     * An entry for a build, linking to it, with its full display name, such as {@code folder » job #3}, and its status icon.
     * The caller checks that the current user can see the build.
     */
    public static @NonNull RelatedItem of(@NonNull Run<?, ?> run) {
        BallColor color = run.getIconColor();
        return new RelatedItem(
                run.getFullDisplayName(), run.getUrl(), "symbol-status-" + color.getIconName(), color.getDescription(), null, null, false);
    }

    /**
     * An entry for a person, linking to their page, with their display name and avatar.
     */
    public static @NonNull RelatedItem of(@NonNull User user) {
        return new RelatedItem(user.getDisplayName(), user.getUrl(), Functions.getAvatar(user, "48x48"), null, null, null, true);
    }

    private static String iconOf(Item item) {
        if (item instanceof Job<?, ?> job) {
            return "symbol-status-" + job.getIconColor().getIconName();
        }
        if (item instanceof IconSpec spec && spec.getIconClassName() != null) {
            return spec.getIconClassName();
        }
        if (item instanceof TopLevelItem topLevelItem) {
            return topLevelItem.getDescriptor().getIconClassName();
        }
        return null;
    }

    /**
     * @param iconDescription text that tells what the icon shows, such as the status of a build, for users who do not see it
     * @return a copy of this entry with the given icon description
     */
    public @NonNull RelatedItem withIconDescription(@CheckForNull String iconDescription) {
        return new RelatedItem(displayName, url, iconClassName, iconDescription, description, section, avatar);
    }

    /**
     * @param description secondary text shown under the display name, such as {@code #3 → #5}
     * @return a copy of this entry with the given description
     */
    public @NonNull RelatedItem withDescription(@CheckForNull String description) {
        return new RelatedItem(displayName, url, iconClassName, iconDescription, description, section, avatar);
    }

    /**
     * Entries with the same section are listed together under it as a heading, sections in the order they first appear.
     * Entries without a section come first.
     *
     * @param section the heading to list this entry under
     * @return a copy of this entry in the given section
     */
    public @NonNull RelatedItem withSection(@CheckForNull String section) {
        return new RelatedItem(displayName, url, iconClassName, iconDescription, description, section, avatar);
    }

    public @NonNull String getDisplayName() {
        return displayName;
    }

    /**
     * @return where the entry links to, relative to the Jenkins root URL; {@code null} if it isn't a link
     */
    public @CheckForNull String getUrl() {
        return url;
    }

    public @CheckForNull String getIconClassName() {
        return iconClassName;
    }

    /**
     * @return text that tells what the icon shows, such as the status of a build, for users who do not see it;
     *     {@code null} if the display name already says it
     */
    public @CheckForNull String getIconDescription() {
        return iconDescription;
    }

    public @CheckForNull String getDescription() {
        return description;
    }

    public @CheckForNull String getSection() {
        return section;
    }

    /**
     * @return whether the icon is a person's avatar, shown round
     */
    public boolean isAvatar() {
        return avatar;
    }

    @Override
    public String toString() {
        return "RelatedItem[" + displayName + " → " + url + "]";
    }
}
