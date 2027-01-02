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
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import hudson.Util;
import hudson.model.FreeStyleProject;
import hudson.model.Item;
import hudson.model.ListView;
import hudson.model.MyViewsProperty;
import hudson.model.ProxyView;
import hudson.model.User;
import hudson.model.View;
import hudson.security.ACL;
import hudson.security.ACLContext;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import jenkins.model.Jenkins;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import org.htmlunit.HttpMethod;
import org.htmlunit.WebRequest;
import org.htmlunit.WebResponse;
import org.htmlunit.html.DomElement;
import org.htmlunit.html.HtmlCheckBoxInput;
import org.htmlunit.html.HtmlElement;
import org.htmlunit.html.HtmlFieldSet;
import org.htmlunit.html.HtmlForm;
import org.htmlunit.html.HtmlPage;
import org.htmlunit.html.HtmlRadioButtonInput;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.MockFolder;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class ViewTabTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ, View.READ).everywhere().to("alice", "bob")
                .grant(View.CONFIGURE, View.CREATE).everywhere().to("alice"));
        for (String user : List.of("alice", "bob")) {
            User.getById(user, true).addProperty(new UserExperimentalFlagsProperty(Map.of("new-dashboard-page.flag", "true")));
        }
        FreeStyleProject api = j.createFreeStyleProject("api");
        FreeStyleProject web = j.createFreeStyleProject("web");
        j.createFreeStyleProject("other");
        ListView teamA = new ListView("Team A");
        j.jenkins.addView(teamA);
        teamA.add(api);
        teamA.add(web);
        ListView teamB = new ListView("team-b");
        j.jenkins.addView(teamB);
        teamB.add(web);
        MyViewsProperty myViews = User.getById("alice", false).getProperty(MyViewsProperty.class);
        ListView mine = new ListView("mine", myViews);
        myViews.addView(mine);
        mine.add(api);
    }

    @Test
    void pinnedViewsShowAsTabsInTheUsersOrder() throws Exception {
        pin("alice", "team-b", "Team A", "my-views/mine", "gone");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("");
            assertThat(tabLinks(page), contains(j.contextPath + "/", j.contextPath + "/all/",
                    j.contextPath + "/view-team-b/", j.contextPath + "/view-Team%20A/", j.contextPath + "/my-view-mine/"));

            HtmlPage teamA = wc.goTo("view-Team%20A/");
            assertThat(currentTab(teamA), is("Team A"));
            assertThat(rowLabels(teamA), contains("api", "web"));
            assertThat(((DomElement) teamA.querySelector(".app-dashboard-items")).getAttribute("data-items-url"),
                    is(j.contextPath + "/view-Team%20A/items"));
            assertThat(rowLabels((HtmlPage) wc.goTo("view-Team%20A/items?start=0", null)), contains("api", "web"));
            assertThat(editViewLink(teamA), is(j.contextPath + "/view/Team%20A/configure"));

            HtmlPage mine = wc.goTo("my-view-mine/");
            assertThat(currentTab(mine), is("mine"));
            assertThat(rowLabels(mine), contains("api"));
        }
        // Only the user who pinned the views has them as tabs; others see a view's tab only while it is open
        try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
            assertThat(tabLinks(wc.goTo("")), contains(j.contextPath + "/", j.contextPath + "/all/"));
            assertThat(tabLinks(wc.goTo("view-team-b/")), contains(j.contextPath + "/", j.contextPath + "/all/",
                    j.contextPath + "/view-team-b/"));
            wc.assertFails("my-view-mine/", 404);
        }
        // Users who cannot configure a view are not offered to
        pin("bob", "Team A");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
            assertThat(editViewLink(wc.goTo("view-Team%20A/")), nullValue());
        }
    }

    @Test
    void dashboardOpensOnAPinnedViewPutFirst() throws Exception {
        pin("alice", "Team A", "@recent", "@all");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("");
            assertThat(currentTab(page), is("Team A"));
            assertThat(rowLabels(page), contains("api", "web"));
            assertThat(tabLinks(page), contains(j.contextPath + "/", j.contextPath + "/recent/", j.contextPath + "/all/"));
        }
    }

    @Test
    void viewsArePinnedFromTheDashboard() throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("");
            ((HtmlElement) page.querySelector("#dashboard-pin-views")).click();
            wc.waitForBackgroundJavaScript(2_000);
            HtmlForm form = (HtmlForm) page.querySelector("dialog .app-dashboard-pin-views__pinned");
            assertThat(form, notNullValue());
            // Recent and All, which cannot be removed, then the views of Jenkins and the user's own, leaving out "All"
            // views
            assertThat(form.querySelectorAll("input[name=view]").stream()
                    .map(n -> ((DomElement) n).getAttribute("value")).toList(),
                    contains("@recent", "@all", "Team A", "team-b", "my-views/mine"));
            List<HtmlCheckBoxInput> boxes = form.querySelectorAll("input[type=checkbox][name=view]").stream()
                    .map(HtmlCheckBoxInput.class::cast).toList();
            assertThat(boxes.stream().map(HtmlCheckBoxInput::getValueAttribute).toList(),
                    contains("Team A", "team-b", "my-views/mine"));
            assertThat(form.querySelector(".app-dashboard-pin-views__body > .jenkins-description").getTextContent().trim(),
                    is("Select the views you want to show as tabs. Drag tabs to change their order. "
                            + "The dashboard opens on the first."));
            boxes.forEach(box -> box.setChecked(true));

            // Tabs move with the arrow keys, as well as by dragging
            HtmlElement handle = form.querySelector(".app-dashboard-pin-views__handle");
            handle.focus();
            page.executeJavaScript("document.activeElement.dispatchEvent("
                    + "new KeyboardEvent('keydown', {key: 'ArrowDown', bubbles: true}))");
            assertThat(form.querySelectorAll("input[name=view]").stream()
                    .map(n -> ((DomElement) n).getAttribute("value")).toList(),
                    contains("@all", "@recent", "Team A", "team-b", "my-views/mine"));
            assertThat(form.querySelector(".app-dashboard-pin-views__status").getTextContent(),
                    is("Recent moved to position 2 of 5"));
            assertThat(page.getFocusedElement().getAttribute("class"), containsString("app-dashboard-pin-views__handle"));

            HtmlPage after = ((HtmlElement) form.querySelector("button[type=submit]")).click();
            assertThat(tabLinks(after), contains(j.contextPath + "/", j.contextPath + "/recent/",
                    j.contextPath + "/view-Team%20A/", j.contextPath + "/view-team-b/", j.contextPath + "/my-view-mine/"));
            // The dashboard opens on the first tab
            assertThat(currentTab(after), is("All"));
        }
        assertThat(pinned("alice"), contains("Team A", "team-b", "my-views/mine"));
        assertThat(tabOrder("alice"), contains("@all", "@recent", "Team A", "team-b", "my-views/mine"));
    }

    @Test
    void recentAndAllCanBeMovedAmongThePinnedViews() throws Exception {
        pin("alice", "team-b", "@all", "Team A", "@recent");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("");
            assertThat(tabLinks(page), contains(j.contextPath + "/", j.contextPath + "/all/",
                    j.contextPath + "/view-Team%20A/", j.contextPath + "/recent/"));
            assertThat(currentTab(page), is("team-b"));
        }
        try (ACLContext ignored = ACL.as(User.getById("alice", false))) {
            // The dialog lists the tabs in their order, then the views that are not pinned
            assertThat(Dashboard.of(j.jenkins).getTabChoices().stream()
                    .map(c -> c.key() + (c.view() == null ? " (always shown)" : "")).toList(),
                    contains("team-b", "@all (always shown)", "Team A", "@recent (always shown)", "my-views/mine"));
        }
    }

    @Test
    void recentAndAllCannotBeRemoved() throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            // Left out, they go first, as before they could be moved
            post(wc, "view=team-b&view=%40all");
            assertThat(tabOrder("alice"), contains("@recent", "team-b", "@all"));
            post(wc, "view=team-b");
            assertThat(tabOrder("alice"), contains("@recent", "@all", "team-b"));
            // Each tab once
            post(wc, "view=%40all&view=team-b&view=%40all&view=team-b");
            assertThat(tabOrder("alice"), contains("@recent", "@all", "team-b"));
            post(wc, "");
            assertThat(tabOrder("alice"), contains("@recent", "@all"));
            assertThat(tabLinks(wc.goTo("")), contains(j.contextPath + "/", j.contextPath + "/all/"));
        }
    }

    @Test
    void viewsCreatedFromTheDashboardGoLast() throws Exception {
        pin("alice", "@all", "team-b", "@recent");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            post(wc, "createView", "name=Ops&mode=hudson.model.ListView&personal=false");
        }
        assertThat(tabOrder("alice"), contains("@all", "team-b", "@recent", "Ops"));
    }

    @Test
    void viewsCannotBeNamedLikeRecentOrAll() throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            wc.setThrowExceptionOnFailingStatusCode(false);
            WebRequest request = new WebRequest(wc.createCrumbedUrl("createView"), HttpMethod.POST);
            request.setRequestBody("name=%40recent&mode=hudson.model.ListView&json=%7B%7D");
            request.setAdditionalHeader("Content-Type", "application/x-www-form-urlencoded");
            assertThat(wc.getPage(request).getWebResponse().getStatusCode(), is(400));
        }
        assertThat(j.jenkins.getView("@recent"), nullValue());

        // One made without the checks, by a plugin or script, is not offered, so it cannot pass for Recent
        j.jenkins.addView(new ListView("@recent", j.jenkins));
        pin("alice", "@all", "@recent");
        try (ACLContext ignored = ACL.as(User.getById("alice", false))) {
            assertThat(Dashboard.of(j.jenkins).getViewChoices().keySet(), not(hasItem("@recent")));
        }
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            assertThat(tabLinks(wc.goTo("")), contains(j.contextPath + "/", j.contextPath + "/recent/"));
        }
    }

    @Test
    void pinnedViewsAreListedFirstInTheirOrder() throws Exception {
        pin("alice", "my-views/mine", "team-b");
        try (ACLContext ignored = ACL.as(User.getById("alice", false))) {
            assertThat(Dashboard.of(j.jenkins).getTabChoices().stream()
                    .map(c -> c.key() + (c.view() != null && c.view().pinned() ? " (pinned)" : "")).toList(),
                    contains("@recent", "@all", "my-views/mine (pinned)", "team-b (pinned)", "Team A"));
        }
    }

    @Test
    void pinningReplacesThePinnedViewsAndKeepsOtherPreferences() throws Exception {
        DashboardUserProperty property = new DashboardUserProperty();
        property.setItemsPerPage(25);
        User.getById("alice", false).addProperty(property);
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            post(wc, "view=Team+A&view=team-b&view=Team+A");
            assertThat(pinned("alice"), contains("Team A", "team-b"));
            post(wc, "view=team-b&view=Team+A");
            assertThat(pinned("alice"), contains("team-b", "Team A"));
            assertThat(User.getById("alice", false).getProperty(DashboardUserProperty.class).getItemsPerPage(), is(25));
            post(wc, "");
            assertThat(pinned("alice"), empty());

            // Saving the preferences page keeps the pinned views, which it does not show
            post(wc, "view=team-b");
            HtmlForm form = wc.goTo("user/alice/preferences/").getFormByName("config");
            wc.waitForBackgroundJavaScript(10_000);
            j.submit(form);
            assertThat(pinned("alice"), contains("team-b"));
        }
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            wc.setThrowExceptionOnFailingStatusCode(false);
            WebRequest request = new WebRequest(wc.createCrumbedUrl(
                    "descriptorByName/jenkins.model.dashboard.DashboardUserProperty/pinViews"), HttpMethod.POST);
            // Anonymous users are sent to sign in, as they have no views to pin
            assertThat(wc.getPage(request).getUrl().getPath(), is(j.contextPath + "/login"));
        }
    }

    @Test
    void anonymousUsersAndFoldersHaveNoPinnedViews() throws Exception {
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ, View.READ).everywhere().toEveryone());
        j.createFolder("team");
        pin("alice", "Team A");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage folder = wc.goTo("job/team/");
            assertThat(tabLinks(folder), contains(j.contextPath + "/job/team/", j.contextPath + "/job/team/all/"));
            assertThat(folder.querySelector("#dashboard-pin-views"), nullValue());
            wc.assertFails("job/team/view-Team%20A/", 404);
        }
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            // Anonymous users do not see the dashboard, as they cannot turn on the experimental flag
            HtmlPage page = wc.goTo("");
            assertThat(page.querySelector("#dashboard-pin-views"), nullValue());
        }
    }

    @Test
    void viewsWithAPageOfTheirOwnLinkToIt() throws Exception {
        CustomView custom = new CustomView("Monitor");
        j.jenkins.addView(custom);
        pin("alice", "Monitor", "Team A");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("");
            assertThat(tabLinks(page), contains(j.contextPath + "/", j.contextPath + "/all/",
                    j.contextPath + "/view/Monitor/", j.contextPath + "/view-Team%20A/"));
            wc.assertFails("view-Monitor/", 404);

            // Even as the primary view, whose URL is otherwise that of Jenkins
            j.jenkins.setPrimaryView(j.jenkins.getView("Monitor"));
            assertThat(tabLinks(wc.goTo("all/")), contains(j.contextPath + "/", j.contextPath + "/all/",
                    j.contextPath + "/view/Monitor/", j.contextPath + "/view-Team%20A/"));
            j.jenkins.setPrimaryView(j.jenkins.getView("all"));

        }
        // Put first, the dashboard opens on the next tab instead, as it cannot show the view
        pin("alice", "Monitor", "Team A", "@recent", "@all");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("");
            assertThat(currentTab(page), is("Team A"));
            assertThat(tabLinks(page), contains(j.contextPath + "/view/Monitor/", j.contextPath + "/",
                    j.contextPath + "/recent/", j.contextPath + "/all/"));
        }
    }

    @Test
    void viewsAreCreatedFromTheDashboardAndGoBackToIt() throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("");
            ((HtmlElement) page.querySelector("#dashboard-pin-views")).click();
            wc.waitForBackgroundJavaScript(2_000);
            HtmlForm pinnedForm = (HtmlForm) page.querySelector("dialog .app-dashboard-pin-views__pinned");
            HtmlForm create = openNewView(wc, page);
            assertThat(pinnedForm.getAttribute("class"), containsString("jenkins-hidden"));

            // Back to the views, and to a new view again
            ((HtmlElement) page.querySelector("dialog .jenkins-dialog__back-button")).click();
            assertThat(pinnedForm.getAttribute("class"), not(containsString("jenkins-hidden")));
            assertThat(page.querySelector("dialog .app-dashboard-pin-views__create"), nullValue());
            create = openNewView(wc, page);
            // List views first, checked
            HtmlRadioButtonInput firstType = (HtmlRadioButtonInput) create.querySelector("input[name=mode]");
            assertThat(firstType.getValueAttribute() + " " + firstType.isChecked(), is("hudson.model.ListView true"));
            create.getInputByName("name").setValue("Ops");
            ((HtmlRadioButtonInput) create.getInputByValue("hudson.model.ListView")).setChecked(true);
            HtmlPage configure = ((HtmlElement) create.querySelector("button[type=submit]")).click();
            assertThat(configure.getUrl().toString(), endsWith("/view/Ops/configure?from=dashboard"));
            assertThat(j.jenkins.getView("Ops"), instanceOf(ListView.class));
            assertThat(pinned("alice"), contains("Ops"));

            // Saving goes back to the view's tab, under its new name if it was renamed
            HtmlForm config = configure.getFormByName("viewConfig");
            config.getInputByName("name").setValue("Operations");
            HtmlPage back = j.submit(config);
            assertThat(back.getUrl().getPath(), is(j.contextPath + "/view-Operations/"));
            assertThat(currentTab(back), is("Operations"));
            assertThat(pinned("alice"), contains("Operations"));

            // My View has no landing page of its own, but is configured from the dashboard too
            assertThat(post(wc, "createView", "name=Mine+three&mode=hudson.model.MyView&personal=false")
                    .getWebRequest().getUrl().toString(), endsWith("/view/Mine%20three/configure?from=dashboard"));
            assertThat(pinned("alice"), contains("Operations", "Mine three"));

            // A view of the user's own
            post(wc, "createView", "name=Mine+too&mode=hudson.model.ListView&personal=true");
            assertThat(User.getById("alice", false).getProperty(MyViewsProperty.class).getView("Mine too"), notNullValue());
            assertThat(pinned("alice"), contains("Operations", "Mine three", "my-views/Mine too"));

            // Configuring a view without coming from the dashboard goes back to the view, which opens as its tab
            HtmlPage viewPage = j.submit(wc.goTo("view/Operations/configure").getFormByName("viewConfig"));
            assertThat(viewPage.getUrl().getPath(), is(j.contextPath + "/view-Operations/"));
        }
        try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
            // Bob cannot create views for everyone, only for himself
            assertThat(wc.goTo("").querySelector("#dashboard-pin-views-template"), notNullValue());
            wc.setThrowExceptionOnFailingStatusCode(false);
            assertThat(post(wc, "createView", "name=Bobs&mode=hudson.model.ListView&personal=false").getStatusCode(),
                    is(403));
            assertThat(j.jenkins.getView("Bobs"), nullValue());
        }
    }

    @Test
    void theTypesOfViewDependOnWhoTheViewIsFor() throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("");
            ((HtmlElement) page.querySelector("#dashboard-pin-views")).click();
            wc.waitForBackgroundJavaScript(2_000);
            HtmlForm create = openNewView(wc, page);
            HtmlFieldSet shared = create.querySelector(".app-dashboard-pin-views__types[data-personal=false]");
            HtmlFieldSet personal = create.querySelector(".app-dashboard-pin-views__types[data-personal=true]");
            // A proxy view only makes sense among the user's own views
            assertThat(typesIn(shared), not(hasItem("hudson.model.ProxyView")));
            assertThat(typesIn(personal), hasItem("hudson.model.ProxyView"));
            assertThat(personal.isDisabled(), is(true));

            HtmlCheckBoxInput onlyVisibleToYou = create.querySelector("input[name=personal]");
            assertThat(onlyVisibleToYou.isChecked(), is(false));
            onlyVisibleToYou.click();
            assertThat(shared.isDisabled(), is(true));
            assertThat(shared.getAttribute("class"), containsString("jenkins-hidden"));
            assertThat(personal.isDisabled(), is(false));
            assertThat(personal.getAttribute("class"), not(containsString("jenkins-hidden")));
            assertThat(((HtmlRadioButtonInput) personal.querySelector("input[name=mode]")).isChecked(), is(true));

            create.getInputByName("name").setValue("Proxy");
            ((HtmlRadioButtonInput) personal.querySelector("input[value='hudson.model.ProxyView']")).setChecked(true);
            HtmlPage configure = ((HtmlElement) create.querySelector("button[type=submit]")).click();
            assertThat(configure.getUrl().getPath(), is(j.contextPath + "/user/alice/my-views/view/Proxy/configure"));
        }
        assertThat(User.getById("alice", false).getProperty(MyViewsProperty.class).getView("Proxy"),
                instanceOf(ProxyView.class));
        assertThat(pinned("alice"), contains("my-views/Proxy"));
    }

    private static HtmlForm openNewView(JenkinsRule.WebClient wc, HtmlPage page) throws Exception {
        ((HtmlElement) page.querySelector("dialog .app-dashboard-pin-views__new")).click();
        wc.waitForBackgroundJavaScript(2_000);
        return (HtmlForm) page.querySelector("dialog .app-dashboard-pin-views__create");
    }

    private static List<String> typesIn(HtmlFieldSet types) {
        return types.querySelectorAll("input[name=mode]").stream()
                .map(n -> ((DomElement) n).getAttribute("value"))
                .toList();
    }

    @Test
    void viewNamesAreKeptExactly() throws Exception {
        j.jenkins.addView(new ListView(" Team C "));
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            post(wc, "view=+Team+C+");
            assertThat(pinned("alice"), contains(" Team C "));
            assertThat(tabLinks(wc.goTo("")), contains(j.contextPath + "/", j.contextPath + "/all/",
                    j.contextPath + "/view-%20Team%20C%20/"));
        }
    }

    @Test
    void thePrimaryViewIsEditedOnItsOwnPage() throws Exception {
        j.jenkins.setPrimaryView(j.jenkins.getView("Team A"));
        pin("alice", "Team A");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("view-Team%20A/");
            assertThat(editViewLink(page), is(j.contextPath + "/view/Team%20A/configure"));
            ((HtmlElement) page.querySelector("#dashboard-pin-views")).click();
            wc.waitForBackgroundJavaScript(2_000);
            assertThat(((DomElement) page.querySelector("dialog .app-dashboard-pin-views__edit")).getAttribute("href"),
                    is(j.contextPath + "/view/Team%20A/configure?from=dashboard"));
        }
    }

    @Test
    void renamingAPinnedViewKeepsItInItsPlace() throws Exception {
        MockFolder folder = j.createFolder("folder");
        ListView inFolder = new ListView("Team A", folder);
        folder.addView(inFolder);
        pin("alice", "Team A", "@all", "team-b", "@recent");
        try (ACLContext ignored = ACL.as(User.getById("alice", false))) {
            // A view of the same name elsewhere is a different view
            inFolder.rename("Folder team");
            assertThat(pinned("alice"), contains("Team A", "team-b"));

            j.jenkins.getView("Team A").rename("Team Alpha");
        }
        assertThat(tabOrder("alice"), contains("Team Alpha", "@all", "team-b", "@recent"));
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            assertThat(currentTab(wc.goTo("")), is("Team Alpha"));
        }
    }

    @Test
    void foldersExpandUnlessTheViewListsTheirItems() throws Exception {
        MockFolder folder = j.createFolder("folder");
        folder.createProject(FreeStyleProject.class, "inside");
        ListView teamA = (ListView) j.jenkins.getView("Team A");
        teamA.add(folder);
        pin("alice", "Team A");
        try (ACLContext ignored = ACL.as(User.getById("alice", false))) {
            ViewTab tab = Dashboard.of(j.jenkins).getDashboardTabs().stream()
                    .filter(ViewTab.class::isInstance).map(ViewTab.class::cast).findFirst().orElseThrow();
            assertThat(tab.isExpandable(folder), is(true));
            assertThat(tab.getChildren("folder", 0, null).items().stream().map(Item::getName).toList(), contains("inside"));
            teamA.setRecurse(true);
            assertThat(tab.isExpandable(folder), is(false));
        }
    }

    @Test
    void viewPagesShowTheTabsOfTheDashboard() throws Exception {
        j.jenkins.addView(new PluginView("Monitor"));
        pin("alice", "Team A", "Monitor");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            // A pinned view is selected among the tabs
            HtmlPage page = wc.goTo("view/Monitor/");
            assertThat(tabNames(page), contains("Recent", "All", "Team A", "Monitor"));
            assertThat(currentTab(page), is("Monitor"));

            // One the user has not pinned is added after them while it is open
            pin("alice", "Team A");
            page = wc.goTo("view/Monitor/");
            assertThat(tabNames(page), contains("Recent", "All", "Team A", "Monitor"));
            assertThat(currentTab(page), is("Monitor"));
            assertThat(tabNames(wc.goTo("")), contains("Recent", "All", "Team A"));

            // Its menu has the views, as the dashboard's has
            assertThat(wc.goTo("view/Monitor/contextMenu", "application/json").getWebResponse().getContentAsString(),
                    containsString("\"displayName\":\"Views\""));
        }
    }

    @Test
    void viewPagesThatIncludeTheTabsOfViewsShowTabsOnce() throws Exception {
        j.jenkins.addView(new PluginView("Monitor"));
        MyViewsProperty myViews = User.getById("alice", false).getProperty(MyViewsProperty.class);
        myViews.addView(new PluginView("my-monitor", myViews));
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            for (String url : List.of("view/Monitor/", "user/alice/my-views/view/my-monitor/")) {
                HtmlPage page = wc.goTo(url);
                assertThat(url, page.querySelector(".plugin-view-content"), notNullValue());
                assertThat(url, page.querySelectorAll(".jenkins-tabs, .tabBar"), hasSize(1));
                assertThat(url, page.querySelector("[data-testid=dashboard-tabs]"), notNullValue());
            }
        }
        // Without the dashboard, the page still shows the tabs of views itself
        User.getById("alice", false).addProperty(new UserExperimentalFlagsProperty(Map.of("new-dashboard-page.flag", "false")));
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("view/Monitor/");
            assertThat(page.querySelectorAll(".tabBar"), hasSize(1));
            assertThat(page.querySelector("[data-testid=dashboard-tabs]"), nullValue());
        }
    }

    @Test
    void listedViewsOpenAsTheirTab() throws Exception {
        pin("alice", "Team A");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            // A pinned view
            HtmlPage page = wc.goTo("view/Team%20A/");
            assertThat(page.getUrl().getPath(), is(j.contextPath + "/view-Team%20A/"));
            assertThat(currentTab(page), is("Team A"));

            // One the user has not pinned, which is added to the tabs while it is open
            page = wc.goTo("view/team-b/");
            assertThat(page.getUrl().getPath(), is(j.contextPath + "/view-team-b/"));
            assertThat(tabNames(page), contains("Recent", "All", "Team A", "team-b"));
            assertThat(currentTab(page), is("team-b"));
            assertThat(rowLabels(page), contains("web"));

            // The user's own view
            page = wc.goTo("user/alice/my-views/view/mine/");
            assertThat(page.getUrl().getPath(), is(j.contextPath + "/my-view-mine/"));
            assertThat(currentTab(page), is("mine"));
            assertThat(rowLabels(page), contains("api"));

            // An "All" view
            page = wc.goTo("view/all/");
            assertThat(page.getUrl().getPath(), is(j.contextPath + "/all/"));
            assertThat(currentTab(page), is("All"));

            // The query is kept
            page = wc.goTo("view/team-b/?page=2");
            assertThat(page.getUrl().getPath() + '?' + page.getUrl().getQuery(), is(j.contextPath + "/view-team-b/?page=2"));
        }
    }

    @Test
    void viewsWithAnyNameOpenAsTheirTab() throws Exception {
        for (String name : List.of("with space", "ünïcödé", "100%", "a+b")) {
            ListView view = new ListView(name);
            j.jenkins.addView(view);
            view.add(j.jenkins.getItemByFullName("api", FreeStyleProject.class));
        }
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            for (String name : List.of("with space", "ünïcödé", "100%", "a+b")) {
                HtmlPage page = wc.goTo(j.jenkins.getView(name).getViewUrl());
                assertThat(name, page.getUrl().getPath(), is(j.contextPath + "/view-" + Util.rawEncode(name) + "/"));
                assertThat(name, currentTab(page), is(name));
                assertThat(name, rowLabels(page), contains("api"));
            }
        }
    }

    @Test
    void viewsOfFoldersOpenAsTheirTabOnTheFolderDashboard() throws Exception {
        MockFolder folder = j.createFolder("folder");
        folder.createProject(FreeStyleProject.class, "inside");
        ListView inFolder = new ListView("folder-view", folder);
        folder.addView(inFolder);
        inFolder.setIncludeRegex(".*");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("job/folder/view/folder-view/");
            assertThat(page.getUrl().getPath(), is(j.contextPath + "/job/folder/view-folder-view/"));
            assertThat(currentTab(page), is("folder-view"));
            assertThat(rowLabels(page), contains("inside"));
        }
    }

    @Test
    void viewTabsAreOnlyForViewsTheUserCanSee() throws Exception {
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ, View.READ).everywhere().to("alice", "bob")
                .grant(Jenkins.READ).everywhere().to("carol"));
        User.getById("carol", true).addProperty(new UserExperimentalFlagsProperty(Map.of("new-dashboard-page.flag", "true")));
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            wc.assertFails("view-missing/", 404);
            wc.assertFails("my-view-missing/", 404);
            // "All" views are the All tab
            wc.assertFails("view-all/", 404);
        }
        try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
            // Not the views of another user
            wc.assertFails("my-view-mine/", 404);
        }
        try (JenkinsRule.WebClient wc = j.createWebClient().login("carol")) {
            // Not a view the user cannot see
            wc.assertFails("view-team-b/", 404);
            // whose page still shows, as without the dashboard, rather than sending the user to the missing tab
            HtmlPage page = wc.goTo("view/team-b/");
            assertThat(page.getUrl().getPath(), is(j.contextPath + "/view/team-b/"));
        }
    }

    @Test
    void theUsersAllViewKeepsItsPage() throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            // The page where the user keeps their own views, with tabs for them
            HtmlPage page = wc.goTo("me/my-views/");
            assertThat(page.getUrl().getPath(), is(j.contextPath + "/me/my-views/view/all/"));
            assertThat(page.querySelector("[data-testid=dashboard-tabs]"), nullValue());
            assertThat(page.getAnchorByText("mine").getHrefAttribute(), endsWith("/my-views/view/mine/"));
        }
    }

    @Test
    void withoutTheDashboardViewPagesAreUnchanged() throws Exception {
        MockFolder folder = j.createFolder("folder");
        folder.addView(new ListView("folder-view", folder));
        User.getById("alice", false).addProperty(new UserExperimentalFlagsProperty(Map.of("new-dashboard-page.flag", "false")));
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            for (String url : List.of("view/team-b/", "job/folder/view/folder-view/", "user/alice/my-views/view/mine/")) {
                HtmlPage page = wc.goTo(url);
                assertThat(page.getUrl().getPath(), is(j.contextPath + "/" + url));
                assertThat(url, page.querySelector("[data-testid=dashboard-tabs]"), nullValue());
            }
        }
    }

    @Test
    void configuringAViewFromTheDashboardGoesBackToItsTab() throws Exception {
        MockFolder folder = j.createFolder("folder");
        folder.addView(new ListView("folder-view", folder));
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            // One the user has not pinned
            HtmlPage back = j.submit(wc.goTo("view/team-b/configure?from=dashboard").getFormByName("viewConfig"));
            assertThat(back.getUrl().getPath(), is(j.contextPath + "/view-team-b/"));
            assertThat(currentTab(back), is("team-b"));

            // A view of a folder
            back = j.submit(wc.goTo("job/folder/view/folder-view/configure?from=dashboard").getFormByName("viewConfig"));
            assertThat(back.getUrl().getPath(), is(j.contextPath + "/job/folder/view-folder-view/"));
            assertThat(currentTab(back), is("folder-view"));

            // The user's own view
            back = j.submit(wc.goTo("user/alice/my-views/view/mine/configure?from=dashboard").getFormByName("viewConfig"));
            assertThat(back.getUrl().getPath(), is(j.contextPath + "/my-view-mine/"));
        }
    }

    @Test
    void pinningViewsGoesBackToThePageTheyWerePinnedFrom() throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("view-team-b/");
            ((HtmlElement) page.querySelector("#dashboard-pin-views")).click();
            wc.waitForBackgroundJavaScript(2_000);
            HtmlForm form = (HtmlForm) page.querySelector("dialog .app-dashboard-pin-views__pinned");
            ((HtmlCheckBoxInput) form.querySelector("input[value='Team A']")).setChecked(true);
            HtmlPage after = ((HtmlElement) form.querySelector("button[type=submit]")).click();
            assertThat(after.getUrl().getPath(), is(j.contextPath + "/view-team-b/"));
            assertThat(tabNames(after), contains("Recent", "All", "Team A", "team-b"));

            // Only to a page of Jenkins
            for (String from : List.of("https://example.com/", "//example.com/", "/\\example.com/", "view-team-b/")) {
                WebResponse response = post(wc, "view=Team+A&from=" + URLEncoder.encode(from, StandardCharsets.UTF_8));
                assertThat(from, response.getWebRequest().getUrl().getPath(), is(j.contextPath + "/"));
            }
        }
        assertThat(pinned("alice"), contains("Team A"));
    }

    /**
     * A view whose page includes the tabs of views, like those of the Dashboard View and Categorized Jobs View
     * plugins.
     */
    public static class PluginView extends ListView {
        PluginView(String name) {
            super(name);
        }

        PluginView(String name, hudson.model.ViewGroup owner) {
            super(name, owner);
        }

        @TestExtension({"viewPagesShowTheTabsOfTheDashboard", "viewPagesThatIncludeTheTabsOfViewsShowTabsOnce"})
        public static class DescriptorImpl extends ListView.DescriptorImpl {}
    }

    /**
     * A view with a page of its own, like those of plugins.
     */
    public static class CustomView extends ListView {
        CustomView(String name) {
            super(name);
        }

        @TestExtension("viewsWithAPageOfTheirOwnLinkToIt")
        public static class DescriptorImpl extends ListView.DescriptorImpl {}
    }

    private static void pin(String user, String... views) throws Exception {
        User u = User.getById(user, false);
        DashboardUserProperty property = u.getProperty(DashboardUserProperty.class);
        if (property == null) {
            property = new DashboardUserProperty();
            u.addProperty(property);
        }
        property.setTabOrder(List.of(views));
        u.save();
    }

    private static List<String> pinned(String user) {
        return tabOrder(user).stream().filter(key -> !key.startsWith("@")).toList();
    }

    private static List<String> tabOrder(String user) {
        return User.getById(user, false).getProperty(DashboardUserProperty.class).getTabOrder();
    }

    private WebResponse post(JenkinsRule.WebClient wc, String body) throws Exception {
        return post(wc, "pinViews", body);
    }

    private WebResponse post(JenkinsRule.WebClient wc, String endpoint, String body) throws Exception {
        WebRequest request = new WebRequest(wc.createCrumbedUrl(
                "descriptorByName/jenkins.model.dashboard.DashboardUserProperty/" + endpoint), HttpMethod.POST);
        request.setRequestBody(body);
        request.setAdditionalHeader("Content-Type", "application/x-www-form-urlencoded");
        return wc.getPage(request).getWebResponse();
    }

    /**
     * The link of the app bar's Edit View action, or {@code null} if there is none. The app bar is drawn by a script
     * from the actions in the page.
     */
    private static String editViewLink(HtmlPage page) {
        Matcher m = Pattern.compile("\"baseUrl\":\"([^\"]*)\"[^{}]*\"displayName\":\"Edit View\",\"event\":\\{[^}]*\"url\":\"([^\"]*)\"")
                .matcher(page.getWebResponse().getContentAsString());
        return m.find() ? m.group(1) + m.group(2) : null;
    }

    private static String currentTab(HtmlPage page) {
        return ((DomElement) page.querySelector("[data-testid=dashboard-tabs] a[aria-current=page]")).getTextContent().trim();
    }

    private static List<String> tabNames(HtmlPage page) {
        return page.querySelectorAll("[data-testid=dashboard-tabs] a").stream()
                .map(n -> n.getTextContent().trim())
                .toList();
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
}
