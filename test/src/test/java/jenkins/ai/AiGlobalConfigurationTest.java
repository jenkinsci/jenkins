/*
 * The MIT License
 *
 * Copyright (c) 2026, Jenkins project contributors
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

package jenkins.ai;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.ExtensionList;
import hudson.model.Action;
import hudson.model.User;
import hudson.security.ACL;
import hudson.security.ACLContext;
import hudson.security.Permission;
import java.io.IOException;
import java.util.Collection;
import java.util.List;
import jenkins.management.ManagementLinkSearchItem;
import jenkins.model.GlobalConfiguration;
import jenkins.model.GlobalConfigurationCategory;
import jenkins.model.Jenkins;
import jenkins.model.TransientActionFactory;
import jenkins.model.menu.Group;
import jenkins.model.menu.event.DialogEvent;
import jenkins.model.menu.event.Event;
import net.sf.json.JSONObject;
import org.htmlunit.FailingHttpStatusCodeException;
import org.htmlunit.html.DomElement;
import org.htmlunit.html.HtmlForm;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.kohsuke.stapler.DataBoundSetter;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;

@WithJenkins
class AiGlobalConfigurationTest {

    private JenkinsRule j;

    @BeforeAll
    static void enablePermissions() {
        System.setProperty("jenkins.security.ManagePermission", "true");
        System.setProperty("jenkins.security.SystemReadPermission", "true");
    }

    @AfterAll
    static void disablePermissions() {
        System.clearProperty("jenkins.security.ManagePermission");
        System.clearProperty("jenkins.security.SystemReadPermission");
    }

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    @Test
    void emptyStateWithoutPlugins() throws Exception {
        HtmlPage page = j.createWebClient().goTo("manage/ai");
        String body = page.getWebResponse().getContentAsString();
        assertThat(body, containsString("There are no plugins installed that use AI."));
        assertThat(body, containsString("href=\"" + j.contextPath + "/manage/pluginManager/available?filter=Artificial%20Intelligence\""));
    }

    @Test
    void linkIsListedOnManageJenkins() throws Exception {
        HtmlPage page = j.createWebClient().goTo("manage/");
        assertThat(page.getWebResponse().getContentAsString(), containsString("href=\"" + j.contextPath + "/manage/ai\""));
    }

    @Test
    void aiDescriptorIsOnAiPageNotSystemPage() throws Exception {
        ManageRequiringAiConfig.get().setValue("ai-value");
        JenkinsRule.WebClient wc = j.createWebClient();
        String body = wc.goTo("manage/ai").getWebResponse().getContentAsString();
        assertThat(body, containsString("value=\"ai-value\""));
        assertThat(body, containsString("href=\"" + j.contextPath + "/manage/pluginManager/available?filter=Artificial%20Intelligence\""));
        assertThat(wc.goTo("manage/configure").getWebResponse().getContentAsString(), not(containsString("ai-value")));
    }

    @Test
    void adminCanSaveAiConfiguration() throws Exception {
        ManageRequiringAiConfig.get().setValue("old-value");
        HtmlPage page = j.createWebClient().goTo("manage/ai");
        HtmlForm form = page.getFormByName("config");
        form.getInputsByName("_.value").get(0).setValue("new-value");
        j.submit(form);
        assertEquals("new-value", ManageRequiringAiConfig.get().getValue());
    }

    @Test
    void adminDescriptorPreservedWhenManageUserSubmits() throws Exception {
        setupSecurity(new MockAuthorizationStrategy()
                .grant(Jenkins.MANAGE, Jenkins.READ).everywhere().to("manager"));
        AdminRequiringAiConfig.get().setValue("admin-value");
        ManageRequiringAiConfig.get().setValue("manage-value");

        HtmlPage page = webClient("manager").goTo("manage/ai");
        assertThat(page.getWebResponse().getContentAsString(), not(containsString("admin-value")));
        j.submit(page.getFormByName("config"));

        assertEquals("manage-value", ManageRequiringAiConfig.get().getValue());
        assertEquals("admin-value", AdminRequiringAiConfig.get().getValue());
    }

    @Test
    void systemReadUserSeesReadOnlyConfiguration() throws Exception {
        setupSecurity(new MockAuthorizationStrategy()
                .grant(Jenkins.SYSTEM_READ, Jenkins.READ).everywhere().to("reader"));
        ManageRequiringAiConfig.get().setValue("manage-value");
        String body = webClient("reader").goTo("manage/ai").getWebResponse().getContentAsString();
        assertThat(body, containsString("manage-value"));
        assertThat(body, containsString("jenkins-readonly"));
    }

    @Test
    void manageUserWithoutSystemReadIsNotSentToThePluginManager() throws Exception {
        setupSecurity(new MockAuthorizationStrategy()
                .grant(Jenkins.MANAGE, Jenkins.READ).everywhere().to("manager"));
        String body = webClient("manager").goTo("manage/ai").getWebResponse().getContentAsString();
        assertThat(body, containsString("There are no plugins installed that use AI."));
        assertThat(body, not(containsString("/manage/pluginManager/")));
    }

    @Test
    void readOnlyUserCannotAccessPage() {
        setupSecurity(new MockAuthorizationStrategy()
                .grant(Jenkins.READ).everywhere().to("nobody"));
        JenkinsRule.WebClient wc = webClient("nobody");
        FailingHttpStatusCodeException ex = assertThrows(FailingHttpStatusCodeException.class, () -> wc.goTo("manage/ai"));
        assertEquals(403, ex.getStatusCode());
        try (ACLContext ignored = ACL.as2(User.getById("nobody", true).impersonate2())) {
            assertFalse(ManagementLinkSearchItem.isSearchable(ExtensionList.lookupSingleton(AiGlobalConfiguration.class)));
        }
    }

    @Test
    void pluginActionsAreInTheAppBar() throws Exception {
        HtmlPage page = j.createWebClient().goTo("manage/ai");
        DomElement link = page.querySelector(".jenkins-app-bar a[href$='/manage/ai/test-action']");
        assertNotNull(link);
        assertThat(link.asNormalizedText(), containsString("Test page action"));
        DomElement opener = page.querySelector(".jenkins-app-bar [data-type='dialog-opener']");
        assertNotNull(opener);
        assertEquals(j.contextPath + "/manage/ai/test-dialog", opener.getAttribute("data-dialog-url"));
        assertThat(opener.asNormalizedText(), containsString("Test dialog action"));
        assertThat(page.querySelector(".jenkins-app-bar").asNormalizedText(), not(containsString("Test menu action")));
    }

    @Test
    void overflowButtonIsShownWhenThereAreMenuActions() throws Exception {
        HtmlPage page = j.createWebClient().goTo("manage/ai");
        DomElement overflow = page.querySelector(".jenkins-app-bar [data-type='auto-overflow']");
        assertThat(overflow.getAttribute("class"), not(containsString("jenkins-hidden")));
    }

    @Test
    void overflowButtonIsHiddenWhenEveryActionIsInTheAppBar() throws Exception {
        HtmlPage page = j.createWebClient().goTo("manage/ai");
        DomElement overflow = page.querySelector(".jenkins-app-bar [data-type='auto-overflow']");
        assertThat(overflow.getAttribute("class"), containsString("jenkins-hidden"));
        assertNotNull(page.querySelector(".jenkins-app-bar a[href$='/manage/ai/test-action']"));
    }

    @Test
    void pluginActionsOutsideTheAppBarGroupsAreInTheOverflowMenu() throws Exception {
        String menu = j.createWebClient().goTo("manage/ai/contextMenu?menu-only=true", "application/json")
                .getWebResponse().getContentAsString();
        assertThat(menu, containsString("Test menu action"));
        assertThat(menu, not(containsString("Test page action")));
    }

    @Test
    void aFailingActionFactoryLeavesThePageAndTheOtherActions() throws Exception {
        HtmlPage page = j.createWebClient().goTo("manage/ai");
        assertNotNull(page.querySelector(".jenkins-app-bar a[href$='/manage/ai/test-action']"));
        assertEquals(200, j.createWebClient().goTo("manage/ai/test-action", "text/plain").getWebResponse().getStatusCode());
    }

    @Test
    void pluginActionPagesAreBelowTheAiPage() throws Exception {
        String body = j.createWebClient().goTo("manage/ai/test-action", "text/plain").getWebResponse().getContentAsString();
        assertEquals("test action page", body);
    }

    @Test
    void pluginActionsAreOnlyForUsersWhoCanSeeThePage() throws Exception {
        setupSecurity(new MockAuthorizationStrategy()
                .grant(Jenkins.MANAGE, Jenkins.READ).everywhere().to("manager")
                .grant(Jenkins.READ).everywhere().to("nobody"));
        HtmlPage page = webClient("manager").goTo("manage/ai");
        assertNotNull(page.querySelector(".jenkins-app-bar a[href$='/manage/ai/test-action']"));

        JenkinsRule.WebClient nobody = webClient("nobody");
        nobody.setThrowExceptionOnFailingStatusCode(false);
        assertEquals(403, nobody.goTo("manage/ai/test-action", null).getWebResponse().getStatusCode());
        try (ACLContext ignored = ACL.as2(User.getById("nobody", true).impersonate2())) {
            assertEquals(List.of(), ExtensionList.lookupSingleton(AiGlobalConfiguration.class).getAppBarActions());
        }
    }

    @Test
    void pluginActionPagesCheckTheirOwnPermission() throws Exception {
        setupSecurity(new MockAuthorizationStrategy()
                .grant(Jenkins.MANAGE, Jenkins.READ).everywhere().to("manager"));
        JenkinsRule.WebClient wc = webClient("manager");
        wc.setThrowExceptionOnFailingStatusCode(false);
        assertEquals(403, wc.goTo("manage/ai/test-action", null).getWebResponse().getStatusCode());
    }

    private void setupSecurity(MockAuthorizationStrategy strategy) {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(strategy);
    }

    private JenkinsRule.WebClient webClient(String user) {
        return j.createWebClient().withBasicCredentials(user);
    }

    @TestExtension({
        "aiDescriptorIsOnAiPageNotSystemPage",
        "adminCanSaveAiConfiguration",
        "adminDescriptorPreservedWhenManageUserSubmits",
        "systemReadUserSeesReadOnlyConfiguration",
        "readOnlyUserCannotAccessPage"
    })
    public static class ManageRequiringAiConfig extends GlobalConfiguration {
        private String value = "manage-default";

        public String getValue() {
            return value;
        }

        @DataBoundSetter
        public void setValue(String value) {
            this.value = value;
        }

        @Override
        public boolean configure(StaplerRequest2 req, JSONObject json) {
            req.bindJSON(this, json);
            return true;
        }

        @NonNull
        @Override
        public GlobalConfigurationCategory getCategory() {
            return GlobalConfigurationCategory.get(AiCategory.class);
        }

        @NonNull
        @Override
        public Permission getRequiredGlobalConfigPagePermission() {
            return Jenkins.MANAGE;
        }

        static ManageRequiringAiConfig get() {
            return ExtensionList.lookupSingleton(ManageRequiringAiConfig.class);
        }
    }

    @TestExtension("adminDescriptorPreservedWhenManageUserSubmits")
    public static class AdminRequiringAiConfig extends GlobalConfiguration {
        private String value = "admin-default";

        public String getValue() {
            return value;
        }

        @DataBoundSetter
        public void setValue(String value) {
            this.value = value;
        }

        @Override
        public boolean configure(StaplerRequest2 req, JSONObject json) {
            req.bindJSON(this, json);
            return true;
        }

        @NonNull
        @Override
        public GlobalConfigurationCategory getCategory() {
            return GlobalConfigurationCategory.get(AiCategory.class);
        }

        static AdminRequiringAiConfig get() {
            return ExtensionList.lookupSingleton(AdminRequiringAiConfig.class);
        }
    }

    @TestExtension({
        "pluginActionsAreInTheAppBar",
        "overflowButtonIsShownWhenThereAreMenuActions",
        "aFailingActionFactoryLeavesThePageAndTheOtherActions",
        "pluginActionsOutsideTheAppBarGroupsAreInTheOverflowMenu",
        "pluginActionPagesAreBelowTheAiPage",
        "pluginActionsAreOnlyForUsersWhoCanSeeThePage",
        "pluginActionPagesCheckTheirOwnPermission"
    })
    public static class TestActionFactory extends TransientActionFactory<AiGlobalConfiguration> {
        @Override
        public Class<AiGlobalConfiguration> type() {
            return AiGlobalConfiguration.class;
        }

        @NonNull
        @Override
        public Collection<? extends Action> createFor(@NonNull AiGlobalConfiguration target) {
            return List.of(new TestPageAction(), new TestDialogAction(), new TestMenuAction());
        }
    }

    @TestExtension("overflowButtonIsHiddenWhenEveryActionIsInTheAppBar")
    public static class AppBarOnlyActionFactory extends TransientActionFactory<AiGlobalConfiguration> {
        @Override
        public Class<AiGlobalConfiguration> type() {
            return AiGlobalConfiguration.class;
        }

        @NonNull
        @Override
        public Collection<? extends Action> createFor(@NonNull AiGlobalConfiguration target) {
            return List.of(new TestPageAction());
        }
    }

    @TestExtension("aFailingActionFactoryLeavesThePageAndTheOtherActions")
    public static class FailingActionFactory extends TransientActionFactory<AiGlobalConfiguration> {
        @Override
        public Class<AiGlobalConfiguration> type() {
            return AiGlobalConfiguration.class;
        }

        @NonNull
        @Override
        public Collection<? extends Action> createFor(@NonNull AiGlobalConfiguration target) {
            throw new IllegalStateException("broken plugin");
        }
    }

    public static class TestPageAction implements Action {
        @Override
        public String getIconFileName() {
            return "symbol-analytics";
        }

        @Override
        public String getDisplayName() {
            return "Test page action";
        }

        @Override
        public String getUrlName() {
            return "test-action";
        }

        @Override
        public Group getGroup() {
            return Group.IN_APP_BAR;
        }

        public void doIndex(StaplerResponse2 rsp) throws IOException {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            rsp.setContentType("text/plain");
            rsp.getWriter().print("test action page");
        }
    }

    public static class TestDialogAction implements Action {
        @Override
        public String getIconFileName() {
            return "symbol-information-circle";
        }

        @Override
        public String getDisplayName() {
            return "Test dialog action";
        }

        @Override
        public String getUrlName() {
            return null;
        }

        @Override
        public Group getGroup() {
            return Group.IN_APP_BAR;
        }

        @Override
        public Event getEvent() {
            return DialogEvent.of("test-dialog");
        }
    }

    public static class TestMenuAction implements Action {
        @Override
        public String getIconFileName() {
            return "symbol-help-circle";
        }

        @Override
        public String getDisplayName() {
            return "Test menu action";
        }

        @Override
        public String getUrlName() {
            return "test-menu-action";
        }
    }
}
