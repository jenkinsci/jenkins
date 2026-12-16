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
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.model.Item;
import hudson.model.ListView;
import hudson.model.MyViewsProperty;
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
import org.htmlunit.html.DomElement;
import org.htmlunit.html.HtmlCheckBoxInput;
import org.htmlunit.html.HtmlElement;
import org.htmlunit.html.HtmlForm;
import org.htmlunit.html.HtmlPage;
import org.htmlunit.html.HtmlSelect;
import org.htmlunit.html.HtmlTextArea;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.MockFolder;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.springframework.security.core.Authentication;

@WithJenkins
class PinnedByDefaultViewPropertyTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        JenkinsRule.DummySecurityRealm realm = j.createDummySecurityRealm();
        realm.addGroups("alice", "Team A, leads");
        j.jenkins.setSecurityRealm(realm);
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ, View.READ).everywhere().to("alice", "bob")
                .grant(View.CONFIGURE, View.CREATE).everywhere().to("alice", "carol")
                .grant(Jenkins.READ, View.READ).everywhere().to("carol"));
        for (String user : List.of("alice", "bob")) {
            User.getById(user, true).addProperty(new UserExperimentalFlagsProperty(Map.of("new-dashboard-page.flag", "true")));
        }
        for (String name : List.of("one", "two", "three")) {
            j.jenkins.addView(new ListView(name));
        }
    }

    @Test
    void viewsPinnedForEveryoneComeAfterTheUsersOwnChoice() throws Exception {
        pinByDefault("one", new EveryoneViewAudience());
        assertThat(tabs("alice"), contains("one"));
        assertThat(tabs("bob"), contains("one"));

        choose("bob", List.of("three"), List.of());
        assertThat(tabs("bob"), contains("three", "one"));
        assertThat(choices("bob"), contains("three pinned", "one pinned byDefault", "two"));
        assertThat(tabs("alice"), contains("one"));

        // They show as tabs of the dashboard, with a page
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            assertThat(wc.goTo("").querySelector("a[href='" + j.contextPath + "/view-one/']"), notNullValue());
            wc.goTo("view-one/");
        }
    }

    @Test
    void viewsPinnedByDefaultCanBeUnpinnedAndPinnedAgain() throws Exception {
        pinByDefault("one", new EveryoneViewAudience());
        pinByDefault("two", new EveryoneViewAudience());
        try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
            HtmlForm form = openDialog(wc);
            HtmlCheckBoxInput one = form.querySelector("input[type=checkbox][value=one]");
            assertThat(one.isChecked(), is(true));
            assertThat(((DomElement) form.querySelector("[role=listitem]")).getTextContent(), containsString("Pinned by default"));
            one.setChecked(false);
            // Became pinned by default while the dialog was open, so it was not offered as such
            pinByDefault("three", new EveryoneViewAudience());
            ((HtmlElement) form.querySelector("button[type=submit]")).click();
            assertThat(tabs("bob"), contains("two", "three"));
            assertThat(preferences("bob").getUnpinnedViews(), contains("one"));
            assertThat(tabs("alice"), contains("one", "three", "two"));

            // Kept when saving the preferences page, which does not show it
            HtmlForm config = wc.goTo("user/bob/preferences/").getFormByName("config");
            wc.waitForBackgroundJavaScript(10_000);
            j.submit(config);
            assertThat(tabs("bob"), contains("two", "three"));

            form = openDialog(wc);
            one = form.querySelector("input[type=checkbox][value=one]");
            assertThat(one.isChecked(), is(false));
            one.setChecked(true);
            ((HtmlElement) form.querySelector("button[type=submit]")).click();
            assertThat(tabs("bob"), contains("two", "three", "one"));
            assertThat(preferences("bob").getUnpinnedViews(), empty());
        }
    }

    @Test
    void viewsArePinnedForTheMembersOfGroups() throws Exception {
        pinByDefault("one", new GroupsViewAudience("ops\n Team A, leads \n"));
        pinByDefault("two", new GroupsViewAudience("authenticated"));
        pinByDefault("three", new GroupsViewAudience(""));
        assertThat(tabs("alice"), contains("one", "two"));
        assertThat(tabs("bob"), contains("two"));
        try (ACLContext ignored = ACL.as2(Jenkins.ANONYMOUS2)) {
            assertThat(PinnedByDefaultViewProperty.isPinnedFor(j.jenkins.getView("two"), Jenkins.getAuthentication2()),
                    is(false));
        }
    }

    @Test
    void viewsThatTheUserCannotSeeAreNotPinned() throws Exception {
        pinByDefault("one", new EveryoneViewAudience());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ).everywhere().to("alice", "bob")
                .grant(View.READ).everywhere().to("alice"));
        assertThat(tabs("alice"), contains("one"));
        assertThat(tabs("bob"), empty());
    }

    @Test
    void pluginsCanDecideWhoAViewIsPinnedFor() throws Exception {
        pinByDefault("one", new NameAudience());
        assertThat(tabs("alice"), empty());
        assertThat(tabs("bob"), contains("one"));
    }

    @Test
    void configuredOnTheView() throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlForm form = wc.goTo("view/one/configure").getFormByName("viewConfig");
            form.getInputByName("jenkins-model-dashboard-PinnedByDefaultViewProperty").click();
            wc.waitForBackgroundJavaScript(10_000);
            j.submit(form);
            assertThat(property("one").getAudience(), instanceOf(EveryoneViewAudience.class));

            form = wc.goTo("view/one/configure").getFormByName("viewConfig");
            wc.waitForBackgroundJavaScript(10_000);
            HtmlSelect select = form.querySelector("select.dropdownList");
            select.setSelectedAttribute(select.getOptionByText("Members of groups"), true);
            wc.waitForBackgroundJavaScript(10_000);
            ((HtmlTextArea) form.querySelector("textarea[name='_.groups']")).setText("ops\nteam");
            j.submit(form);
            assertThat(((GroupsViewAudience) property("one").getAudience()).getGroups().lines().toList(),
                    contains("ops", "team"));

            j.jenkins.reload();
            assertThat(property("one").getAudience(), instanceOf(GroupsViewAudience.class));

            form = wc.goTo("view/one/configure").getFormByName("viewConfig");
            wc.waitForBackgroundJavaScript(10_000);
            form.getInputByName("jenkins-model-dashboard-PinnedByDefaultViewProperty").click();
            j.submit(form);
            assertThat(property("one"), nullValue());
        }
    }

    @Test
    void keptWhenConfiguredBySomeoneWhoDoesNotSeeTheDashboard() throws Exception {
        pinByDefault("one", new EveryoneViewAudience());
        try (JenkinsRule.WebClient wc = j.createWebClient().login("carol")) {
            HtmlForm form = wc.goTo("view/one/configure").getFormByName("viewConfig");
            assertThat(form.getInputsByName("jenkins-model-dashboard-PinnedByDefaultViewProperty"), empty());
            j.submit(form);
        }
        assertThat(property("one"), notNullValue());
    }

    @Test
    void onlyForTheViewsThatEveryoneCanPin() throws Exception {
        MockFolder folder = j.createFolder("folder");
        ListView inFolder = new ListView("one", folder);
        folder.addView(inFolder);
        ListView mine = new ListView("mine", User.getById("alice", false).getProperty(MyViewsProperty.class));
        PinnedByDefaultViewProperty.DescriptorImpl descriptor =
                j.jenkins.getDescriptorByType(PinnedByDefaultViewProperty.DescriptorImpl.class);
        assertThat(j.jenkins.getView("one").getApplicablePropertyDescriptors(), hasItem(descriptor));
        for (View view : List.of(j.jenkins.getView("all"), inFolder, mine)) {
            assertThat(view.getApplicablePropertyDescriptors(), not(hasItem(descriptor)));
        }
    }

    @Test
    void renamingAViewKeepsItUnpinnedForWhoeverRenamedIt() throws Exception {
        pinByDefault("one", new EveryoneViewAudience());
        choose("alice", List.of(), List.of("one"));
        assertThat(tabs("alice"), empty());
        try (ACLContext ignored = ACL.as2(User.getById("alice", false).impersonate2())) {
            j.jenkins.getView("one").rename("uno");
        }
        assertThat(tabs("alice"), empty());
        assertThat(tabs("bob"), contains("uno"));
    }

    /**
     * Pins a view by default for one user, as a plugin could for the users with a role.
     */
    public static class NameAudience extends ViewAudience {
        @Override
        public boolean includes(@NonNull Authentication authentication) {
            return "bob".equals(authentication.getName());
        }

        @TestExtension("pluginsCanDecideWhoAViewIsPinnedFor")
        public static class DescriptorImpl extends ViewAudienceDescriptor {}
    }

    private void pinByDefault(String view, ViewAudience audience) throws Exception {
        j.jenkins.getView(view).getProperties().replace(new PinnedByDefaultViewProperty(audience));
    }

    private PinnedByDefaultViewProperty property(String view) {
        return j.jenkins.getView(view).getProperties().get(PinnedByDefaultViewProperty.class);
    }

    private static DashboardUserProperty preferences(String user) {
        return User.getById(user, false).getProperty(DashboardUserProperty.class);
    }

    private List<String> tabs(String user) {
        try (ACLContext ignored = ACL.as2(User.getById(user, false).impersonate2())) {
            return ViewTab.pinnedFor(Dashboard.of(j.jenkins)).stream().map(ViewTab::getDisplayName).toList();
        }
    }

    private List<String> choices(String user) {
        try (ACLContext ignored = ACL.as2(User.getById(user, false).impersonate2())) {
            return Dashboard.of(j.jenkins).getViewChoices().stream()
                    .map(c -> c.key() + (c.pinned() ? " pinned" : "") + (c.byDefault() ? " byDefault" : ""))
                    .toList();
        }
    }

    private static HtmlForm openDialog(JenkinsRule.WebClient wc) throws Exception {
        HtmlPage page = wc.goTo("");
        ((HtmlElement) page.querySelector("#dashboard-pin-views")).click();
        wc.waitForBackgroundJavaScript(2_000);
        return page.querySelector("dialog .app-dashboard-pin-views__pinned");
    }

    private void choose(String user, List<String> views, List<String> byDefault) throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().login(user)) {
            WebRequest request = new WebRequest(wc.createCrumbedUrl(
                    "descriptorByName/jenkins.model.dashboard.DashboardUserProperty/pinViews"), HttpMethod.POST);
            StringBuilder body = new StringBuilder();
            views.forEach(v -> body.append("&view=").append(v));
            byDefault.forEach(v -> body.append("&byDefault=").append(v));
            request.setRequestBody(body.toString());
            request.setAdditionalHeader("Content-Type", "application/x-www-form-urlencoded");
            wc.getPage(request);
        }
    }
}
