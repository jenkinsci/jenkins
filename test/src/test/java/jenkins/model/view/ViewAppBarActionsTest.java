/*
 * The MIT License
 *
 * Copyright (c) 2026, Jan Faracik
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

package jenkins.model.view;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.hasEntry;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.model.Action;
import hudson.model.FreeStyleProject;
import hudson.model.InvisibleAction;
import hudson.model.Item;
import hudson.model.ItemGroup;
import hudson.model.ListView;
import hudson.model.TopLevelItem;
import hudson.model.TopLevelItemDescriptor;
import hudson.model.User;
import hudson.security.ACL;
import hudson.security.ACLContext;
import java.io.File;
import java.net.URL;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import jenkins.model.Jenkins;
import jenkins.model.TransientActionFactory;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import jenkins.model.job.ConfigureJobAction;
import jenkins.model.menu.action.DeleteAction;
import jenkins.model.menu.event.DropdownEvent;
import jenkins.model.menu.event.Event;
import jenkins.model.menu.event.LinkEvent;
import jenkins.model.menu.event.SplitButtonEvent;
import net.sf.json.JSONArray;
import net.sf.json.JSONObject;
import org.htmlunit.HttpMethod;
import org.htmlunit.Page;
import org.htmlunit.WebRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.MockFolder;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class ViewAppBarActionsTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
    }

    @Test
    void viewMenuIsUnavailableWithoutTheFlag() throws Exception {
        User.getById("alice", true);

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            wc.setThrowExceptionOnFailingStatusCode(false);
            Page page = wc.goTo("view/all/contextMenu?menu-only=true", null);

            assertThat(page.getWebResponse().getStatusCode(), is(404));
        }
    }

    @Test
    void viewMenuResolvesActionsAgainstTheView() throws Exception {
        enableFlag("alice");
        new File(j.jenkins.getRootDir(), "fingerprints").mkdirs();

        Map<String, JSONObject> items = menu("view/all/contextMenu?menu-only=true");

        assertThat(items.keySet(), hasItems("Build History", "Atom feed", "Legend", "Project Relationship"));
        assertThat(items.keySet(), not(hasItem("New Item")));
        assertThat(items.get("Build History"), hasEntry("baseUrl", j.contextPath + "/view/all/"));
        assertThat(items.get("Project Relationship").getJSONObject("event"),
                hasEntry("url", j.contextPath + "/projectRelationship"));
    }

    @Test
    void folderViewMenuResolvesFolderActionsAgainstTheFolder() throws Exception {
        enableFlag("alice");
        MockFolder folder = j.createFolder("folder");
        folder.addView(new ListView("other", folder));

        Map<String, JSONObject> items = menu("job/folder/view/other/contextMenu?menu-only=true");

        assertThat(items.get("Build History"), hasEntry("baseUrl", j.contextPath + "/job/folder/view/other/"));
        assertThat(items.get("Folder action"), hasEntry("baseUrl", j.contextPath + "/job/folder/"));
        assertThat(items.keySet(), hasItem("Delete View"));
        assertThat(items.get("Root action").getJSONObject("event"), hasEntry("url", j.contextPath + "/root-action"));

        JSONObject nested = items.get("Dropdown action").getJSONObject("subMenu").getJSONArray("items").getJSONObject(0);
        assertThat(nested.getJSONObject("event"), hasEntry("url", j.contextPath + "/nested-action"));
        assertThat(nested, hasEntry("baseUrl", j.contextPath + "/job/folder/"));

        JSONObject splitButton = items.get("Split action").getJSONObject("event");
        assertThat(splitButton.getJSONObject("event"), hasEntry("url", j.contextPath + "/split-action"));
    }

    @Test
    void folderContextMenuHidesViewOnlyActions() throws Exception {
        enableFlag("alice");
        j.createFolder("folder");

        Map<String, JSONObject> items = menu("job/folder/contextMenu");

        assertThat(items.keySet(), hasItem("Folder action"));
        assertThat(items.keySet(), not(hasItem("Build History")));
        assertThat(items.keySet(), not(hasItem("Atom feed")));
        assertThat(items.keySet(), not(hasItem("Legend")));
        assertThat(items.keySet(), not(hasItem("Project Relationship")));
        assertThat(items.keySet(), not(hasItem("Check File Fingerprint")));
    }

    @Issue("https://github.com/jenkinsci/jenkins/issues/27041")
    @Test
    void folderMenuOffersConfigureAndDelete() throws Exception {
        enableFlag("alice");
        j.jenkins.createProject(ConfigurableFolder.class, "folder");

        Map<String, JSONObject> items = menu("job/folder/contextMenu");

        assertThat(items.get("Configure"), hasEntry("baseUrl", j.contextPath + "/job/folder/"));
        assertThat(items.get("Configure").getJSONObject("event"), hasEntry("url", "configure"));
        JSONObject delete = items.get("Delete Item");
        assertThat(delete, hasEntry("baseUrl", j.contextPath + "/job/folder/"));
        assertThat(delete.getJSONObject("event"), hasEntry("postTo", "doDelete"));
    }

    @Issue("https://github.com/jenkinsci/jenkins/issues/27041")
    @Test
    void folderDeleteFromTheMenuDeletesTheFolder() throws Exception {
        enableFlag("alice");
        j.jenkins.createProject(ConfigurableFolder.class, "folder");

        JSONObject delete = menu("job/folder/contextMenu").get("Delete Item");
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            // The base URL is an absolute path, including the context path
            URL url = new URL(j.getURL(), delete.getString("baseUrl") + delete.getJSONObject("event").getString("postTo"));
            wc.getPage(wc.addCrumb(new WebRequest(url, HttpMethod.POST)));
        }

        assertThat(j.jenkins.getItem("folder"), nullValue());
    }

    @Issue("https://github.com/jenkinsci/jenkins/issues/27041")
    @Test
    void folderWhoseNameComesFromAnActionCanBeDeleted() throws Exception {
        enableFlag("alice");
        j.jenkins.createProject(ActionNamedFolder.class, "folder");

        JSONObject delete = menu("job/folder/contextMenu").get("Delete Item");

        assertThat(delete.getJSONObject("event"), hasEntry("title", "Are you sure you want to delete ‘Named by an action’?"));
    }

    @Test
    void folderMenuOffersConfigureOnlyForItemsWithAConfigurePage() throws Exception {
        enableFlag("alice");
        j.createFolder("folder");

        Map<String, JSONObject> items = menu("job/folder/contextMenu");

        assertThat(items.keySet(), not(hasItem("Configure")));
        assertThat(items.keySet(), hasItem(startsWith("Delete ")));
    }

    @Test
    void folderMenuFollowsPermissions() throws Exception {
        enableFlag("alice");
        enableFlag("bob");
        enableFlag("carol");
        j.jenkins.createProject(ConfigurableFolder.class, "folder");
        boolean extendedRead = Item.EXTENDED_READ.getEnabled();
        Item.EXTENDED_READ.setEnabled(true);
        try {
            j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                    .grant(Jenkins.ADMINISTER).everywhere().to("alice")
                    .grant(Jenkins.READ, Item.READ).everywhere().to("bob", "carol")
                    .grant(Item.EXTENDED_READ).everywhere().to("carol"));

            Map<String, JSONObject> bob = menu("job/folder/contextMenu", "bob");
            assertThat(bob.keySet(), not(hasItem("Configure")));
            assertThat(bob.keySet(), not(hasItem("View Configuration")));
            assertThat(bob.keySet(), not(hasItem(startsWith("Delete "))));

            Map<String, JSONObject> carol = menu("job/folder/contextMenu", "carol");
            assertThat(carol.keySet(), hasItem("View Configuration"));
            assertThat(carol.keySet(), not(hasItem(startsWith("Delete "))));

            Map<String, JSONObject> alice = menu("job/folder/contextMenu");
            assertThat(alice.keySet(), hasItems("Configure", "Delete Item"));
        } finally {
            Item.EXTENDED_READ.setEnabled(extendedRead);
        }
    }

    @Test
    void folderMenuHasNoItemActionsWithoutTheFlag() throws Exception {
        User.getById("alice", true)
                .addProperty(new UserExperimentalFlagsProperty(Map.of("new-dashboard-page.flag", "false")));
        ConfigurableFolder folder = j.jenkins.createProject(ConfigurableFolder.class, "folder");

        try (ACLContext ignored = ACL.as(User.getById("alice", false))) {
            assertThat(folder.getAllActions(), not(hasItem(instanceOf(ConfigureJobAction.class))));
            assertThat(folder.getAllActions(), not(hasItem(instanceOf(DeleteAction.class))));
        }
    }

    @Test
    void jobsKeepTheirOwnConfigureAndDelete() throws Exception {
        enableFlag("alice");
        FreeStyleProject p = j.createFreeStyleProject("p");

        try (ACLContext ignored = ACL.as(User.getById("alice", false))) {
            assertThat(p.getAllActions().stream().filter(ConfigureJobAction.class::isInstance).count(), is(1L));
            assertThat(p.getAllActions().stream().filter(DeleteAction.class::isInstance).count(), is(1L));
        }
    }

    private static void enableFlag(String user) throws Exception {
        User.getById(user, true)
                .addProperty(new UserExperimentalFlagsProperty(Map.of("new-dashboard-page.flag", "true")));
    }

    private Map<String, JSONObject> menu(String path) throws Exception {
        return menu(path, "alice");
    }

    private Map<String, JSONObject> menu(String path, String user) throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().login(user)) {
            String json = wc.goTo(path, "application/json").getWebResponse().getContentAsString();
            JSONArray items = JSONObject.fromObject(json).getJSONArray("items");

            Map<String, JSONObject> result = new LinkedHashMap<>();
            for (Object item : items) {
                JSONObject menuItem = (JSONObject) item;
                result.put(menuItem.optString("displayName"), menuItem);
            }

            return result;
        }
    }

    private record TestAction(String displayName, String urlName) implements Action {

        @Override
        public String getIconFileName() {
            return "symbol-settings";
        }

        @Override
        public String getDisplayName() {
            return displayName;
        }

        @Override
        public String getUrlName() {
            return urlName;
        }
    }

    private record EventAction(String displayName, Event event) implements Action {

        @Override
        public String getIconFileName() {
            return "symbol-settings";
        }

        @Override
        public String getDisplayName() {
            return displayName;
        }

        @Override
        public String getUrlName() {
            return null;
        }

        @Override
        public Event getEvent() {
            return event;
        }
    }

    /**
     * A folder with a configuration page, as a folder from a plugin has.
     */
    public static final class ConfigurableFolder extends MockFolder {

        ConfigurableFolder(ItemGroup<?> parent, String name) {
            super(parent, name);
        }

        @Override
        public TopLevelItemDescriptor getDescriptor() {
            return Jenkins.get().getDescriptorByType(ConfigurableFolderDescriptor.class);
        }
    }

    @TestExtension
    public static final class ConfigurableFolderDescriptor extends TopLevelItemDescriptor {

        @SuppressWarnings("checkstyle:redundantmodifier")
        public ConfigurableFolderDescriptor() {
            super(ConfigurableFolder.class);
        }

        @NonNull
        @Override
        public String getDisplayName() {
            return "Configurable folder";
        }

        @Override
        public TopLevelItem newInstance(ItemGroup parent, String name) {
            return new ConfigurableFolder(parent, name);
        }
    }

    /**
     * A folder that works out its display name from its actions, as a multibranch project does.
     */
    public static final class ActionNamedFolder extends MockFolder {

        ActionNamedFolder(ItemGroup<?> parent, String name) {
            super(parent, name);
        }

        @Override
        public String getDisplayName() {
            return getAction(DisplayNameAction.class) == null ? getName() : "Named by an action";
        }

        @Override
        public TopLevelItemDescriptor getDescriptor() {
            return Jenkins.get().getDescriptorByType(ActionNamedFolderDescriptor.class);
        }
    }

    @TestExtension
    public static final class ActionNamedFolderDescriptor extends TopLevelItemDescriptor {

        @SuppressWarnings("checkstyle:redundantmodifier")
        public ActionNamedFolderDescriptor() {
            super(ActionNamedFolder.class);
        }

        @Override
        public TopLevelItem newInstance(ItemGroup parent, String name) {
            return new ActionNamedFolder(parent, name);
        }
    }

    public static final class DisplayNameAction extends InvisibleAction {}

    @TestExtension
    public static final class DisplayNameActionFactory extends TransientActionFactory<ActionNamedFolder> {

        @Override
        public Class<ActionNamedFolder> type() {
            return ActionNamedFolder.class;
        }

        @Override
        public Collection<? extends Action> createFor(ActionNamedFolder target) {
            return Set.of(new DisplayNameAction());
        }
    }

    @TestExtension
    public static final class FolderActionFactory extends TransientActionFactory<MockFolder> {

        @Override
        public Class<MockFolder> type() {
            return MockFolder.class;
        }

        @Override
        public Collection<? extends Action> createFor(MockFolder target) {
            Action nested = new TestAction("Nested action", "/nested-action");

            return Set.of(
                    new TestAction("Folder action", "folder-action"),
                    new TestAction("Root action", "/root-action"),
                    new EventAction("Dropdown action", DropdownEvent.of(List.of(nested))),
                    new EventAction("Split action", SplitButtonEvent.of(LinkEvent.of("/split-action"), List.of(nested))));
        }
    }
}
