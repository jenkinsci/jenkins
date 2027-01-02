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
import hudson.security.HudsonPrivateSecurityRealm;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import jenkins.model.Jenkins;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import org.htmlunit.HttpMethod;
import org.htmlunit.WebRequest;
import org.htmlunit.html.DomElement;
import org.htmlunit.html.DomNode;
import org.htmlunit.html.HtmlCheckBoxInput;
import org.htmlunit.html.HtmlElement;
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
import org.kohsuke.stapler.AncestorInPath;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.HttpResponse;
import org.kohsuke.stapler.HttpResponses;
import org.springframework.security.core.Authentication;

@WithJenkins
public class PinnedByDefaultViewPropertyTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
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
            assertThat(rowOf(one).getTextContent(), containsString("Pinned by default"));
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
            assertThat(rowOf(one).getTextContent(), containsString("Suggested"));
            one.setChecked(true);
            ((HtmlElement) form.querySelector("button[type=submit]")).click();
            assertThat(tabs("bob"), contains("two", "three", "one"));
            assertThat(preferences("bob").getUnpinnedViews(), empty());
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
        pinByDefault("one", new NameAudience("bob"));
        assertThat(tabs("alice"), empty());
        assertThat(tabs("bob"), contains("one"));
    }

    @Test
    void anAdministratorChoosingSomeonesDefaultTabIsOfferedTheViewsPinnedForThem() throws Exception {
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ, View.READ).everywhere().to("alice", "bob")
                .grant(Jenkins.ADMINISTER).everywhere().to("admin"));
        User.getById("admin", true).addProperty(new UserExperimentalFlagsProperty(Map.of("new-dashboard-page.flag", "true")));
        pinByDefault("one", new NameAudience("bob"));
        pinByDefault("two", new NameAudience("admin"));
        pinByDefault("three", new EveryoneViewAudience());
        choose("bob", List.of(), List.of("three"));
        assertThat(tabs("admin"), contains("three", "two"));

        try (JenkinsRule.WebClient wc = j.createWebClient().login("admin")) {
            HtmlForm form = wc.goTo("user/bob/preferences/").getFormByName("config");
            wc.waitForBackgroundJavaScript(10_000);
            HtmlSelect defaultTab = form.getSelectByName("_.defaultTab");
            assertThat(defaultTab.getOptions().stream().map(o -> o.getText()).toList(),
                    contains("Default (Recent)", "Recent", "All", "one"));
        }
    }

    @Test
    void someoneTheSecurityRealmCannotFindHasTheViewsPinnedForAnyone() throws Exception {
        HudsonPrivateSecurityRealm realm = new HudsonPrivateSecurityRealm(false, false, null);
        realm.createAccount("admin", "a-long-enough-password");
        j.jenkins.setSecurityRealm(realm);
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.ADMINISTER).everywhere().to("admin"));
        User gone = User.getById("gone", true);
        pinByDefault("one", new NameAudience("gone"));
        pinByDefault("two", new EveryoneViewAudience());
        // Not as the administrator asking
        pinByDefault("three", new NameAudience("admin"));
        try (ACLContext ignored = ACL.as2(User.getById("admin", false).impersonate2())) {
            assertThat(ViewTab.pinnedFor(Dashboard.of(j.jenkins), gone).stream().map(ViewTab::getDisplayName).toList(),
                    contains("two"));
        }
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
            select.setSelectedAttribute(select.getOptionByText("By name"), true);
            wc.waitForBackgroundJavaScript(10_000);
            form.getInputByName("_.name").setValue("bob");
            j.submit(form);
            assertThat(((NameAudience) property("one").getAudience()).getName(), is("bob"));

            j.jenkins.reload();
            assertThat(property("one").getAudience(), instanceOf(NameAudience.class));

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
    void onlyForTheViewsOfJenkinsAndOfFolders() throws Exception {
        MockFolder folder = j.createFolder("folder");
        ListView inFolder = new ListView("one", folder);
        folder.addView(inFolder);
        ListView mine = new ListView("mine", User.getById("alice", false).getProperty(MyViewsProperty.class));
        PinnedByDefaultViewProperty.DescriptorImpl descriptor =
                j.jenkins.getDescriptorByType(PinnedByDefaultViewProperty.DescriptorImpl.class);
        assertThat(j.jenkins.getView("one").getApplicablePropertyDescriptors(), hasItem(descriptor));
        assertThat(inFolder.getApplicablePropertyDescriptors(), hasItem(descriptor));
        for (View view : List.of(j.jenkins.getView("all"), mine)) {
            assertThat(view.getApplicablePropertyDescriptors(), not(hasItem(descriptor)));
        }
    }

    @Test
    void renamingAViewKeepsItUnpinnedForEveryone() throws Exception {
        pinByDefault("one", new EveryoneViewAudience());
        choose("alice", List.of(), List.of("one"));
        choose("bob", List.of(), List.of("one"));
        assertThat(tabs("alice"), empty());
        try (ACLContext ignored = ACL.as2(User.getById("alice", false).impersonate2())) {
            j.jenkins.getView("one").rename("uno");
        }
        assertThat(tabs("alice"), empty());
        // Everyone else is updated in the background
        await().until(() -> tabs("bob"), empty());
    }

    @Test
    void aViewKeptOnlyAsItWasPinnedByDefaultGoesWhenItNoLongerIs() throws Exception {
        pinByDefault("one", new EveryoneViewAudience());
        // bob pinned two before it was pinned by default too
        choose("bob", List.of("two"), List.of());
        pinByDefault("two", new EveryoneViewAudience());
        choose("bob", List.of("two", "three", "one"), List.of("one", "two"));
        assertThat(tabs("bob"), contains("two", "three", "one"));

        j.jenkins.getView("one").getProperties().remove(PinnedByDefaultViewProperty.class);
        j.jenkins.getView("two").getProperties().remove(PinnedByDefaultViewProperty.class);
        assertThat(tabs("bob"), contains("two", "three"));

        // Pinned by default again, it comes back
        pinByDefault("one", new EveryoneViewAudience());
        assertThat(tabs("bob"), contains("two", "three", "one"));
    }

    @Test
    void pinningASuggestedViewAgainKeepsItWhenItIsNoLongerPinnedByDefault() throws Exception {
        pinByDefault("one", new EveryoneViewAudience());
        choose("bob", List.of(), List.of("one"));
        try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
            HtmlForm form = openDialog(wc);
            HtmlCheckBoxInput one = form.querySelector("input[type=checkbox][value=one]");
            assertThat(rowOf(one).getTextContent(), containsString("Suggested"));
            one.setChecked(true);
            ((HtmlElement) form.querySelector("button[type=submit]")).click();
        }
        assertThat(preferences("bob").getDefaultViews(), empty());
        j.jenkins.getView("one").getProperties().remove(PinnedByDefaultViewProperty.class);
        assertThat(tabs("bob"), contains("one"));
    }

    @Test
    void unpinningIsOnlyRememberedForViewsThatArePinnedByDefault() throws Exception {
        pinByDefault("one", new EveryoneViewAudience());
        choose("bob", List.of(), List.of("one"));
        assertThat(preferences("bob").getUnpinnedViews(), contains("one"));
        j.jenkins.getView("one").getProperties().remove(PinnedByDefaultViewProperty.class);
        choose("bob", List.of("two"), List.of());
        assertThat(preferences("bob").getUnpinnedViews(), empty());
    }

    @Test
    void whoAViewIsPinnedForIsKeptWhenThePluginForItIsMissing() throws Exception {
        // As loaded when the plugin for its audience is not installed
        j.jenkins.getView("one").getProperties().replace(new PinnedByDefaultViewProperty(null));
        assertThat(tabs("bob"), empty());
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlForm form = wc.goTo("view/one/configure").getFormByName("viewConfig");
            assertThat(form.querySelector(".jenkins-alert-warning"), notNullValue());
            assertThat(form.querySelector("select.dropdownList"), nullValue());
            j.submit(form);
        }
        assertThat(property("one"), notNullValue());
        assertThat(property("one").getAudience(), nullValue());
        assertThat(tabs("bob"), empty());
    }

    @Test
    void whoAViewIsPinnedForIsLeftOutOfItsConfigDotXmlForThoseWhoCannotConfigureIt() throws Exception {
        pinByDefault("one", new NameAudience("bob"));
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            assertThat(wc.goToXml("view/one/config.xml").getWebResponse().getContentAsString(),
                    containsString("<name>bob</name>"));
        }
        try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
            String xml = wc.goToXml("view/one/config.xml").getWebResponse().getContentAsString();
            assertThat(xml, containsString("<jenkins.model.dashboard.PinnedByDefaultViewProperty>"));
            assertThat(xml, not(containsString("NameAudience")));
            assertThat(xml, not(containsString("<name>bob</name>")));
        }
    }

    @Test
    void whoAViewIsPinnedForIsWorkedOutOncePerRequest() throws Exception {
        pinByDefault("one", new CountingAudience());
        try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
            wc.getOptions().setJavaScriptEnabled(false);
            // Signing in also showed the dashboard
            CountingAudience.calls.set(0);
            wc.goTo("");
            assertThat(CountingAudience.calls.get(), is(1));
        }
    }

    @Test
    void choosingWhoAViewIsPinnedForTakesConfiguringAViewThatCanBePinnedByDefault() throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            wc.setThrowExceptionOnFailingStatusCode(false);
            String check = "descriptorByName/" + CheckingAudience.class.getName() + "/check";
            wc.login("alice");
            assertThat(status(wc, "view/one/" + check), is(200));
            // Anyone can configure their own views, which cannot be pinned by default
            assertThat(status(wc, "me/my-views/view/all/" + check), is(403));
            assertThat(status(wc, check), is(403));
            wc.login("bob");
            assertThat(status(wc, "view/one/" + check), is(403));
        }
    }

    /**
     * The row of the dialog with a checkbox.
     */
    private static DomNode rowOf(DomNode checkbox) {
        DomNode row = checkbox;
        while (!(row instanceof DomElement element && "listitem".equals(element.getAttribute("role")))) {
            row = row.getParentNode();
        }
        return row;
    }

    private int status(JenkinsRule.WebClient wc, String path) throws Exception {
        return wc.getPage(j.getURL() + path).getWebResponse().getStatusCode();
    }

    /**
     * Counts the calls to see who a view is pinned for.
     */
    public static class CountingAudience extends ViewAudience {
        static final AtomicInteger calls = new AtomicInteger();

        @Override
        public boolean includes(@NonNull Authentication authentication) {
            calls.incrementAndGet();
            return true;
        }

        @TestExtension("whoAViewIsPinnedForIsWorkedOutOncePerRequest")
        public static class DescriptorImpl extends ViewAudienceDescriptor {}
    }

    /**
     * Has a web method that checks who can choose who a view is pinned for, as a search for users would.
     */
    public static class CheckingAudience extends ViewAudience {
        @Override
        public boolean includes(@NonNull Authentication authentication) {
            return false;
        }

        @TestExtension("choosingWhoAViewIsPinnedForTakesConfiguringAViewThatCanBePinnedByDefault")
        public static class DescriptorImpl extends ViewAudienceDescriptor {
            public HttpResponse doCheck(@AncestorInPath View view) {
                checkCanChoose(view);
                return HttpResponses.text("ok");
            }
        }
    }

    /**
     * Pins a view by default for one user, as a plugin could for the users with a role.
     */
    public static class NameAudience extends ViewAudience {
        private final String name;

        @DataBoundConstructor
        public NameAudience(String name) {
            this.name = name;
        }

        public String getName() {
            return name;
        }

        @Override
        public boolean includes(@NonNull Authentication authentication) {
            return name.equals(authentication.getName());
        }

        @TestExtension({
                "pluginsCanDecideWhoAViewIsPinnedFor",
                "configuredOnTheView",
                "anAdministratorChoosingSomeonesDefaultTabIsOfferedTheViewsPinnedForThem",
                "someoneTheSecurityRealmCannotFindHasTheViewsPinnedForAnyone"
        })
        public static class DescriptorImpl extends ViewAudienceDescriptor {
            @NonNull
            @Override
            public String getDisplayName() {
                return "By name";
            }
        }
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

    /**
     * Saves the dialog as a user, who was shown the views pinned by default as pinned.
     */
    private void choose(String user, List<String> views, List<String> byDefault) throws Exception {
        choose(user, views, byDefault, byDefault);
    }

    private void choose(String user, List<String> views, List<String> byDefault, List<String> shownPinned)
            throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().login(user)) {
            WebRequest request = new WebRequest(wc.createCrumbedUrl(
                    "descriptorByName/jenkins.model.dashboard.DashboardUserProperty/pinViews"), HttpMethod.POST);
            StringBuilder body = new StringBuilder();
            views.forEach(v -> body.append("&view=").append(v));
            byDefault.forEach(v -> body.append("&byDefault=").append(v));
            shownPinned.forEach(v -> body.append("&byDefaultPinned=").append(v));
            request.setRequestBody(body.toString());
            request.setAdditionalHeader("Content-Type", "application/x-www-form-urlencoded");
            wc.getPage(request);
        }
    }
}
