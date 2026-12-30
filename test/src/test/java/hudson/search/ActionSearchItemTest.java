/*
 * The MIT License
 *
 * Copyright (c) 2026, Jenkins contributors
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

package hudson.search;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.model.Item;
import hudson.model.User;
import java.util.List;
import java.util.Map;
import jenkins.model.Jenkins;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import net.sf.json.JSONArray;
import net.sf.json.JSONObject;
import net.sf.json.util.JSONUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class ActionSearchItemTest {

    private static final String ACTIONS = "Actions";

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        j.createFreeStyleProject("p");
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.ADMINISTER).everywhere().to("admin", "classic")
                .grant(Jenkins.READ, Item.READ).everywhere().to("reader"));
        withNewPages("admin", true);
        withNewPages("reader", true);
        withNewPages("classic", false);
    }

    @Test
    void scopedSearchListsTheActionsOfAJob() throws Exception {
        JSONArray all = suggest("admin", "job/p/search/suggest?scoped=true&query=");

        assertThat(names(actions(all)), hasItems("Build Now", "Configure", "Rename", "Delete Project"));

        JSONObject configure = find(all, "Configure");
        assertEquals("/job/p/configure", configure.getString("url"));
        assertEquals("configure", configure.getJSONObject("menuItem").getJSONObject("event").getString("url"));

        JSONObject buildNow = find(all, "Build Now");
        assertTrue(JSONUtils.isNull(buildNow.get("url")), "an action that isn't a link has no URL");
        JSONObject menuItem = buildNow.getJSONObject("menuItem");
        assertEquals("BUILD", menuItem.getString("semantic"));
        assertThat(menuItem.getJSONObject("event").getString("javascriptUrl"), containsString("build.js"));
        assertTrue(JSONUtils.isNull(menuItem.get("iconXml")), "the icon is sent once, on the search result");
        assertThat(buildNow.getString("icon"), containsString("<svg"));

        JSONObject delete = find(all, "Delete Project");
        assertTrue(JSONUtils.isNull(delete.get("url")));
        assertEquals("DESTRUCTIVE", delete.getJSONObject("menuItem").getString("semantic"));
    }

    @Test
    void actionsAreSearchable() throws Exception {
        assertEquals(List.of("Delete Project"), names(actions(suggest("admin", "job/p/search/suggest?scoped=true&query=del"))));
    }

    @Test
    void actionsFollowPermissions() throws Exception {
        List<String> names = names(actions(suggest("reader", "job/p/search/suggest?scoped=true&query=")));

        assertThat(names, not(hasItems("Build Now", "Configure", "Rename", "Delete Project")));
    }

    @Test
    void noActionsWithoutTheNewPages() throws Exception {
        assertThat(actions(suggest("classic", "job/p/search/suggest?scoped=true&query=")), empty());
        assertThat(actions(suggest("classic", "search/suggest?query=new")), empty());
    }

    @Test
    void unscopedSearchIncludesTheActionsOfTheRoot() throws Exception {
        JSONArray results = suggest("admin", "search/suggest?query=new");

        JSONObject newItem = find(results, "New Item");
        assertEquals(ACTIONS, newItem.getString("group"));
        assertThat(newItem.getString("url"), containsString("newJob"));
        assertTrue(JSONUtils.isNull(newItem.get("parent")));
    }

    @Test
    void searchScopedToTheRootListsOnlyItsActions() throws Exception {
        JSONArray results = suggest("admin", "search/suggest?scoped=true&query=");

        assertThat(names(results), hasItems("New Item"));
        assertThat(groups(results), everyItem(equalTo(ACTIONS)));
    }

    private static void withNewPages(String id, boolean enabled) throws Exception {
        String value = String.valueOf(enabled);
        User.getById(id, true).addProperty(new UserExperimentalFlagsProperty(Map.of(
                "new-job-page.flag", value,
                "new-dashboard-page.flag", value)));
    }

    private JSONArray suggest(String user, String path) throws Exception {
        return j.createWebClient().login(user).getJSON(path).getJSONObject().getJSONArray("suggestions");
    }

    private static List<JSONObject> actions(JSONArray suggestions) {
        return suggestions.stream()
                .map(JSONObject.class::cast)
                .filter(o -> ACTIONS.equals(o.getString("group")))
                .toList();
    }

    private static List<String> names(JSONArray suggestions) {
        return names(suggestions.stream().map(JSONObject.class::cast).toList());
    }

    private static List<String> names(List<JSONObject> suggestions) {
        return suggestions.stream().map(o -> o.getString("name")).toList();
    }

    private static List<String> groups(JSONArray suggestions) {
        return suggestions.stream().map(o -> ((JSONObject) o).getString("group")).toList();
    }

    private static JSONObject find(JSONArray suggestions, String name) {
        return suggestions.stream()
                .map(JSONObject.class::cast)
                .filter(o -> name.equals(o.getString("name")))
                .findFirst()
                .orElseThrow(() -> new AssertionError(name + " not in " + suggestions));
    }
}
