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
import hudson.model.User;
import hudson.model.UserProperty;
import hudson.model.UserPropertyDescriptor;
import hudson.model.userproperty.UserPropertyCategory;
import hudson.util.ListBoxModel;
import java.util.List;
import jenkins.model.Jenkins;
import jenkins.model.Tab;
import org.jenkinsci.Symbol;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.DataBoundSetter;

/**
 * A user's preferences for the experimental {@link Dashboard}: which tab it opens on, and how many items its lists
 * load at a time.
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

        public ListBoxModel doFillDefaultTabItems() {
            ListBoxModel items = new ListBoxModel();
            Dashboard dashboard = Dashboard.of(Jenkins.get());
            Tab defaultTab = dashboard == null ? null : dashboard.getDefaultTabWithoutPreference();
            items.add(defaultTab == null
                    ? Messages.DashboardUserProperty_DefaultTab_Default()
                    : Messages.DashboardUserProperty_DefaultTab_DefaultNamed(defaultTab.getDisplayName()), "");
            if (dashboard != null) {
                List<Tab> tabs = dashboard.getDashboardTabs();
                Tab unnamed = Dashboard.getUnnamedTab(tabs);
                for (Tab tab : tabs) {
                    // Of the tabs without a URL name, only the first can be reached, by the same token as its URL
                    String value = tab == unnamed ? Dashboard.UNNAMED_TAB : tab.getUrlName();
                    if (value != null) {
                        String displayName = tab.getDisplayName();
                        items.add(displayName != null ? displayName : value, value);
                    }
                }
            }
            return items;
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
