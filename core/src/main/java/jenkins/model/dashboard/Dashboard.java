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
import hudson.Functions;
import hudson.Util;
import hudson.model.AbstractItem;
import hudson.model.Action;
import hudson.model.Actionable;
import hudson.model.AllView;
import hudson.model.Computer;
import hudson.model.Item;
import hudson.model.ItemGroup;
import hudson.model.ModifiableItemGroup;
import hudson.model.ModifiableViewGroup;
import hudson.model.MyViewsProperty;
import hudson.model.User;
import hudson.model.View;
import hudson.model.ViewDescriptor;
import hudson.model.ViewGroup;
import hudson.search.Search;
import hudson.search.SearchIndexBuilder;
import hudson.search.SearchableModelObject;
import hudson.security.AccessControlled;
import hudson.security.Permission;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import jenkins.model.Jenkins;
import jenkins.model.ModelObjectWithContextMenu;
import jenkins.model.Tab;
import jenkins.model.experimentalflags.NewDashboardPageUserExperimentalFlag;
import jenkins.model.menu.Group;
import jenkins.model.menu.action.BaseUrlAction;
import jenkins.model.menu.event.DropdownEvent;
import jenkins.model.menu.event.Event;
import jenkins.model.menu.event.LinkEvent;
import jenkins.model.queue.QueueOverview;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.Beta;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.Ancestor;
import org.kohsuke.stapler.Stapler;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;

/**
 * The home page of the experimental dashboard, shown to users who have enabled
 * {@link NewDashboardPageUserExperimentalFlag} at the root URL, and at the URL of each item group with views whose
 * page is its {@linkplain ViewGroup#getPrimaryView() primary view}.
 *
 * <p>The page is made of {@link Tab}s. Plugins can add a tab by implementing
 * {@link jenkins.model.TransientActionFactory} for this type, typically returning an {@link ItemListTab}.
 * A tab shows on the root dashboard only, unless it implements {@link ShownInItemGroups}, which means that it limits
 * what it shows to {@link #getOwner()}.
 * A dashboard is created for each request, so actions added with {@link #addAction(Action)} are lost; contribute
 * them with a {@link jenkins.model.TransientActionFactory} instead.
 *
 * <p>The root URL belongs to the primary view of Jenkins, whose page hands over to this one when the flag is on.
 * Tabs are reachable at {@code /<urlName>/} through {@link Jenkins#getDynamic(String)}, which consults them only
 * after its own actions, so a tab cannot hide a root action. Another item group works the same way under its own
 * URL, if it hands the URL over to its primary view, typically through
 * {@link org.kohsuke.stapler.StaplerFallback}: its page is the view's, and its tabs are reachable through
 * {@link View#getDynamic(String)}, after its own actions and the view's.
 *
 * @since 2.592
 */
@Restricted(Beta.class)
public final class Dashboard extends Actionable {

    /**
     * The item group whose dashboard this is: {@link Jenkins} or another item group with views.
     */
    private final @NonNull ItemGroup<?> owner;

    /**
     * The tabs, looked up once, as a dashboard lasts for one request and a page asks for them several times.
     */
    private @CheckForNull List<Tab> tabs;

    /**
     * The views the current user can pin here, by key, looked up once like {@link #tabs}.
     */
    private @CheckForNull Map<String, ViewTab.Choice> viewChoices;

    /**
     * Whether the current user can see an item here, looked up once like {@link #tabs}.
     */
    private @CheckForNull Boolean visibleItems;

    private Dashboard(@NonNull ItemGroup<?> owner) {
        this.owner = owner;
    }

    /**
     * The dashboard of an item group: the root dashboard for {@link Jenkins}, a dashboard limited to the group for
     * another item group with a primary view, otherwise {@code null}.
     */
    public static @CheckForNull Dashboard of(@NonNull ItemGroup<?> group) {
        return group instanceof ViewGroup viewGroup && viewGroup.getPrimaryView() != null ? new Dashboard(group) : null;
    }

    /**
     * Whether the current user sees the dashboard at the root URL and at the URLs of other item groups.
     */
    public static boolean isEnabled() {
        return new NewDashboardPageUserExperimentalFlag().getFlagValue();
    }

