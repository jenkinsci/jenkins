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

package jenkins.security.apitoken;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.PluginManager;
import hudson.model.Computer;
import hudson.model.FreeStyleProject;
import hudson.model.Item;
import hudson.model.ListView;
import hudson.model.User;
import hudson.model.View;
import hudson.security.ACL;
import hudson.security.AccessControlled;
import hudson.security.FullControlOnceLoggedInAuthorizationStrategy;
import hudson.security.Permission;
import hudson.security.ProjectMatrixAuthorizationStrategy;
import hudson.security.SidACL;
import hudson.security.SparseACL;
import java.lang.reflect.Field;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import jenkins.model.Jenkins;
import jenkins.security.ApiTokenProperty;
import jenkins.security.BasicApiTokenHelper;
import net.sf.json.JSONObject;
import org.htmlunit.HttpMethod;
import org.htmlunit.Page;
import org.htmlunit.WebRequest;
import org.htmlunit.util.NameValuePair;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.jvnet.hudson.test.recipes.LocalData;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;

@WithJenkins
class ScopedApiTokenTest {

    private JenkinsRule j;
    private FreeStyleProject project;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy().grant(Jenkins.ADMINISTER).everywhere().to("admin"));
        project = j.createFreeStyleProject("p");
        j.buildAndAssertSuccess(project);
    }

    @Test
    void readOnlyTokenCanReadButNotChange() throws Exception {
        String token = generate("admin", ApiTokenScope.READ_ONLY);
        JenkinsRule.WebClient wc = client("admin", token);

        assertEquals(200, status(wc, HttpMethod.GET, "api/json"));
        assertEquals(200, status(wc, HttpMethod.GET, "job/p/api/json"));
        assertEquals(200, status(wc, HttpMethod.GET, "job/p/1/api/json"));
        assertEquals(200, status(wc, HttpMethod.GET, "job/p/1/consoleText"));
        assertEquals(403, status(wc, HttpMethod.GET, "job/p/config.xml"), "Job/ExtendedRead is disabled and stands for Job/Configure");

        assertEquals(403, status(wc, HttpMethod.POST, "job/p/build"));
        assertEquals(403, postConfigXml(wc));
        assertEquals(403, status(wc, HttpMethod.POST, "scriptText", new NameValuePair("script", "println 'hi'")));
        assertEquals(403, status(wc, HttpMethod.GET, "script"));
        assertEquals(403, status(wc, HttpMethod.POST, "createItem?name=q&mode=hudson.model.FreeStyleProject"));
        assertEquals(1, project.getBuilds().size());
        assertThat(j.jenkins.getItem("q"), nullValue());
    }

    @Test
    void readBuildTokenCanBuildButNotConfigure() throws Exception {
        String token = generate("admin", ApiTokenScope.READ_BUILD);
        JenkinsRule.WebClient wc = client("admin", token);

        assertEquals(200, status(wc, HttpMethod.GET, "job/p/api/json"));
        assertEquals(201, status(wc, HttpMethod.POST, "job/p/build"));
        assertEquals(403, postConfigXml(wc));
        assertEquals(403, status(wc, HttpMethod.POST, "scriptText", new NameValuePair("script", "println 'hi'")));
    }

    @Test
    void unscopedTokenHasAllPermissionsOfItsOwner() throws Exception {
        String token = generate("admin", (Set<String>) null);
        JenkinsRule.WebClient wc = client("admin", token);

        assertEquals(200, status(wc, HttpMethod.GET, "job/p/api/json"));
        assertEquals(201, status(wc, HttpMethod.POST, "job/p/build"));
        assertEquals(200, postConfigXml(wc));
        assertEquals(200, status(wc, HttpMethod.POST, "scriptText", new NameValuePair("script", "println 'hi'")));
        assertTrue(User.getById("admin", false).getProperty(ApiTokenProperty.class).matchesPassword(token));
    }

    @Test
    void scopeNeverAddsPermissions() throws Exception {
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.ADMINISTER).everywhere().to("admin")
                .grant(Jenkins.READ).everywhere().to("bob"));
        String token = generate("bob", ApiTokenScope.READ_BUILD);
        JenkinsRule.WebClient wc = client("bob", token);

        assertEquals(200, status(wc, HttpMethod.GET, "api/json"));
        assertEquals(404, status(wc, HttpMethod.GET, "job/p/api/json"), "bob has no Job/Read on p");
        assertEquals(404, status(wc, HttpMethod.POST, "job/p/build"));
    }

    @Test
    void scopedTokenCannotManageTokensOfItsOwner() throws Exception {
        String token = generate("admin", ApiTokenScope.READ_ONLY);
        JenkinsRule.WebClient wc = client("admin", token);
        String descriptor = "user/admin/descriptorByName/" + ApiTokenProperty.class.getName() + "/";

        assertEquals(403, status(wc, HttpMethod.POST, descriptor + "generateNewToken", new NameValuePair("newTokenName", "escalated")));
        String uuid = User.getById("admin", false).getProperty(ApiTokenProperty.class).getTokenList().iterator().next().uuid;
        assertEquals(403, status(wc, HttpMethod.POST, descriptor + "revoke", new NameValuePair("tokenUuid", uuid)));
        assertEquals(1, User.getById("admin", false).getProperty(ApiTokenProperty.class).getTokenList().size());
    }

    @Test
    void scopedTokenIsNotAPasswordForOtherCallers() throws Exception {
        String token = generate("admin", ApiTokenScope.READ_ONLY);
        assertFalse(User.getById("admin", false).getProperty(ApiTokenProperty.class).matchesPassword(token));
        assertThat(BasicApiTokenHelper.isConnectingUsingApiToken("admin", token), nullValue());
    }

    @Test
    void generateNewTokenEndpointWithoutScopeMakesAFullToken() throws Exception {
        JSONObject response = generateThroughEndpoint(new NameValuePair("newTokenName", "script"));
        assertEquals("ok", response.getString("status"));
        assertThat(onlyToken().getScope(), nullValue());
        String token = response.getJSONObject("data").getString("tokenValue");
        assertEquals(200, postConfigXml(client("admin", token)));
        assertTrue(User.getById("admin", false).getProperty(ApiTokenProperty.class).matchesPassword(token));
    }

    @Test
    void generateNewTokenEndpointAcceptsSelectedPermissions() throws Exception {
        JSONObject response = generateThroughEndpoint(new NameValuePair("newTokenName", "reader"),
                new NameValuePair("scope", "selected"),
                new NameValuePair("permission", Item.READ.getId()),
                new NameValuePair("permission", Jenkins.READ.getId()));
        assertEquals("ok", response.getString("status"));
        assertEquals(List.of(Jenkins.READ.getId(), Item.READ.getId()), onlyToken().getScope());
    }

    @Test
    void generateNewTokenEndpointAcceptsPresets() throws Exception {
        JSONObject response = generateThroughEndpoint(new NameValuePair("newTokenName", "agent"), new NameValuePair("scope", "read-only"));
        assertEquals(List.copyOf(ApiTokenScope.READ_ONLY.getPermissionIds()), onlyToken().getScope());
        assertEquals(403, status(client("admin", response.getJSONObject("data").getString("tokenValue")), HttpMethod.POST, "job/p/build"));
    }

    @Test
    @SuppressWarnings("deprecation")
    void generateNewTokenEndpointRejectsInvalidScopes() throws Exception {
        assertError(new NameValuePair("scope", "everything"));
        assertError(new NameValuePair("scope", "selected"));
        assertError(new NameValuePair("scope", "selected"), new NameValuePair("permission", "hudson.model.Item.Nonexistent"));
        assertError(new NameValuePair("scope", "selected"), new NameValuePair("permission", Jenkins.RUN_SCRIPTS.getId()));
        assertError(new NameValuePair("scope", "selected"), new NameValuePair("permission", Jenkins.ADMINISTER.getId()));
        assertError(new NameValuePair("scope", "selected"), new NameValuePair("permission", Jenkins.SYSTEM_READ.getId()));
        assertTrue(User.getById("admin", false).getProperty(ApiTokenProperty.class).getTokenList().isEmpty());
    }

    @Test
    @SuppressWarnings("deprecation")
    void invalidScopesAreRejected() {
        ApiTokenStore store = User.getById("admin", true).getProperty(ApiTokenProperty.class).getTokenStore();
        assertThrows(IllegalArgumentException.class, () -> store.generateNewToken("empty", null, Set.of()));
        assertThrows(IllegalArgumentException.class, () -> store.generateNewToken("unknown", null, Set.of("hudson.model.Item.Nonexistent")));
        assertThrows(IllegalArgumentException.class, () -> store.generateNewToken("disabled", null, Set.of(Jenkins.SYSTEM_READ.getId())));
        assertThrows(IllegalArgumentException.class, () -> store.generateNewToken("deprecated", null, Set.of(PluginManager.UPLOAD_PLUGINS.getId())));
    }

    @Test
    void jobReadAndOverallReadCanReadButNotBuild() throws Exception {
        String token = generate("admin", Set.of(Jenkins.READ.getId(), Item.READ.getId()));
        JenkinsRule.WebClient wc = client("admin", token);

        assertEquals(200, status(wc, HttpMethod.GET, "api/json"));
        assertEquals(200, status(wc, HttpMethod.GET, "job/p/api/json"), "Job/Read covers Job/Discover, which item URLs check first");
        assertEquals(403, status(wc, HttpMethod.POST, "job/p/build"));
        assertEquals(403, status(wc, HttpMethod.GET, "job/p/config.xml"), "neither Job/ExtendedRead nor Job/Configure is in scope");
        assertEquals(1, project.getBuilds().size());
    }

    @Test
    void configureCoversEnabledExtendedRead() throws Exception {
        boolean extendedReadEnabled = Item.EXTENDED_READ.getEnabled();
        Item.EXTENDED_READ.setEnabled(true);
        try {
            String configureOnly = generate("admin", Set.of(Jenkins.READ.getId(), Item.READ.getId(), Item.CONFIGURE.getId()));
            JenkinsRule.WebClient wc = client("admin", configureOnly);
            assertEquals(200, status(wc, HttpMethod.GET, "job/p/config.xml"), "Job/Configure implies Job/ExtendedRead");
            assertEquals(200, postConfigXml(wc));

            assertThat(ApiTokenScope.READ_ONLY.getPermissionIds(), hasItems(Item.EXTENDED_READ.getId()));
            assertEquals(200, status(client("admin", generate("admin", ApiTokenScope.READ_ONLY)), HttpMethod.GET, "job/p/config.xml"));
        } finally {
            Item.EXTENDED_READ.setEnabled(extendedReadEnabled);
        }
    }

    @Test
    void configureCoversDisabledExtendedRead() throws Exception {
        assertFalse(Item.EXTENDED_READ.getEnabled());
        String configureOnly = generate("admin", Set.of(Jenkins.READ.getId(), Item.READ.getId(), Item.CONFIGURE.getId()));
        assertEquals(200, status(client("admin", configureOnly), HttpMethod.GET, "job/p/config.xml"),
                "Job/Configure implies the disabled Job/ExtendedRead");
        assertThat(ApiTokenScope.READ_ONLY.getPermissionIds().contains(Item.EXTENDED_READ.getId()), is(false));
    }

    @Test
    void permissionsOutsideTheImpliedByChainAreRefused() throws Exception {
        String configureOnly = generate("admin", Set.of(Jenkins.READ.getId(), Item.READ.getId(), Item.CONFIGURE.getId()));
        JenkinsRule.WebClient wc = client("admin", configureOnly);
        assertEquals(403, status(wc, HttpMethod.POST, "job/p/build"), "Job/Configure does not imply Job/Build");
        assertEquals(403, status(wc, HttpMethod.POST, "job/p/doDelete"));
        assertEquals(1, project.getBuilds().size());
        assertThat(j.jenkins.getItem("p"), notNullValue());
    }

    @Test
    void permissionsImpliedByAdministerAreNotGrantedUnlessListed() throws Exception {
        boolean systemReadEnabled = Jenkins.SYSTEM_READ.getEnabled();
        Jenkins.SYSTEM_READ.setEnabled(true);
        try {
            Authentication scoped = BasicApiTokenHelper.authenticate("admin", generate("admin", Set.of(Jenkins.READ.getId()))).authentication();
            assertTrue(j.jenkins.getACL().hasPermission2(scoped, Jenkins.READ));
            for (Permission p : List.of(Jenkins.MANAGE, Jenkins.SYSTEM_READ, Jenkins.ADMINISTER, Item.READ, Computer.CONFIGURE, View.READ)) {
                assertFalse(j.jenkins.getACL().hasPermission2(scoped, p), p.getId());
            }

            Authentication withManage = BasicApiTokenHelper.authenticate("admin",
                    generate("admin", Set.of(Jenkins.READ.getId(), Jenkins.MANAGE.getId()))).authentication();
            assertTrue(j.jenkins.getACL().hasPermission2(withManage, Jenkins.MANAGE));
            assertFalse(j.jenkins.getACL().hasPermission2(withManage, Jenkins.SYSTEM_READ), "Overall/Manage does not imply Overall/SystemRead");
            assertFalse(j.jenkins.getACL().hasPermission2(withManage, Jenkins.ADMINISTER));
        } finally {
            Jenkins.SYSTEM_READ.setEnabled(systemReadEnabled);
        }
    }

    @Test
    void scopeDenialsNameTheMissingTokenPermission() throws Exception {
        String discoverBuild = generate("admin", Set.of(Jenkins.READ.getId(), Item.DISCOVER.getId(), Item.BUILD.getId()));
        Page page = page(client("admin", discoverBuild), HttpMethod.GET, "job/p/api/json");
        assertEquals(403, page.getWebResponse().getStatusCode(), "the owner can read p, so the token is told what it lacks rather than getting a 404");
        assertThat(page.getWebResponse().getContentAsString(), containsString("This API token’s permissions don’t include Job/Read"));

        String readOnly = generate("admin", Set.of(Jenkins.READ.getId(), Item.READ.getId()));
        page = page(client("admin", readOnly), HttpMethod.POST, "job/p/build");
        assertEquals(403, page.getWebResponse().getStatusCode());
        assertThat(page.getWebResponse().getContentAsString(), containsString("This API token’s permissions don’t include Job/Build"));
        assertThat(page.getWebResponse().getContentAsString(), not(containsString("admin is missing")));
    }

    @Test
    void scopedTokenGets404OnJobsItsOwnerCannotSee() throws Exception {
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.ADMINISTER).everywhere().to("admin")
                .grant(Jenkins.READ).everywhere().to("bob"));
        String buildOnly = generate("bob", Set.of(Jenkins.READ.getId(), Item.BUILD.getId()));
        assertEquals(404, status(client("bob", buildOnly), HttpMethod.GET, "job/p/api/json"));
    }

    @Test
    void deniedPermissionsTheOwnerLacksKeepTheUsualMessage() throws Exception {
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.ADMINISTER).everywhere().to("admin")
                .grant(Jenkins.READ, Item.DISCOVER, Item.READ).everywhere().to("bob"));
        Page unscoped = page(client("bob", generate("bob", (Set<String>) null)), HttpMethod.POST, "job/p/build");
        assertEquals(403, unscoped.getWebResponse().getStatusCode());
        assertThat(unscoped.getWebResponse().getContentAsString(), containsString("bob is missing the Job/Build permission"));

        Page scoped = page(client("bob", generate("bob", ApiTokenScope.READ_BUILD)), HttpMethod.POST, "job/p/build");
        assertEquals(403, scoped.getWebResponse().getStatusCode());
        assertThat("the scope covers Job/Build, so bob lacking it is the reason", scoped.getWebResponse().getContentAsString(),
                containsString("bob is missing the Job/Build permission"));
    }

    @Test
    void readOnlyIncludesAgentExtendedRead() throws Exception {
        j.createSlave("agent", null, null);
        boolean extendedReadEnabled = Computer.EXTENDED_READ.getEnabled();
        Computer.EXTENDED_READ.setEnabled(true);
        try {
            assertThat(ApiTokenScope.READ_ONLY.getPermissionIds(), hasItems(Computer.EXTENDED_READ.getId()));
            assertThat(ApiTokenScope.READ_BUILD.getPermissionIds(), hasItems(Computer.EXTENDED_READ.getId()));
            assertEquals(200, status(client("admin", generate("admin", ApiTokenScope.READ_ONLY)), HttpMethod.GET, "computer/agent/config.xml"));
            assertEquals(403, status(client("admin", generate("admin", Set.of(Jenkins.READ.getId()))), HttpMethod.GET, "computer/agent/config.xml"));
        } finally {
            Computer.EXTENDED_READ.setEnabled(extendedReadEnabled);
        }
    }

    @Test
    void disabledAgentExtendedReadStandsForAgentConfigure() throws Exception {
        j.createSlave("agent", null, null);
        assertFalse(Computer.EXTENDED_READ.getEnabled(), "disabled by default, like Job/ExtendedRead");
        assertThat(ApiTokenScope.READ_ONLY.getPermissionIds().contains(Computer.EXTENDED_READ.getId()), is(false));
        assertEquals(403, status(client("admin", generate("admin", ApiTokenScope.READ_ONLY)), HttpMethod.GET, "computer/agent/config.xml"));
        assertEquals(200, status(client("admin", generate("admin", Set.of(Jenkins.READ.getId(), Computer.CONFIGURE.getId()))),
                HttpMethod.GET, "computer/agent/config.xml"), "Agent/Configure implies the disabled Agent/ExtendedRead");
    }

    @Test
    @LocalData
    void tokensOfAReleasedJenkinsStillAuthenticate() throws Exception {
        // users/admin/config.xml holds a legacy token and a token with full control, as a Jenkins without scopes stores them
        ApiTokenProperty property = User.getById("admin", false).getProperty(ApiTokenProperty.class);
        assertEquals(2, property.getTokenList().size());
        for (ApiTokenStore.HashedToken token : property.getTokenStore().getTokenListSortedByName()) {
            assertThat(token.getName(), token.getScope(), nullValue());
        }
        for (String token : List.of("0123456789abcdef0123456789abcdef", "11fedcba9876543210fedcba9876543210")) {
            JenkinsRule.WebClient wc = client("admin", token);
            assertEquals(200, status(wc, HttpMethod.GET, "job/p/api/json"), token);
            assertEquals(200, postConfigXml(wc), token);
            assertTrue(property.matchesPassword(token), token);
        }
        assertEquals(401, status(client("admin", "11fedcba9876543210fedcba9876543211"), HttpMethod.GET, "job/p/api/json"));
    }

    @Test
    void revokedAndExpiredScopedTokensAreRejected() throws Exception {
        ApiTokenProperty property = User.getById("admin", true).getProperty(ApiTokenProperty.class);
        TokenUuidAndPlainValue revoked = property.generateNewToken("revoked", null, ApiTokenScope.READ_ONLY.getPermissionIds());
        assertEquals(200, status(client("admin", revoked.plainValue), HttpMethod.GET, "job/p/api/json"));
        property.revokeToken(revoked.tokenUuid);
        assertEquals(401, status(client("admin", revoked.plainValue), HttpMethod.GET, "job/p/api/json"));

        String expired = property.generateNewToken("expired", LocalDate.now().minusDays(1), ApiTokenScope.READ_ONLY.getPermissionIds()).plainValue;
        assertEquals(401, status(client("admin", expired), HttpMethod.GET, "job/p/api/json"));
    }

    @Test
    void renamingKeepsTheScope() throws Exception {
        String token = generate("admin", ApiTokenScope.READ_ONLY);
        String uuid = onlyToken().getUuid();
        j.jenkins.setCrumbIssuer(null);
        JenkinsRule.WebClient wc = j.createWebClient().withBasicCredentials("admin");
        assertEquals(200, status(wc, HttpMethod.POST, "user/admin/descriptorByName/" + ApiTokenProperty.class.getName() + "/rename",
                new NameValuePair("tokenUuid", uuid), new NameValuePair("newName", "renamed")));

        assertEquals("renamed", onlyToken().getName());
        assertEquals(List.copyOf(ApiTokenScope.READ_ONLY.getPermissionIds()), onlyToken().getScope());
        assertEquals(200, status(client("admin", token), HttpMethod.GET, "job/p/api/json"));
        assertEquals(403, status(client("admin", token), HttpMethod.POST, "job/p/build"));
    }

    @Test
    void checkAnyPermissionAndCheckCreatePermissionNameWhatTheScopeLacks() throws Exception {
        Authentication scoped = BasicApiTokenHelper.authenticate("admin", generate("admin", ApiTokenScope.READ_ONLY)).authentication();
        try (var ignored = ACL.as2(scoped)) {
            AccessDeniedException any = assertThrows(AccessDeniedException.class, () -> project.checkAnyPermission(Item.CONFIGURE, Item.DELETE));
            assertEquals("This API token’s permissions don’t include any of Job/Configure, Job/Delete", any.getMessage());

            AccessDeniedException create = assertThrows(AccessDeniedException.class,
                    () -> j.jenkins.getACL().checkCreatePermission(j.jenkins, j.jenkins.getDescriptorByType(FreeStyleProject.DescriptorImpl.class)));
            assertEquals("This API token’s permissions don’t include Job/Create", create.getMessage());

            project.checkAnyPermission(Item.CONFIGURE, Item.READ);
        }
    }

    @Test
    void accessControlledObjectsOfPluginsApplyTheScope() throws Exception {
        // as a plugin may implement it, with an ACL that neither comes from the authorization strategy nor applies the scope itself
        AccessControlled allowsEverything = () -> ACL.lambda2((a, p) -> true);
        Authentication scoped = BasicApiTokenHelper.authenticate("admin", generate("admin", ApiTokenScope.READ_ONLY)).authentication();

        assertTrue(allowsEverything.hasPermission2(scoped, Item.READ));
        assertFalse(allowsEverything.hasPermission2(scoped, Item.BUILD));
        try (var ignored = ACL.as2(scoped)) {
            assertTrue(allowsEverything.hasPermission(Item.READ));
            assertFalse(allowsEverything.hasPermission(Item.BUILD));
            allowsEverything.checkPermission(Item.READ);
            AccessDeniedException denied = assertThrows(AccessDeniedException.class, () -> allowsEverything.checkPermission(Item.BUILD));
            assertEquals("This API token’s permissions don’t include Job/Build", denied.getMessage());
        }
    }

    @Test
    void fourArgumentGenerateNewTokenMakesAFullToken() throws Exception {
        ApiTokenProperty.DescriptorImpl descriptor = j.jenkins.getDescriptorByType(ApiTokenProperty.DescriptorImpl.class);
        User admin = User.getById("admin", true);
        try (var ignored = ACL.as(admin)) {
            descriptor.doGenerateNewToken(admin, "four", null, "never");
        }
        assertEquals("four", onlyToken().getName());
        assertThat(onlyToken().getScope(), nullValue());
    }

    @Test
    void usageOfRejectedScopedTokensIsNotRecorded() throws Exception {
        String token = generate("admin", ApiTokenScope.READ_ONLY);
        ApiTokenProperty property = User.getById("admin", false).getProperty(ApiTokenProperty.class);

        assertFalse(property.matchesPassword(token));
        assertThat(BasicApiTokenHelper.isConnectingUsingApiToken("admin", token), nullValue());
        assertEquals(0, property.getTokenList().iterator().next().useCounter);

        assertEquals(200, status(client("admin", token), HttpMethod.GET, "job/p/api/json"));
        assertEquals(1, property.getTokenList().iterator().next().useCounter);
    }

    @Test
    void directHasPermission2CallsAreLimited() throws Exception {
        String token = generate("admin", ApiTokenScope.READ_ONLY);
        Authentication scoped = BasicApiTokenHelper.authenticate("admin", token).authentication();
        assertThat(scoped, instanceOf(ScopedApiTokenAuthentication.class));

        // as plugins do it, bypassing the final convenience methods of ACL
        assertTrue(j.jenkins.getACL().hasPermission2(scoped, Jenkins.READ));
        assertFalse(j.jenkins.getACL().hasPermission2(scoped, Jenkins.ADMINISTER));
        assertTrue(project.getACL().hasPermission2(scoped, Item.READ));
        assertFalse(project.getACL().hasPermission2(scoped, Item.BUILD));
        assertFalse(project.hasPermission2(scoped, Item.CONFIGURE));
        assertFalse(User.getById("admin", false).getACL().hasPermission2(scoped, Jenkins.ADMINISTER), "users normally have full control of themselves");

        try (var ignored = ACL.as2(scoped)) {
            assertTrue(project.hasPermission(Item.READ));
            assertFalse(project.hasPermission(Item.BUILD));
            assertFalse(ACL.lambda2((a, p) -> true).hasPermission(Jenkins.ADMINISTER), "final methods cover ad hoc ACLs");
        }

        Authentication unscoped = BasicApiTokenHelper.authenticate("admin", generate("admin", (Set<String>) null)).authentication();
        assertThat(unscoped instanceof ScopedApiTokenAuthentication, is(false));
        assertTrue(j.jenkins.getACL().hasPermission2(unscoped, Jenkins.ADMINISTER));
    }

    @Test
    void sparseAclsOfTheAuthorizationStrategyApplyTheScope() throws Exception {
        j.jenkins.setAuthorizationStrategy(new FullControlOnceLoggedInAuthorizationStrategy());
        Authentication scoped = BasicApiTokenHelper.authenticate("admin", generate("admin", ApiTokenScope.READ_ONLY)).authentication();
        ACL root = j.jenkins.getAuthorizationStrategy().getRootACL();
        assertThat(root, instanceOf(SparseACL.class));
        assertTrue(root.hasPermission2(scoped, Jenkins.READ));
        assertFalse(root.hasPermission2(scoped, Jenkins.ADMINISTER));
    }

    @Test
    void scopedTokensCannotBeReplayedAsLegacyTokensByAJenkinsThatIgnoresTheScope() throws Exception {
        String token = generate("admin", ApiTokenScope.READ_ONLY);
        ApiTokenStore store = User.getById("admin", false).getProperty(ApiTokenProperty.class).getTokenStore();
        ApiTokenStore.HashedToken stored = onlyToken();
        String ids = String.join(",", stored.getScope());
        // a Jenkins without scopes ignores the stored scope, and hashes a token of another length than 34 as a legacy one
        Field scope = ApiTokenStore.HashedToken.class.getDeclaredField("scope");
        scope.setAccessible(true);
        scope.set(stored, null);
        String secret = token.substring(2);
        for (String separator : List.of("\nscope:", "\u00a7scope:", "?scope:")) {
            assertThat(separator, store.findMatchingToken(secret + separator + ids), nullValue());
        }
    }

    @Test
    void tokensThatCannotDiscoverItemsCannotTellWhichExist() throws Exception {
        String buildOnly = generate("admin", Set.of(Jenkins.READ.getId(), Item.BUILD.getId()));
        assertEquals(404, status(client("admin", buildOnly), HttpMethod.GET, "job/p/api/json"));
        assertEquals(404, status(client("admin", buildOnly), HttpMethod.GET, "job/nonexistent/api/json"));
    }

    @Test
    void permissionIdsDoNotLoadTheClassesTheyName() throws Exception {
        String id = InitProbe.class.getName() + ".Read";
        assertError(new NameValuePair("scope", "selected"), new NameValuePair("permission", id));
        assertThrows(IllegalArgumentException.class, () -> generate("admin", Set.of(id)));
        assertFalse(probeInitialized, "no static initializer runs for an ID sent in a request");
    }

    /** Set by {@link InitProbe} when it is initialized; a field of the probe itself would initialize it when read. */
    static volatile boolean probeInitialized;

    public static final class InitProbe {
        static {
            probeInitialized = true;
        }
    }

    @Test
    void theOwnerDecidesAsTheCurrentUserToo() throws Exception {
        // the default ACL of a view lets those who can read one of its jobs read it, listing the jobs as the current user
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.ADMINISTER).everywhere().to("admin")
                .grant(Jenkins.READ, Item.READ).everywhere().to("bob"));
        ListView team = new ListView("team");
        j.jenkins.addView(team);
        team.add(project);
        Authentication scoped = BasicApiTokenHelper.authenticate("bob",
                generate("bob", Set.of(Jenkins.READ.getId(), View.READ.getId()))).authentication();
        try (var ignored = ACL.as2(scoped)) {
            assertTrue(team.getACL().hasPermission2(scoped, View.READ));
            assertTrue(team.hasPermission(View.READ));
        }
    }

    @Test
    void theOwnersAccessIsDecidedWithoutTheScope() throws Exception {
        // the default ACL of a view lets those who can configure it read it, even when it is empty
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.ADMINISTER).everywhere().to("admin")
                .grant(Jenkins.READ, View.CONFIGURE).everywhere().to("bob"));
        j.jenkins.addView(new ListView("empty"));
        String viewRead = generate("bob", Set.of(Jenkins.READ.getId(), View.READ.getId()));
        Authentication scoped = BasicApiTokenHelper.authenticate("bob", viewRead).authentication();
        ACL acl = j.jenkins.getView("empty").getACL();
        assertTrue(acl.hasPermission2(scoped, View.READ));
        assertFalse(acl.hasPermission2(scoped, View.CONFIGURE));
    }

    @Test
    void anyPermissionDenialsNameThePermissionsTheOwnerHas() throws Exception {
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.ADMINISTER).everywhere().to("admin")
                .grant(Jenkins.READ, Item.READ, Item.DELETE).everywhere().to("bob"));
        Authentication scoped = BasicApiTokenHelper.authenticate("bob",
                generate("bob", Set.of(Jenkins.READ.getId(), Item.READ.getId(), Item.CONFIGURE.getId()))).authentication();
        try (var ignored = ACL.as2(scoped)) {
            AccessDeniedException any = assertThrows(AccessDeniedException.class, () -> project.checkAnyPermission(Item.CONFIGURE, Item.DELETE));
            assertEquals("This API token’s permissions don’t include Job/Delete", any.getMessage());
        }
    }

    @Test
    void itemsTheOwnerCanOnlyDiscoverAreNotBlamedOnTheScope() throws Exception {
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.ADMINISTER).everywhere().to("admin")
                .grant(Jenkins.READ, Item.DISCOVER).everywhere().to("bob"));
        String buildOnly = generate("bob", Set.of(Jenkins.READ.getId(), Item.BUILD.getId()));
        Page page = page(client("bob", buildOnly), HttpMethod.GET, "job/p/api/json");
        assertThat(page.getWebResponse().getContentAsString(), not(containsString("API token")));
    }

    @Test
    void matrixAuthorizationStrategy() throws Exception {
        ProjectMatrixAuthorizationStrategy strategy = new ProjectMatrixAuthorizationStrategy();
        strategy.add(Jenkins.ADMINISTER, "admin");
        strategy.add(Jenkins.READ, "alice");
        strategy.add(Item.READ, "alice");
        strategy.add(Item.BUILD, "alice");
        strategy.add(Item.CONFIGURE, "alice");
        j.jenkins.setAuthorizationStrategy(strategy);

        String readOnly = generate("alice", ApiTokenScope.READ_ONLY);
        JenkinsRule.WebClient wc = client("alice", readOnly);
        assertEquals(200, status(wc, HttpMethod.GET, "job/p/api/json"));
        assertEquals(403, status(wc, HttpMethod.GET, "job/p/config.xml"));
        assertEquals(403, status(wc, HttpMethod.POST, "job/p/build"));
        assertEquals(403, postConfigXml(wc));

        String readBuild = generate("alice", ApiTokenScope.READ_BUILD);
        wc = client("alice", readBuild);
        assertEquals(201, status(wc, HttpMethod.POST, "job/p/build"));
        assertEquals(403, postConfigXml(wc));

        String unscoped = generate("alice", (Set<String>) null);
        assertEquals(200, postConfigXml(client("alice", unscoped)));

        // matrix-auth's ACLs are SidACLs, which apply the scope even when obtained from the strategy directly
        Authentication scoped = BasicApiTokenHelper.authenticate("alice", readOnly).authentication();
        ACL fromStrategy = j.jenkins.getAuthorizationStrategy().getACL(project);
        assertThat(fromStrategy, instanceOf(SidACL.class));
        assertTrue(fromStrategy.hasPermission2(scoped, Item.READ));
        assertFalse(fromStrategy.hasPermission2(scoped, Item.BUILD));
        assertFalse(j.jenkins.getAuthorizationStrategy().getRootACL().hasPermission2(scoped, Item.CONFIGURE));
    }

    private String generate(String user, ApiTokenScope scope) throws Exception {
        return generate(user, scope == null ? null : scope.getPermissionIds());
    }

    private String generate(String user, Set<String> scope) throws Exception {
        ApiTokenProperty property = User.getById(user, true).getProperty(ApiTokenProperty.class);
        return property.generateNewToken("token", null, scope).plainValue;
    }

    private ApiTokenStore.HashedToken onlyToken() {
        Collection<ApiTokenStore.HashedToken> tokens = User.getById("admin", false).getProperty(ApiTokenProperty.class).getTokenStore().getTokenListSortedByName();
        assertEquals(1, tokens.size());
        return tokens.iterator().next();
    }

    private JSONObject generateThroughEndpoint(NameValuePair... params) throws Exception {
        j.jenkins.setCrumbIssuer(null);
        JenkinsRule.WebClient wc = j.createWebClient().withBasicCredentials("admin");
        wc.getOptions().setThrowExceptionOnFailingStatusCode(false);
        WebRequest request = new WebRequest(new URI(j.getURL() + "user/admin/descriptorByName/" + ApiTokenProperty.class.getName() + "/generateNewToken").toURL(), HttpMethod.POST);
        request.setRequestParameters(new ArrayList<>(List.of(params)));
        Page page = wc.getPage(request);
        assertEquals(200, page.getWebResponse().getStatusCode());
        return JSONObject.fromObject(page.getWebResponse().getContentAsString());
    }

    private void assertError(NameValuePair... params) throws Exception {
        JSONObject response = generateThroughEndpoint(params);
        assertEquals("error", response.getString("status"), response.toString());
    }

    private JenkinsRule.WebClient client(String user, String token) {
        JenkinsRule.WebClient wc = j.createWebClient().withBasicCredentials(user, token);
        wc.getOptions().setThrowExceptionOnFailingStatusCode(false);
        wc.getOptions().setPrintContentOnFailingStatusCode(false);
        return wc;
    }

    private int status(JenkinsRule.WebClient wc, HttpMethod method, String path, NameValuePair... params) throws Exception {
        return page(wc, method, path, params).getWebResponse().getStatusCode();
    }

    private Page page(JenkinsRule.WebClient wc, HttpMethod method, String path, NameValuePair... params) throws Exception {
        WebRequest request = new WebRequest(new URI(j.getURL() + path).toURL(), method);
        if (params.length > 0) {
            request.setRequestParameters(new ArrayList<>(List.of(params)));
        }
        return wc.getPage(request);
    }

    private int postConfigXml(JenkinsRule.WebClient wc) throws Exception {
        WebRequest request = new WebRequest(new URI(j.getURL() + "job/p/config.xml").toURL(), HttpMethod.POST);
        request.setAdditionalHeader("Content-Type", "application/xml");
        request.setRequestBody(project.getConfigFile().asString().replace("<description/>", "<description>changed</description>"));
        request.setCharset(StandardCharsets.UTF_8);
        return wc.getPage(request).getWebResponse().getStatusCode();
    }
}
