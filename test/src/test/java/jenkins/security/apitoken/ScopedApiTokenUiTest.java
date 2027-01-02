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
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.emptyString;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.PluginManager;
import hudson.model.Computer;
import hudson.model.Item;
import hudson.model.Run;
import hudson.model.User;
import hudson.model.View;
import hudson.security.Permission;
import hudson.security.PermissionGroup;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import jenkins.model.Jenkins;
import jenkins.security.ApiTokenProperty;
import net.sf.json.JSONObject;
import org.htmlunit.HttpMethod;
import org.htmlunit.Page;
import org.htmlunit.WebRequest;
import org.htmlunit.html.DomElement;
import org.htmlunit.html.DomNode;
import org.htmlunit.html.HtmlCheckBoxInput;
import org.htmlunit.html.HtmlElement;
import org.htmlunit.html.HtmlInput;
import org.htmlunit.html.HtmlPage;
import org.htmlunit.util.NameValuePair;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class ScopedApiTokenUiTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy().grant(Jenkins.ADMINISTER).everywhere().to("admin"));
    }

    @Test
    void generateNewTokenEndpointDescribesTheScope() throws Exception {
        JSONObject full = generateThroughEndpoint(new NameValuePair("newTokenName", "script")).getJSONObject("data");
        assertEquals("Full control", full.getString("scope"));
        assertTrue(full.getBoolean("fullControl"));
        assertTrue(JSONObject.fromObject(full.getString("scopeJson")).getBoolean("full"));
        assertThat(full.getString("creationDate"), not(emptyString()));

        JSONObject data = generateThroughEndpoint(new NameValuePair("newTokenName", "reader"),
                new NameValuePair("scope", "selected"),
                new NameValuePair("permission", Item.READ.getId()),
                new NameValuePair("permission", Jenkins.READ.getId())).getJSONObject("data");
        assertEquals("2 permissions", data.getString("scope"));
        assertFalse(data.getBoolean("fullControl"));
        JSONObject scope = JSONObject.fromObject(data.getString("scopeJson"));
        assertFalse(scope.getBoolean("full"));
        assertEquals(List.of("Overall", "Job"), scope.getJSONArray("groups").stream().map(g -> ((JSONObject) g).getString("title")).toList());
        JSONObject jobRead = scope.getJSONArray("groups").getJSONObject(1).getJSONArray("permissions").getJSONObject(0);
        assertEquals("Read", jobRead.getString("name"));
        assertEquals(Item.READ.description.toString(), jobRead.getString("description"));

        ApiTokenProperty.TokenInfoAndStats info = User.getById("admin", false).getProperty(ApiTokenProperty.class).getTokenList().stream()
                .filter(t -> t.name.equals("reader")).findFirst().orElseThrow();
        assertEquals("2 permissions", info.scope);

        assertEquals("Read only", generateThroughEndpoint(new NameValuePair("newTokenName", "agent"), new NameValuePair("scope", "read-only"))
                .getJSONObject("data").getString("scope"));
    }


    @Test
    @SuppressWarnings("deprecation")
    void selectablePermissions() {
        Map<PermissionGroup, List<Permission>> selectable = ApiTokenScope.selectablePermissions();
        assertThat(selectable.keySet().stream().map(g -> g.title.toString()).toList(),
                hasItems("Overall", "Agent", "Job", "Run", "View", "SCM"));
        List<Permission> all = selectable.values().stream().flatMap(List::stream).toList();
        assertThat(all, hasItems(Jenkins.READ, Item.READ, Item.BUILD, Item.CONFIGURE, Run.DELETE, View.READ, Computer.CONNECT));
        assertThat(all, not(hasItems(Jenkins.ADMINISTER)));
        assertThat(all, not(hasItems(Jenkins.RUN_SCRIPTS)));
        assertThat(all, not(hasItems(PluginManager.UPLOAD_PLUGINS)));
        assertThat(all, not(hasItems(PluginManager.CONFIGURE_UPDATECENTER)));
        assertThat(all, not(hasItems(Jenkins.SYSTEM_READ)));
        assertThat(all, not(hasItems(Permission.READ)));
        assertFalse(selectable.containsKey(PermissionGroup.get(Permission.class)));

        assertEquals(List.of(), ApiTokenScope.requiredFor(Jenkins.READ));
        assertEquals(List.of(Jenkins.READ), ApiTokenScope.requiredFor(Item.READ), "Job/Read covers Job/Discover");
        assertEquals(List.of(Jenkins.READ), ApiTokenScope.requiredFor(Item.DISCOVER));
        assertEquals(List.of(Jenkins.READ, Item.READ), ApiTokenScope.requiredFor(Item.CONFIGURE));
        assertEquals(List.of(Jenkins.READ, Item.READ), ApiTokenScope.requiredFor(Run.DELETE));
        assertEquals(List.of(Jenkins.READ, View.READ), ApiTokenScope.requiredFor(View.CONFIGURE));
        assertEquals(List.of(Jenkins.READ), ApiTokenScope.requiredFor(Computer.CONNECT));
        assertEquals(List.of(Jenkins.READ), ApiTokenScope.requiredFor(Item.CREATE), "creating at the top level needs no Job/Read");
        assertEquals(List.of(Jenkins.READ), ApiTokenScope.requiredFor(View.CREATE));
        assertThat(ApiTokenScope.alsoCovers(Item.READ), containsString("Discover"));
        assertThat(ApiTokenScope.alsoCovers(Item.CONFIGURE), containsString("ExtendedRead"));
        assertThat(ApiTokenScope.alsoCovers(Computer.CONFIGURE), containsString("ExtendedRead"));
        assertEquals("", ApiTokenScope.alsoCovers(Jenkins.MANAGE));
    }

    @Test
    @SuppressWarnings("deprecation")
    void dialogListsGroupedPermissions() throws Exception {
        HtmlPage page = j.createWebClient().login("admin").goTo("user/admin/security/");
        DomElement template = page.getElementById("api-token-add-template");
        List<String> groups = template.querySelectorAll(".token-scope-group__title").stream().map(DomNode::getTextContent).toList();
        assertThat(groups, hasItems("Overall", "Agent", "Job", "Run", "View", "SCM"));
        assertThat(template.querySelector("[data-permission-id='hudson.model.Item.Build']"), notNullValue());
        for (Permission hidden : List.of(Jenkins.ADMINISTER, Jenkins.RUN_SCRIPTS, PluginManager.UPLOAD_PLUGINS,
                PluginManager.CONFIGURE_UPDATECENTER, Jenkins.SYSTEM_READ, Permission.READ)) {
            assertThat(hidden.getId(), template.querySelector("[data-permission-id='" + hidden.getId() + "']"), nullValue());
        }
        DomElement configure = template.querySelector("[data-permission-id='hudson.model.Item.Configure']");
        assertEquals("hudson.model.Hudson.Read hudson.model.Item.Read", configure.getAttribute("data-required"));
        assertThat(template.querySelectorAll(".token-scope-choice:checked").size(), is(0));
        assertEquals("Job/Read", ((DomElement) template.querySelector("[data-permission-id='hudson.model.Item.Read']")).getAttribute("aria-label"));
        assertEquals("View/Read", ((DomElement) template.querySelector("[data-permission-id='hudson.model.View.Read']")).getAttribute("aria-label"));
        assertEquals("Full control", ((DomElement) template.querySelector(".token-scope-choice[value='full']")).getAttribute("aria-label"));
        assertEquals("Selected permissions", ((DomElement) template.querySelector(".token-scope-choice[value='selected']")).getAttribute("aria-label"));
        assertEquals("alert", ((DomElement) template.querySelector(".token-scope-error")).getAttribute("role"));
    }

    @Test
    void enterOnASelectionButtonDoesNotGenerateTheToken() throws Exception {
        HtmlPage page = openDialog();
        click(page, "dialog .token-scope-choice[value='selected']");
        click(page, "dialog [data-permission-id='hudson.model.Item.Build'] + label");
        // the Enter key of a button, which the dialog otherwise takes as Generate
        page.executeJavaScript("document.querySelector('dialog .token-scope-shortcut')"
                + ".dispatchEvent(new KeyboardEvent('keydown', {key: 'Enter', bubbles: true}))");
        page.getWebClient().waitForBackgroundJavaScript(1000);
        assertThat(page.querySelector("dialog .token-scope-permissions"), notNullValue());
        assertEquals(0, User.getById("admin", false).getProperty(ApiTokenProperty.class).getTokenList().size(), "no token is generated");
    }

    @Test
    void dialogFullControl() throws Exception {
        HtmlPage page = openDialog();
        click(page, "dialog .token-scope-choice[value='full']");
        click(page, "dialog [data-id='ok']");
        page.getWebClient().waitForBackgroundJavaScript(5000);
        assertThat(onlyToken().getScope(), nullValue());
        assertEquals("Full control", page.querySelector("#api-token-list .token-scope-badge").getTextContent());
    }

    @Test
    void dialogSelectedPermissions() throws Exception {
        HtmlPage page = openDialog();
        click(page, "dialog .token-scope-choice[value='selected']");
        click(page, "dialog [data-permission-id='hudson.model.Item.Build'] + label");
        click(page, "dialog [data-id='ok']");
        page.getWebClient().waitForBackgroundJavaScript(5000);
        assertEquals(List.of(Jenkins.READ.getId(), Item.BUILD.getId(), Item.READ.getId()), onlyToken().getScope(),
                "Overall/Read and Job/Read are needed by Job/Build");
        assertEquals("3 permissions", page.querySelector("#api-token-list .token-scope-badge").getTextContent());
    }

    @Test
    void dialogBlocksAnEmptySelection() throws Exception {
        HtmlPage page = openDialog();
        DomElement error = page.querySelector("dialog .token-scope-error");
        assertTrue(error.getAttribute("class").contains("jenkins-hidden"));

        click(page, "dialog [data-id='ok']");
        assertFalse(error.getAttribute("class").contains("jenkins-hidden"), "no choice made");

        click(page, "dialog .token-scope-choice[value='selected']");
        click(page, "dialog [data-id='ok']");
        page.getWebClient().waitForBackgroundJavaScript(2000);
        assertFalse(error.getAttribute("class").contains("jenkins-hidden"), "no permission selected");
        assertTrue(User.getById("admin", false).getProperty(ApiTokenProperty.class).getTokenList().isEmpty());

        click(page, "dialog [data-permission-id='hudson.model.Hudson.Read'] + label");
        assertTrue(error.getAttribute("class").contains("jenkins-hidden"));
        click(page, "dialog [data-id='ok']");
        page.getWebClient().waitForBackgroundJavaScript(5000);
        assertEquals(List.of(Jenkins.READ.getId()), onlyToken().getScope());
    }

    @Test
    void dialogTicksRequiredPermissionsAndShowsWhatOthersCover() throws Exception {
        boolean extendedReadEnabled = Item.EXTENDED_READ.getEnabled();
        Item.EXTENDED_READ.setEnabled(true);
        try {
            dialogTicksRequiredPermissionsAndShowsWhatOthersCoverWithExtendedRead();
        } finally {
            Item.EXTENDED_READ.setEnabled(extendedReadEnabled);
        }
    }

    private void dialogTicksRequiredPermissionsAndShowsWhatOthersCoverWithExtendedRead() throws Exception {
        HtmlPage page = openDialog();
        click(page, "dialog .token-scope-choice[value='selected']");
        HtmlCheckBoxInput configure = checkbox(page, Item.CONFIGURE);
        HtmlCheckBoxInput extendedRead = checkbox(page, Item.EXTENDED_READ);
        HtmlCheckBoxInput jobRead = checkbox(page, Item.READ);
        HtmlCheckBoxInput overallRead = checkbox(page, Jenkins.READ);
        DomElement configureCovers = (DomElement) configure.getEnclosingElement("div").querySelector(".token-scope-permission__covers");
        assertThat(configureCovers.getTextContent(), containsString("Also covers: ExtendedRead"));
        assertTrue(hidden(configureCovers));

        click(page, "dialog [data-permission-id='hudson.model.Item.Configure'] + label");
        assertTrue(configure.isChecked());
        assertFalse(hidden(configureCovers), "shown under the ticked permission");
        assertFalse(extendedRead.isChecked(), "covered, so not ticked");
        assertTrue(jobRead.isChecked());
        assertTrue(jobRead.isDisabled(), "needed by Job/Configure");
        assertTrue(overallRead.isChecked());
        assertTrue(overallRead.isDisabled());
        assertFalse(checkbox(page, Item.DISCOVER).isChecked(), "covered by Job/Read");

        click(page, "dialog [data-permission-id='hudson.model.Item.Configure'] + label");
        assertFalse(configure.isChecked());
        assertTrue(hidden(configureCovers));
        assertTrue(jobRead.isChecked(), "stays ticked");
        assertFalse(jobRead.isDisabled(), "no longer needed");
        assertTrue(overallRead.isDisabled(), "still needed by Job/Read");

        click(page, "dialog .token-scope-shortcut[data-permissions='']");
        assertFalse(jobRead.isChecked());
        assertFalse(overallRead.isChecked());
        assertFalse(overallRead.isDisabled());
    }

    @Test
    void tokenListShowsScope() throws Exception {
        generate("admin", (Set<String>) null);
        generate("admin", ApiTokenScope.READ_ONLY.getPermissionIds());
        generate("admin", Set.of(Jenkins.READ.getId(), Item.READ.getId(), Item.BUILD.getId()));
        HtmlPage page = j.createWebClient().login("admin").goTo("user/admin/security/");
        List<String> badges = page.querySelectorAll("#api-token-list .token-scope-badge").stream().map(DomNode::getTextContent).map(String::trim).toList();
        assertThat(badges, containsInAnyOrder("Full control", "Read only", "3 permissions"));
        DomElement custom = badge(page, "3 permissions");
        assertEquals("button", custom.getTagName(), "a button, so it can be reached with the keyboard");
        assertThat(custom.getAttribute("class"), not(containsString("token-scope-badge--full")));
        assertThat(custom.getAttribute("class"), not(containsString("jenkins-!-warning-color")));
        assertThat(badge(page, "Read only").getAttribute("class"), not(containsString("jenkins-!-warning-color")));
        DomElement full = badge(page, "Full control");
        assertThat(full.getAttribute("class"), containsString("token-scope-badge--full"));
        assertThat(full.getAttribute("class"), containsString("jenkins-!-warning-color"));
    }

    @Test
    void detailsDialogOfScopedToken() throws Exception {
        generate("admin", Set.of(Jenkins.READ.getId(), Item.DISCOVER.getId(), Item.READ.getId(), Item.BUILD.getId()));
        HtmlPage page = j.createWebClient().login("admin").goTo("user/admin/security/");
        ((HtmlElement) badge(page, "4 permissions")).click();
        page.getWebClient().waitForBackgroundJavaScript(1000);

        assertEquals("token", page.querySelector("dialog .jenkins-dialog__title span").getTextContent());
        assertThat(page.querySelector("dialog .token-details__created").getTextContent(), not(is("")));
        assertEquals("Never used", page.querySelector("dialog .token-details__last-used").getTextContent());
        assertThat(((DomElement) page.querySelector("dialog .token-details__full")).getAttribute("class"), containsString("jenkins-hidden"));
        assertThat(((DomElement) page.querySelector("dialog .token-details__scoped")).getAttribute("class"), not(containsString("jenkins-hidden")));
        List<String> groups = page.querySelectorAll("dialog .token-details__group-title").stream().map(DomNode::getTextContent).toList();
        assertEquals(List.of("Overall", "Job"), groups);
        List<String> permissions = page.querySelectorAll("dialog .token-details__permission-name").stream().map(DomNode::getTextContent).toList();
        assertThat(permissions, containsInAnyOrder("Read", "Build", "Discover", "Read"));
        assertThat(page.querySelector("dialog .token-details__permission-description").getTextContent(),
                is(Jenkins.READ.description.toString()));
    }

    @Test
    void detailsDialogOfFullToken() throws Exception {
        generate("admin", (Set<String>) null);
        HtmlPage page = j.createWebClient().login("admin").goTo("user/admin/security/");
        ((HtmlElement) badge(page, "Full control")).click();
        page.getWebClient().waitForBackgroundJavaScript(1000);

        DomElement full = page.querySelector("dialog .token-details__full");
        assertThat(full.getAttribute("class"), not(containsString("jenkins-hidden")));
        assertThat(full.getTextContent(), containsString("Full control: everything you can do"));
        assertThat(((DomElement) page.querySelector("dialog .token-details__scoped")).getAttribute("class"), containsString("jenkins-hidden"));
        assertThat(page.querySelectorAll("dialog .token-details__group-title").size(), is(0));
    }

    @Test
    void detailsDialogOfNewToken() throws Exception {
        HtmlPage page = openDialog();
        click(page, "dialog .token-scope-choice[value='selected']");
        click(page, "dialog .token-scope-shortcut[data-permissions='" + ApiTokenScope.READ_ONLY.getPermissionIdList() + "']");
        click(page, "dialog [data-id='ok']");
        page.getWebClient().waitForBackgroundJavaScript(5000);
        // closed dialogs stay in the DOM of HtmlUnit, which does not run their closing animation
        ((HtmlElement) lastDialog(page).querySelector("[data-id='ok']")).click();
        page.getWebClient().waitForBackgroundJavaScript(1000);

        ((HtmlElement) badge(page, "Read only")).click();
        page.getWebClient().waitForBackgroundJavaScript(1000);
        DomElement details = lastDialog(page);
        assertThat(details.querySelector(".token-details__created").getTextContent(), not(is("")));
        assertEquals("Never used", details.querySelector(".token-details__last-used").getTextContent());
        assertThat(details.querySelectorAll(".token-details__group-title").stream().map(DomNode::getTextContent).toList(),
                hasItems("Overall", "Job", "View"));
    }

    @Test
    void dialogSearchFiltersPermissionsAndKeepsTickedOnes() throws Exception {
        HtmlPage page = openDialog();
        click(page, "dialog .token-scope-choice[value='selected']");
        click(page, "dialog [data-permission-id='hudson.model.Item.Build'] + label");
        HtmlCheckBoxInput build = checkbox(page, Item.BUILD);
        HtmlCheckBoxInput jobRead = checkbox(page, Item.READ);
        assertTrue(jobRead.isDisabled(), "needed by Job/Build");

        HtmlInput search = (HtmlInput) page.querySelector("dialog .token-scope-search__input");
        assertThat(search.getAttribute("class"), containsString("jenkins-search__input"));
        search.type("delete");
        List<String> visible = visiblePermissions(page);
        assertThat(visible, hasItems(Item.DELETE.getId(), Run.DELETE.getId(), View.DELETE.getId(), Computer.DELETE.getId()));
        assertThat(visible, not(hasItems(Item.BUILD.getId())));
        assertTrue(build.isChecked(), "filtered out but still ticked");
        assertTrue(jobRead.isChecked());
        assertTrue(jobRead.isDisabled(), "still locked");
        assertTrue(hidden(page.querySelector("dialog .token-scope-no-match")));

        search.setValue("");
        search.type("view configure");
        assertEquals(List.of(View.CONFIGURE.getId()), visiblePermissions(page), "every word matches, in the group title or the name");
        List<String> visibleGroups = page.querySelectorAll("dialog .token-scope-group").stream()
                .filter(g -> !hidden((DomElement) g))
                .map(g -> ((DomElement) g).querySelector(".token-scope-group__title").getTextContent()).toList();
        assertEquals(List.of("View"), visibleGroups);

        search.setValue("");
        search.type("nothing matches this");
        assertEquals(List.of(), visiblePermissions(page));
        assertFalse(hidden(page.querySelector("dialog .token-scope-no-match")));

        click(page, "dialog [data-id='ok']");
        page.getWebClient().waitForBackgroundJavaScript(5000);
        assertEquals(List.of(Jenkins.READ.getId(), Item.BUILD.getId(), Item.READ.getId()), onlyToken().getScope(),
                "permissions hidden by the search are still part of the token");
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

    private static DomElement badge(HtmlPage page, String text) {
        return page.querySelectorAll("#api-token-list .token-scope-badge").stream()
                .map(DomElement.class::cast).filter(b -> b.getTextContent().trim().equals(text)).findFirst().orElseThrow();
    }

    private static DomElement lastDialog(HtmlPage page) {
        List<DomNode> dialogs = page.querySelectorAll("dialog");
        return (DomElement) dialogs.get(dialogs.size() - 1);
    }

    private static List<String> visiblePermissions(HtmlPage page) {
        return page.querySelectorAll("dialog .token-scope-group").stream()
                .map(DomElement.class::cast).filter(g -> !hidden(g))
                .flatMap(g -> g.querySelectorAll(".token-scope-permission").stream())
                .map(DomElement.class::cast).filter(p -> !hidden(p))
                .map(p -> ((DomElement) p.querySelector(".token-scope-permission__input")).getAttribute("data-permission-id")).toList();
    }

    private static boolean hidden(DomElement element) {
        return element.getAttribute("class").contains("jenkins-hidden");
    }

    private HtmlPage openDialog() throws Exception {
        HtmlPage page = j.createWebClient().login("admin").goTo("user/admin/security/");
        click(page, ".api-token-property-add");
        page.getWebClient().waitForBackgroundJavaScript(1000);
        assertThat(page.querySelector("dialog .token-scope-permissions"), notNullValue());
        return page;
    }

    private static void click(HtmlPage page, String selector) throws Exception {
        DomElement element = page.querySelector(selector);
        assertThat(selector, element, notNullValue());
        ((HtmlElement) element).click();
    }

    private static HtmlCheckBoxInput checkbox(HtmlPage page, Permission permission) {
        return (HtmlCheckBoxInput) page.querySelector("dialog [data-permission-id='" + permission.getId() + "']");
    }
}