    /**
     * Finds a tab of the dashboard of an item group for a URL token, if the current user sees the dashboard.
     *
     * @return the tab, or {@code null} if there is none, or the current user does not see the dashboard
     * @see #getTab(String)
     */
    public static @CheckForNull Tab findTab(@NonNull ItemGroup<?> group, @NonNull String token) {
        if (!isEnabled()) {
            return null;
        }
        Dashboard dashboard = of(group);
        return dashboard == null ? null : dashboard.getTab(token);
    }

    /**
     * Finds a tab of the dashboard of a view's owner for a URL token, when the current request reached the view
     * through a URL of its owner, as the owner's page is then the view's.
     *
     * @return the tab, or {@code null} if there is none, the view was reached through its own URL, or the current
     *     user does not see the dashboard
     */
    @Restricted(NoExternalUse.class)
    public static @CheckForNull Tab findTab(@NonNull View view, @NonNull String token) {
        StaplerRequest2 request = Stapler.getCurrentRequest2();
        if (request == null || !(view.getOwner() instanceof ItemGroup<?> group) || !isShownAtOwnerUrl(view, request)) {
            return null;
        }
        return findTab(group, token);
    }

    /**
     * The item group whose items this dashboard shows: {@link Jenkins} or another item group with views.
     */
    public @NonNull ItemGroup<?> getOwner() {
        return owner;
    }

    /**
     * Whether this is the dashboard of the root of Jenkins.
     */
    public boolean isRoot() {
        return owner instanceof Jenkins;
    }

    /**
     * The prefix of the full names of the items inside {@link #getOwner()}, such as {@code team/}, or
     * empty for the root, which contains every item.
     */
    @Restricted(NoExternalUse.class)
    public @NonNull String getItemPrefix() {
        return isRoot() ? "" : getOwner().getFullName() + '/';
    }

    /**
     * Whether an item is inside {@link #getOwner()}, at any depth.
     */
    public boolean contains(@NonNull Item item) {
        return item.getFullName().startsWith(getItemPrefix());
    }

    /**
     * Finds an item that the current user can see, along with every folder containing it, as needed to open its
     * page. Not every item group checks the permission of the items it returns, so the item's own is checked too.
     *
     * @return the item, or {@code null} if there is none of that type or the current user cannot see it
     */
    static <T extends Item> @CheckForNull T visible(@NonNull String fullName, @NonNull Class<T> type) {
        // Null when the current user cannot read a folder containing the item
        T item = Jenkins.get().getItemByFullNameOrNull(fullName, type);
        return item != null && item.hasPermission(Item.READ) ? item : null;
    }

    private @NonNull ViewGroup getViewGroup() {
        return (ViewGroup) getOwner();
    }

    /**
     * Whether the current user can see any item directly inside {@link #getOwner()}, stopping at the first one.
     */
    private boolean hasVisibleItems() {
        if (visibleItems == null) {
            // The items of Jenkins, unlike those of other groups, can be checked without first listing every visible one
            Stream<? extends Item> items = getOwner() instanceof Jenkins jenkins
                    ? jenkins.getItemMap().values().stream()
                    : getOwner().getItemsStream();
            visibleItems = items.anyMatch(item -> item.hasPermission(Item.READ));
        }
        return visibleItems;
    }

    /**
     * The page shown when there is nothing to list: the empty state of the "All" view of {@link #getOwner()},
     * whichever view is the primary one. For the root of Jenkins, that is the welcome page.
     * Its empty state offers to create a job, so it is {@code null} for an owner that users cannot add items to
     * themselves, such as a multibranch project, unless its primary view is an "All" view.
     */
    @Restricted(NoExternalUse.class)
    public @CheckForNull View getEmptyStateView() {
        ViewGroup group = getViewGroup();
        if (group.getPrimaryView() instanceof AllView all) {
            return all;
        }
        return group instanceof ModifiableItemGroup<?> ? new AllView(AllView.DEFAULT_VIEW_NAME, group) : null;
    }

