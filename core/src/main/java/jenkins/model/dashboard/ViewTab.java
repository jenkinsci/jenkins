/*
 * The MIT License
 *
 * Copyright (c) 2026, Tim Jacomb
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

package jenkins.model.dashboard;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Util;
import hudson.model.AllView;
import hudson.model.DescriptorVisibilityFilter;
import hudson.model.Item;
import hudson.model.ListView;
import hudson.model.MyView;
import hudson.model.MyViewsProperty;
import hudson.model.User;
import hudson.model.View;
import hudson.model.ViewDescriptor;
import hudson.model.ViewGroup;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;
import jenkins.util.Timer;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.Stapler;
import org.kohsuke.stapler.StaplerRequest2;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

/**
 * A view that the current user pinned to the root {@link Dashboard}, so that the views they use are one click away
 * without every user seeing every view, or that is {@linkplain PinnedByDefaultViewProperty pinned for them by default}.
 * It is a view of Jenkins, one of the user's own, or a view of a folder, or of another item with views. Their choices
 * are kept in {@link DashboardUserProperty}.
 *
 * <p>A view that only lists items, such as a {@link ListView}, is listed on the dashboard like {@link AllTab}. Any
 * other view, such as one from a plugin with a page of its own, links to that page instead, as listing its items
 * would leave out what it shows.
 */
@Restricted(NoExternalUse.class)
public final class ViewTab extends ItemListTab {

    /**
     * The prefix of the key of one of the user's own views, from {@link MyViewsProperty}. View names cannot contain
     * {@code /}, so it cannot clash with the key of a view of Jenkins, which is its name.
     */
    static final String MY_VIEWS_PREFIX = "my-views/";

    /**
     * The prefix of the key of a view of a folder, or of another item with views, which is followed by the full name of
     * the item, {@code /}, and the name of the view. Neither item names nor view names can contain {@code :}, so it
     * cannot clash with the other keys.
     */
    static final String FOLDER_PREFIX = "folder:";

    private final @NonNull View view;
    private final boolean personal;

    private ViewTab(@NonNull Dashboard dashboard, @NonNull View view, boolean personal) {
        super(dashboard);
        this.view = view;
        this.personal = personal;
    }

    public @NonNull View getView() {
        return view;
    }

    /**
     * Whether this is one of the user's own views, rather than one of Jenkins or of a folder.
     */
    public boolean isPersonal() {
        return personal;
    }

    @Override
    public String getIconFileName() {
        String icon = view.getIconFileName();
        return icon != null ? icon : personal ? "symbol-person" : "symbol-list";
    }

    @Override
    public String getDisplayName() {
        return view.getDisplayName();
    }

    /**
     * A URL token of its own for each view, encoded as views can be named with characters that a URL cannot hold.
     * {@link Dashboard#getTab(String)} matches it against the decoded token.
     */
    @Override
    public String getUrlName() {
        return urlNameOf(keyOf(view, personal));
    }

    /**
     * The URL token of the tab of the view with a {@linkplain #keyOf(View, boolean) key}. The {@code /} of the key of a
     * view of a folder becomes {@code !}, which names cannot contain either, so that the token stays one segment of the
     * URL without being encoded.
     */
    static @NonNull String urlNameOf(@NonNull String key) {
        if (key.startsWith(MY_VIEWS_PREFIX)) {
            return "my-view-" + Util.rawEncode(key.substring(MY_VIEWS_PREFIX.length()));
        }
        if (key.startsWith(FOLDER_PREFIX)) {
            return "folder-view-" + Util.rawEncode(key.substring(FOLDER_PREFIX.length()).replace('/', '!'));
        }
        return "view-" + Util.rawEncode(key);
    }

    /**
     * Whether the dashboard lists the view's items itself, rather than linking to the view's own page: for the views
     * of core whose page is only a list of their items. Not for subclasses, which may show more.
     */
    public boolean isListed() {
        return isListed(view);
    }

    static boolean isListed(@NonNull View view) {
        return view.getClass() == ListView.class || view.getClass() == MyView.class;
    }

