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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.Stapler;
import org.kohsuke.stapler.StaplerRequest2;

/**
 * A view that the current user pinned to the root {@link Dashboard}, so that the views they use are one click away
 * without every user seeing every view. Pinned views are kept in {@link DashboardUserProperty}.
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

    private final @NonNull View view;
    private final boolean personal;

    private ViewTab(@NonNull Dashboard dashboard, @NonNull View view, boolean personal) {
        super(dashboard);
        this.view = view;
        this.personal = personal;
    }

    /**
     * The tab of a view on a dashboard, whether or not the current user pinned it.
     */
    static @NonNull ViewTab of(@NonNull Dashboard dashboard, @NonNull View view) {
        return new ViewTab(dashboard, view, view.getOwner() instanceof MyViewsProperty);
    }

    /**
     * The tab of a view on a dashboard by its URL name, whether or not the current user pinned it: the views of the
     * dashboard's owner, and on the root dashboard the current user's own views. Only views the current user can
     * see, and not "All" views, which list the same items as {@link AllTab}.
     *
     * @param token the URL name, decoded, as Stapler passes it
     */
    static @CheckForNull ViewTab find(@NonNull Dashboard dashboard, @NonNull String token) {
        boolean personal = token.startsWith(MY_VIEW_PREFIX);
        String prefix = personal ? MY_VIEW_PREFIX : VIEW_PREFIX;
        if (!token.startsWith(prefix)) {
            return null;
        }
        ViewGroup group;
        if (personal) {
            User user = User.current();
            group = user == null || !dashboard.isRoot() ? null : user.getProperty(MyViewsProperty.class);
        } else {
            group = dashboard.getOwner() instanceof ViewGroup owner ? owner : null;
        }
        View view = group == null ? null : group.getView(token.substring(prefix.length()));
        // getView also finds views nested in other views, which have pages of their own
        if (view == null || view.getOwner() != group || view instanceof AllView || !view.hasPermission(View.READ)) {
            return null;
        }
        return new ViewTab(dashboard, view, personal);
    }

    /**
     * Whether a view is one of the current user's own views.
     */
    static boolean isOfCurrentUser(@NonNull View view) {
        User user = User.current();
        return user != null && view.getOwner() instanceof MyViewsProperty myViews && myViews.getUser() == user;
    }

    public @NonNull View getView() {
        return view;
    }

    /**
     * Whether this is one of the user's own views, rather than one of Jenkins.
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
        return urlNameOf(view.getViewName(), personal);
    }

    private static final String VIEW_PREFIX = "view-";
    private static final String MY_VIEW_PREFIX = "my-view-";

    private static @NonNull String urlNameOf(@NonNull String viewName, boolean personal) {
        return (personal ? MY_VIEW_PREFIX : VIEW_PREFIX) + Util.rawEncode(viewName);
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

    @Override
    public String getEmptyMessage() {
        return Messages.ViewTab_Empty();
    }

    /**
     * The key of a view in {@link DashboardUserProperty#getPinnedViews()}.
     */
    static @NonNull String keyOf(@NonNull View view, boolean personal) {
        return personal ? MY_VIEWS_PREFIX + view.getViewName() : view.getViewName();
    }

    /**
     * Keeps a renamed view pinned, and the tab to open on, for the user who renamed it. Only for the views that can
     * be pinned: those of Jenkins, and the user's own.
     */
    @Restricted(NoExternalUse.class)
    public static void onRenamed(@NonNull View view, @NonNull String oldName) {
        User user = User.current();
        DashboardUserProperty preferences = user == null ? null : user.getProperty(DashboardUserProperty.class);
        if (preferences == null) {
            return;
        }
        boolean personal;
        if (view.getOwner() == Jenkins.get()) {
            personal = false;
        } else if (view.getOwner() == user.getProperty(MyViewsProperty.class)) {
            personal = true;
        } else {
            return;
        }
        String oldKey = personal ? MY_VIEWS_PREFIX + oldName : oldName;
        List<String> pinned = new ArrayList<>(preferences.getPinnedViews());
        int index = pinned.indexOf(oldKey);
        if (index < 0) {
            return;
        }
        pinned.set(index, keyOf(view, personal));
        preferences.setPinnedViews(pinned);
        if (urlNameOf(oldName, personal).equals(preferences.getDefaultTab())) {
            preferences.setDefaultTab(urlNameOf(view.getViewName(), personal));
        }
        try {
            user.save();
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, "Failed to keep the renamed view " + view.getViewName() + " pinned", e);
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
     * The tabs of the views the current user pinned, in their order, leaving out those that no longer exist or that
     * they cannot see. Only the root dashboard has them, as the keys name views of Jenkins and of the user.
     */
    static @NonNull List<ViewTab> pinnedFor(@NonNull Dashboard dashboard) {
        return pinnedFor(dashboard, User.current());
    }

    /**
     * The tabs of the views a user pinned, in their order, leaving out those that no longer exist or that the current
     * user cannot see.
     */
    static @NonNull List<ViewTab> pinnedFor(@NonNull Dashboard dashboard, @CheckForNull User user) {
        DashboardUserProperty preferences = user == null ? null : user.getProperty(DashboardUserProperty.class);
        if (!dashboard.isRoot() || preferences == null) {
            return List.of();
        }
        Map<String, Choice> choices = choices(user);
        List<ViewTab> tabs = new ArrayList<>();
        for (String key : preferences.getPinnedViews()) {
            Choice choice = choices.get(key);
            if (choice != null) {
                tabs.add(new ViewTab(dashboard, choice.view(), choice.personal()));
            }
        }
        return tabs;
    }

    /**
     * The views a user can pin, by key: the views of Jenkins, then their own views, each in their usual order, leaving
     * out "All" views, which list the same items as {@link AllTab}, and those the current user cannot see.
     */
    private static @NonNull Map<String, Choice> choices(@CheckForNull User user) {
        Map<String, Choice> choices = new LinkedHashMap<>();
        add(choices, Jenkins.get().getViews(), false);
        MyViewsProperty myViews = user == null ? null : user.getProperty(MyViewsProperty.class);
        if (myViews != null) {
            add(choices, myViews.getViews(), true);
        }
        return choices;
    }

    private static void add(Map<String, Choice> choices, Collection<View> views, boolean personal) {
        for (View view : views) {
            if (!(view instanceof AllView) && view.hasPermission(View.READ)) {
                choices.put(keyOf(view, personal), new Choice(view, personal, false));
            }
        }
    }

    /**
     * The views the current user can pin, for them to choose from: those they pinned first, in their order, then
     * the others.
     */
    static @NonNull List<Choice> choicesForCurrentUser() {
        Map<String, Choice> choices = choices(User.current());
        DashboardUserProperty preferences = DashboardUserProperty.forCurrentUser();
        List<Choice> result = new ArrayList<>();
        if (preferences != null) {
            preferences.getPinnedViews().stream()
                    .map(choices::remove)
                    .filter(Objects::nonNull)
                    .map(c -> new Choice(c.view(), c.personal(), true))
                    .forEach(result::add);
        }
        result.addAll(choices.values());
        return result;
    }

    /**
     * A view that the current user can pin.
     *
     * @param pinned whether they pinned it
     */
    @Restricted(NoExternalUse.class)
    public record Choice(@NonNull View view, boolean personal, boolean pinned) {

        public @NonNull String key() {
            return keyOf(view, personal);
        }

        /**
         * Whether the current user can configure the view.
         */
        public boolean configurable() {
            return view.hasPermission(View.CONFIGURE);
        }
    }
}