    /**
     * The empty state the Recent tab shows instead of its builds, as the All tab does, while the current user can see
     * no item here: {@link #getEmptyStateView()}, when it has something to offer this user. That is a way to sign in,
     * to create an item, or at the root to set up agents, as its {@code noJob} view decides. Otherwise {@code null},
     * and the tab says that nothing has run.
     */
    @Restricted(NoExternalUse.class)
    public @CheckForNull View getWelcomeView() {
        if (hasVisibleItems()) {
            return null;
        }
        View view = getEmptyStateView();
        if (view == null) {
            return null;
        }
        if (Functions.isAnonymous()
                || view.getOwner().getItemGroup() instanceof AccessControlled group && group.hasPermission(Item.CREATE)) {
            return view;
        }
        Jenkins jenkins = Jenkins.get();
        boolean canSetUpAgents = isRoot()
                && jenkins.hasPermission(Computer.CREATE)
                && jenkins.clouds.isEmpty()
                && jenkins.getNodes().isEmpty();
        return canSetUpAgents ? view : null;
    }

    /**
     * The description this dashboard shows: that of the owner, if it is an item such as a folder, otherwise that of
     * its primary view, which the root of Jenkins shows on its page without the dashboard.
     */
    @Restricted(NoExternalUse.class)
    public @NonNull Description getShownDescription() {
        if (getOwner() instanceof AbstractItem item) {
            return new Description(item, item.getDescription(), Item.CONFIGURE, item.getUrl());
        }
        View view = getViewGroup().getPrimaryView();
        return new Description(view, view.getDescription(), View.CONFIGURE, view.getViewUrl());
    }

    /**
     * Whether a tab shows {@link #getShownDescription()}: all but the tabs of views, which show the view's own description
     * instead, as each view's page does without the dashboard.
     */
    @Restricted(NoExternalUse.class)
    public boolean showsDescription(@NonNull Tab tab) {
        return !(tab instanceof ViewTab);
    }

    /**
     * A description shown on a dashboard, and what is needed to change it.
     */
    @Restricted(NoExternalUse.class)
    public static final class Description {
        private final AccessControlled owner;
        private final String text;
        private final Permission permission;
        private final String ownerUrl;

        Description(@NonNull AccessControlled owner, @CheckForNull String text, @NonNull Permission permission, @NonNull String ownerUrl) {
            this.owner = owner;
            this.text = text;
            this.permission = permission;
            this.ownerUrl = ownerUrl;
        }

        /**
         * What the description belongs to, whose permissions decide who can change it.
         */
        public @NonNull AccessControlled getOwner() {
            return owner;
        }

        public @CheckForNull String getText() {
            return text;
        }

        /**
         * The permission on {@link #getOwner()} needed to change the description.
         */
        public @NonNull Permission getPermission() {
            return permission;
        }

        /**
         * Where a new description is submitted to, relative to the root URL.
         */
        public @NonNull String getSubmissionUrl() {
            return ownerUrl + "submitDescription";
        }
    }

    @Override
    public String getDisplayName() {
        return isRoot() ? Messages.Dashboard_DisplayName() : getOwner().getDisplayName();
    }

    /**
     * The page title: the display name, including the item groups containing the owner.
     */
    @Restricted(NoExternalUse.class)
    public String getFullDisplayName() {
        return isRoot() ? Messages.Dashboard_DisplayName() : getOwner().getFullDisplayName();
    }

    @Override
    public String getSearchUrl() {
        return getUrl();
    }

    /**
     * The URL of the page, relative to the root URL: empty for the root, otherwise the URL of the owner,
     * such as {@code job/team/}.
     */
    public String getUrl() {
        return isRoot() ? "" : getOwner().getUrl();
    }

    @Override
    public Search getSearch() {
        return getOwner() instanceof SearchableModelObject searchable ? searchable.getSearch() : Jenkins.get().getSearch();
    }

    @Override
    protected SearchIndexBuilder makeSearchIndex() {
        return new SearchIndexBuilder();
    }

    /**
     * The tabs to show: Recent, All and on the root dashboard the views the current user pinned, in their order, then
     * those of plugins, in extension order.
     */
    public @NonNull List<Tab> getDashboardTabs() {
        if (tabs == null) {
            boolean root = isRoot();
            tabs = getActions(Tab.class).stream()
                    .filter(e -> e.getIconFileName() != null)
                    .filter(e -> root || e instanceof ShownInItemGroups)
                    .toList();
        }
        return tabs;
    }

