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

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.model.FreeStyleProject;
import hudson.model.Item;
import hudson.model.ListView;
import hudson.model.User;
import hudson.model.View;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import jenkins.model.Jenkins;
import jenkins.model.Tab;
import jenkins.model.TransientActionFactory;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import org.htmlunit.HttpMethod;
import org.htmlunit.WebRequest;
import org.htmlunit.html.DomElement;
import org.htmlunit.html.HtmlForm;
import org.htmlunit.html.HtmlPage;
import org.htmlunit.html.HtmlSelect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.MockFolder;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class DashboardUserPropertyTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ).everywhere().to("alice", "bob"));
        User.getById("alice", true).addProperty(new UserExperimentalFlagsProperty(Map.of("new-dashboard-page.flag", "true")));
    }

    @Test
    void dashboardOpensOnTheTabTheUserChose() throws Exception {
        j.createFolder("team");
        preferences("alice", "all", 0);
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("");
            assertThat(currentTab(page), is("All"));
            assertThat(tabLinks(page), contains(j.contextPath + "/recent/", j.contextPath + "/"));
            assertThat(page.querySelector(".app-dashboard-items"), notNullValue());

            HtmlPage recent = wc.goTo("recent/");
            assertThat(currentTab(recent), is("Recent"));
            assertThat(((DomElement) recent.querySelector("#dashboard-recent")).getAttribute("data-rows-url"),
                    is(j.contextPath + "/recent/rows"));
            wc.goTo("recent/rows", null);

            // Folders' dashboards too
            HtmlPage folder = wc.goTo("job/team/");
            assertThat(currentTab(folder), is("All"));
            assertThat(tabLinks(folder), contains(j.contextPath + "/job/team/recent/", j.contextPath + "/job/team/"));
        }
    }

    @Test
    void tabsWithoutAUrlNameKeepTheirOwnUrlWhenTheUserChoseAnotherTab() throws Exception {
        j.createFreeStyleProject("pinned");
        j.createFreeStyleProject("other");
        preferences("alice", "all", 0);
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("");
            assertThat(currentTab(page), is("All"));
            assertThat(tabLinks(page), contains(j.contextPath + "/recent/", j.contextPath + "/",
                    j.contextPath + "/defaultTab/"));

            HtmlPage pinned = wc.goTo("defaultTab/");
            assertThat(currentTab(pinned), is("Pinned"));
            assertThat(((DomElement) pinned.querySelector(".app-dashboard-items")).getAttribute("data-items-url"),
                    is(j.contextPath + "/defaultTab/items"));
            assertThat(rowLabels(pinned), contains("pinned"));
            assertThat(rowLabels((HtmlPage) wc.goTo("defaultTab/items?start=0", null)), contains("pinned"));
        }
    }

    @Test
    void tabsWithoutAUrlNameCanBeChosenAsTheDefault() throws Exception {
        j.createFreeStyleProject("pinned");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlForm form = wc.goTo("user/alice/preferences/").getFormByName("config");
            wc.waitForBackgroundJavaScript(10_000);
            HtmlSelect defaultTab = form.getSelectByName("_.defaultTab");
            assertThat(defaultTab.getOptions().stream().map(o -> o.getText() + "=" + o.getValueAttribute()).toList(),
                    contains("Default (Recent)=", "Recent=recent", "All=all", "Pinned=defaultTab"));
            defaultTab.setSelectedAttribute("defaultTab", true);
            j.submit(form);
        }
        assertThat(User.getById("alice", false).getProperty(DashboardUserProperty.class).getDefaultTab(), is("defaultTab"));
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("");
            assertThat(currentTab(page), is("Pinned"));
            assertThat(tabLinks(page), contains(j.contextPath + "/recent/", j.contextPath + "/all/", j.contextPath + "/"));
            assertThat(rowLabels(page), contains("pinned"));
        }
    }

    @Test
    void dashboardOpensOnRecentByDefaultOrWhenTheChosenTabIsGone() throws Exception {
        preferences("alice", "gone", 0);
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("");
            assertThat(currentTab(page), is("Recent"));
            assertThat(tabLinks(page), contains(j.contextPath + "/", j.contextPath + "/all/"));
            assertThat(currentTab(wc.goTo("recent/")), is("Recent"));
        }
    }

    @Test
    void allTabLoadsAsManyItemsAsTheUserChose() throws Exception {
        for (int i = 0; i < 120; i++) {
            j.createFreeStyleProject(String.format("job-%03d", i));
        }
        MockFolder team = j.createFolder("team");
        for (int i = 0; i < 30; i++) {
            team.createProject(FreeStyleProject.class, String.format("job-%02d", i));
        }
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            preferences("alice", null, 25);
            HtmlPage all = wc.goTo("all/");
            assertThat(rowLabels(all), hasSize(25));
            assertThat(nextStart(all), is("25"));
            HtmlPage folder = (HtmlPage) wc.goTo("all/items?folder=team&start=0", null);
            assertThat(rowLabels(folder), hasSize(ItemListTab.CHILDREN_PAGE_SIZE));

            preferences("alice", null, DashboardUserProperty.ALL_AT_ONCE);
            all = wc.goTo("all/");
            assertThat(rowLabels(all), hasSize(121));
            assertThat(nextStart(all), is(""));
            folder = (HtmlPage) wc.goTo("all/items?folder=team&start=0", null);
            assertThat(rowLabels(folder), hasSize(30));
            assertThat(folder.querySelector(".app-dashboard-items__more"), nullValue());
        }
        // Other users keep the default
        User.getById("bob", true).addProperty(new UserExperimentalFlagsProperty(Map.of("new-dashboard-page.flag", "true")));
        try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
            assertThat(rowLabels(wc.goTo("all/")), hasSize(ItemListTab.PAGE_SIZE));
        }
    }

    @Test
    void preferencesPageSavesTheChoices() throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlForm form = wc.goTo("user/alice/preferences/").getFormByName("config");
            // The choices are filled by script
            wc.waitForBackgroundJavaScript(10_000);
            HtmlSelect defaultTab = form.getSelectByName("_.defaultTab");
            assertThat(defaultTab.getOptions().stream().map(o -> o.getText()).toList(), contains("Default (Recent)", "Recent", "All"));
            defaultTab.setSelectedAttribute("all", true);
            HtmlSelect itemsPerPage = form.getSelectByName("_.itemsPerPage");
            itemsPerPage.setSelectedAttribute(String.valueOf(DashboardUserProperty.ALL_AT_ONCE), true);
            j.submit(form);
        }
        DashboardUserProperty property = User.getById("alice", false).getProperty(DashboardUserProperty.class);
        assertThat(property.getDefaultTab(), is("all"));
        assertThat(property.getItemsPerPage(), is(DashboardUserProperty.ALL_AT_ONCE));
    }

    @Test
    void preferencesConfiguredByAnAdministratorOfferTheViewsTheUserPinned() throws Exception {
        j.jenkins.addView(new ListView("team"));
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ, View.READ).everywhere().to("alice", "bob")
                .grant(Jenkins.ADMINISTER).everywhere().to("admin"));
        User.getById("admin", true).addProperty(new UserExperimentalFlagsProperty(Map.of("new-dashboard-page.flag", "true")));
        DashboardUserProperty property = new DashboardUserProperty();
        property.setPinnedViews(List.of("team"));
        property.setDefaultTab("view-team");
        User.getById("alice", false).addProperty(property);

        try (JenkinsRule.WebClient wc = j.createWebClient().login("admin")) {
            HtmlForm form = wc.goTo("user/alice/preferences/").getFormByName("config");
            wc.waitForBackgroundJavaScript(10_000);
            HtmlSelect defaultTab = form.getSelectByName("_.defaultTab");
            assertThat(defaultTab.getOptions().stream().map(o -> o.getText()).toList(),
                    contains("Default (Recent)", "Recent", "All", "team"));
            assertThat(defaultTab.getSelectedOptions().get(0).getValueAttribute(), is("view-team"));
            j.submit(form);
        }
        assertThat(User.getById("alice", false).getProperty(DashboardUserProperty.class).getDefaultTab(), is("view-team"));

        try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
            wc.setThrowExceptionOnFailingStatusCode(false);
            WebRequest request = new WebRequest(wc.createCrumbedUrl(
                    "user/alice/descriptorByName/" + DashboardUserProperty.class.getName() + "/fillDefaultTabItems"),
                    HttpMethod.POST);
            assertThat(wc.getPage(request).getWebResponse().getStatusCode(), is(403));
        }
    }

    @Test
    void preferencesAreHiddenWithoutTheDashboard() throws Exception {
        User.getById("bob", true).addProperty(new UserExperimentalFlagsProperty(Map.of("new-dashboard-page.flag", "false")));
        try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
            HtmlForm form = wc.goTo("user/bob/preferences/").getFormByName("config");
            assertThat(form.getSelectsByName("_.defaultTab"), hasSize(0));
        }
    }

    /**
     * A tab without a URL name, as a plugin may add.
     */
    public static final class PinnedTab extends ItemListTab {
        PinnedTab(Dashboard dashboard) {
            super(dashboard);
        }

        @Override
        public String getIconFileName() {
            return "symbol-star";
        }

        @Override
        public String getDisplayName() {
            return "Pinned";
        }

        @Override
        public String getUrlName() {
            return null;
        }

        @NonNull
        @Override
        public Iterable<? extends Item> getItems() {
            return List.of(Jenkins.get().getItem("pinned"));
        }
    }

    @TestExtension({"tabsWithoutAUrlNameKeepTheirOwnUrlWhenTheUserChoseAnotherTab", "tabsWithoutAUrlNameCanBeChosenAsTheDefault"})
    public static final class PinnedTabFactory extends TransientActionFactory<Dashboard> {
        @Override
        public Class<Dashboard> type() {
            return Dashboard.class;
        }

        @NonNull
        @Override
        public Collection<? extends Tab> createFor(@NonNull Dashboard target) {
            return List.of(new PinnedTab(target));
        }
    }

    private static void preferences(String user, String defaultTab, int itemsPerPage) throws Exception {
        DashboardUserProperty property = new DashboardUserProperty();
        property.setDefaultTab(defaultTab);
        property.setItemsPerPage(itemsPerPage);
        User.getById(user, true).addProperty(property);
    }

    private static String currentTab(HtmlPage page) {
        DomElement tab = page.querySelector("[data-testid=dashboard-tabs] a[aria-current=page]");
        DomElement badge = tab.querySelector(".jenkins-badge");
        String text = tab.getTextContent();
        return (badge == null ? text : text.replace(badge.getTextContent(), "")).trim();
    }

    private static List<String> tabLinks(HtmlPage page) {
        return page.querySelectorAll("[data-testid=dashboard-tabs] a").stream()
                .map(n -> ((DomElement) n).getAttribute("href"))
                .toList();
    }

    private static List<String> rowLabels(HtmlPage page) {
        return page.querySelectorAll(".jenkins-item-list__item__label").stream()
                .map(n -> n.getTextContent().trim())
                .toList();
    }

    private static String nextStart(HtmlPage page) {
        List<DomElement> pages = page.querySelectorAll(".app-dashboard-items__page").stream().map(DomElement.class::cast).toList();
        return pages.get(pages.size() - 1).getAttribute("data-next-start");
    }
}
