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

import static org.awaitility.Awaitility.await;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;

import hudson.Util;
import hudson.model.Action;
import hudson.model.Item;
import hudson.model.Items;
import hudson.model.ListView;
import hudson.model.User;
import hudson.model.View;
import hudson.security.ACL;
import hudson.security.ACLContext;
import java.util.List;
import java.util.Map;
import jenkins.model.Jenkins;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import org.htmlunit.HttpMethod;
import org.htmlunit.WebRequest;
import org.htmlunit.html.DomNode;
import org.htmlunit.html.HtmlElement;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.MockFolder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class FolderViewTabTest {

    private static final String NIGHTLY = "folder:team/Nightly";

    private JenkinsRule j;
    private MockFolder team;
    private ListView nightly;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        // carol can see views, but not the items, so not the folder
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ, View.READ).everywhere().to("alice", "bob")
                .grant(Jenkins.READ, View.READ).everywhere().to("carol"));
        for (String user : List.of("alice", "bob", "carol")) {
            User.getById(user, true).addProperty(new UserExperimentalFlagsProperty(Map.of("new-dashboard-page.flag", "true")));
        }
        team = j.createFolder("team");
        nightly = new ListView("Nightly", team);
        team.addView(nightly);
    }

    @Test
    void aViewOfAFolderIsPinnedFromTheView() throws Exception {
        assertThat(action("alice"), is("Pin to dashboard"));
        assertThat(pin("alice", NIGHTLY, true), is(200));
        assertThat(tabs("alice"), contains(NIGHTLY));
        assertThat(tabs("bob"), empty());
        assertThat(action("alice"), is("Unpin from dashboard"));

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            // A tab of its own, with a page, apart from a view of the same name of Jenkins
            j.jenkins.addView(new ListView("Nightly"));
            // Pinning it again is not offered
            assertThat(pin("alice", NIGHTLY, true), is(404));
            HtmlPage page = wc.goTo("");
            assertThat(page.querySelector("a[href='" + j.contextPath + "/folder-view-team!Nightly/']") != null, is(true));
            wc.goTo("folder-view-team!Nightly/");

            // The dialog says which folder it is of
            page = wc.goTo("");
            ((HtmlElement) page.querySelector("#dashboard-pin-views")).click();
            wc.waitForBackgroundJavaScript(2_000);
            DomNode row = page.querySelector("dialog input[type=checkbox][value='" + NIGHTLY + "']");
            while (!(row instanceof HtmlElement element && "listitem".equals(element.getAttribute("role")))) {
                row = row.getParentNode();
            }
            assertThat(row.getTextContent(), containsString("team"));
        }

        assertThat(pin("alice", NIGHTLY, false), is(200));
        assertThat(tabs("alice"), empty());
        assertThat(action("alice"), is("Pin to dashboard"));
    }

    @Test
    void onlyThoseWhoCanSeeTheFolderCanPinItsViews() throws Exception {
        assertThat(action("carol"), is((String) null));
        assertThat(pin("carol", NIGHTLY, true), is(404));
        assertThat(pin("alice", "folder:team/Missing", true), is(404));

        // Pinned before they lost access, it is not shown
        assertThat(pin("bob", NIGHTLY, true), is(200));
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ, View.READ).everywhere().to("alice")
                .grant(Jenkins.READ, View.READ).everywhere().to("bob"));
        assertThat(tabs("bob"), empty());
    }

    @Test
    void aViewOfAFolderPinnedByDefaultShowsForThoseWhoCanSeeIt() throws Exception {
        nightly.getProperties().replace(new PinnedByDefaultViewProperty(new EveryoneViewAudience()));
        assertThat(tabs("alice"), contains(NIGHTLY));
        assertThat(tabs("bob"), contains(NIGHTLY));
        assertThat(tabs("carol"), empty());

        // Unpinned from the view, it is suggested
        pin("bob", NIGHTLY, false);
        assertThat(tabs("bob"), empty());
        try (ACLContext ignored = ACL.as2(User.getById("bob", false).impersonate2())) {
            assertThat(Dashboard.of(j.jenkins).getViewChoices().stream()
                    .map(c -> c.key() + (c.pinned() ? " pinned" : "") + (c.byDefault() ? " byDefault" : ""))
                    .toList(), contains(NIGHTLY + " byDefault"));
        }

        // Noticed when it no longer is pinned by default, as the view is saved with its folder
        nightly.getProperties().remove(PinnedByDefaultViewProperty.class);
        assertThat(tabs("alice"), empty());

        // And in a folder created later
        MockFolder other = j.createFolder("other");
        ListView weekly = new ListView("Weekly", other);
        other.addView(weekly);
        weekly.getProperties().replace(new PinnedByDefaultViewProperty(new EveryoneViewAudience()));
        assertThat(tabs("alice"), contains("folder:other/Weekly"));
    }

    @Test
    void renamingAViewOrMovingItsFolderKeepsItPinnedAndTheTabToOpenOnForEveryone() throws Exception {
        pin("alice", NIGHTLY, true);
        pin("bob", NIGHTLY, true);
        User.getById("bob", false).getProperty(DashboardUserProperty.class).setDefaultTab("folder-view-team!Nightly");
        try (ACLContext ignored = ACL.as(User.getById("alice", false))) {
            nightly.rename("Nightly builds");
            assertThat(pinned("alice"), contains("folder:team/Nightly builds"));
        }
        await().until(() -> pinned("bob"), contains("folder:team/Nightly builds"));
        assertThat(defaultTab("bob"), is("folder-view-team!Nightly%20builds"));

        team.doConfirmRename("team-a");
        await().until(() -> pinned("bob"), contains("folder:team-a/Nightly builds"));
        assertThat(defaultTab("bob"), is("folder-view-team-a!Nightly%20builds"));

        // The views of the folders in it too
        MockFolder sub = team.createProject(MockFolder.class, "sub");
        ListView weekly = new ListView("Weekly", sub);
        sub.addView(weekly);
        pin("alice", "folder:team-a/sub/Weekly", true);
        MockFolder parent = j.createFolder("parent");
        Items.move(team, parent);
        await().until(() -> pinned("alice"),
                contains("folder:parent/team-a/Nightly builds", "folder:parent/team-a/sub/Weekly"));
        assertThat(tabs("alice"), contains("folder:parent/team-a/Nightly builds", "folder:parent/team-a/sub/Weekly"));
    }

    @Test
    void choosingWhoAViewOfAFolderIsPinnedForTakesConfiguringIt() throws Exception {
        assertThat(PinnedByDefaultViewProperty.isApplicable(nightly), is(true));
        assertThat(PinnedByDefaultViewProperty.isApplicable(team.getView("All")), is(false));
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ, View.READ).everywhere().to("alice", "bob")
                .grant(View.CONFIGURE).onItems(team).to("alice"));
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            assertThat(wc.goTo("job/team/view/Nightly/configure")
                    .getElementsByName("jenkins-model-dashboard-PinnedByDefaultViewProperty").isEmpty(), is(false));
        }
        try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
            wc.setThrowExceptionOnFailingStatusCode(false);
            assertThat(wc.goTo("job/team/view/Nightly/configure").getWebResponse().getStatusCode(), is(403));
        }
    }

    private String action(String user) {
        try (ACLContext ignored = ACL.as2(User.getById(user, false).impersonate2())) {
            return nightly.getActions().stream()
                    .filter(PinViewAction.class::isInstance)
                    .map(Action::getDisplayName)
                    .findFirst()
                    .orElse(null);
        }
    }

    /**
     * Pins or unpins a view of a folder from its page, as its menu does.
     */
    private int pin(String user, String key, boolean pin) throws Exception {
        String path = key.substring(ViewTab.FOLDER_PREFIX.length());
        int slash = path.lastIndexOf('/');
        StringBuilder url = new StringBuilder();
        for (String name : path.substring(0, slash).split("/")) {
            url.append("job/").append(Util.rawEncode(name)).append('/');
        }
        url.append("view/").append(Util.rawEncode(path.substring(slash + 1))).append('/')
                .append(pin ? "pinToDashboard/" : "unpinFromDashboard/");
        try (JenkinsRule.WebClient wc = j.createWebClient().login(user)) {
            wc.setThrowExceptionOnFailingStatusCode(false);
            WebRequest request = new WebRequest(wc.createCrumbedUrl(url.toString()), HttpMethod.POST);
            return wc.getPage(request).getWebResponse().getStatusCode();
        }
    }

    private List<String> tabs(String user) {
        try (ACLContext ignored = ACL.as2(User.getById(user, false).impersonate2())) {
            return ViewTab.pinnedFor(Dashboard.of(j.jenkins)).stream()
                    .map(tab -> ViewTab.keyOf(tab.getView(), tab.isPersonal()))
                    .toList();
        }
    }

    private static List<String> pinned(String user) {
        DashboardUserProperty preferences = User.getById(user, false).getProperty(DashboardUserProperty.class);
        return preferences == null ? List.of() : preferences.getPinnedViews();
    }

    private static String defaultTab(String user) {
        return User.getById(user, false).getProperty(DashboardUserProperty.class).getDefaultTab();
    }
}