    /**
     * The URL token of the first tab without a URL name.
     */
    static final String UNNAMED_TAB = "defaultTab";

    /**
     * The tab shown at the URL of the dashboard: the first tab that shows on the dashboard's own page, which is the
     * first the current user put in their {@linkplain DashboardUserProperty#getTabOrder() order} unless that is a
     * view whose page the dashboard links to.
     */
    @Restricted(NoExternalUse.class)
    public @CheckForNull Tab getDefaultTab() {
        return getDashboardTabs().stream().filter(Dashboard::isShownHere).findFirst().orElse(null);
    }

    /**
     * The first tab without a URL name, reachable at {@code defaultTab/} when it is not the default tab, so that it
     * and its endpoints have a URL. Later tabs without a URL name are not reachable.
     */
    private static @CheckForNull Tab getUnnamedTab(@NonNull List<Tab> tabs) {
        return tabs.stream().filter(t -> t.getUrlName() == null).findFirst().orElse(null);
    }

    /**
     * Whether a tab shows on the dashboard's own page, rather than linking to a page of its own, as a
     * {@link ViewTab} of a view that the dashboard does not list does.
     */
    static boolean isShownHere(@NonNull Tab tab) {
        return !(tab instanceof ViewTab view) || view.isListed();
    }

    /**
     * The URL of a tab, relative to the root URL: the URL of the dashboard for the default tab, otherwise below it,
     * at {@code defaultTab/} for a tab without a URL name, or the page of its own that a tab links to.
     *
     * @param defaultTab the tab from {@link #getDefaultTab()}, which callers listing every tab look up once
     */
    private @NonNull String getTabUrl(@NonNull Tab tab, @CheckForNull Tab defaultTab) {
        String externalUrl = tab instanceof ViewTab view ? view.getExternalUrl() : null;
        if (externalUrl != null) {
            return externalUrl;
        }
        if (defaultTab != null && isSameTab(defaultTab, tab)) {
            return getUrl();
        }
        return getUrl() + (tab.getUrlName() == null ? UNNAMED_TAB : tab.getUrlName()) + '/';
    }

    /**
     * The same actions as the primary view of the owner, plus a menu of the owner's views.
     */
    @Override
    @Restricted(NoExternalUse.class)
    public List<Action> getAppBarActions() {
        return appBarActions(new ArrayList<>(getViewGroup().getPrimaryView().getAppBarActions()));
    }

    /**
     * The actions of the app bar on a tab: on the tab of a view, those of the view, such as to edit it, as on its own
     * page; on other tabs, {@link #getAppBarActions()}.
     */
    @Restricted(NoExternalUse.class)
    public @NonNull List<Action> getAppBarActionsFor(@NonNull Tab tab) {
        if (!(tab instanceof ViewTab viewTab)) {
            return getAppBarActions();
        }
        View view = viewTab.getView();
        List<Action> actions = new ArrayList<>();
        for (Action action : view.getAppBarActions()) {
            // Relative to the view, not to the tab's URL
            actions.add(new BaseUrlAction(action, view.getViewUrl()));
        }
        return appBarActions(actions);
    }

    private @NonNull List<Action> appBarActions(@NonNull List<Action> actions) {
        // View URLs are relative to the root URL, wherever the menu is opened
        actions.add(new BaseUrlAction(new ViewsAction(getViewGroup()), ""));
        if (isRoot()) {
            actions.add(new BaseUrlAction(new QueueOverview.LinkAction(), ""));
        }
        actions.sort(Comparator.comparingInt((Action a) -> a.getGroup().getOrder())
                .thenComparing(a -> Objects.requireNonNullElse(a.getDisplayName(), "")));
        return actions;
    }

    @Override
    public ModelObjectWithContextMenu.ContextMenu doContextMenu(StaplerRequest2 request, StaplerResponse2 response) {
        return new ModelObjectWithContextMenu.ContextMenu().addAppBarActions(getAppBarActions(), request);
    }

