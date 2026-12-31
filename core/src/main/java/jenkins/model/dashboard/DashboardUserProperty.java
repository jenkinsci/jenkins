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
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;
import jenkins.model.Jenkins;
import jenkins.model.Tab;
import net.sf.json.JSONObject;
import org.jenkinsci.Symbol;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.AncestorInPath;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.DataBoundSetter;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;
import org.kohsuke.stapler.interceptor.RequirePOST;
import org.kohsuke.stapler.verb.POST;

/**
 * A user's preferences for the experimental {@link Dashboard}: which tab it opens on, how many items its lists
 * load at a time, and which views it shows as tabs.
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
     * The URL name of the tab to open on, or {@code null} for the dashboard's own default.
     */
    private String defaultTab;

    /**
     * How many items a list loads at a time, {@link #ALL_AT_ONCE}, or 0 for the default.
     */
    private int itemsPerPage;

    /**
     * The views the root dashboard shows as tabs, in order, as {@linkplain ViewTab#keyOf(hudson.model.View, boolean) keys}.
     * Views that no longer exist, or that the user can no longer see, are left out of the tabs.
     */
    private List<String> pinnedViews;

    /**
     * The keys of the views the user unpinned although they are {@linkplain PinnedByDefaultViewProperty pinned by
     * default}.
     */
    private List<String> unpinnedViews;

    /**
     * The keys of the pinned views that the user kept as they were {@linkplain PinnedByDefaultViewProperty pinned by
     * default}, rather than pinning them themselves, so that they go when the view is no longer pinned by default.
     */
    private List<String> defaultViews;

    @DataBoundConstructor
    public DashboardUserProperty() {}

    public @CheckForNull String getDefaultTab() {
        return defaultTab;
    }

    @DataBoundSetter
    public void setDefaultTab(@CheckForNull String defaultTab) {
        this.defaultTab = Util.fixEmptyAndTrim(defaultTab);
    }

    public int getItemsPerPage() {
        return itemsPerPage;
    }

    @DataBoundSetter
    public void setItemsPerPage(int itemsPerPage) {
        this.itemsPerPage = itemsPerPage == ALL_AT_ONCE || itemsPerPage > 0 ? itemsPerPage : 0;
    }

    public @NonNull List<String> getPinnedViews() {
        return pinnedViews == null ? List.of() : List.copyOf(pinnedViews);
    }

    @DataBoundSetter
    public void setPinnedViews(@CheckForNull List<String> pinnedViews) {
        this.pinnedViews = cleanKeys(pinnedViews);
    }

    /**
     * The views that are not shown as tabs although they are pinned by default, unless the user also pinned them.
     */
    public @NonNull List<String> getUnpinnedViews() {
        return unpinnedViews == null ? List.of() : List.copyOf(unpinnedViews);
    }

    @DataBoundSetter
    public void setUnpinnedViews(@CheckForNull List<String> unpinnedViews) {
        this.unpinnedViews = cleanKeys(unpinnedViews);
    }

    /**
     * The pinned views that are only pinned while they are pinned by default for the user.
     */
    public @NonNull List<String> getDefaultViews() {
        return defaultViews == null ? List.of() : List.copyOf(defaultViews);
    }

    @DataBoundSetter
    public void setDefaultViews(@CheckForNull List<String> defaultViews) {
        this.defaultViews = cleanKeys(defaultViews);
    }

    private static @CheckForNull List<String> cleanKeys(@CheckForNull List<String> views) {
        // Not trimmed, as view names can start or end with spaces
        List<String> keys = views == null ? List.of() : new ArrayList<>(new LinkedHashSet<>(views.stream()
                .filter(key -> key != null && !key.isBlank())
                .toList()));
        return keys.isEmpty() ? null : keys;
    }

    /**
     * Replaces the pinned views with those the user chose.
     *
     * @param chosen the views to pin, in order
     * @param offeredByDefault the views that the user was shown as pinned by default, so that leaving one out unpins
     *     it, unlike one that became pinned by default since
     * @param shownPinnedByDefault those of them that were shown pinned rather than suggested, so that keeping one
     *     pinned keeps it only while it is pinned by default, unlike pinning a suggested one again
     */
    private void choose(@NonNull List<String> chosen, @NonNull List<String> offeredByDefault,
            @NonNull List<String> shownPinnedByDefault) {
        // A view the user pinned themselves stays theirs when it also becomes pinned by default
        Set<String> ownPins = new HashSet<>(getPinnedViews());
        getDefaultViews().forEach(ownPins::remove);
        setDefaultViews(chosen.stream()
                .filter(key -> shownPinnedByDefault.contains(key) && !ownPins.contains(key))
                .toList());
        // Only the views still pinned by default are worth remembering as unpinned
        List<String> unpinned = new ArrayList<>(offeredByDefault);
        unpinned.removeAll(chosen);
        setUnpinnedViews(unpinned);
        setPinnedViews(chosen);
    }

    /**
     * Keeps the user's choices for views that were renamed.
     *
     * @param renaming the new key of a view, given its key, which is the same for a view that was not renamed
     * @return whether they had made one
     */
    boolean renameViews(@NonNull UnaryOperator<String> renaming) {
        List<String> pinned = getPinnedViews().stream().map(renaming).toList();
        List<String> unpinned = getUnpinnedViews().stream().map(renaming).toList();
        List<String> byDefault = getDefaultViews().stream().map(renaming).toList();
        boolean changed = !pinned.equals(getPinnedViews()) || !unpinned.equals(getUnpinnedViews())
                || !byDefault.equals(getDefaultViews());
        setPinnedViews(pinned);
        setUnpinnedViews(unpinned);
        setDefaultViews(byDefault);
        return changed;
    }

    /**
     * Pins a view of Jenkins or of a folder to the root dashboard of the current user, after the views they pinned, or
     * unpins it.
     */
    static void pin(@NonNull View view, boolean pin) throws IOException {
        User user = User.current();
        if (user == null) {
            return;
        }
        DashboardUserProperty property = user.getProperty(DashboardUserProperty.class);
        if (property == null) {
            property = new DashboardUserProperty();
        }
        property.pin(ViewTab.keyOf(view, false), pin,
                PinnedByDefaultViewProperty.isPinnedFor(view, Jenkins.getAuthentication2()));
        // Also saves the user
        user.addProperty(property);
    }

    /**
     * Pins one view, after the others, or unpins it.
     *
     * @param byDefault whether the view is pinned by default for the user, so that unpinning it is remembered
     */
    private void pin(@NonNull String key, boolean pin, boolean byDefault) {
        List<String> pinned = new ArrayList<>(getPinnedViews());
        List<String> unpinned = new ArrayList<>(getUnpinnedViews());
        List<String> kept = new ArrayList<>(getDefaultViews());
        pinned.remove(key);
        unpinned.remove(key);
        kept.remove(key);
        if (pin) {
            pinned.add(key);
        } else if (byDefault) {
            unpinned.add(key);
        }
        setPinnedViews(pinned);
        setUnpinnedViews(unpinned);
        setDefaultViews(kept);
    }

    /**
     * Keeps the pinned, unpinned and default views, which the preferences form does not include.
     */
    @Override
    public UserProperty reconfigure(StaplerRequest2 req, JSONObject form) throws Descriptor.FormException {
        UserProperty property = super.reconfigure(req, form);
        if (property instanceof DashboardUserProperty dashboard) {
            dashboard.pinnedViews = pinnedViews;
            dashboard.unpinnedViews = unpinnedViews;
            dashboard.defaultViews = defaultViews;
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
         * The tabs the user whose preferences are configured can open on: those of the dashboard, with the views that
         * user pinned rather than those of the current user, such as an administrator configuring them.
         */
        @POST
        public ListBoxModel doFillDefaultTabItems(@AncestorInPath User user) {
            User configured = user != null ? user : User.current();
            if (configured != null) {
                configured.checkPermission(Jenkins.ADMINISTER);
            }
            ListBoxModel items = new ListBoxModel();
            Dashboard dashboard = Dashboard.of(Jenkins.get());
            Tab defaultTab = dashboard == null ? null : dashboard.getDefaultTabWithoutPreference();
            items.add(defaultTab == null
                    ? Messages.DashboardUserProperty_DefaultTab_Default()
                    : Messages.DashboardUserProperty_DefaultTab_DefaultNamed(defaultTab.getDisplayName()), "");
            if (dashboard != null) {
                List<Tab> tabs = new ArrayList<>(dashboard.getDashboardTabs());
                // The view tabs follow the built-in tabs, as on the dashboard
                tabs.removeIf(t -> t instanceof ViewTab);
                int afterBuiltIn = 0;
                while (afterBuiltIn < tabs.size()
                        && (tabs.get(afterBuiltIn) instanceof RecentTab || tabs.get(afterBuiltIn) instanceof AllTab)) {
                    afterBuiltIn++;
                }
                tabs.addAll(afterBuiltIn, ViewTab.pinnedFor(dashboard, configured));
                Tab unnamed = Dashboard.getUnnamedTab(tabs);
                for (Tab tab : tabs) {
                    // Of the tabs without a URL name, only the first can be reached, by the same token as its URL
                    String value = tab == unnamed ? Dashboard.UNNAMED_TAB : tab.getUrlName();
                    if (value != null && Dashboard.isShownHere(tab)) {
                        String displayName = tab.getDisplayName();
                        items.add(displayName != null ? displayName : value, value);
                    }
                }
            }
            return items;
        }

        /**
         * Replaces the views the current user pinned to the root dashboard with the {@code view} parameters, in
         * order, then goes back to the dashboard. The {@code byDefault} parameters are the views it offered as pinned
         * by default: those not among the {@code view} parameters stay unpinned.
         */
        @RequirePOST
        public void doPinViews(StaplerRequest2 req, StaplerResponse2 rsp) throws IOException {
            User user = User.current();
            if (user == null) {
                rsp.sendError(StaplerResponse2.SC_FORBIDDEN);
                return;
            }
            DashboardUserProperty property = user.getProperty(DashboardUserProperty.class);
            if (property == null) {
                property = new DashboardUserProperty();
            }
            property.choose(keys(req, "view"), keys(req, "byDefault"), keys(req, "byDefaultPinned"));
            // Also saves the user
            user.addProperty(property);
            rsp.sendRedirect2(req.getContextPath() + '/');
        }

        private static @NonNull List<String> keys(@NonNull StaplerRequest2 req, @NonNull String parameter) {
            String[] values = req.getParameterValues(parameter);
            return values == null ? List.of() : List.of(values);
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
            List<String> pinned = new ArrayList<>(property.getPinnedViews());
            pinned.add(ViewTab.keyOf(view, personal));
            property.setPinnedViews(pinned);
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
