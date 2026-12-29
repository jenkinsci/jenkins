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
import hudson.Extension;
import hudson.Util;
import hudson.model.Descriptor;
import hudson.model.Failure;
import hudson.model.ModifiableViewGroup;
import hudson.model.MyViewsProperty;
import hudson.model.User;
import hudson.model.UserProperty;
import hudson.model.UserPropertyDescriptor;
import hudson.model.View;
import hudson.model.ViewDescriptor;
import hudson.model.userproperty.UserPropertyCategory;
import hudson.util.ListBoxModel;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import jenkins.model.Jenkins;
import net.sf.json.JSONObject;
import org.jenkinsci.Symbol;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.DataBoundSetter;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;
import org.kohsuke.stapler.interceptor.RequirePOST;

/**
 * A user's preferences for the experimental {@link Dashboard}: how many items its lists load at a time, and which
 * tabs it shows, in which order. It opens on the first.
 */
@Restricted(NoExternalUse.class)
public class DashboardUserProperty extends UserProperty {

    /**
     * The value of {@link #getItemsPerPage()} for loading every item at once, rather than a page at a time.
     */
    public static final int ALL_AT_ONCE = -1;

    /**
     * The choices of {@link #getItemsPerPage()} besides the default and {@link #ALL_AT_ONCE}.
     */
    private static final int[] PAGE_SIZES = {25, 50, 100, 250, 500};

    /**
     * The URL name of the tab to open on, as saved before the dashboard opened on the first tab. Moved to the front
     * of {@link #pinnedViews} when loaded.
     */
    private String defaultTab;

    /**
     * How many items a list loads at a time, {@link #ALL_AT_ONCE}, or 0 for the default.
     */
    private int itemsPerPage;

    /**
     * The key of {@link RecentTab} in {@link #getTabOrder()}. View names cannot contain {@code @}, so no view has it.
     */
    static final String RECENT_KEY = "@recent";

    /**
     * The key of {@link AllTab} in {@link #getTabOrder()}.
     */
    static final String ALL_KEY = "@all";

    /**
     * The order of Recent and All when the user has not chosen one.
     */
    static final List<String> DEFAULT_TAB_ORDER = List.of(RECENT_KEY, ALL_KEY);

    /**
     * The tabs the root dashboard shows, in order: {@link #RECENT_KEY}, {@link #ALL_KEY} and the views the user
     * pinned, as {@linkplain ViewTab#keyOf(hudson.model.View, boolean) keys}, or {@code null} for
     * {@link #DEFAULT_TAB_ORDER}. Named for the views only, as it was saved before Recent and All could be moved;
     * lists from then have neither key, and show them first. Views that no longer exist, or that the user can no
     * longer see, are left out of the tabs.
     */
    private List<String> pinnedViews;

    @DataBoundConstructor
    public DashboardUserProperty() {}

    /**
     * Moves the tab that the user chose to open on, before the dashboard opened on the first tab, to the front.
     */
    protected Object readResolve() {
        if (defaultTab != null) {
            String key = keyOfUrlName(defaultTab);
            List<String> order = new ArrayList<>(getTabOrder());
            if (key != null && order.remove(key)) {
                order.add(0, key);
                setTabOrder(order);
            }
            defaultTab = null;
        }
        return this;
    }

    /**
     * The key in {@link #getTabOrder()} of the tab with a URL name, or {@code null} for a tab that has none there,
     * such as one of a plugin.
     */
    private static @CheckForNull String keyOfUrlName(@NonNull String urlName) {
        if (urlName.equals("recent")) {
            return RECENT_KEY;
        }
        if (urlName.equals("all")) {
            return ALL_KEY;
        }
        // As ViewTab names its URL, with the name of the view raw-encoded, which leaves no literal +
        String decoded = URLDecoder.decode(urlName.replace("+", "%2B"), StandardCharsets.UTF_8);
        if (decoded.startsWith("my-view-")) {
            return ViewTab.MY_VIEWS_PREFIX + decoded.substring("my-view-".length());
        }
        return decoded.startsWith("view-") ? decoded.substring("view-".length()) : null;
    }

    public int getItemsPerPage() {
        return itemsPerPage;
    }

    @DataBoundSetter
    public void setItemsPerPage(int itemsPerPage) {
        this.itemsPerPage = itemsPerPage == ALL_AT_ONCE || itemsPerPage > 0 ? itemsPerPage : 0;
    }