    /**
     * The views the current user can pin to the root dashboard as tabs, by key, or none where they cannot pin views:
     * on another item group's dashboard, or when they are anonymous.
     */
    @NonNull
    Map<String, ViewTab.Choice> getViewChoices() {
        if (viewChoices == null) {
            User user = User.current();
            viewChoices = isRoot() && user != null ? ViewTab.choices(user) : Map.of();
        }
        return viewChoices;
    }

    /**
     * Whether the current user has views to choose from as tabs.
     */
    @Restricted(NoExternalUse.class)
    public boolean hasViewChoices() {
        return !getViewChoices().isEmpty();
    }

    /**
     * The rows of the dialog in which the current user chooses and orders the tabs: Recent, All and the views they
     * pinned, as the tabs show them, then the other views they can pin. Empty where they cannot choose: on another
     * item group's dashboard, or when they are anonymous.
     */
    @Restricted(NoExternalUse.class)
    public @NonNull List<TabChoice> getTabChoices() {
        if (!isRoot() || User.current() == null) {
            return List.of();
        }
        Map<String, ViewTab.Choice> others = new LinkedHashMap<>(getViewChoices());
        List<TabChoice> rows = new ArrayList<>();
        for (Tab tab : getDashboardTabs()) {
            if (tab instanceof RecentTab) {
                rows.add(new TabChoice(DashboardUserProperty.RECENT_KEY, tab, null));
            } else if (tab instanceof AllTab) {
                rows.add(new TabChoice(DashboardUserProperty.ALL_KEY, tab, null));
            } else if (tab instanceof ViewTab view) {
                others.remove(view.key());
                rows.add(new TabChoice(view.key(), null, view.choice()));
            }
        }
        others.values().forEach(view -> rows.add(new TabChoice(view.key(), null, view)));
        return rows;
    }

    /**
     * A row of the dialog in which the user chooses the tabs: Recent or All, which are always shown, or a view.
     *
     * @param key the key of the tab in {@link DashboardUserProperty#getTabOrder()}
     * @param builtIn Recent or All, otherwise {@code null}
     * @param view the view, otherwise {@code null}
     */
    @Restricted(NoExternalUse.class)
    public record TabChoice(@NonNull String key, @CheckForNull Tab builtIn, @CheckForNull ViewTab.Choice view) {

        public String displayName() {
            return view != null ? view.view().getDisplayName() : Objects.requireNonNull(builtIn).getDisplayName();
        }
    }

    /**
     * Whether the tabs are shown while a tab is open. They are not while every tab would show the welcome page, as
     * Recent and All do when the user can see no item, unless there are other tabs or the user chose the tabs.
     */
    @Restricted(NoExternalUse.class)
    public boolean showsTabs(@NonNull Tab current) {
        if (!(current instanceof RecentTab || current instanceof AllTab)
                || getDashboardTabs().stream().anyMatch(t -> !(t instanceof RecentTab || t instanceof AllTab))) {
            return true;
        }
        DashboardUserProperty preferences = DashboardUserProperty.forCurrentUser();
        return preferences != null && preferences.hasChosenTabs() || getWelcomeView() == null;
    }

    /**
     * The types of view the current user can create from the root dashboard, for everyone or, if {@code personal},
     * for themselves only, as each has its own: empty if they cannot create views there.
     */
    @Restricted(NoExternalUse.class)
    public @NonNull List<ViewDescriptor> getViewTypes(boolean personal) {
        User user = User.current();
        ModifiableViewGroup group = !isRoot() || user == null ? null
                : personal ? user.getProperty(MyViewsProperty.class) : Jenkins.get();
        return group != null && group.hasPermission(View.CREATE) ? ViewTab.viewTypes(group) : List.of();
    }

