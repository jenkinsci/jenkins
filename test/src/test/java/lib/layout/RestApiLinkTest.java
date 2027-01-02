package lib.layout;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.model.Action;
import hudson.model.Actionable;
import hudson.model.Api;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.RootAction;
import hudson.model.User;
import java.net.URL;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import jenkins.model.Tab;
import jenkins.model.TransientActionFactory;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import org.htmlunit.Page;
import org.htmlunit.html.DomElement;
import org.htmlunit.html.HtmlPage;
import org.htmlunit.html.HtmlTemplate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.kohsuke.stapler.export.ExportedBean;

/**
 * The header's menu links to the remote API of the object the page shows, as the removed footer used to,
 * in both the classic and the experimental UI.
 */
@Issue("https://github.com/jenkinsci/jenkins/issues/27893")
@WithJenkins
class RestApiLinkTest {

    private static final String ENTRY = "template[data-dropdown-id='rest-api']";
    private static final String CLASSIC = "classic";
    private static final String EXPERIMENTAL = "experimental";

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        User.getById(CLASSIC, true);
        User.getById(EXPERIMENTAL, true).addProperty(new UserExperimentalFlagsProperty(
                Map.of("new-build-page.flag", "true", "new-job-page.flag", "true")));
        FreeStyleProject project = j.createFreeStyleProject("p");
        j.buildAndAssertSuccess(project);
    }

    @Test
    void dashboardLinksToTheApiOfJenkins() throws Exception {
        assertLinksTo(CLASSIC, "", "api/");
    }

    @Test
    void agentLinksToItsApi() throws Exception {
        assertLinksTo(CLASSIC, "computer/(built-in)/", "computer/(built-in)/api/");
    }

    @Test
    void classicJobPageLinksToTheApiOfTheJob() throws Exception {
        assertLinksTo(CLASSIC, "job/p/", "job/p/api/");
    }

    @Test
    void classicBuildPageLinksToTheApiOfTheBuild() throws Exception {
        assertLinksTo(CLASSIC, "job/p/1/", "job/p/1/api/");
    }

    @Test
    void classicActionLinksToItsOwnApi() throws Exception {
        assertLinksTo(CLASSIC, "job/p/1/withApi/", "job/p/1/withApi/api/");
    }

    @Test
    void newJobPageLinksToTheApiOfTheJob() throws Exception {
        assertLinksTo(EXPERIMENTAL, "job/p/", "job/p/api/");
    }

    @Test
    void newBuildPageLinksToTheApiOfTheBuild() throws Exception {
        assertLinksTo(EXPERIMENTAL, "job/p/1/", "job/p/1/api/");
    }

    @Test
    void newBuildConsoleLinksToTheApiOfTheBuild() throws Exception {
        assertLinksTo(EXPERIMENTAL, "job/p/1/console", "job/p/1/api/");
    }

    @Test
    void newBuildTabLinksToItsOwnApi() throws Exception {
        assertLinksTo(EXPERIMENTAL, "job/p/1/withApi/", "job/p/1/withApi/api/");
    }

    @Test
    void pageOfAnObjectWithoutApiHasNoLink() throws Exception {
        assertNoLink("job/p/1/withoutApi/");
        assertNoLink("manage/about/");
    }

    @Test
    void separatorSetsTheLinkApartFromOtherMenuEntries() throws Exception {
        try (JenkinsRule.WebClient wc = webClient(CLASSIC)) {
            DomElement separator = menuEntry(wc.goTo("")).getPreviousElementSibling();
            assertThat(separator, notNullValue());
            assertThat(separator.getAttribute("data-dropdown-type"), is("SEPARATOR"));
        }
    }

    @Test
    void linkAloneInTheMenuHasNoSeparator() throws Exception {
        try (JenkinsRule.WebClient wc = webClient(CLASSIC)) {
            assertThat(menuEntry(wc.goTo("")).getPreviousElementSibling(), nullValue());
        }
    }

    private void assertLinksTo(String user, String page, String api) throws Exception {
        try (JenkinsRule.WebClient wc = webClient(user)) {
            DomElement entry = menuEntry(wc.goTo(page));
            assertThat(entry, notNullValue());
            String href = entry.getAttribute("data-dropdown-href");
            assertThat(href, is(j.contextPath + "/" + api));
            Page apiPage = wc.getPage(new URL(j.getURL(), href));
            assertThat(apiPage.getWebResponse().getStatusCode(), is(200));
        }
    }

    private void assertNoLink(String page) throws Exception {
        try (JenkinsRule.WebClient wc = webClient(EXPERIMENTAL)) {
            assertThat(menuEntry(wc.goTo(page)), nullValue());
        }
    }

    /**
     * The menu entries are rendered into templates that the header script turns into a dropdown.
     */
    private static DomElement menuEntry(HtmlPage page) {
        DomElement menuButton = page.getElementById("header-more-actions");
        if (menuButton == null) {
            return null;
        }
        return ((HtmlTemplate) menuButton.getNextElementSibling()).getContent().querySelector(ENTRY);
    }

    private JenkinsRule.WebClient webClient(String user) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().login(user);
        // The menu is rendered on the server, and HtmlUnit cannot run the scripts of the experimental job page
        wc.getOptions().setJavaScriptEnabled(false);
        return wc;
    }

    @ExportedBean
    public static final class TabWithApi extends Tab {

        TabWithApi(Actionable object) {
            super(object);
        }

        public Api getApi() {
            return new Api(this);
        }

        @Override
        public String getIconFileName() {
            return null;
        }

        @Override
        public String getDisplayName() {
            return "With API";
        }

        @Override
        public String getUrlName() {
            return "withApi";
        }
    }

    public static final class TabWithoutApi extends Tab {

        TabWithoutApi(Actionable object) {
            super(object);
        }

        @Override
        public String getIconFileName() {
            return null;
        }

        @Override
        public String getDisplayName() {
            return "Without API";
        }

        @Override
        public String getUrlName() {
            return "withoutApi";
        }
    }

    @TestExtension("separatorSetsTheLinkApartFromOtherMenuEntries")
    public static final class OtherMenuEntry implements RootAction {

        @Override
        public String getIconFileName() {
            return "symbol-help-circle";
        }

        @Override
        public String getDisplayName() {
            return "Other entry";
        }

        @Override
        public String getUrlName() {
            return "otherEntry";
        }
    }

    @TestExtension
    public static final class TabFactory extends TransientActionFactory<FreeStyleBuild> {

        @Override
        public Class<FreeStyleBuild> type() {
            return FreeStyleBuild.class;
        }

        @NonNull
        @Override
        public Collection<? extends Action> createFor(@NonNull FreeStyleBuild target) {
            return List.of(new TabWithApi(target), new TabWithoutApi(target));
        }
    }
}