    /**
     * The keys of the tabs the root dashboard shows, in order: {@link #RECENT_KEY}, {@link #ALL_KEY}, which are
     * always there, and those of the views the user pinned. The dashboard opens on the first.
     */
    public @NonNull List<String> getTabOrder() {
        return withBuiltInTabs(pinnedViews == null ? List.of() : pinnedViews);
    }

    /**
     * Sets the tabs, as {@link #getTabOrder()} lists them. Recent or All, if left out, go first, as neither can be
     * removed.
     */
    @DataBoundSetter
    public void setTabOrder(@CheckForNull List<String> tabOrder) {
        List<String> keys = withBuiltInTabs(tabOrder == null ? List.of() : tabOrder);
        this.pinnedViews = keys.equals(DEFAULT_TAB_ORDER) ? null : keys;
    }

    /**
     * Whether the user chose tabs: pinned views, or moved Recent or All.
     */
    boolean hasChosenTabs() {
        return pinnedViews != null;
    }

    /**
     * The tabs of {@link #getTabOrder() a user's order}, or {@link #DEFAULT_TAB_ORDER} without preferences, leaving
     * out the keys for which {@code tabOf} has no tab, such as those of views that no longer exist.
     */
    static <T> @NonNull List<T> inTabOrder(@CheckForNull DashboardUserProperty preferences,
                                          @NonNull Function<String, T> tabOf) {
        List<T> tabs = new ArrayList<>();
        for (String key : preferences == null ? DEFAULT_TAB_ORDER : preferences.getTabOrder()) {
            T tab = tabOf.apply(key);
            if (tab != null) {
                tabs.add(tab);
            }
        }
        return tabs;
    }

    static boolean isBuiltInTab(@NonNull String key) {
        return DEFAULT_TAB_ORDER.contains(key);
    }

    /**
     * The keys without duplicates or blanks, and with Recent or All first if they are missing.
     */
    private static @NonNull List<String> withBuiltInTabs(@NonNull List<String> keys) {
        // Not trimmed, as view names can start or end with spaces
        Set<String> result = new LinkedHashSet<>();
        for (String builtIn : DEFAULT_TAB_ORDER) {
            if (!keys.contains(builtIn)) {
                result.add(builtIn);
            }
        }
        for (String key : keys) {
            if (key != null && !key.isBlank()) {
                result.add(key);
            }
        }
        return List.copyOf(result);
    }

    /**
     * Keeps the tabs, which the preferences form does not include.
     */
    @Override
    public UserProperty reconfigure(StaplerRequest2 req, JSONObject form) throws Descriptor.FormException {
        UserProperty property = super.reconfigure(req, form);
        if (property instanceof DashboardUserProperty dashboard) {
            dashboard.pinnedViews = pinnedViews;
        }
        return property;
    }

    /**
     * The preferences of the current user, or {@code null} if they have none or are anonymous.
     */
    static @CheckForNull DashboardUserProperty forCurrentUser() {
        User user = User.current();
        return user == null ? null : user.getProperty(DashboardUserProperty.class);
    }

    /**
     * How many items a list loads at a time for the current user: their preference, or else {@code defaultSize}.
     * {@link Integer#MAX_VALUE} when they load every item at once.
     */
    static int pageSize(int defaultSize) {
        DashboardUserProperty property = forCurrentUser();
        int preferred = property == null ? 0 : property.getItemsPerPage();
        return preferred == ALL_AT_ONCE ? Integer.MAX_VALUE : preferred > 0 ? preferred : defaultSize;
    }

    @Extension
    @Symbol("dashboard")
    public static class DescriptorImpl extends UserPropertyDescriptor {

        @NonNull
        @Override
        public String getDisplayName() {
            return Messages.DashboardUserProperty_DisplayName();
        }

        @Override
        public UserProperty newInstance(User user) {
            return null;
        }

        /**
         * Shown to users who see the dashboard.
         */
        @Override
        public boolean isEnabled() {
            return Dashboard.isEnabled();
        }

        @Override
        public @NonNull UserPropertyCategory getUserPropertyCategory() {
            return UserPropertyCategory.get(UserPropertyCategory.Preferences.class);
        }

