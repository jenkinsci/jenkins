/*
 * The MIT License
 *
 * Copyright (c) 2004-2009, Sun Microsystems, Inc., Kohsuke Kawaguchi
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.jvnet.hudson.test.QueryUtils.waitUntilStringIsPresent;

import hudson.model.FreeStyleProject;
import hudson.model.ListView;
import hudson.model.UnprotectedRootAction;
import hudson.model.User;
import hudson.model.View;
import hudson.security.ACL;
import hudson.security.ACLContext;
import hudson.security.GlobalMatrixAuthorizationStrategy;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import jenkins.model.Jenkins;
import net.sf.json.JSONArray;
import net.sf.json.JSONObject;
import net.sf.json.JSONSerializer;
import org.htmlunit.Page;
import org.htmlunit.html.HtmlButton;
import org.htmlunit.html.HtmlInput;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.JenkinsRule.WebClient;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.MockFolder;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.kohsuke.stapler.StaplerRequest2;

/**
 * @author Kohsuke Kawaguchi
 */
@WithJenkins
public class SearchTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    private void searchWithoutNavigating(HtmlPage page, String query) throws IOException {
        HtmlButton button = page.querySelector("#root-action-SearchAction");
        button.click();

        HtmlInput search = page.querySelector("#command-bar");
        search.setValue(query);
        page.executeJavaScript("document.querySelector('#command-bar').dispatchEvent(new Event(\"input\"))");
    }

    @Test
    void testFailure() throws Exception {
        HtmlPage page = j.createWebClient().goTo("");

        searchWithoutNavigating(page, "no-such-thing");

        waitUntilStringIsPresent(page, "No results for no-such-thing");
    }

    /**
     * Makes sure the script doesn't execute.
     */
    @Issue("JENKINS-3415")
    @Test
    void testXSS() throws Exception {
        WebClient wc = j.createWebClient();
        wc.setAlertHandler((page, message) -> {
            throw new AssertionError();
        });
        FreeStyleProject freeStyleProject = j.createFreeStyleProject("Project");
        freeStyleProject.setDisplayName("<script>alert('script');</script>");

        Page result = wc.search("<script>alert('script');</script>");

        assertNotNull(result);
        assertEquals(j.getInstance().getRootUrl() + freeStyleProject.getUrl(), result.getUrl().toString());
    }

    @Test
    void testSearchByProjectName() throws Exception {
        final String projectName = "testSearchByProjectName";

        j.createFreeStyleProject(projectName);

        Page result = j.search(projectName);
        assertNotNull(result);
        j.assertGoodStatus(result);

        // make sure we've fetched the testSearchByDisplayName project page
        String contents = result.getWebResponse().getContentAsString();
        assertTrue(contents.contains(String.format("<title>%s - Jenkins</title>", projectName)));
    }

    @Test
    void shouldRedirectToSingleSuggestedItem() throws Exception {
        FreeStyleProject project = j.createFreeStyleProject("job-config-scroll-test");

        Page result = j.search("job-config-scroll");

        assertNotNull(result);
        j.assertGoodStatus(result);

        assertEquals(
                j.getURL().toString() + project.getUrl(),
                result.getUrl().toString()
        );
    }

    @Test
    void shouldNotRedirectWhenMultipleSuggestionsMatch() throws Exception {
        j.createFreeStyleProject("job-config-scroll-one");
        j.createFreeStyleProject("job-config-scroll-two");

        WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
        HtmlPage result = wc.goTo("search/?q=job-config-scroll");

        assertEquals(404, result.getWebResponse().getStatusCode());
        assertEquals(j.getURL().toString() + "search/?q=job-config-scroll", result.getUrl().toString());
        assertNotNull(result.getElementById("item_job-config-scroll-one"));
        assertNotNull(result.getElementById("item_job-config-scroll-two"));
    }

    @Test
    void shouldStillRedirectToExactMatchWhenSuggestionsAlsoExist() throws Exception {
        FreeStyleProject exact = j.createFreeStyleProject("job-config-scroll");
        j.createFreeStyleProject("job-config-scroll-test");

        Page result = j.search("job-config-scroll");

        assertNotNull(result);
        j.assertGoodStatus(result);
        assertEquals(j.getURL().toString() + exact.getUrl(), result.getUrl().toString());
    }

    @Test
    void shouldShowSearchFailedWhenNoSuggestionsMatch() throws Exception {
        WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
        HtmlPage result = wc.goTo("search/?q=zzzz-no-such-item");

        assertEquals(404, result.getWebResponse().getStatusCode());
        assertEquals(j.getURL().toString() + "search/?q=zzzz-no-such-item", result.getUrl().toString());
        assertTrue(result.getWebResponse().getContentAsString().contains("Nothing seems to match."));
    }

    @Test
    void shouldNotRedirectWhenSingleAncestorSuggestionHasMultipleMergedSuggestions() throws Exception {
        MockFolder folder = j.createFolder("my-folder");
        folder.createProject(FreeStyleProject.class, "alpha-one");
        j.createFreeStyleProject("alpha-two");

        WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
        HtmlPage result = wc.goTo(folder.getUrl() + "search/?q=alpha");

        assertEquals(404, result.getWebResponse().getStatusCode());
        assertEquals(j.getURL().toString() + folder.getUrl() + "search/?q=alpha", result.getUrl().toString());
        assertNotNull(result.getElementById("item_my-folder » alpha-one"));
        assertNotNull(result.getElementById("item_alpha-two"));
    }

    @Test
    void shouldNotRedirectWhenSingleSuggestionIsTruncated() throws Exception {
        j.createFreeStyleProject("trunc-one");
        j.createFreeStyleProject("trunc-two");

        WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
        HtmlPage result = wc.goTo("search/?q=trunc&max=1");

        assertEquals(404, result.getWebResponse().getStatusCode());
        assertEquals(j.getURL().toString() + "search/?q=trunc&max=1", result.getUrl().toString());
        assertTrue(result.getWebResponse().getContentAsString().contains("result has been truncated"));
    }

    @Test
    void shouldCacheSuggestionsAcrossSearchAndFailureView() throws Exception {
        CountingSearchAction action = j.jenkins.getExtensionList(CountingSearchAction.class).getFirst();

        WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
        HtmlPage result = wc.goTo("counting-search/search?q=multi");

        assertEquals(404, result.getWebResponse().getStatusCode());
        assertNotNull(result.getElementById("item_multi-one"));
        assertNotNull(result.getElementById("item_multi-two"));
        assertEquals(1, action.suggestCallsOnRender);
        assertEquals(2, action.suggestCalls);
        assertEquals(2, action.multiQueryCalls);
        assertEquals(1, action.missCalls);
    }

    @TestExtension("shouldCacheSuggestionsAcrossSearchAndFailureView")
    public static class CountingSearchAction implements UnprotectedRootAction, SearchableModelObject {
        int suggestCalls;
        int suggestCallsOnRender;
        int multiQueryCalls;
        int missCalls;
        private final SearchIndex index = new SearchIndex() {
            @Override
            public void find(String token, List<SearchItem> result) {}

            @Override
            public void suggest(String token, List<SearchItem> result) {
                suggestCalls++;
                result.add(SearchItems.create("multi-one", "multi-one", SearchIndex.EMPTY));
                result.add(SearchItems.create("multi-two", "multi-two", SearchIndex.EMPTY));
            }
        };

        @Override
        public String getIconFileName() {
            return null;
        }

        @Override
        public String getDisplayName() {
            return "Counting Search";
        }

        @Override
        public String getUrlName() {
            return "counting-search";
        }

        @Override
        public String getSearchName() {
            return getDisplayName();
        }

        @Override
        public String getSearchUrl() {
            return getUrlName();
        }

        @Override
        public SearchIndex getSearchIndex() {
            return index;
        }

        @Override
        public Search getSearch() {
            return new Search() {
                @Override
                public SearchResult getSuggestions(StaplerRequest2 req, String query) {
                    SearchResult result = super.getSuggestions(req, query);
                    if ("multi".equals(query) && ++multiQueryCalls == 2) {
                        suggestCallsOnRender = suggestCalls;
                        if (super.getSuggestions(req, "other") != result) {
                            missCalls = 1;
                        }
                    }
                    return result;
                }
            };
        }
    }

    @Issue("JENKINS-24433")
    @Test
    void testSearchByProjectNameBehindAFolder() throws Exception {
        FreeStyleProject myFreeStyleProject = j.createFreeStyleProject("testSearchByProjectName");
        MockFolder myMockFolder = j.createFolder("my-folder-1");

        Page result = j.createWebClient().goTo(myMockFolder.getUrl() + "search?q=" + myFreeStyleProject.getName());

        assertNotNull(result);
        j.assertGoodStatus(result);

        URL resultUrl = result.getUrl();
        assertEquals(j.getInstance().getRootUrl() + myFreeStyleProject.getUrl(), resultUrl.toString());
    }

    @Issue("JENKINS-24433")
    @Test
    void testSearchByProjectNameInAFolder() throws Exception {

        MockFolder myMockFolder = j.createFolder("my-folder-1");
        FreeStyleProject myFreeStyleProject = myMockFolder.createProject(FreeStyleProject.class, "my-job-1");

        Page result = j.search(myFreeStyleProject.getName());

        assertNotNull(result);
        j.assertGoodStatus(result);

        URL resultUrl = result.getUrl();
        assertEquals(j.getInstance().getRootUrl() + myFreeStyleProject.getUrl(), resultUrl.toString());
    }

    @Test
    void testSearchByDisplayName() throws Exception {
        final String displayName = "displayName9999999";

        FreeStyleProject project = j.createFreeStyleProject("testSearchByDisplayName");
        project.setDisplayName(displayName);

        Page result = j.search(displayName);
        assertNotNull(result);
        j.assertGoodStatus(result);

        // make sure we've fetched the testSearchByDisplayName project page
        String contents = result.getWebResponse().getContentAsString();
        assertTrue(contents.contains(String.format("<title>%s - Jenkins</title>", displayName)));
    }

    @Test
    void testSearch2ProjectsWithSameDisplayName() throws Exception {
        // create 2 freestyle projects with the same display name
        final String projectName1 = "projectName1";
        final String projectName2 = "projectName2";
        final String projectName3 = "projectName3";
        final String displayName = "displayNameFoo";
        final String otherDisplayName = "otherDisplayName";

        FreeStyleProject project1 = j.createFreeStyleProject(projectName1);
        project1.setDisplayName(displayName);
        FreeStyleProject project2 = j.createFreeStyleProject(projectName2);
        project2.setDisplayName(displayName);
        FreeStyleProject project3 = j.createFreeStyleProject(projectName3);
        project3.setDisplayName(otherDisplayName);

        // make sure that on search we get back one of the projects, it doesn't
        // matter which one as long as the one that is returned has displayName
        // as the display name
        Page result = j.search(displayName);
        assertNotNull(result);
        j.assertGoodStatus(result);

        // make sure we've fetched the testSearchByDisplayName project page
        String contents = result.getWebResponse().getContentAsString();
        assertTrue(contents.contains(String.format("<title>%s - Jenkins</title>", displayName)));
        assertFalse(contents.contains(otherDisplayName));
    }

    @Test
    void testGetSuggestionsHasBothNamesAndDisplayNames() throws Exception {
        final String projectName = "project name";
        final String displayName = "display name";

        FreeStyleProject project1 = j.createFreeStyleProject(projectName);
        project1.setDisplayName(displayName);

        WebClient wc = j.createWebClient();
        Page result = wc.goTo("search/suggest?query=name", "application/json");
        assertNotNull(result);
        j.assertGoodStatus(result);

        String content = result.getWebResponse().getContentAsString();
        System.out.println(content);
        JSONObject jsonContent = (JSONObject) JSONSerializer.toJSON(content);
        assertNotNull(jsonContent);
        JSONArray jsonArray = jsonContent.getJSONArray("suggestions");
        assertNotNull(jsonArray);

        assertEquals(2, jsonArray.size());

        boolean foundProjectName = false;
        boolean foundDisplayName = false;
        for (Object suggestion : jsonArray) {
            JSONObject jsonSuggestion = (JSONObject) suggestion;

            String name = (String) jsonSuggestion.get("name");
            if (projectName.equals(name)) {
                foundProjectName = true;
            }
            else if (displayName.equals(name)) {
                foundDisplayName = true;
            }
        }

        assertTrue(foundProjectName);
        assertTrue(foundDisplayName);
    }

    @Issue("JENKINS-24433")
    @Test
    void testProjectNameBehindAFolderDisplayName() throws Exception {
        final String projectName1 = "job-1";
        final String displayName1 = "job-1 display";

        final String projectName2 = "job-2";
        final String displayName2 = "job-2 display";

        FreeStyleProject project1 = j.createFreeStyleProject(projectName1);
        project1.setDisplayName(displayName1);

        MockFolder myMockFolder = j.createFolder("my-folder-1");

        FreeStyleProject project2 = myMockFolder.createProject(FreeStyleProject.class, projectName2);
        project2.setDisplayName(displayName2);

        WebClient wc = j.createWebClient();
        Page result = wc.goTo(myMockFolder.getUrl() + "search/suggest?query=" + projectName1, "application/json");
        assertNotNull(result);
        j.assertGoodStatus(result);

        String content = result.getWebResponse().getContentAsString();
        JSONObject jsonContent = (JSONObject) JSONSerializer.toJSON(content);
        assertNotNull(jsonContent);
        JSONArray jsonArray = jsonContent.getJSONArray("suggestions");
        assertNotNull(jsonArray);

        assertEquals(2, jsonArray.size());

        boolean foundDisplayName = false;
        for (Object suggestion : jsonArray) {
            JSONObject jsonSuggestion = (JSONObject) suggestion;

            String name = (String) jsonSuggestion.get("name");
            if (projectName1.equals(name)) {
                foundDisplayName = true;
            }
        }

        assertTrue(foundDisplayName);
    }

    @Issue("JENKINS-24433")
    @Test
    void testProjectNameInAFolderDisplayName() throws Exception {
        final String projectName1 = "job-1";
        final String displayName1 = "job-1 display";

        final String projectName2 = "job-2";
        final String displayName2 = "my-folder-1 job-2";

        FreeStyleProject project1 = j.createFreeStyleProject(projectName1);
        project1.setDisplayName(displayName1);

        MockFolder myMockFolder = j.createFolder("my-folder-1");

        FreeStyleProject project2 = myMockFolder.createProject(FreeStyleProject.class, projectName2);
        project2.setDisplayName(displayName2);

        WebClient wc = j.createWebClient();
        Page result = wc.goTo(myMockFolder.getUrl() + "search/suggest?query=" + projectName2, "application/json");
        assertNotNull(result);
        j.assertGoodStatus(result);

        String content = result.getWebResponse().getContentAsString();
        JSONObject jsonContent = (JSONObject) JSONSerializer.toJSON(content);
        assertNotNull(jsonContent);
        JSONArray jsonArray = jsonContent.getJSONArray("suggestions");
        assertNotNull(jsonArray);

        assertEquals(1, jsonArray.size());

        boolean foundDisplayName = false;
        for (Object suggestion : jsonArray) {
            JSONObject jsonSuggestion = (JSONObject) suggestion;

            String name = (String) jsonSuggestion.get("name");

            if ("my-folder-1 » job-2".equals(name)) {
                foundDisplayName = true;
            }
        }

        assertTrue(foundDisplayName);
    }

    /**
     * Disable/enable status shouldn't affect the search
     */
    @Issue("JENKINS-13148")
    @Test
    void testDisabledJobShouldBeSearchable() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("foo-bar");
        assertTrue(suggest(j.jenkins.getSearchIndex(), "foo").contains(p));

        p.disable();
        assertTrue(suggest(j.jenkins.getSearchIndex(), "foo").contains(p));
    }

    /**
     * All top-level jobs should be searchable, not just jobs in the current view.
     */
    @Issue("JENKINS-13148")
    @Test
    void testCompletionOutsideView() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("foo-bar");
        p.setDisplayName("display-name-only");
        ListView v = new ListView("empty1", j.jenkins);
        ListView w = new ListView("empty2", j.jenkins);
        j.jenkins.addView(v);
        j.jenkins.addView(w);
        j.jenkins.setPrimaryView(w);

        // new view should be empty
        assertFalse(v.contains(p));
        assertFalse(w.contains(p));
        assertFalse(j.jenkins.getPrimaryView().contains(p));

        assertTrue(suggest(j.jenkins.getSearchIndex(), "foo").contains(p));
        assertTrue(suggest(j.jenkins.getSearchIndex(), "display-name").contains(p));
    }

    @Issue("SECURITY-385")
    @Test
    void testInaccessibleViews() throws IOException {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        GlobalMatrixAuthorizationStrategy strategy = new GlobalMatrixAuthorizationStrategy();
        strategy.add(Jenkins.READ, "alice");
        j.jenkins.setAuthorizationStrategy(strategy);

        j.jenkins.addView(new ListView("foo", j.jenkins));

        // SYSTEM can see all the views
        assertEquals(2, Jenkins.get().getViews().size(), "two views exist");
        List<SearchItem> results = new ArrayList<>();
        j.jenkins.getSearchIndex().suggest("foo", results);
        assertEquals(1, results.size(), "nonempty results list");


        // Alice can't
        assertFalse(j.jenkins.getView("foo").hasPermission2(User.get("alice").impersonate2(), View.READ), "no permission");
        ACL.impersonate2(User.get("alice").impersonate2(), () -> {
            assertEquals(0, Jenkins.get().getViews().size(), "no visible views");

            List<SearchItem> results1 = new ArrayList<>();
            j.jenkins.getSearchIndex().suggest("foo", results1);
            assertEquals(Collections.emptyList(), results1, "empty results list");
        });
    }

    @Test
    void testSearchWithinFolders() throws Exception {
        MockFolder folder1 = j.createFolder("folder1");
        FreeStyleProject p1 = folder1.createProject(FreeStyleProject.class, "myjob");
        MockFolder folder2 = j.createFolder("folder2");
        FreeStyleProject p2 = folder2.createProject(FreeStyleProject.class, "myjob");
        List<SearchItem> suggest = suggest(j.jenkins.getSearchIndex(), "myjob");
        assertTrue(suggest.contains(p1));
        assertTrue(suggest.contains(p2));
    }


    @Test
    @Issue("JENKINS-7874")
    void adminOnlyLinksNotShownToRegularUser() {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        MockAuthorizationStrategy mas = new MockAuthorizationStrategy();
        mas.grant(Jenkins.READ).onRoot().toEveryone();
        j.jenkins.setAuthorizationStrategy(mas);

        try (ACLContext acl = ACL.as(User.get("alice"))) {
            List<SearchItem> results = new ArrayList<>();
            j.jenkins.getSearchIndex().find("config", results);
            j.jenkins.getSearchIndex().find("manage", results);
            j.jenkins.getSearchIndex().find("log", results);
            assertEquals(0, results.size(), "empty results list");
        }
    }

    private List<SearchItem> suggest(SearchIndex index, String term) {
        List<SearchItem> result = new ArrayList<>();
        index.suggest(term, result);
        return result;
    }

    @Issue("JENKINS-35459")
    @Test
    void testProjectNameInAListView() throws Exception {
        MockFolder myMockFolder = j.createFolder("folder");
        FreeStyleProject freeStyleProject = myMockFolder.createProject(FreeStyleProject.class, "myJob");

        ListView listView = new ListView("ListView", j.jenkins);
        listView.setRecurse(true);
        listView.add(myMockFolder);
        listView.add(freeStyleProject);

        j.jenkins.addView(listView);
        j.jenkins.setPrimaryView(listView);

        assertEquals(2, j.jenkins.getPrimaryView().getAllItems().size());

        WebClient wc = j.createWebClient();
        Page result = wc.goTo("search/suggest?query=" + freeStyleProject.getName(), "application/json");

        assertNotNull(result);
        j.assertGoodStatus(result);

        String content = result.getWebResponse().getContentAsString();
        JSONObject jsonContent = (JSONObject) JSONSerializer.toJSON(content);
        assertNotNull(jsonContent);
        JSONArray jsonArray = jsonContent.getJSONArray("suggestions");
        assertNotNull(jsonArray);

        assertEquals(2, jsonArray.size());

        Page searchResult = wc.goTo("search?q=" + myMockFolder.getName() + "%2F" + freeStyleProject.getName());

        assertNotNull(searchResult);
        j.assertGoodStatus(searchResult);

        URL resultUrl = searchResult.getUrl();
        assertEquals(j.getInstance().getRootUrl() + freeStyleProject.getUrl(), resultUrl.toString());
    }

    @Test
    @Issue("SECURITY-2399")
    void testSearchBound() throws Exception {

        final String projectName1 = "projectName1";
        final String projectName2 = "projectName2";
        final String projectName3 = "projectName3";

        j.createFreeStyleProject(projectName1);
        j.createFreeStyleProject(projectName2);
        j.createFreeStyleProject(projectName3);

        final JenkinsRule.WebClient wc = j.createWebClient();

        Page result = wc.goTo("search/suggest?query=projectName", "application/json");
        JSONArray suggestions = getSearchJson(result);
        assertEquals(3, suggestions.size());

        Field declaredField = Search.class.getDeclaredField("MAX_SEARCH_SIZE");
        declaredField.setAccessible(true);
        int original = (int) declaredField.get(null);
        declaredField.set(null, 2);
        try {
            Page maximizedResult = wc.goTo("search/suggest?query=projectName", "application/json");
            JSONArray maximizedSuggestions = getSearchJson(maximizedResult);
            assertEquals(2, maximizedSuggestions.size());
        } finally {
            declaredField.set(null, original);
        }
    }

    @Test
    void busyGroupDoesNotCrowdOutOtherGroups() throws Exception {
        j.createFreeStyleProject("script-a");
        j.createFreeStyleProject("script-b");
        j.createFreeStyleProject("script-c");

        JSONArray suggestions = suggestions(j.createWebClient(), "script", 2);

        assertEquals(2, namesInGroup(suggestions, "Items").size());
        assertTrue(namesInGroup(suggestions, "Manage Jenkins").contains("Script Console"));
    }

    @Test
    void sameNameWithDifferentUrlsAreBothSuggested() throws Exception {
        j.createFreeStyleProject("Script Console");

        JSONArray suggestions = suggestions(j.createWebClient(), "Script%20Console", 100);

        assertEquals(List.of("Script Console"), namesInGroup(suggestions, "Items"));
        assertTrue(namesInGroup(suggestions, "Manage Jenkins").contains("Script Console"));
    }

    @Test
    void duplicatesDoNotCountTowardsGroupLimit() throws Exception {
        j.createFreeStyleProject("dupe");
        j.createFreeStyleProject("dupe-b");

        JSONArray suggestions = suggestions(j.createWebClient(), "dupe", 2);

        assertEquals(List.of("dupe", "dupe-b"), namesInGroup(suggestions, "Items"));
    }

    @Test
    @Issue("SECURITY-2399")
    void searchBoundAppliesAcrossGroups() throws Exception {
        j.createFreeStyleProject("plugins-a");
        j.createFreeStyleProject("plugins-b");

        Field declaredField = Search.class.getDeclaredField("MAX_SEARCH_SIZE");
        declaredField.setAccessible(true);
        int original = (int) declaredField.get(null);
        declaredField.set(null, 2);
        try {
            JSONArray suggestions = suggestions(j.createWebClient(), "plugins", 100);
            assertEquals(2, suggestions.size());
        } finally {
            declaredField.set(null, original);
        }
    }

    @Test
    void prefixMatchesRankFirstIgnoringCase() throws Exception {
        j.createFreeStyleProject("xsys");
        j.createFreeStyleProject("System-tools");

        JSONArray suggestions = suggestions(j.createWebClient(), "sys", 1);

        assertEquals(List.of("System-tools"), namesInGroup(suggestions, "Items"));
    }

    @Test
    void managementLinksRespectPermissions() throws Exception {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        MockAuthorizationStrategy mas = new MockAuthorizationStrategy();
        mas.grant(Jenkins.READ).everywhere().to("alice");
        mas.grant(Jenkins.ADMINISTER).everywhere().to("admin");
        j.jenkins.setAuthorizationStrategy(mas);

        JSONArray aliceSuggestions = suggestions(j.createWebClient().login("alice"), "Script", 100);
        assertTrue(namesInGroup(aliceSuggestions, "Manage Jenkins").isEmpty());

        WebClient admin = j.createWebClient().login("admin");
        assertTrue(namesInGroup(suggestions(admin, "Script", 100), "Manage Jenkins").contains("Script Console"));
        assertTrue(namesInGroup(suggestions(admin, "Reload", 100), "Manage Jenkins").isEmpty());

        JSONObject about = findSuggestion(suggestions(admin, "About", 100), "Manage Jenkins", "About Jenkins");
        assertNotNull(about);
        assertEquals(Jenkins.VERSION, about.getString("description"));
    }

    private JSONArray suggestions(WebClient wc, String query, int max) throws Exception {
        return getSearchJson(wc.goTo("search/suggest?query=" + query + "&max=" + max, "application/json"));
    }

    private List<String> namesInGroup(JSONArray suggestions, String group) {
        List<String> names = new ArrayList<>();
        for (Object o : suggestions) {
            JSONObject suggestion = (JSONObject) o;
            if (group.equals(suggestion.optString("group"))) {
                names.add(suggestion.getString("name"));
            }
        }
        return names;
    }

    private JSONObject findSuggestion(JSONArray suggestions, String group, String name) {
        for (Object o : suggestions) {
            JSONObject suggestion = (JSONObject) o;
            if (group.equals(suggestion.optString("group")) && name.equals(suggestion.getString("name"))) {
                return suggestion;
            }
        }
        return null;
    }

    private JSONArray getSearchJson(Page page) {
        assertNotNull(page);
        j.assertGoodStatus(page);
        String content = page.getWebResponse().getContentAsString();
        JSONObject jsonContent = (JSONObject) JSONSerializer.toJSON(content);
        assertNotNull(jsonContent);
        JSONArray jsonArray = jsonContent.getJSONArray("suggestions");
        assertNotNull(jsonArray);
        return jsonArray;
    }

    @Issue("27210")
    @Test
    void testOpenSearchXml() throws Exception {
        WebClient wc = j.createWebClient();
        Page page = wc.goTo("opensearch.xml", "application/opensearchdescription+xml");
        assertNotNull(page);
        j.assertGoodStatus(page);

        assertEquals("application/opensearchdescription+xml", page.getWebResponse().getContentType());

        String content = page.getWebResponse().getContentAsString();
        assertTrue(content.contains("xmlns:moz=\"http://www.mozilla.org/2006/browser/search/\""));
        assertTrue(content.contains("<moz:SearchForm>"));
    }
}