    /**
     * Where the tab links to: the view's own page, relative to the root URL, if the dashboard does not list it.
     *
     * @return {@code null} if the dashboard lists the view
     */
    public @CheckForNull String getExternalUrl() {
        return isListed() ? null : view.getViewUrl();
    }

    @NonNull
    @Override
    public Iterable<? extends Item> getItems() {
        return view.getItems();
    }

    /**
     * Folders expand to list what is inside them, unless the view already lists the items inside folders itself.
     */
    @Override
    public boolean isExpandable(@NonNull Item item) {
        return isFolder(item) && !(view instanceof ListView list && list.isRecurse());
    }

    /**
     * Whether the current user can configure the view.
     */
    public boolean isConfigurable() {
        return view.hasPermission(View.CONFIGURE);
    }

    @Override
    public String getEmptyMessage() {
        return Messages.ViewTab_Empty();
    }

    /**
     * The key of a view in {@link DashboardUserProperty#getPinnedViews()}.
     */
    static @NonNull String keyOf(@NonNull View view, boolean personal) {
        if (personal) {
            return MY_VIEWS_PREFIX + view.getViewName();
        }
        return view.getOwner() instanceof Item item ? folderKeyOf(item, view.getViewName()) : view.getViewName();
    }

    private static @NonNull String folderKeyOf(@NonNull Item item, @NonNull String viewName) {
        return FOLDER_PREFIX + item.getFullName() + '/' + viewName;
    }

    /**
     * The view of a folder, or of another item with views, with a {@linkplain #keyOf(View, boolean) key}.
     *
     * @return the view, or {@code null} if the key is not one of a view of a folder, the view no longer exists, or the
     *     current user cannot see the folder
     */
    static @CheckForNull View folderViewOf(@NonNull String key) {
        int slash = key.lastIndexOf('/');
        if (!key.startsWith(FOLDER_PREFIX) || slash < FOLDER_PREFIX.length()) {
            return null;
        }
        String viewName = key.substring(slash + 1);
        if (Jenkins.get().getItemByFullName(key.substring(FOLDER_PREFIX.length(), slash)) instanceof ViewGroup group) {
            View view = group.getView(viewName);
            if (view != null && view.getOwner() == group && view.getViewName().equals(viewName)) {
                return view;
            }
        }
        return null;
    }

    /**
     * The page to go back to after configuring a view from the dashboard, relative to the root URL: the view's tab,
     * if the current user pinned it and the dashboard lists it, otherwise the dashboard itself, or else the view's
     * own page, if the dashboard does not list it.
     */
    @Restricted(NoExternalUse.class)
    public static @NonNull String dashboardUrlOf(@NonNull View view) {
        if (!isListed(view)) {
            return view.getViewUrl();
        }
        Dashboard dashboard = Dashboard.of(Jenkins.get());
        if (dashboard != null) {
            for (ViewTab tab : pinnedFor(dashboard)) {
                if (tab.view == view) {
                    return tab.getUrlName() + '/';
                }
            }
        }
        return "";
    }

    /**
     * Keeps a renamed view pinned, or unpinned, and the tab to open on: for every user if it is a view of Jenkins or of
     * a folder, and for its owner if it is one of theirs. Views elsewhere cannot be pinned.
     *
     * <p>The user who renamed the view is updated straight away, so that saving it goes back to its tab. Everyone else
     * is updated in the background, as that loads every user; until then, or if it fails, a view they pinned falls back
     * to Recent and one they unpinned shows again.
     */
    @Restricted(NoExternalUse.class)
    public static void onRenamed(@NonNull View view, @NonNull String oldName) {
        User current = User.current();
        ViewGroup owner = view.getOwner();
        if (owner == Jenkins.get() || owner instanceof Item) {
            Rename rename = new Rename(owner instanceof Item item ? folderKeyOf(item, oldName) : oldName,
                    keyOf(view, false), false);
            if (current != null) {
                rename(current, List.of(rename));
            }
            renameInBackground(rename);
        } else if (current != null && owner == current.getProperty(MyViewsProperty.class)) {
            rename(current, List.of(new Rename(MY_VIEWS_PREFIX + oldName, keyOf(view, true), false)));
        }
    }

