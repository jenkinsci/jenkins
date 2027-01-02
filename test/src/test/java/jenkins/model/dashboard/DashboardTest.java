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
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.Cause;
import hudson.model.CauseAction;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Item;
import hudson.model.Items;
import hudson.model.ListView;
import hudson.model.Queue;
import hudson.model.Run;
import hudson.model.User;
import hudson.util.OneShotEvent;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.StreamSupport;
import jenkins.model.Jenkins;
import jenkins.model.Tab;
import jenkins.model.TransientActionFactory;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import org.htmlunit.HttpMethod;
import org.htmlunit.WebRequest;
import org.htmlunit.WebResponse;
import org.htmlunit.html.DomElement;
import org.htmlunit.html.DomNode;
import org.htmlunit.html.HtmlAnchor;
import org.htmlunit.html.HtmlElement;
import org.htmlunit.html.HtmlForm;
import org.htmlunit.html.HtmlPage;
import org.htmlunit.html.HtmlTemplate;
import org.htmlunit.util.NameValuePair;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.FakeChangeLogSCM;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.MockFolder;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class DashboardTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.ADMINISTER).everywhere().to("admin")
                .grant(Jenkins.READ, Item.READ, Item.BUILD).everywhere().to("alice", "bob"));
        // Tests that need seeding from existing builds ask for it
        RecentRuns.get().reset(false);
    }

    @Test
    void rootShowsThePrimaryViewWithoutTheFlag() throws Exception {
        j.createFreeStyleProject("p");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("");
            assertThat(page.querySelector("[data-testid=dashboard-tabs]"), nullValue());
            assertThat(page.getWebResponse().getContentAsString(), containsString("job/p/"));

            wc.setThrowExceptionOnFailingStatusCode(false);
            assertThat(wc.goTo("all/").getWebResponse().getStatusCode(), is(404));
        }
    }

    @Test
    void anonymousUsersSeeThePrimaryView() throws Exception {
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy().grant(Jenkins.READ).everywhere().toEveryone());
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            assertThat(wc.goTo("").querySelector("[data-testid=dashboard-tabs]"), nullValue());
        }
    }

    @Test
    void rootShowsTheDashboardWithTheFlag() throws Exception {
        enableFlag("alice");
        j.createFreeStyleProject("p");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("");
            assertThat(tabNames(page), contains("Recent", "All"));
            assertThat(currentTab(page), is("Recent"));

            HtmlPage all = wc.goTo("all/");
            assertThat(currentTab(all), is("All"));
            assertThat(rowLabels(all), contains("p"));
        }
    }

    @Test
    void primaryViewUrlsKeepWorkingWithTheFlag() throws Exception {
        enableFlag("admin");
        j.createFreeStyleProject("p");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("admin")) {
            // The view's own URL opens its tab on the dashboard
            HtmlPage view = wc.goTo("view/all/");
            assertThat(view.getUrl().getPath(), is(j.contextPath + "/all/"));
            assertThat(view.querySelector("[data-testid=dashboard-tabs]"), notNullValue());
            assertThat(view.getWebResponse().getContentAsString(), containsString("job/p/"));

            // URLs served by the primary view through the root fallback
            wc.goTo("newJob");
            wc.goTo("builds");
            wc.goTo("api/json", "application/json");
        }
    }

    @Test
    void emptyStateLinksWorkFromTheAllTabUrl() throws Exception {
        enableFlag("admin");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("admin")) {
            HtmlPage all = wc.goTo("all/");
            HtmlAnchor createJob = all.getAnchorByHref(j.contextPath + "/newJob");
            assertThat(createJob.click().getWebResponse().getStatusCode(), is(200));
            assertThat(all.getAnchorByHref(j.contextPath + "/computer/new"), notNullValue());
        }
    }

    @Test
    void allTabLoadsItemsAPageAtATime() throws Exception {
        enableFlag("alice");
        for (int i = 0; i < 120; i++) {
            j.createFreeStyleProject(String.format("job-%03d", i));
        }
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage all = wc.goTo("all/");
            assertThat(rowLabels(all), hasSize(ItemListTab.PAGE_SIZE));
            assertThat(nextStart(all), is("50"));

            HtmlPage second = (HtmlPage) wc.goTo("all/items?start=50", null);
            assertThat(rowLabels(second), hasSize(ItemListTab.PAGE_SIZE));
            assertThat(rowLabels(second).get(0), is("job-050"));
            // Fragments are rendered with the page variables icons need
            assertThat(second.querySelector(".app-build-item__icon svg"), notNullValue());

            HtmlPage last = (HtmlPage) wc.goTo("all/items?start=100", null);
            assertThat(rowLabels(last), hasSize(20));
            assertThat(nextStart(last), is(""));
        }
    }

    @Test
    void allTabExpandsFoldersAPageAtATime() throws Exception {
        enableFlag("alice");
        MockFolder team = j.createFolder("team");
        for (int i = 0; i < 25; i++) {
            team.createProject(FreeStyleProject.class, String.format("job-%02d", i));
        }
        team.createProject(MockFolder.class, "nested");
        j.createFreeStyleProject("top-job");

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage all = wc.goTo("all/");
            // Folders expand when clicked, with a separate link to their page; jobs link to their page
            DomElement toggle = all.querySelector("[data-id='team'] .app-dashboard-items__toggle");
            assertThat(toggle, notNullValue());
            assertThat(toggle.getAttribute("aria-expanded"), is("false"));
            assertThat(all.querySelector("[data-id='team'] a[href$='job/team/']"), notNullValue());
            assertThat(all.querySelector("[data-id='top-job'] .app-dashboard-items__toggle"), nullValue());
            assertThat(all.querySelector("[data-id='team'] a[aria-label='Open team']"), notNullValue());

            HtmlPage first = (HtmlPage) wc.goTo("all/items?folder=team&start=0", null);
            List<String> labels = rowLabels(first);
            assertThat(labels, hasSize(ItemListTab.CHILDREN_PAGE_SIZE));
            // Items directly in the expanded folder are shown with their own names
            assertThat(labels.get(0), is("job-00"));
            assertThat(nextStart(first), is("20"));
            DomElement more = first.querySelector(".app-dashboard-items__more");
            assertThat(more.getTextContent().trim(), is("Show more (6 left)"));
            assertThat(more.getAttribute("data-next-start"), is("20"));

            HtmlPage second = (HtmlPage) wc.goTo("all/items?folder=team&start=20&after=team/job-19", null);
            assertThat(rowLabels(second), contains("job-20", "job-21", "job-22", "job-23", "job-24", "nested"));
            assertThat(nextStart(second), is(""));
            assertThat(second.querySelector(".app-dashboard-items__more"), nullValue());
            // Folders inside expanded folders expand too
            assertThat(second.querySelector("[data-id='team/nested'] .app-dashboard-items__toggle"), notNullValue());
            HtmlPage empty = (HtmlPage) wc.goTo("all/items?folder=team/nested", null);
            // Named after the type of the item group
            String type = j.jenkins.getDescriptorOrDie(MockFolder.class).getDisplayName();
            assertThat(empty.querySelector(".app-dashboard-items__empty").getTextContent().trim(),
                    is("This " + type + " is empty"));

            // Folders in search results expand like any other, including folders inside other folders
            HtmlPage results = (HtmlPage) wc.goTo("all/items?start=0&search=team", null);
            assertThat(rowLabels(results), hasItem("team"));
            assertThat(results.querySelector("[data-id='team'] .app-dashboard-items__toggle"), notNullValue());
            HtmlPage nested = (HtmlPage) wc.goTo("all/items?start=0&search=nested", null);
            assertThat(nested.querySelector("[data-id='team/nested'] .app-dashboard-items__toggle"), notNullValue());
        }
    }

    @Test
    void allTabExpandsOnlyFoldersTheUserCanRead() throws Exception {
        enableFlag("bob");
        MockFolder open = j.createFolder("open");
        FreeStyleProject visible = open.createProject(FreeStyleProject.class, "visible");
        open.createProject(FreeStyleProject.class, "hidden");
        MockFolder closed = j.createFolder("closed");
        closed.createProject(FreeStyleProject.class, "secret");
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ).everywhere().to("bob")
                .grant(Item.READ).onItems(open, visible).to("bob"));

        try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
            assertThat(rowLabels((HtmlPage) wc.goTo("all/items?folder=open", null)), contains("visible"));

            wc.setThrowExceptionOnFailingStatusCode(false);
            assertThat(wc.goTo("all/items?folder=closed", null).getWebResponse().getStatusCode(), is(404));
            assertThat(wc.goTo("all/items?folder=open/visible", null).getWebResponse().getStatusCode(), is(404));
            assertThat(wc.goTo("all/items?folder=missing", null).getWebResponse().getStatusCode(), is(404));
        }
    }

    @Test
    void allTabFolderPagesGrowWithWhatIsShownUpToTheListPageSize() throws Exception {
        enableFlag("alice");
        MockFolder team = j.createFolder("team");
        for (int i = 0; i < 20; i++) {
            team.createProject(FreeStyleProject.class, String.format("job-%02d", i));
        }
        int childrenPageSize = ItemListTab.CHILDREN_PAGE_SIZE;
        int pageSize = ItemListTab.PAGE_SIZE;
        ItemListTab.CHILDREN_PAGE_SIZE = 2;
        ItemListTab.PAGE_SIZE = 5;
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            assertThat(rowLabels((HtmlPage) wc.goTo("all/items?folder=team&start=0", null)), hasSize(2));
            assertThat(rowLabels((HtmlPage) wc.goTo("all/items?folder=team&start=3&after=team/job-02", null)),
                    contains("job-03", "job-04", "job-05"));
            assertThat(rowLabels((HtmlPage) wc.goTo("all/items?folder=team&start=10&after=team/job-09", null)),
                    hasSize(5));
        } finally {
            ItemListTab.CHILDREN_PAGE_SIZE = childrenPageSize;
            ItemListTab.PAGE_SIZE = pageSize;
        }
    }

    @Test
    void allTabSaysAFolderIsEmptyOnlyOnItsFirstPage() throws Exception {
        enableFlag("alice");
        MockFolder team = j.createFolder("team");
        team.createProject(FreeStyleProject.class, "only");
        j.createFolder("empty");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            assertThat(wc.goTo("all/items?folder=empty&start=0", null).getWebResponse().getContentAsString(),
                    containsString(" is empty"));
            // The items left after the previous page were removed meanwhile
            HtmlPage later = (HtmlPage) wc.goTo("all/items?folder=team&start=1&after=team/only", null);
            assertThat(rowLabels(later), empty());
            assertThat(later.getWebResponse().getContentAsString(), not(containsString("app-dashboard-items__empty")));
        }
    }

    @Test
    void allTabCountsOnlyItemsTheUserCanReadAsLeftInAFolder() throws Exception {
        enableFlag("bob");
        MockFolder team = j.createFolder("team");
        List<Item> readable = new ArrayList<>(List.of(team));
        for (int i = 0; i < 4; i++) {
            readable.add(team.createProject(FreeStyleProject.class, "job-" + i));
            team.createProject(FreeStyleProject.class, "secret-" + i);
        }
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ).everywhere().to("bob")
                .grant(Item.READ).onItems(readable.toArray(Item[]::new)).to("bob"));
        int pageSize = ItemListTab.CHILDREN_PAGE_SIZE;
        ItemListTab.CHILDREN_PAGE_SIZE = 2;
        try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
            HtmlPage first = (HtmlPage) wc.goTo("all/items?folder=team&start=0", null);
            assertThat(rowLabels(first), contains("job-0", "job-1"));
            assertThat(first.querySelector(".app-dashboard-items__more").getTextContent().trim(), is("Show more (2 left)"));
        } finally {
            ItemListTab.CHILDREN_PAGE_SIZE = pageSize;
        }
    }

    @Test
    void allTabContinuesAfterTheLastItemShownWhenEarlierItemsAreDeleted() throws Exception {
        enableFlag("alice");
        for (int i = 0; i < 120; i++) {
            j.createFreeStyleProject(String.format("job-%03d", i));
        }
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            // The first page showed job-000 to job-049, then job-000 was deleted
            j.jenkins.getItem("job-000").delete();
            HtmlPage second = (HtmlPage) wc.goTo("all/items?start=50&after=job-049", null);
            assertThat(rowLabels(second).get(0), is("job-050"));
            assertThat(nextStart(second), is("99"));

            // If the last item shown is gone too, the page starts at the position
            j.jenkins.getItem("job-049").delete();
            assertThat(rowLabels((HtmlPage) wc.goTo("all/items?start=48&after=job-049", null)).get(0), is("job-050"));
        }
    }

    @Test
    void emptyAllTabShowsTheWelcomePageWhenAListViewIsPrimary() throws Exception {
        enableFlag("admin");
        ListView primary = new ListView("mine", j.jenkins);
        j.jenkins.addView(primary);
        j.jenkins.setPrimaryView(primary);
        try (JenkinsRule.WebClient wc = j.createWebClient().login("admin")) {
            HtmlPage all = wc.goTo("all/");
            assertThat(all.getAnchorByHref(j.contextPath + "/newJob"), notNullValue());
            assertThat(all.getWebResponse().getContentAsString(), containsString("Welcome to Jenkins!"));
        }
    }

    @Test
    void recentTabShowsTheWelcomePageUntilThereIsAnItem() throws Exception {
        enableFlag("admin");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("admin")) {
            HtmlPage home = wc.goTo("");
            // Every tab would show the welcome page
            assertThat(home.querySelector("[data-testid=dashboard-tabs]"), nullValue());
            assertThat(home.getWebResponse().getContentAsString(), containsString("Welcome to Jenkins!"));
            assertThat(home.getAnchorByHref(j.contextPath + "/newJob"), notNullValue());

            j.createFreeStyleProject("p");
            home = wc.goTo("");
            assertThat(currentTab(home), is("Recent"));
            String content = home.getWebResponse().getContentAsString();
            assertThat(content, not(containsString("Welcome to Jenkins!")));
            assertThat(content, containsString("Nothing has run recently"));
        }
    }

    @Test
    void welcomePageKeepsTheTabsTheUserChose() throws Exception {
        enableFlag("admin");
        ListView team = new ListView("team", j.jenkins);
        j.jenkins.addView(team);
        User admin = User.getById("admin", true);
        DashboardUserProperty preferences = new DashboardUserProperty();
        preferences.setTabOrder(List.of("team"));
        admin.addProperty(preferences);
        try (JenkinsRule.WebClient wc = j.createWebClient().login("admin")) {
            HtmlPage home = wc.goTo("");
            assertThat(home.getWebResponse().getContentAsString(), containsString("Welcome to Jenkins!"));
            assertThat(tabNames(home), contains("Recent", "All", "team"));

            // As well as when they only moved Recent and All
            preferences.setTabOrder(List.of("@all", "@recent"));
            home = wc.goTo("");
            assertThat(home.getWebResponse().getContentAsString(), containsString("Welcome to Jenkins!"));
            assertThat(tabNames(home), contains("All", "Recent"));
        }
    }

    @Test
    void welcomePageKeepsTheTabsOfPlugins() throws Exception {
        enableFlag("admin");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("admin")) {
            HtmlPage home = wc.goTo("");
            assertThat(home.getWebResponse().getContentAsString(), containsString("Welcome to Jenkins!"));
            assertThat(tabNames(home), contains("Recent", "All", "Starred"));
        }
    }

    @Test
    void customizeDialogListsRecentAndAllAndSaysThereAreNoViewsYet() throws Exception {
        enableFlag("admin");
        j.createFreeStyleProject("p");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("admin")) {
            HtmlPage home = wc.goTo("");
            ((HtmlElement) home.querySelector("#dashboard-pin-views")).click();
            wc.waitForBackgroundJavaScript(2_000);
            HtmlForm form = (HtmlForm) home.querySelector("dialog .app-dashboard-pin-views__pinned");
            // Recent and All are always sent, and cannot be unchecked
            assertThat(form.querySelectorAll("input[name=view]").stream()
                    .map(n -> ((DomElement) n).getAttribute("type") + " " + ((DomElement) n).getAttribute("value"))
                    .toList(), contains("hidden @recent", "hidden @all"));
            assertThat(form.querySelectorAll(".app-dashboard-pin-views__fixed").stream()
                    .map(n -> ((DomElement) n).getTextContent().trim())
                    .toList(), contains("Recent", "All"));
            assertThat(description(form), is("No views yet. Use New view to create one. "
                    + "Drag tabs to change their order. The dashboard opens on the first."));
            assertThat(form.querySelector("button[type=submit]"), notNullValue());
        }
    }

    private static String description(HtmlForm form) {
        return form.querySelector(".app-dashboard-pin-views__body > .jenkins-description").getTextContent()
                .replaceAll("\\s+", " ").trim();
    }

    @Test
    void recentTabSaysNothingHasRunToThoseWhoCanNeitherSeeNorCreateAnItem() throws Exception {
        enableFlag("alice");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            String content = wc.goTo("").getWebResponse().getContentAsString();
            assertThat(content, not(containsString("Welcome to Jenkins!")));
            assertThat(content, containsString("Nothing has run recently"));
        }
    }

    @Test
    void recentTabWelcomesAnonymousUsersWhoCannotSeeAnyItem() throws Exception {
        j.createFreeStyleProject("secret");
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy().grant(Jenkins.READ).everywhere().toEveryone());
        System.setProperty("new-dashboard-page.flag.defaultValue", "true");
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            HtmlPage home = wc.goTo("");
            assertThat(home.querySelector("[data-testid=dashboard-tabs]"), nullValue());
            String content = home.getWebResponse().getContentAsString();
            assertThat(content, containsString("Welcome to Jenkins!"));
            assertThat(content, containsString("Log in to Jenkins"));
            assertThat(content, not(containsString("secret")));
        } finally {
            System.clearProperty("new-dashboard-page.flag.defaultValue");
        }
    }

    @Test
    void dashboardShowsThePrimaryViewDescriptionAndLetsAdministratorsEditIt() throws Exception {
        enableFlag("admin");
        enableFlag("alice");
        j.createFreeStyleProject("p");
        j.jenkins.getPrimaryView().setDescription("Read the on-call guide first");
        ListView pinned = new ListView("pinned", j.jenkins);
        pinned.setDescription("Only the pinned view");
        j.jenkins.addView(pinned);
        DashboardUserProperty pins = new DashboardUserProperty();
        pins.setTabOrder(List.of("pinned"));
        User.getById("admin", true).addProperty(pins);

        try (JenkinsRule.WebClient wc = j.createWebClient().login("admin")) {
            for (String url : List.of("", "all/")) {
                HtmlPage page = wc.goTo(url);
                assertThat(url, page.querySelector(".app-dashboard-description #description-content").getTextContent(),
                        is("Read the on-call guide first"));
                DomElement edit = page.querySelector(".app-build-bar__controls #description-link");
                assertThat(url, edit, notNullValue());
                assertThat(edit.getAttribute("data-url"), is(j.contextPath + "/view/all/submitDescription"));
            }

            // A view's tab shows the view's own description instead
            HtmlPage viewTab = wc.goTo("view-pinned/");
            assertThat(viewTab.getWebResponse().getContentAsString(), not(containsString("Read the on-call guide first")));
            assertThat(viewTab.getWebResponse().getContentAsString(), containsString("Only the pinned view"));
            assertThat(viewTab.querySelector("#description-link"), nullValue());

            WebRequest submit = new WebRequest(new URL(j.getURL(), "view/all/submitDescription"), HttpMethod.POST);
            submit.setRequestParameters(List.of(new NameValuePair("description", "Changed")));
            wc.addCrumb(submit);
            wc.getPage(submit);
            assertThat(j.jenkins.getPrimaryView().getDescription(), is("Changed"));
        }

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage home = wc.goTo("");
            assertThat(home.querySelector(".app-dashboard-description #description-content").getTextContent(), is("Changed"));
            assertThat(home.querySelector("#description-link"), nullValue());
        }
    }

    @Test
    void dashboardShowsTheDescriptionOfAListViewSetAsThePrimaryView() throws Exception {
        enableFlag("admin");
        j.createFreeStyleProject("p");
        j.jenkins.getPrimaryView().setDescription("Not the primary view");
        ListView team = new ListView("team", j.jenkins);
        team.setDescription("The team view");
        j.jenkins.addView(team);
        j.jenkins.setPrimaryView(team);

        try (JenkinsRule.WebClient wc = j.createWebClient().login("admin")) {
            HtmlPage home = wc.goTo("");
            assertThat(home.querySelector(".app-dashboard-description #description-content").getTextContent(),
                    is("The team view"));
            assertThat(home.getWebResponse().getContentAsString(), not(containsString("Not the primary view")));
            assertThat(((DomElement) home.querySelector(".app-build-bar__controls #description-link")).getAttribute("data-url"),
                    is(j.contextPath + "/view/team/submitDescription"));
        }
    }

    @Test
    void dashboardShowsNoDescriptionToThoseWhoCannotAddOne() throws Exception {
        enableFlag("admin");
        enableFlag("alice");
        j.createFreeStyleProject("p");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage home = wc.goTo("");
            assertThat(home.querySelector(".app-dashboard-description"), nullValue());
            assertThat(home.querySelector("#description-link"), nullValue());
        }
        try (JenkinsRule.WebClient wc = j.createWebClient().login("admin")) {
            // An empty description, hidden until one is added, and a button to add it
            HtmlPage home = wc.goTo("");
            assertThat(home.querySelector(".app-dashboard-description #description-content").getTextContent(), is(""));
            assertThat(home.querySelector("#description-link"), notNullValue());
        }
    }

    @Test
    void allTabSearchLooksInsideFoldersAndRespectsPermissions() throws Exception {
        enableFlag("bob");
        MockFolder team = j.createFolder("team");
        MockFolder infra = team.createProject(MockFolder.class, "infra");
        infra.createProject(FreeStyleProject.class, "deploy-prod");
        FreeStyleProject secret = infra.createProject(FreeStyleProject.class, "deploy-secret");
        j.createFreeStyleProject("unrelated");
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ).everywhere().to("bob")
                .grant(Item.READ).onItems(team, infra, infra.getItem("deploy-prod"), j.jenkins.getItem("unrelated")).to("bob"));

        try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
            HtmlPage results = (HtmlPage) wc.goTo("all/items?start=0&search=deploy", null);
            assertThat(rowLabels(results), contains("team » infra » deploy-prod"));

            // The top level lists only what bob can read, and nothing from inside folders
            assertThat(rowLabels(wc.goTo("all/")), contains("team", "unrelated"));
        }
        assertThat(secret.hasPermission2(User.getById("bob", true).impersonate2(), Item.READ), is(false));
    }

    @Test
    void allTabSearchListsItemsMatchingByTheirOwnNameFirst() throws Exception {
        enableFlag("alice");
        j.createFolder("alpha").createProject(FreeStyleProject.class, "x");
        // Inside a folder that is walked after alpha, so it would come after alpha » x in walking order
        j.createFolder("a-team").createProject(FreeStyleProject.class, "beta-alpha");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            assertThat(rowLabels((HtmlPage) wc.goTo("all/items?start=0&search=alpha", null)),
                    contains("alpha", "a-team » beta-alpha", "alpha » x"));
        }
    }

    @Test
    void allTabSearchFindsItemsByTheNameOfAFolderAnyLevelUp() throws Exception {
        enableFlag("alice");
        j.createFolder("alpha").createProject(MockFolder.class, "sub").createProject(FreeStyleProject.class, "y");
        j.createFreeStyleProject("other");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            assertThat(rowLabels((HtmlPage) wc.goTo("all/items?start=0&search=alph", null)),
                    contains("alpha", "alpha \u00bb sub", "alpha \u00bb sub \u00bb y"));
            // A query across the separator between a folder's name and an item's name
            assertThat(rowLabels((HtmlPage) wc.goTo("all/items?start=0&search=sub+%C2%BB+y", null)),
                    contains("alpha \u00bb sub \u00bb y"));
        }
    }

    @Test
    void allTabSearchFindsItemsByAPathWithSlashes() throws Exception {
        enableFlag("alice");
        MockFolder sub = j.createFolder("alpha").createProject(MockFolder.class, "sub");
        sub.setDisplayName("Team Sub");
        sub.createProject(FreeStyleProject.class, "y");
        sub.createProject(FreeStyleProject.class, "release-1");
        j.createFreeStyleProject("y-other");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            // As in full names
            assertThat(rowLabels((HtmlPage) wc.goTo("all/items?start=0&search=alpha/sub/rel", null)),
                    contains("alpha \u00bb Team Sub \u00bb release-1"));
            // Everything inside a folder
            assertThat(rowLabels((HtmlPage) wc.goTo("all/items?start=0&search=sub/", null)),
                    containsInAnyOrder("alpha \u00bb Team Sub \u00bb y", "alpha \u00bb Team Sub \u00bb release-1"));
            // With display names
            assertThat(rowLabels((HtmlPage) wc.goTo("all/items?start=0&search=team+sub/y", null)),
                    contains("alpha \u00bb Team Sub \u00bb y"));
        }
    }

    @Test
    void recentTabShowsRunningQueuedAndFinishedBuilds() throws Exception {
        enableFlag("alice", "new-build-page.flag");
        enableFlag("admin", "new-build-page.flag");
        FreeStyleProject finished = j.createFreeStyleProject("finished");
        j.buildAndAssertSuccess(finished);

        FreeStyleProject queued = j.createFreeStyleProject("queued");
        queued.setAssignedLabel(j.jenkins.getLabel("no-such-agent"));
        queued.scheduleBuild2(0);

        FreeStyleProject running = j.createFreeStyleProject("running");
        Blocker blocker = new Blocker();
        running.getBuildersList().add(blocker);
        FreeStyleBuild runningBuild = running.scheduleBuild2(0).waitForStart();
        blocker.started.block(TimeUnit.SECONDS.toMillis(30));

        try {
            try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
                HtmlPage page = wc.goTo("");
                assertThat(sectionLabels(page, "running"), contains(startsWith("running")));
                assertThat(sectionLabels(page, "queued"), contains("queued"));
                assertThat(sectionLabels(page, "finished"), contains(startsWith("finished")));
                assertThat(page.querySelector("[data-testid=dashboard-tabs] .jenkins-badge").getTextContent().trim(), is("1"));
                assertThat(page.querySelector("[data-section=running] .app-dashboard-section__count").getTextContent().trim(), is("1"));
                assertThat(page.querySelector("[data-section=running] .app-dashboard-section__note"), nullValue());

                // Rows show the run's app bar actions, and alice may not cancel
                assertThat(rowActions(page, "running", "job/running/1/"), not(containsString("Stop")));
                assertThat(page.querySelector("[data-section=queued] .stop-button-link"), nullValue());
                assertThat(rowActions(page, "finished", "job/finished/1/"), notNullValue());

                // The refresh endpoint serves the same content. It is a fragment, whose scripts only run on the page.
                wc.getOptions().setJavaScriptEnabled(false);
                HtmlPage rows = (HtmlPage) wc.goTo("defaultTab/rows", null);
                assertThat(sectionLabels(rows, "running"), contains(startsWith("running")));
                assertThat(rows.querySelector("[data-section=finished] .app-build-item__icon svg"), notNullValue());
                // It also carries the tab's badge, so the tab bar can be updated
                String fragment = rows.getWebResponse().getContentAsString();
                assertThat(fragment, containsString("app-dashboard-recent__badge"));
                assertThat(fragment, containsString("1 build running"));
            }
            try (JenkinsRule.WebClient wc = j.createWebClient().login("admin")) {
                HtmlPage page = wc.goTo("");
                assertThat(rowActions(page, "running", "job/running/1/"), containsString("\"displayName\":\"Stop\""));
                DomElement cancel = page.querySelector("[data-section=queued] .stop-button-link");
                assertThat(cancel.getAttribute("href"), containsString("queue/cancelItem?id="));
            }
        } finally {
            blocker.release.signal();
            j.waitForCompletion(runningBuild);
            Queue.Item item = j.jenkins.getQueue().getItem(queued);
            if (item != null) {
                j.jenkins.getQueue().cancel(item);
            }
        }
    }

    @Test
    void recentTabShowsTheFirstFewQueuedBuildsUntilExpanded() throws Exception {
        enableFlag("alice");
        for (int i = 0; i < 5; i++) {
            FreeStyleProject p = j.createFreeStyleProject("queued-" + i);
            p.setAssignedLabel(j.jenkins.getLabel("no-such-agent"));
            p.scheduleBuild2(0);
        }
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("");
            assertThat(sectionLabels(page, "queued"), hasSize(RecentTab.COLLAPSED_QUEUE_SIZE));
            DomElement toggle = page.querySelector("[data-section=queued] .app-dashboard-section__toggle");
            assertThat(toggle.getTextContent().trim(), is("Show all 5"));
            assertThat(toggle.getAttribute("aria-controls"), is("dashboard-recent-queued"));

            // The rows past the first few are rendered for a refresh of the expanded section
            wc.getOptions().setJavaScriptEnabled(false);
            HtmlPage rows = (HtmlPage) wc.goTo("defaultTab/rows?expanded=queued", null);
            assertThat(sectionLabels(rows, "queued"), hasSize(5));
            assertThat(rows.querySelectorAll("[data-section=queued] .app-dashboard-section__extra"), hasSize(5 - RecentTab.COLLAPSED_QUEUE_SIZE));
        } finally {
            j.jenkins.getQueue().clear();
        }
    }

    @Test
    void recentTabCountsEveryQueuedBuildAndListsTheUsersFirst() throws Exception {
        enableFlag("alice");
        int total = RecentTab.LIMIT + 5;
        for (int i = 0; i < total; i++) {
            FreeStyleProject p = j.createFreeStyleProject("queued-" + i);
            p.setAssignedLabel(j.jenkins.getLabel("no-such-agent"));
            // The last one is alice's, so it would fall past the limit if it were not ranked first
            Cause cause = i == total - 1 ? new Cause.UserIdCause("alice") : new Cause.UserIdCause("bob");
            p.scheduleBuild2(0, new CauseAction(cause));
        }
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("");
            assertThat(sectionLabels(page, "queued").get(0), is("queued-" + (total - 1)));
            assertThat(page.querySelector("[data-section=queued] .app-dashboard-section__count").getTextContent(), is(Integer.toString(total)));
            assertThat(page.querySelector("[data-section=queued] .app-dashboard-section__toggle").getTextContent().trim(),
                    is("Show the first " + RecentTab.LIMIT));

            wc.getOptions().setJavaScriptEnabled(false);
            List<String> labels = sectionLabels((HtmlPage) wc.goTo("defaultTab/rows?expanded=queued", null), "queued");
            assertThat(labels, hasSize(RecentTab.LIMIT));
            assertThat(labels.get(0), is("queued-" + (total - 1)));
        } finally {
            j.jenkins.getQueue().clear();
        }
    }

    @Test
    void recentTabRefreshIsNotSentAgainWhileNothingChanges() throws Exception {
        enableFlag("alice");
        j.buildAndAssertSuccess(j.createFreeStyleProject("finished"));
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            wc.getOptions().setJavaScriptEnabled(false);
            wc.getOptions().setThrowExceptionOnFailingStatusCode(false);
            WebResponse first = wc.goTo("defaultTab/rows", null).getWebResponse();
            String etag = first.getResponseHeaderValue("ETag");
            assertThat(etag, notNullValue());
            // The rows depend on the user and their permissions, so no cache may keep them
            assertThat(first.getResponseHeaderValue("Cache-Control"), containsString("no-store"));

            WebRequest again = new WebRequest(new URL(j.getURL(), "defaultTab/rows"));
            again.setAdditionalHeader("If-None-Match", etag);
            assertThat(wc.getPage(again).getWebResponse().getStatusCode(), is(304));

            // A newly finished build changes the content
            j.buildAndAssertSuccess(j.createFreeStyleProject("newer"));
            WebResponse changed = wc.getPage(again).getWebResponse();
            assertThat(changed.getStatusCode(), is(200));
            assertThat(changed.getContentAsString(), containsString("newer"));
        }
    }

    @Test
    void recentTabListsBuildsTheUserStartedFirst() throws Exception {
        enableFlag("alice");
        enableFlag("bob");
        FreeStyleProject mine = j.createFreeStyleProject("mine");
        FreeStyleProject other = j.createFreeStyleProject("other");
        j.assertBuildStatusSuccess(mine.scheduleBuild2(0, new CauseAction(new Cause.UserIdCause("alice"))));
        j.buildAndAssertSuccess(other);

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("");
            assertThat(sectionLabels(page, "finished"), contains(startsWith("mine"), startsWith("other")));
            assertThat(page.getWebResponse().getContentAsString(), containsString("Started by you"));
        }
        try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
            HtmlPage page = wc.goTo("");
            assertThat(sectionLabels(page, "finished"), contains(startsWith("other"), startsWith("mine")));
            assertThat(page.getWebResponse().getContentAsString(), not(containsString("Started by you")));
        }
    }

    @Test
    void recentTabRanksTheUsersFinishedBuildsBeforeTheLimit() throws Exception {
        enableFlag("alice");
        // alice's build is the oldest, so it would fall past the limit if it were not ranked first
        FreeStyleProject mine = j.createFreeStyleProject("mine");
        j.assertBuildStatusSuccess(mine.scheduleBuild2(0, new CauseAction(new Cause.UserIdCause("alice"))));
        for (int i = 0; i < RecentTab.LIMIT; i++) {
            j.buildAndAssertSuccess(j.createFreeStyleProject("other-" + i));
        }

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            List<String> finished = sectionLabels(wc.goTo(""), "finished");
            assertThat(finished, hasSize(RecentTab.LIMIT));
            assertThat(finished.get(0), startsWith("mine"));
        }
    }

    @Test
    void recentTabMatchesTheUserWhateverTheCaseOfTheirId() throws Exception {
        // The dummy security realm ignores the case of user IDs, as LDAP and Active Directory do
        enableFlag("alice");
        FreeStyleProject started = j.createFreeStyleProject("started");
        j.assertBuildStatusSuccess(started.scheduleBuild2(0, new CauseAction(new Cause.UserIdCause("ALICE"))));
        FreeStyleProject withChanges = j.createFreeStyleProject("with-changes");
        FakeChangeLogSCM scm = new FakeChangeLogSCM();
        scm.addChange().withAuthor("Alice").withMsg("Fix the thing");
        withChanges.setScm(scm);
        j.buildAndAssertSuccess(withChanges);
        j.buildAndAssertSuccess(j.createFreeStyleProject("other"));

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("");
            assertThat(sectionLabels(page, "finished"),
                    contains(startsWith("with-changes"), startsWith("started"), startsWith("other")));
            assertThat(involvementLabels(page, "finished"), contains("Includes your changes", "Started by you"));
        }
    }

    @Test
    void recentTabListsBuildsWithTheUsersChangesFirst() throws Exception {
        enableFlag("alice");
        enableFlag("bob");
        FreeStyleProject withChanges = j.createFreeStyleProject("with-changes");
        FakeChangeLogSCM scm = new FakeChangeLogSCM();
        scm.addChange().withAuthor("alice").withMsg("Fix the thing");
        withChanges.setScm(scm);
        j.buildAndAssertSuccess(withChanges);
        j.buildAndAssertSuccess(j.createFreeStyleProject("other"));

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("");
            assertThat(sectionLabels(page, "finished"), contains(startsWith("with-changes"), startsWith("other")));
            assertThat(page.getWebResponse().getContentAsString(), containsString("Includes your changes"));
        }
        try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
            HtmlPage page = wc.goTo("");
            assertThat(sectionLabels(page, "finished"), contains(startsWith("other"), startsWith("with-changes")));
            assertThat(page.getWebResponse().getContentAsString(), not(containsString("Includes your changes")));
        }
    }

    @Test
    void pluginsCanMarkBuildsThatInvolveTheUser() throws Exception {
        enableFlag("alice");
        enableFlag("bob");
        // Oldest first, so ranking is what moves the involved builds up
        FreeStyleProject reviewed = j.createFreeStyleProject("reviewed");
        j.buildAndAssertSuccess(reviewed);
        FreeStyleProject reviewedAndStarted = j.createFreeStyleProject("reviewed-and-started");
        j.assertBuildStatusSuccess(reviewedAndStarted.scheduleBuild2(0, new CauseAction(new Cause.UserIdCause("alice"))));
        j.buildAndAssertSuccess(j.createFreeStyleProject("other"));

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("");
            assertThat(sectionLabels(page, "finished"),
                    contains(startsWith("reviewed-and-started"), startsWith("reviewed"), startsWith("other")));
            // The built-in reason takes precedence over the plugin's, which has a lower ordinal
            assertThat(involvementLabels(page, "finished"), contains("Started by you", "You reviewed it"));
        }
        try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
            HtmlPage page = wc.goTo("");
            assertThat(sectionLabels(page, "finished"),
                    contains(startsWith("other"), startsWith("reviewed-and-started"), startsWith("reviewed")));
            assertThat(involvementLabels(page, "finished"), empty());
        }
    }

    @Test
    void pluginsCanMarkBuildsWithAnIconNextToTheLabel() throws Exception {
        enableFlag("alice");
        // Oldest first, so ranking is what moves the marked builds up
        FreeStyleProject starred = j.createFreeStyleProject("starred");
        j.buildAndAssertSuccess(starred);
        FreeStyleProject starredAndStarted = j.createFreeStyleProject("starred-and-started");
        j.assertBuildStatusSuccess(starredAndStarted.scheduleBuild2(0, new CauseAction(new Cause.UserIdCause("alice"))));
        j.buildAndAssertSuccess(j.createFreeStyleProject("other"));

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("");
            assertThat(sectionLabels(page, "finished"),
                    contains(startsWith("starred-and-started"), startsWith("starred"), startsWith("other")));
            // The icon does not take the place of the label of another implementation, nor show as a label itself
            assertThat(involvementLabels(page, "finished"), contains("Started by you"));
            assertThat(markerLabels(page, "finished"), contains("You starred it", "You starred it"));
            DomElement icon = page.querySelector("[data-section=finished] .app-dashboard-marker svg");
            assertThat(icon.getAttribute("class"), containsString("jenkins-!-color-red"));
        }
    }

    @Test
    void pluginsCanMarkQueuedBuilds() throws Exception {
        enableFlag("alice");
        enableFlag("bob");
        // Oldest first, so ranking is what moves the marked builds up
        for (String name : List.of("other", "reviewed", "starred")) {
            FreeStyleProject p = j.createFreeStyleProject(name);
            p.setAssignedLabel(j.jenkins.getLabel("no-such-agent"));
            Cause cause = name.equals("starred") ? new Cause.UserIdCause("alice") : new Cause.UserIdCause("carol");
            p.scheduleBuild2(0, new CauseAction(cause));
        }
        try {
            try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
                HtmlPage page = wc.goTo("");
                List<String> labels = sectionLabels(page, "queued");
                assertThat(labels, hasSize(3));
                assertThat(labels.subList(0, 2), containsInAnyOrder("reviewed", "starred"));
                assertThat(labels.get(2), is("other"));
                // The broken implementation does not stop the others, and the icon is shown next to the built-in label
                assertThat(involvementLabels(page, "queued"), containsInAnyOrder("Started by you", "You reviewed it"));
                assertThat(markerLabels(page, "queued"), contains("You starred it"));
                List<String> markedRows = page.querySelectorAll("[data-section=queued] [page-entry-id]").stream()
                        .filter(row -> row.querySelector(".app-dashboard-marker") != null)
                        .map(DomNode::getTextContent)
                        .toList();
                assertThat(markedRows, contains(allOf(containsString("starred"), containsString("Started by you"))));
            }
            try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
                HtmlPage page = wc.goTo("");
                assertThat(involvementLabels(page, "queued"), empty());
                assertThat(markerLabels(page, "queued"), empty());
            }
        } finally {
            j.jenkins.getQueue().clear();
        }
    }

    @Test
    void pluginsCanMarkItemsOnTheAllTabWithAnIcon() throws Exception {
        enableFlag("alice");
        j.createFreeStyleProject("starred");
        j.createFreeStyleProject("other");

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = (HtmlPage) wc.goTo("all/items?start=0", null);
            List<String> marked = page.querySelectorAll(".jenkins-item-list__item").stream()
                    .map(row -> row.querySelector(".jenkins-item-list__item__label").getTextContent().trim() + ": "
                            + row.querySelectorAll(".app-dashboard-marker").stream()
                                    .map(m -> ((DomElement) m).getAttribute("tooltip"))
                                    .toList())
                    .toList();
            assertThat(marked, contains("other: []", "starred: [You starred it]"));
            DomElement icon = page.querySelector(".app-dashboard-marker svg");
            assertThat(icon.getAttribute("class"), containsString("jenkins-!-color-red"));
        }
    }

    @Test
    void pluginsCanNameJobsOfInterest() throws Exception {
        enableFlag("alice");
        enableFlag("bob");
        // The quiet job's build is too old to be among the finished candidates on its own
        FreeStyleProject quiet = j.createFreeStyleProject("quiet");
        j.buildAndAssertSuccess(quiet);
        FreeStyleProject started = j.createFreeStyleProject("started");
        j.assertBuildStatusSuccess(started.scheduleBuild2(0, new CauseAction(new Cause.UserIdCause("alice"))));
        for (int i = 0; i < 3; i++) {
            j.buildAndAssertSuccess(j.createFreeStyleProject("other-" + i));
        }
        int candidates = RecentTab.FINISHED_CANDIDATES;
        RecentTab.FINISHED_CANDIDATES = 4;
        try {
            try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
                HtmlPage page = wc.goTo("");
                // Ranked with the other builds that involve alice, newest first
                assertThat(sectionLabels(page, "finished"), contains(
                        startsWith("started"), startsWith("quiet"),
                        startsWith("other-2"), startsWith("other-1"), startsWith("other-0")));
                assertThat(involvementLabels(page, "finished"), contains("Started by you", "Watched"));
            }
            try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
                assertThat(sectionLabels(wc.goTo(""), "finished"), contains(
                        startsWith("other-2"), startsWith("other-1"), startsWith("other-0"), startsWith("started")));
            }
        } finally {
            RecentTab.FINISHED_CANDIDATES = candidates;
        }
    }

    @Test
    void jobsOfInterestThatAreNotShownDoNotUseUpTheLimit() throws Exception {
        enableFlag("alice");
        FreeStyleProject quiet = j.createFreeStyleProject("quiet");
        j.buildAndAssertSuccess(quiet);
        j.buildAndAssertSuccess(j.createFreeStyleProject("other"));
        int candidates = RecentTab.FINISHED_CANDIDATES;
        RecentTab.FINISHED_CANDIDATES = 1;
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            assertThat(sectionLabels(wc.goTo(""), "finished"), contains(startsWith("other"), startsWith("quiet")));
        } finally {
            RecentTab.FINISHED_CANDIDATES = candidates;
        }
    }

    @Test
    void jobsOfInterestAddAFewBuildsInTotalAcrossImplementations() throws Exception {
        enableFlag("alice");
        // Too old to be among the finished candidates on their own
        for (int i = 0; i < 4; i++) {
            j.buildAndAssertSuccess(j.createFreeStyleProject("quiet-" + i));
        }
        j.buildAndAssertSuccess(j.createFreeStyleProject("recent-0"));
        j.buildAndAssertSuccess(j.createFreeStyleProject("recent-1"));
        int candidates = RecentTab.FINISHED_CANDIDATES;
        int jobsOfInterest = RecentTab.JOBS_OF_INTEREST;
        RecentTab.FINISHED_CANDIDATES = 2;
        RecentTab.JOBS_OF_INTEREST = 3;
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            // Each implementation names two jobs, and only the first three are added, leaving the recent builds listed
            assertThat(sectionLabels(wc.goTo(""), "finished"), contains(
                    startsWith("recent-1"), startsWith("recent-0"),
                    startsWith("quiet-2"), startsWith("quiet-1"), startsWith("quiet-0")));
        } finally {
            RecentTab.FINISHED_CANDIDATES = candidates;
            RecentTab.JOBS_OF_INTEREST = jobsOfInterest;
        }
    }

    @Test
    void jobsOfInterestAreHiddenWhenTheUserCannotSeeThem() throws Exception {
        enableFlag("alice");
        FreeStyleProject quiet = j.createFreeStyleProject("quiet");
        j.buildAndAssertSuccess(quiet);
        FreeStyleProject unreadable = j.createFreeStyleProject("unreadable");
        j.buildAndAssertSuccess(unreadable);
        MockFolder secret = j.createFolder("secret");
        FreeStyleProject inSecret = secret.createProject(FreeStyleProject.class, "quiet");
        j.buildAndAssertSuccess(inSecret);
        j.buildAndAssertSuccess(j.createFreeStyleProject("other"));
        // alice can read the job in the folder, but not the folder
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ).everywhere().to("alice")
                .grant(Item.READ).onItems(quiet, inSecret, j.jenkins.getItemByFullName("other")).to("alice"));
        int candidates = RecentTab.FINISHED_CANDIDATES;
        RecentTab.FINISHED_CANDIDATES = 1;
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            assertThat(sectionLabels(wc.goTo(""), "finished"), contains(startsWith("quiet"), startsWith("other")));
        } finally {
            RecentTab.FINISHED_CANDIDATES = candidates;
        }
    }

    @Test
    void jobsOfInterestThatBuiltRecentlyAreListedOnce() throws Exception {
        enableFlag("alice");
        FreeStyleProject quiet = j.createFreeStyleProject("quiet");
        j.buildAndAssertSuccess(quiet);
        j.buildAndAssertSuccess(j.createFreeStyleProject("other"));
        j.buildAndAssertSuccess(quiet);
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("");
            assertThat(sectionLabels(page, "finished"), contains(startsWith("quiet"), startsWith("other")));
            assertThat(involvementLabels(page, "finished"), contains("Watched"));
        }
    }

    @Test
    void jobsOfInterestNamedInDifferentWaysAreListedOnce() throws Exception {
        enableFlag("alice");
        j.buildAndAssertSuccess(j.createFreeStyleProject("quiet"));
        j.buildAndAssertSuccess(j.createFreeStyleProject("other"));
        int candidates = RecentTab.FINISHED_CANDIDATES;
        RecentTab.FINISHED_CANDIDATES = 1;
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            assertThat(sectionLabels(wc.goTo(""), "finished"), contains(startsWith("other"), startsWith("quiet")));
        } finally {
            RecentTab.FINISHED_CANDIDATES = candidates;
        }
    }

    @Test
    void recentTabHidesBuildsOfJobsTheUserCannotRead() throws Exception {
        enableFlag("bob");
        FreeStyleProject visible = j.createFreeStyleProject("visible");
        FreeStyleProject hidden = j.createFreeStyleProject("hidden");
        j.buildAndAssertSuccess(visible);
        j.buildAndAssertSuccess(hidden);
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ).everywhere().to("bob")
                .grant(Item.READ).onItems(visible).to("bob"));

        try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
            assertThat(sectionLabels(wc.goTo(""), "finished"), contains(startsWith("visible")));
        }
    }

    @Test
    void recentTabLoadsForUsersWhoCanOnlyDiscoverSomeJobs() throws Exception {
        enableFlag("bob");
        FreeStyleProject visible = j.createFreeStyleProject("visible");
        FreeStyleProject discoverable = j.createFreeStyleProject("discoverable");
        j.buildAndAssertSuccess(visible);
        j.buildAndAssertSuccess(discoverable);
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ).everywhere().to("bob")
                .grant(Item.READ).onItems(visible).to("bob")
                .grant(Item.DISCOVER).onItems(discoverable).to("bob"));

        try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
            assertThat(sectionLabels(wc.goTo(""), "finished"), contains(startsWith("visible")));
        }
    }

    @Test
    void recentRunsKeepOneEntryPerJob() throws Exception {
        FreeStyleProject quiet = j.createFreeStyleProject("quiet");
        FreeStyleProject busy = j.createFreeStyleProject("busy");
        j.buildAndAssertSuccess(quiet);
        for (int i = 0; i < 3; i++) {
            j.buildAndAssertSuccess(busy);
        }
        assertThat(RecentRuns.get().getCompleted(10, ""), contains(busy.getLastBuild(), quiet.getLastBuild()));

        // Deleting the remembered build falls back to the one before it
        busy.getLastBuild().delete();
        assertThat(RecentRuns.get().getCompleted(10, ""), contains(busy.getLastBuild(), quiet.getLastBuild()));
    }

    @Test
    void recentTabShowsATeamsBuildsWhenOtherTeamsBuiltMoreRecently() throws Exception {
        enableFlag("bob");
        MockFolder mine = j.createFolder("mine");
        MockFolder others = j.createFolder("others");
        FreeStyleProject own = mine.createProject(FreeStyleProject.class, "own");
        j.buildAndAssertSuccess(own);
        int candidates = RecentTab.FINISHED_CANDIDATES;
        RecentTab.FINISHED_CANDIDATES = 2;
        try {
            // More builds elsewhere since, than the tab ranks
            for (int i = 0; i < 3; i++) {
                j.buildAndAssertSuccess(others.createProject(FreeStyleProject.class, "other-" + i));
            }
            j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                    .grant(Jenkins.READ).everywhere().to("bob")
                    .grant(Item.READ).onItems(mine, own).to("bob"));

            try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
                assertThat(sectionLabels(wc.goTo(""), "finished"), contains(startsWith("mine » own")));

                // Also after a restart, when the index is filled from existing builds
                RecentRuns.get().reset(true);
                RecentRuns.get().getCompleted(10, "");
                long deadline = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(30);
                while (RecentRuns.get().getCompleted(10, "").size() < 4 && System.currentTimeMillis() < deadline) {
                    Thread.sleep(100);
                }
                assertThat(sectionLabels(wc.goTo(""), "finished"), contains(startsWith("mine » own")));
            }
        } finally {
            RecentTab.FINISHED_CANDIDATES = candidates;
        }
    }

    @Test
    void recentRunsKeepTheHighestNumberedBuildWhenBuildsCompleteOutOfOrder() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("p");
        FreeStyleBuild first = j.buildAndAssertSuccess(p);
        FreeStyleBuild second = j.buildAndAssertSuccess(p);

        // As if #1 completed after #2
        RecentRuns.get().add(new RecentRuns.Ref("p", first.getNumber(), System.currentTimeMillis() + 60_000));
        assertThat(RecentRuns.get().getCompleted(10, ""), contains(second));

        // Deleting it falls back to the build before it, as after a restart
        second.delete();
        assertThat(RecentRuns.get().getCompleted(10, ""), contains(first));
    }

    @Test
    void recentRunsKeepTheHighestNumberedBuildWhenAJobIsRenamed() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("before");
        j.buildAndAssertSuccess(p);
        FreeStyleBuild second = j.buildAndAssertSuccess(p);

        // As if #2 was recorded under the new name before the rename was
        RecentRuns.get().reset(false);
        RecentRuns.get().add(new RecentRuns.Ref("before", 1, System.currentTimeMillis()));
        RecentRuns.get().add(new RecentRuns.Ref("after", second.getNumber(), System.currentTimeMillis()));
        p.renameTo("after");
        assertThat(RecentRuns.get().getCompleted(10, ""), contains(second));
    }

    @Test
    void recentRunsRecoverWhenTheRememberedBuildIsGone() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("p");
        FreeStyleBuild build = j.buildAndAssertSuccess(p);

        // As if the first load remembered a build that was deleted before it was added
        RecentRuns.get().add(new RecentRuns.Ref("p", build.getNumber() + 1, System.currentTimeMillis()));
        RecentRuns.get().getCompleted(10, "");
        assertThat(RecentRuns.get().getCompleted(10, ""), contains(build));
    }

    @Test
    void recentRunsFollowRenamedAndDeletedJobs() throws Exception {
        MockFolder folder = j.createFolder("folder");
        FreeStyleProject inFolder = folder.createProject(FreeStyleProject.class, "p");
        FreeStyleProject renamed = j.createFreeStyleProject("before");
        j.buildAndAssertSuccess(inFolder);
        j.buildAndAssertSuccess(renamed);

        renamed.renameTo("after");
        folder.renameTo("moved");
        assertThat(RecentRuns.get().getCompleted(10, ""), contains(renamed.getLastBuild(), inFolder.getLastBuild()));

        folder.delete();
        assertThat(RecentRuns.get().getCompleted(10, ""), contains(renamed.getLastBuild()));
    }

    @Test
    void recentTabChecksEachJobInAFolder() throws Exception {
        enableFlag("bob");
        MockFolder shared = j.createFolder("shared");
        FreeStyleProject granted = shared.createProject(FreeStyleProject.class, "granted");
        FreeStyleProject sibling = shared.createProject(FreeStyleProject.class, "sibling");
        MockFolder closed = j.createFolder("closed");
        FreeStyleProject inside = closed.createProject(FreeStyleProject.class, "inside");
        for (FreeStyleProject p : List.of(granted, sibling, inside)) {
            j.buildAndAssertSuccess(p);
        }
        // As with a pattern-based strategy granting single jobs: bob can read one job in each folder, but only
        // the first folder
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ).everywhere().to("bob")
                .grant(Item.READ).onItems(shared, granted, inside).to("bob"));

        try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
            assertThat(sectionLabels(wc.goTo(""), "finished"), contains(startsWith("shared » granted")));
            // A job in a folder bob cannot read is not reachable anywhere else either
            wc.setThrowExceptionOnFailingStatusCode(false);
            assertThat(wc.goTo("job/closed/job/inside/").getWebResponse().getStatusCode(), is(404));
        }
    }

    @Test
    void recentTabHidesRunningAndQueuedBuildsInFoldersTheUserCannotRead() throws Exception {
        enableFlag("bob");
        MockFolder open = j.createFolder("open");
        FreeStyleProject openRunning = open.createProject(FreeStyleProject.class, "running");
        FreeStyleProject openQueued = open.createProject(FreeStyleProject.class, "queued");
        MockFolder closed = j.createFolder("closed");
        FreeStyleProject closedRunning = closed.createProject(FreeStyleProject.class, "running");
        FreeStyleProject closedQueued = closed.createProject(FreeStyleProject.class, "queued");
        // bob can read every job, but not the folder "closed", so its jobs' pages are out of reach
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ).everywhere().to("bob")
                .grant(Item.READ).onItems(open, openRunning, openQueued, closedRunning, closedQueued).to("bob"));

        for (FreeStyleProject p : List.of(openQueued, closedQueued)) {
            p.setAssignedLabel(j.jenkins.getLabel("no-such-agent"));
            p.scheduleBuild2(0);
        }
        Blocker openBlocker = new Blocker();
        Blocker closedBlocker = new Blocker();
        openRunning.getBuildersList().add(openBlocker);
        closedRunning.getBuildersList().add(closedBlocker);
        FreeStyleBuild openBuild = openRunning.scheduleBuild2(0).waitForStart();
        FreeStyleBuild closedBuild = closedRunning.scheduleBuild2(0).waitForStart();
        openBlocker.started.block(TimeUnit.SECONDS.toMillis(30));
        closedBlocker.started.block(TimeUnit.SECONDS.toMillis(30));

        try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
            HtmlPage page = wc.goTo("");
            assertThat(sectionLabels(page, "running"), contains(startsWith("open » running")));
            assertThat(sectionLabels(page, "queued"), contains("open » queued"));
            assertThat(page.querySelector("[data-testid=dashboard-tabs] .jenkins-badge").getTextContent().trim(), is("1"));
        } finally {
            openBlocker.release.signal();
            closedBlocker.release.signal();
            j.waitForCompletion(openBuild);
            j.waitForCompletion(closedBuild);
            for (FreeStyleProject p : List.of(openQueued, closedQueued)) {
                Queue.Item item = j.jenkins.getQueue().getItem(p);
                if (item != null) {
                    j.jenkins.getQueue().cancel(item);
                }
            }
        }
    }

    @Test
    void recentRunsForgetDeletedBuilds() throws Exception {
        FreeStyleProject[] projects = new FreeStyleProject[3];
        for (int i = 0; i < projects.length; i++) {
            projects[i] = j.createFreeStyleProject("p" + i);
            j.buildAndAssertSuccess(projects[i]);
        }
        List<String> names = RecentRuns.get().getCompleted(10, "").stream().map(r -> r.getParent().getName()).toList();
        assertThat(names, contains("p2", "p1", "p0"));

        projects[2].getLastBuild().delete();
        names = RecentRuns.get().getCompleted(10, "").stream().map(r -> r.getParent().getName()).toList();
        assertThat(names, contains("p1", "p0"));
    }

    @Test
    void recentRunsSeedFromExistingBuilds() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("p");
        j.buildAndAssertSuccess(p);
        // As after a restart: the first read starts filling the index in the background
        RecentRuns.get().reset(true);
        RecentRuns.get().getCompleted(10, "");
        long deadline = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(30);
        while (RecentRuns.get().getCompleted(10, "").isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(100);
        }
        assertThat(RecentRuns.get().getCompleted(10, ""), contains(p.getLastBuild()));
    }

    @Test
    void recentTabListsBuildsFoundSoFarWhileTheIndexFills() throws Exception {
        enableFlag("alice");
        FreeStyleProject a = j.createFreeStyleProject("a");
        FreeStyleProject b = j.createFreeStyleProject("b");
        j.buildAndAssertSuccess(a);
        j.buildAndAssertSuccess(b);
        CountDownLatch reachedB = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        RecentRuns.beforeSeeding = job -> {
            if (job == b) {
                reachedB.countDown();
                try {
                    resume.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            RecentRuns.get().reset(true);
            RecentRuns.get().getCompleted(10, "");
            assertThat(reachedB.await(30, TimeUnit.SECONDS), is(true));

            // Paused after a, so a is listed and the tab says it is still looking
            assertThat(RecentRuns.get().isLoading(), is(true));
            HtmlPage page = wc.goTo("");
            assertThat(rowLabels(page), contains("a #1"));
            assertThat(page.asNormalizedText(), containsString("Still looking for older builds"));

            resume.countDown();
            awaitSeeded();
            page = wc.goTo("");
            assertThat(page.asNormalizedText(), not(containsString("Still looking")));
            assertThat(RecentRuns.get().getCompleted(10, ""), containsInAnyOrder(a.getLastBuild(), b.getLastBuild()));
        } finally {
            resume.countDown();
            RecentRuns.beforeSeeding = job -> {};
        }
    }

    @Test
    void recentRunsTryAgainAfterFillingTheIndexFails() throws Exception {
        FreeStyleProject a = j.createFreeStyleProject("a");
        FreeStyleProject b = j.createFreeStyleProject("b");
        j.buildAndAssertSuccess(a);
        j.buildAndAssertSuccess(b);
        AtomicBoolean fail = new AtomicBoolean(true);
        RecentRuns.beforeSeeding = job -> {
            if (job == b && fail.getAndSet(false)) {
                throw new IllegalStateException("broken");
            }
        };
        try {
            RecentRuns.get().reset(true);
            RecentRuns.get().getCompleted(10, "");
            long deadline = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(30);
            while ((fail.get() || RecentRuns.get().isLoading()) && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
            }
            // What was read before the failure stays, and the next read tries again
            assertThat(RecentRuns.get().isLoading(), is(false));
            assertThat(RecentRuns.get().getCompleted(10, ""), hasItem(a.getLastBuild()));
            awaitSeeded();
            assertThat(RecentRuns.get().getCompleted(10, ""), containsInAnyOrder(a.getLastBuild(), b.getLastBuild()));
        } finally {
            RecentRuns.beforeSeeding = job -> {};
        }
    }

    @Test
    void recentRunsStopFillingTheIndexOnShutdown() throws Exception {
        FreeStyleProject a = j.createFreeStyleProject("a");
        FreeStyleProject b = j.createFreeStyleProject("b");
        j.buildAndAssertSuccess(a);
        j.buildAndAssertSuccess(b);
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger read = new AtomicInteger();
        RecentRuns.beforeSeeding = job -> {
            read.incrementAndGet();
            reading.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        try {
            RecentRuns.get().reset(true);
            RecentRuns.get().getCompleted(10, "");
            assertThat(reading.await(30, TimeUnit.SECONDS), is(true));
            RecentRuns.stop();
            release.countDown();
            long deadline = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(30);
            while (RecentRuns.get().isLoading() && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
            }
            assertThat(RecentRuns.get().isLoading(), is(false));
            // Neither the rest of the jobs nor another attempt
            RecentRuns.get().getCompleted(10, "");
            assertThat(RecentRuns.get().isLoading(), is(false));
            assertThat(read.get(), is(1));
        } finally {
            RecentRuns.beforeSeeding = job -> {};
        }
    }

    /**
     * Waits until filling the index has finished, reading it so that a failed attempt is tried again.
     */
    private static void awaitSeeded() throws InterruptedException {
        long deadline = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(30);
        do {
            RecentRuns.get().getCompleted(10, "");
            Thread.sleep(50);
        } while (RecentRuns.get().isLoading() && System.currentTimeMillis() < deadline);
        assertThat(RecentRuns.get().isLoading(), is(false));
    }

    @Test
    void pluginsCanContributeTabs() throws Exception {
        enableFlag("alice");
        j.createFreeStyleProject("starred");
        j.createFreeStyleProject("plain");
        j.createFolder("team").createProject(FreeStyleProject.class, "starred");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            assertThat(tabNames(wc.goTo("")), contains("Recent", "All", "Starred"));

            // Items from inside folders are shown with their full names
            HtmlPage starred = wc.goTo("starred/");
            assertThat(currentTab(starred), is("Starred"));
            assertThat(rowLabels(starred), containsInAnyOrder("starred", "team » starred"));
            assertThat(
                    rowLabels((HtmlPage) wc.goTo("starred/items?start=0", null)),
                    containsInAnyOrder("starred", "team » starred"));
        }
    }

    @Test
    void appBarIncludesTheViewsMenu() throws Exception {
        enableFlag("admin");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("admin")) {
            assertThat(wc.goTo("").getWebResponse().getContentAsString(), containsString("New Item"));

            // The overflow menu lists the views
            String menu = wc.goTo("contextMenu", "application/json").getWebResponse().getContentAsString();
            assertThat(menu, containsString("\"displayName\":\"Views\""));
            assertThat(menu, containsString("view/all/"));
            // and links to the build queue
            assertThat(menu, containsString("\"displayName\":\"Build Queue\""));
            assertThat(menu, containsString("computer/queue/"));
        }
    }

    private void enableFlag(String user, String... otherFlags) throws Exception {
        Map<String, String> flags = new HashMap<>(Map.of("new-dashboard-page.flag", "true"));
        for (String flag : otherFlags) {
            flags.put(flag, "true");
        }
        User.getById(user, true).addProperty(new UserExperimentalFlagsProperty(flags));
    }

    /**
     * The app bar actions of the run in a row of the given section, as sent to the overflow menu.
     */
    private static String rowActions(HtmlPage page, String section, String runUrl) {
        DomElement overflow = page.querySelector(
                "[data-section=" + section + "] [data-type=auto-overflow][data-href$='" + runUrl + "']");
        assertThat(overflow, notNullValue());
        return ((HtmlTemplate) overflow.getNextElementSibling()).getContent().getTextContent();
    }

    private static List<String> tabNames(HtmlPage page) {
        return page.querySelectorAll("[data-testid=dashboard-tabs] a").stream()
                .map(n -> ((DomElement) n).getFirstChild() == null ? "" : textWithoutBadge((DomElement) n))
                .toList();
    }

    private static String currentTab(HtmlPage page) {
        return textWithoutBadge((DomElement) page.querySelector("[data-testid=dashboard-tabs] a[aria-current=page]"));
    }

    private static String textWithoutBadge(DomElement tab) {
        String text = tab.getTextContent();
        DomElement badge = tab.querySelector(".jenkins-badge");
        if (badge != null) {
            text = text.replace(badge.getTextContent(), "");
        }
        return text.trim();
    }

    private static List<String> rowLabels(HtmlPage page) {
        return page.querySelectorAll(".jenkins-item-list__item__label").stream()
                .map(n -> n.getTextContent().trim().replaceAll("\\s+", " "))
                .toList();
    }

    private static List<String> sectionLabels(HtmlPage page, String section) {
        return page.querySelectorAll("[data-section=" + section + "] .jenkins-item-list__item__label").stream()
                .map(n -> n.getTextContent().trim().replaceAll("\\s+", " "))
                .toList();
    }

    private static List<String> involvementLabels(HtmlPage page, String section) {
        return page.querySelectorAll("[data-section=" + section + "] .app-dashboard-involvement").stream()
                .map(n -> n.getTextContent().trim())
                .toList();
    }

    private static List<String> markerLabels(HtmlPage page, String section) {
        return page.querySelectorAll("[data-section=" + section + "] .app-dashboard-marker").stream()
                .map(n -> ((DomElement) n).getAttribute("tooltip"))
                .toList();
    }

    private static String nextStart(HtmlPage page) {
        List<DomElement> pages = page.querySelectorAll(".app-dashboard-items__page").stream().map(DomElement.class::cast).toList();
        return pages.get(pages.size() - 1).getAttribute("data-next-start");
    }

    private static final class Blocker extends TestBuilder {
        final OneShotEvent started = new OneShotEvent();
        final OneShotEvent release = new OneShotEvent();

        @Override
        public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener) throws InterruptedException {
            started.signal();
            release.block();
            return true;
        }
    }

    public static final class StarredTab extends ItemListTab {
        StarredTab(Dashboard dashboard) {
            super(dashboard);
        }

        @Override
        public String getIconFileName() {
            return "symbol-list";
        }

        @Override
        public String getDisplayName() {
            return "Starred";
        }

        @Override
        public String getUrlName() {
            return "starred";
        }

        @NonNull
        @Override
        public Iterable<? extends Item> getItems() {
            return StreamSupport.stream(Items.allItems(Jenkins.get(), Item.class).spliterator(), false)
                    .filter(i -> i.getName().equals("starred"))
                    .toList();
        }
    }

    @TestExtension({"pluginsCanContributeTabs", "welcomePageKeepsTheTabsOfPlugins"})
    public static final class StarredTabFactory extends TransientActionFactory<Dashboard> {
        @Override
        public Class<Dashboard> type() {
            return Dashboard.class;
        }

        @NonNull
        @Override
        public Collection<? extends Tab> createFor(@NonNull Dashboard target) {
            return List.of(new StarredTab(target));
        }
    }

    @TestExtension({"pluginsCanMarkBuildsThatInvolveTheUser", "pluginsCanMarkQueuedBuilds"})
    public static final class ReviewerInvolvement extends RunInvolvement {
        @Override
        public String getLabel(@NonNull Run<?, ?> run, @NonNull User user) {
            return reviewed(run.getParent().getName(), user);
        }

        @Override
        public String getQueuedLabel(@NonNull Queue.Item item, @NonNull User user) {
            return reviewed(item.task.getName(), user);
        }

        private static String reviewed(String name, User user) {
            return user.getId().equals("alice") && name.startsWith("reviewed") ? "You reviewed it" : null;
        }
    }

    @TestExtension({"pluginsCanMarkBuildsWithAnIconNextToTheLabel", "pluginsCanMarkQueuedBuilds",
            "pluginsCanMarkItemsOnTheAllTabWithAnIcon"})
    public static final class StarInvolvement extends RunInvolvement {
        @Override
        public String getLabel(@NonNull Run<?, ?> run, @NonNull User user) {
            return getItemLabel(run.getParent(), user);
        }

        @Override
        public String getItemLabel(@NonNull Item item, @NonNull User user) {
            return item.getName().startsWith("starred") ? "You starred it" : null;
        }

        @Override
        public String getQueuedLabel(@NonNull Queue.Item item, @NonNull User user) {
            return user.getId().equals("alice") && item.task.getName().startsWith("starred") ? "You starred it" : null;
        }

        @Override
        public String getIconClassName() {
            return "symbol-heart jenkins-!-color-red";
        }
    }

    /**
     * Has the same ordinal as {@link ReviewerInvolvement} and sorts before it by class name, so it shows that
     * a failing implementation does not stop the others.
     */
    @TestExtension({"pluginsCanMarkBuildsThatInvolveTheUser", "pluginsCanMarkQueuedBuilds"})
    public static final class BrokenInvolvement extends RunInvolvement {
        @Override
        public String getLabel(@NonNull Run<?, ?> run, @NonNull User user) {
            throw new IllegalStateException("broken");
        }

        @Override
        public String getQueuedLabel(@NonNull Queue.Item item, @NonNull User user) {
            throw new IllegalStateException("broken");
        }

        @NonNull
        @Override
        public Collection<String> getJobsOfInterest(@NonNull User user) {
            throw new IllegalStateException("broken");
        }
    }

    /**
     * Names more missing jobs than the Recent tab adds builds for before the one that exists.
     */
    @TestExtension("jobsOfInterestThatAreNotShownDoNotUseUpTheLimit")
    public static final class ManyMissingInvolvement extends RunInvolvement {
        @Override
        public String getLabel(@NonNull Run<?, ?> run, @NonNull User user) {
            return null;
        }

        @NonNull
        @Override
        public Collection<String> getJobsOfInterest(@NonNull User user) {
            List<String> names = new ArrayList<>();
            for (int i = 0; i < RecentTab.JOBS_OF_INTEREST * 2; i++) {
                names.add("missing-" + i);
            }
            names.add("quiet");
            return names;
        }
    }

    /**
     * Names the same job as Jenkins finds it, ignoring case and leading slashes.
     */
    @TestExtension("jobsOfInterestNamedInDifferentWaysAreListedOnce")
    public static final class SameJobInvolvement extends RunInvolvement {
        @Override
        public String getLabel(@NonNull Run<?, ?> run, @NonNull User user) {
            return null;
        }

        @NonNull
        @Override
        public Collection<String> getJobsOfInterest(@NonNull User user) {
            return List.of("QUIET", "/quiet", "quiet");
        }
    }

    /**
     * Names the first two of four quiet jobs, and sorts by class name before {@link SecondWatcherInvolvement}, which
     * has the same ordinal.
     */
    @TestExtension("jobsOfInterestAddAFewBuildsInTotalAcrossImplementations")
    public static final class FirstWatcherInvolvement extends RunInvolvement {
        @Override
        public String getLabel(@NonNull Run<?, ?> run, @NonNull User user) {
            return null;
        }

        @NonNull
        @Override
        public Collection<String> getJobsOfInterest(@NonNull User user) {
            return List.of("quiet-0", "quiet-1");
        }
    }

    /**
     * Names the last two of four quiet jobs.
     */
    @TestExtension("jobsOfInterestAddAFewBuildsInTotalAcrossImplementations")
    public static final class SecondWatcherInvolvement extends RunInvolvement {
        @Override
        public String getLabel(@NonNull Run<?, ?> run, @NonNull User user) {
            return null;
        }

        @NonNull
        @Override
        public Collection<String> getJobsOfInterest(@NonNull User user) {
            return List.of("quiet-2", "quiet-3");
        }
    }

    /**
     * Watches jobs for alice, including ones that don't exist or that she may not be able to see.
     */
    @TestExtension({"pluginsCanNameJobsOfInterest", "jobsOfInterestAreHiddenWhenTheUserCannotSeeThem",
            "jobsOfInterestThatBuiltRecentlyAreListedOnce"})
    public static final class WatcherInvolvement extends RunInvolvement {
        private static final List<String> WATCHED = List.of("quiet", "missing", "unreadable", "secret/quiet");

        @Override
        public String getLabel(@NonNull Run<?, ?> run, @NonNull User user) {
            return user.getId().equals("alice") && WATCHED.contains(run.getParent().getFullName()) ? "Watched" : null;
        }

        @NonNull
        @Override
        public Collection<String> getJobsOfInterest(@NonNull User user) {
            return user.getId().equals("alice") ? WATCHED : List.of();
        }
    }
}