    /**
     * Finds the tab for a URL token: a tab's URL name, or {@code defaultTab} for the first tab without a URL name,
     * or else {@link #getDefaultTab()}. The token is decoded, so it also matches a URL name that is encoded, such as
     * that of a {@link ViewTab}.
     */
    @Restricted(NoExternalUse.class)
    public @CheckForNull Tab getTab(@NonNull String token) {
        if (UNNAMED_TAB.equals(token)) {
            Tab unnamed = getUnnamedTab(getDashboardTabs());
            return unnamed != null ? unnamed : getDefaultTab();
        }
        String encoded = Util.rawEncode(token);
        for (Tab tab : getDashboardTabs()) {
            if ((token.equals(tab.getUrlName()) || encoded.equals(tab.getUrlName())) && isShownHere(tab)) {
                return tab;
            }
        }
        // A view the current user has not pinned, which the dashboard lists all the same when its page is opened
        ViewTab view = ViewTab.find(this, token);
        return view != null && view.isListed() ? view : null;
    }

    /**
     * The tabs to show while one of them is open, with their URLs: the dashboard's tabs, then the open tab if it is
     * not one of them, such as a view the current user has not pinned.
     */
    @Restricted(NoExternalUse.class)
    public @NonNull List<TabLink> getTabLinks(@NonNull Tab current) {
        Tab defaultTab = getDefaultTab();
        List<TabLink> links = new ArrayList<>();
        boolean currentShown = false;
        for (Tab tab : getDashboardTabs()) {
            boolean selected = isSameTab(tab, current);
            currentShown |= selected;
            links.add(new TabLink(tab, getTabUrl(tab, defaultTab), selected));
        }
        if (!currentShown) {
            links.add(new TabLink(current, getTabUrl(current, defaultTab), true));
        }
        return links;
    }

    /**
     * A tab as the tab bar shows it.
     *
     * @param url the URL of the tab, relative to the root URL
     * @param selected whether it is the open tab
     */
    @Restricted(NoExternalUse.class)
    public record TabLink(@NonNull Tab tab, @NonNull String url, boolean selected) {}

    /**
     * Whether two tabs are the same tab. Tabs are created per request, so they are compared by type and URL.
     */
    private static boolean isSameTab(@NonNull Tab tab, @NonNull Tab other) {
        return tab.getClass() == other.getClass() && Objects.equals(tab.getUrlName(), other.getUrlName());
    }

    /**
     * The dashboard whose tabs show on the page of a view: that of the group the view belongs to, or the root
     * dashboard for the current user's own views. Not for their "All" view, whose page is where they keep their
     * views, with tabs of its own.
     *
     * @return {@code null} without the experimental dashboard, for a view of another user, or for the current user's
     *     "All" view
     */
    @Restricted(NoExternalUse.class)
    public static @CheckForNull Dashboard forView(@NonNull View view) {
        if (!isEnabled()) {
            return null;
        }
        if (view.getOwner() instanceof ItemGroup<?> group) {
            return of(group);
        }
        return ViewTab.isOfCurrentUser(view) && view.getClass() != AllView.class ? of(Jenkins.get()) : null;
    }

    /**
     * Whether a view is an "All" view of the dashboard's owner, which lists the same items as {@link AllTab}.
     */
    private boolean isAllViewOfOwner(@NonNull View view) {
        return view.getClass() == AllView.class && view.getOwner() == owner;
    }

    /**
     * The tab of a view on this dashboard: {@link AllTab} for the owner's "All" view, the tab of a view the current
     * user pinned, or else a tab of its own.
     */
    @Restricted(NoExternalUse.class)
    public @NonNull Tab getTabOf(@NonNull View view) {
        boolean allView = isAllViewOfOwner(view);
        for (Tab tab : getDashboardTabs()) {
            if (allView ? tab instanceof AllTab : tab instanceof ViewTab v && v.getView() == view) {
                return tab;
            }
        }
        return ViewTab.of(this, view);
    }

    /**
     * Where the page of a view that the dashboard lists goes instead, relative to the root URL: the view's tab, so
     * that it shows the same way wherever it is opened from, such as a bookmark of its page or after configuring it.
     *
     * @return {@code null} if the view keeps its own page, as one that the dashboard does not list does, or without
     *     the experimental dashboard. Also {@code null} for a user without {@link View#READ} on the view, such as one
     *     who can see none of its items: the view's page still shows to them, but its tab would not.
     */
    @Restricted(NoExternalUse.class)
    public static @CheckForNull String tabUrlOf(@NonNull View view) {
        Dashboard dashboard = forView(view);
        if (dashboard == null || !(dashboard.isAllViewOfOwner(view) || ViewTab.isListed(view)) || !view.hasPermission(View.READ)) {
            return null;
        }
        return dashboard.getTabUrl(dashboard.getTabOf(view), dashboard.getDefaultTab());
    }