    /**
     * Keeps the views of a folder that moved or was renamed, and of the folders in it, pinned, or unpinned, and the tab
     * to open on, for every user, in the background.
     */
    static void onMoved(@NonNull String oldFullName, @NonNull String newFullName) {
        renameInBackground(new Rename(FOLDER_PREFIX + oldFullName + '/', FOLDER_PREFIX + newFullName + '/', true));
    }

    /**
     * A change of the key of a view, or with {@code prefix}, of the keys of the views of a folder and of the folders in
     * it. It applies to URL tokens as well as to keys, as a token encodes a key one character at a time.
     */
    private record Rename(@NonNull String from, @NonNull String to, boolean prefix) {

        @NonNull String apply(@NonNull String key) {
            return apply(key, from, to);
        }

        @NonNull String applyToUrlName(@NonNull String urlName) {
            return apply(urlName, urlNameOf(from), urlNameOf(to));
        }

        private @NonNull String apply(@NonNull String value, @NonNull String from, @NonNull String to) {
            if (prefix) {
                return value.startsWith(from) ? to + value.substring(from.length()) : value;
            }
            return value.equals(from) ? to : value;
        }
    }

    /**
     * The renames still to apply to every user, or {@code null} if none are waiting. A folder that moves reports each
     * folder in it as well, so they are applied together, in order, going through the users once.
     */
    private static List<Rename> pendingRenames;

    private static final Object PENDING_RENAMES = new Object();

    /**
     * Held while renames are applied, so that a later batch does not update the same users at the same time.
     */
    private static final Object APPLYING_RENAMES = new Object();

    private static void renameInBackground(@NonNull Rename rename) {
        synchronized (PENDING_RENAMES) {
            if (pendingRenames != null) {
                pendingRenames.add(rename);
                return;
            }
            pendingRenames = new ArrayList<>(List.of(rename));
        }
        Timer.get().submit(() -> {
            synchronized (APPLYING_RENAMES) {
                List<Rename> renames;
                synchronized (PENDING_RENAMES) {
                    renames = pendingRenames;
                    pendingRenames = null;
                }
                for (User user : User.getAll()) {
                    try {
                        rename(user, renames);
                    } catch (RuntimeException e) {
                        LOGGER.log(Level.WARNING, "Failed to update the preferences of " + user.getId()
                                + " for renamed views", e);
                    }
                }
            }
        });
    }