        /**
         * Replaces the tabs of the current user's root dashboard with the {@code view} parameters, the keys of
         * {@link #getTabOrder()}, in order, then goes back to the page they were on, the {@code from} parameter, or
         * else to the dashboard.
         */
        @RequirePOST
        public void doPinViews(StaplerRequest2 req, StaplerResponse2 rsp) throws IOException {
            User user = User.current();
            if (user == null) {
                rsp.sendError(StaplerResponse2.SC_FORBIDDEN);
                return;
            }
            String[] views = req.getParameterValues("view");
            DashboardUserProperty property = user.getProperty(DashboardUserProperty.class);
            if (property == null) {
                property = new DashboardUserProperty();
                property.setTabOrder(views == null ? null : List.of(views));
                user.addProperty(property);
            } else {
                property.setTabOrder(views == null ? null : List.of(views));
                user.save();
            }
            String from = req.getParameter("from");
            String contextPath = req.getContextPath();
            // Only a page of Jenkins, so that the form cannot send the user to another site
            boolean safe = from != null && from.startsWith(contextPath + '/') && Util.isSafeToRedirectTo(from);
            rsp.sendRedirect2(safe ? from : contextPath + '/');
        }

        /**
         * The types of view for the {@code newView} page.
         *
         * @see Dashboard#getViewTypes(boolean)
         */
        public @NonNull List<ViewDescriptor> getViewTypes(boolean personal) {
            Dashboard dashboard = Dashboard.of(Jenkins.get());
            return dashboard == null ? List.of() : dashboard.getViewTypes(personal);
        }

        /**
         * Creates a view, for everyone or, if {@code personal}, for the current user only, pins it for the current
         * user, and opens its configuration page, which goes back to the dashboard when the view is
         * {@linkplain ViewTab#isListed() listed} there.
         *
         * @param mode the ID of the type of the view
         */
        @RequirePOST
        public void doCreateView(StaplerRequest2 req, StaplerResponse2 rsp, @QueryParameter String name,
                @QueryParameter String mode, @QueryParameter boolean personal) throws IOException, Descriptor.FormException {
            User user = User.current();
            ModifiableViewGroup owner = user == null ? null
                    : personal ? user.getProperty(MyViewsProperty.class) : Jenkins.get();
            if (owner == null) {
                rsp.sendError(StaplerResponse2.SC_FORBIDDEN);
                return;
            }
            owner.checkPermission(View.CREATE);
            name = Util.fixEmptyAndTrim(name);
            Jenkins.checkGoodName(name);
            ViewDescriptor descriptor = ViewTab.viewTypes(owner).stream()
                    .filter(d -> d.getId().equals(mode))
                    .findFirst()
                    .orElseThrow(() -> new Failure(Messages.DashboardUserProperty_UnknownViewType()));
            owner.getACL().checkCreatePermission(owner, descriptor);
            View view;
            // The lock that Jenkins and MyViewsProperty hold to create views, so that two views cannot get one name
            synchronized (owner) {
                if (owner.getView(name) != null) {
                    throw new Failure(hudson.model.Messages.Hudson_ViewAlreadyExists(name));
                }
                view = descriptor.newInstance(req, new JSONObject().element("name", name));
                owner.addView(view);
            }

            DashboardUserProperty property = user.getProperty(DashboardUserProperty.class);
            if (property == null) {
                property = new DashboardUserProperty();
            }
            List<String> order = new ArrayList<>(property.getTabOrder());
            order.add(ViewTab.keyOf(view, personal));
            property.setTabOrder(order);
            user.addProperty(property);

            // A view the dashboard lists is configured from there, and goes back to it
            rsp.sendRedirect2(req.getContextPath() + '/' + view.getViewUrl()
                    + (ViewTab.isListed(view) ? "configure?from=dashboard" : view.getPostConstructLandingPage()));
        }

        public ListBoxModel doFillItemsPerPageItems() {
            ListBoxModel items = new ListBoxModel();
            items.add(Messages.DashboardUserProperty_ItemsPerPage_Default(ItemListTab.PAGE_SIZE), "0");
            for (int size : PAGE_SIZES) {
                items.add(String.valueOf(size), String.valueOf(size));
            }
            items.add(Messages.DashboardUserProperty_ItemsPerPage_AllAtOnce(), String.valueOf(ALL_AT_ONCE));
            return items;
        }
    }
}