    /**
     * The actions of the page of a view that shows the dashboard's tabs: the view's own, plus a menu of the views
     * next to it, as on the dashboard.
     */
    @Restricted(NoExternalUse.class)
    public @NonNull List<Action> getAppBarActionsOf(@NonNull View view) {
        List<Action> actions = new ArrayList<>(view.getAppBarActions());
        actions.add(new BaseUrlAction(new ViewsAction(view.getOwner()), ""));
        actions.sort(Actionable.APP_BAR_ORDER);
        return actions;
    }

    /**
     * The dashboard to show on a view's page: the dashboard of the view's owner, when the request is for a URL of
     * the owner itself, such as the root URL or {@code /view/all/job/team/}, which the owner serves through its
     * primary view. Otherwise {@code null}, such as for the view's own URL, {@code /view/all/} or
     * {@code /job/team/view/all/}.
     */
    @Restricted(NoExternalUse.class)
    public static @CheckForNull Dashboard forViewPage(@NonNull View view, @NonNull StaplerRequest2 request) {
        if (!(view.getOwner() instanceof ItemGroup<?> group)) {
            return null;
        }
        Dashboard dashboard = of(group);
        return dashboard != null && isShownAtOwnerUrl(view, request) ? dashboard : null;
    }

    /**
     * Whether the request reached a view through a URL of its owner, which hands over to its primary view without
     * adding to the URL, rather than through the view's own URL.
     */
    private static boolean isShownAtOwnerUrl(@NonNull View view, @NonNull StaplerRequest2 request) {
        List<Ancestor> ancestors = request.getAncestors();
        for (int i = ancestors.size() - 1; i > 0; i--) {
            if (ancestors.get(i).getObject() == view) {
                Ancestor owner = ancestors.get(i - 1);
                return owner.getObject() == view.getOwner() && owner.getUrl().equals(ancestors.get(i).getUrl());
            }
        }
        return false;
    }

    /**
     * Marks a tab that also shows on the dashboards of item groups other than {@link Jenkins}. Other tabs show on
     * the root dashboard only, so a tab that lists things from across Jenkins doesn't show them in an item group.
     *
     * <p>Such a tab must show only what is inside {@link Dashboard#getOwner()} of the dashboard it was created for,
     * for example by checking each item with {@link Dashboard#contains(Item)}, and must check that the current user
     * can see each item and the item groups containing it.
     */
    public interface ShownInItemGroups {}

    /**
     * Lists the views of the owner, so they are one click away from the dashboard.
     */
    @Restricted(NoExternalUse.class)
    static final class ViewsAction implements Action {

        private final ViewGroup owner;

        ViewsAction(@NonNull ViewGroup owner) {
            this.owner = owner;
        }

        @Override
        public String getIconFileName() {
            return "symbol-list";
        }

        @Override
        public String getDisplayName() {
            return Messages.Dashboard_Views();
        }

        @Override
        public String getUrlName() {
            return null;
        }

        @Override
        public Group getGroup() {
            // A submenu of the overflow menu, as the app bar does not show dropdowns as top-level buttons
            return Group.FIRST_IN_MENU;
        }

        @Override
        public Event getEvent() {
            List<Action> views = owner.getViews().stream()
                    .<Action>map(ViewLinkAction::new)
                    .toList();
            return DropdownEvent.of(views);
        }
    }

    private record ViewLinkAction(View view) implements Action {

        @Override
        public String getIconFileName() {
            return view.getIconFileName() == null ? "symbol-list" : view.getIconFileName();
        }

        @Override
        public String getDisplayName() {
            return view.getDisplayName();
        }

        @Override
        public String getUrlName() {
            return view.getViewUrl();
        }

        @Override
        public Event getEvent() {
            return LinkEvent.of(view.getViewUrl());
        }
    }
}