    private static void rename(@NonNull User user, @NonNull List<Rename> renames) {
        DashboardUserProperty preferences = user.getProperty(DashboardUserProperty.class);
        if (preferences == null) {
            return;
        }
        boolean changed = preferences.renameViews(key -> {
            for (Rename rename : renames) {
                key = rename.apply(key);
            }
            return key;
        });
        String defaultTab = preferences.getDefaultTab();
        if (defaultTab != null) {
            String renamedTab = defaultTab;
            for (Rename rename : renames) {
                renamedTab = rename.applyToUrlName(renamedTab);
            }
            if (!renamedTab.equals(defaultTab)) {
                preferences.setDefaultTab(renamedTab);
                changed = true;
            }
        }
        if (!changed) {
            return;
        }
        try {
            user.save();
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, "Failed to update the preferences of " + user.getId() + " for renamed views", e);
        }
    }

    /**
     * The types of view the current user can create in a group, list views first, as the dashboard lists them, and
     * leaving out "All" views, which list the same items as {@link AllTab}.
     */
    static @NonNull List<ViewDescriptor> viewTypes(@NonNull ViewGroup owner) {
        // isInstantiable() can look at the view group the request is for, as ProxyView's does, so it is only asked
        // when that is the owner: the dashboard's requests are for Jenkins, also when creating a view of the user's
        StaplerRequest2 request = Stapler.getCurrentRequest2();
        boolean requestIsForOwner = request != null && request.findAncestorObject(ViewGroup.class) == owner;
        return DescriptorVisibilityFilter.apply(owner, View.all()).stream()
                .filter(d -> !(d instanceof AllView.DescriptorImpl))
                .filter(d -> d.isApplicableIn(owner) && (!requestIsForOwner || d.isInstantiable()))
                .filter(d -> owner.getACL().hasCreatePermission2(Jenkins.getAuthentication2(), owner, d))
                .sorted(Comparator.comparing(d -> d.clazz != ListView.class))
                .toList();
    }

    private static final Logger LOGGER = Logger.getLogger(ViewTab.class.getName());

    /**
     * The tabs of the views pinned for the current user, in order, leaving out those that no longer exist or that
     * they cannot see. Only the root dashboard has them, as the keys name views of Jenkins and of the user.
     */
    static @NonNull List<ViewTab> pinnedFor(@NonNull Dashboard dashboard) {
        return pinnedFor(dashboard, User.current());
    }

    /**
     * The tabs of the views pinned for a user, in order, leaving out those that no longer exist or that the current
     * user cannot see.
     */
    static @NonNull List<ViewTab> pinnedFor(@NonNull Dashboard dashboard, @CheckForNull User user) {
        if (!dashboard.isRoot()) {
            return List.of();
        }
        return pinned(user).stream()
                .map(choice -> new ViewTab(dashboard, choice.view(), choice.personal()))
                .toList();
    }

    /**
     * The views pinned for a user, as {@link #pinned(Map, DashboardUserProperty)}. Only the views they pinned and
     * those pinned by default are looked at, as the dashboard asks for every page, and several times per request for
     * the tab bar, the default tab and the tab requested, so the answer is kept for the rest of the request.
     */
    private static @NonNull List<Choice> pinned(@CheckForNull User user) {
        StaplerRequest2 request = Stapler.getCurrentRequest2();
        String attribute = ViewTab.class.getName() + ".pinned:" + Jenkins.getAuthentication2().getName() + ':'
                + (user == null ? "" : user.getId());
        if (request != null && request.getAttribute(attribute) instanceof List<?> cached) {
            @SuppressWarnings("unchecked")
            List<Choice> pinned = (List<Choice>) cached;
            return pinned;
        }
        DashboardUserProperty preferences = user == null ? null : user.getProperty(DashboardUserProperty.class);
        Set<String> chosen = preferences == null ? Set.of() : Set.copyOf(preferences.getPinnedViews());
        List<Choice> pinned = pinned(choices(user, (view, key) -> chosen.contains(key)
                || view.getProperties().get(PinnedByDefaultViewProperty.class) != null), preferences);
        if (request != null) {
            request.setAttribute(attribute, pinned);
        }
        return pinned;
    }

    /**
     * The views pinned for a user: those they pinned, in their order, then those pinned for them by default that they
     * did not unpin, in their usual order. Of the views they only kept as they were pinned by default, those that no
     * longer are go.
     */
    private static @NonNull List<Choice> pinned(
            @NonNull Map<String, Choice> choices, @CheckForNull DashboardUserProperty preferences) {
        Set<String> keys = new LinkedHashSet<>();
        Set<String> unpinned = Set.of();
        if (preferences != null) {
            Set<String> keptByDefault = Set.copyOf(preferences.getDefaultViews());
            for (String key : preferences.getPinnedViews()) {
                Choice choice = choices.get(key);
                if (choice != null && (choice.byDefault() || !keptByDefault.contains(key))) {
                    keys.add(key);
                }
            }
            unpinned = Set.copyOf(preferences.getUnpinnedViews());
        }
        for (Choice choice : choices.values()) {
            if (choice.byDefault() && !unpinned.contains(choice.key())) {
                keys.add(choice.key());
            }
        }
        return keys.stream().map(choices::get).toList();
    }

    /**
     * The views a user can pin, by key: the views of Jenkins, then views of folders, then their own views, leaving out
     * "All" views, which list the same items as {@link AllTab}, and those the current user cannot see. The views of
     * Jenkins and their own views are in their usual order. Of the views of folders, as there can be many, only those
     * the user pinned or unpinned, in that order, and those {@linkplain PinnedFolderViews pinned by default} are looked
     * at.
     *
     * @param wanted which views to look at, given the view and its key, before checking that the current user can see
     *     them
     */
    private static @NonNull Map<String, Choice> choices(
            @CheckForNull User user, @NonNull BiPredicate<View, String> wanted) {
        Map<String, Choice> choices = new LinkedHashMap<>();
        Authentication authentication = authenticationOf(user);
        add(choices, Jenkins.get().getViews(), false, authentication, wanted);
        DashboardUserProperty preferences = user == null ? null : user.getProperty(DashboardUserProperty.class);
        Set<String> folderKeys = new LinkedHashSet<>();
        if (preferences != null) {
            preferences.getPinnedViews().stream().filter(key -> key.startsWith(FOLDER_PREFIX)).forEach(folderKeys::add);
            preferences.getUnpinnedViews().stream().filter(key -> key.startsWith(FOLDER_PREFIX)).forEach(folderKeys::add);
        }
        folderKeys.addAll(PinnedFolderViews.keys());
        List<View> folderViews = new ArrayList<>();
        for (String key : folderKeys) {
            View view = folderViewOf(key);
            if (view != null) {
                folderViews.add(view);
            }
        }
        add(choices, folderViews, false, authentication, wanted);
        MyViewsProperty myViews = user == null ? null : user.getProperty(MyViewsProperty.class);
        if (myViews != null) {
            add(choices, myViews.getViews(), true, authentication, wanted);
        }
        return choices;
    }

    /**
     * Who a user is, to tell which views are pinned for them by default: the current authentication for the current
     * user, and anonymous when there is no user or they can no longer be found.
     */
    private static @NonNull Authentication authenticationOf(@CheckForNull User user) {
        if (user == null) {
            return Jenkins.ANONYMOUS2;
        }
        if (user.equals(User.current())) {
            return Jenkins.getAuthentication2();
        }
        try {
            return user.impersonate2();
        } catch (UsernameNotFoundException e) {
            LOGGER.log(Level.FINE, "Could not find " + user.getId() + " to tell which views are pinned for them", e);
            return Jenkins.ANONYMOUS2;
        }
    }

    private static void add(Map<String, Choice> choices, Collection<View> views, boolean personal,
            Authentication authentication, BiPredicate<View, String> wanted) {
        for (View view : views) {
            String key = keyOf(view, personal);
            if (!(view instanceof AllView) && wanted.test(view, key) && view.hasPermission(View.READ)) {
                choices.put(key, new Choice(view, personal, false,
                        !personal && PinnedByDefaultViewProperty.isPinnedFor(view, authentication)));
            }
        }
    }

    /**
     * Whether a view is pinned for the current user.
     */
    static boolean isPinnedForCurrentUser(@NonNull View view) {
        return pinned(User.current()).stream().anyMatch(choice -> choice.view() == view);
    }

    /**
     * The views the current user can pin, for them to choose from: those that are pinned first, in the order of their
     * tabs, then the others.
     */
    static @NonNull List<Choice> choicesForCurrentUser() {
        User user = User.current();
        List<Choice> pinned = pinned(user);
        Set<String> pinnedKeys = new HashSet<>();
        List<Choice> result = new ArrayList<>();
        for (Choice choice : pinned) {
            pinnedKeys.add(choice.key());
            result.add(new Choice(choice.view(), choice.personal(), true, choice.byDefault()));
        }
        for (Choice choice : choices(user, (view, key) -> !pinnedKeys.contains(key)).values()) {
            result.add(choice);
        }
        return result;
    }

    /**
     * A view that the current user can pin.
     *
     * @param pinned whether it is pinned for them
     * @param byDefault whether it is pinned for them by default, until they unpin it
     */
    @Restricted(NoExternalUse.class)
    public record Choice(@NonNull View view, boolean personal, boolean pinned, boolean byDefault) {

        public @NonNull String key() {
            return keyOf(view, personal);
        }

        /**
         * The full display name of the folder, or other item, that the view is of, if it is not a view of Jenkins or one
         * of the user's own.
         */
        public @CheckForNull String folder() {
            return view.getOwner() instanceof Item item ? item.getFullDisplayName() : null;
        }

        /**
         * Whether the current user can configure the view.
         */
        public boolean configurable() {
            return view.hasPermission(View.CONFIGURE);
        }
    }
}
