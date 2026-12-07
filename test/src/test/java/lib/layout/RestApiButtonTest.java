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
import hudson.model.User;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import jenkins.model.Tab;
import jenkins.model.TransientActionFactory;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import org.htmlunit.html.HtmlAnchor;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.kohsuke.stapler.export.ExportedBean;

/**
 * The experimental job and build pages link to the remote API of what they show, as the removed footer used to.
 */
@Issue("https://github.com/jenkinsci/jenkins/issues/27893")
@WithJenkins
class RestApiButtonTest {

    private static final String BUTTON = "[data-testid='app-bar-rest-api-button']";

    private JenkinsRule j;
    private FreeStyleProject project;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        User.getById("classic", true);
        User.getById("experimental", true).addProperty(new UserExperimentalFlagsProperty(
                Map.of("new-build-page.flag", "true", "new-job-page.flag", "true")));
        project = j.createFreeStyleProject("p");
        j.buildAndAssertSuccess(project);
    }

    @Test
    void newBuildPageLinksToTheApiOfTheBuild() throws Exception {
        assertButtonLinksTo("job/p/1/", "job/p/1/api/");
    }

    @Test
    void newBuildConsoleLinksToTheApiOfTheBuild() throws Exception {
        assertButtonLinksTo("job/p/1/console", "job/p/1/api/");
    }

    @Test
    void newBuildTabLinksToItsOwnApi() throws Exception {
        assertButtonLinksTo("job/p/1/withApi/", "job/p/1/withApi/api/");
    }

    @Test
    void newBuildTabWithoutApiLinksToTheApiOfTheBuild() throws Exception {
        assertButtonLinksTo("job/p/1/withoutApi/", "job/p/1/api/");
    }

    @Test
    void newJobPageLinksToTheApiOfTheJob() throws Exception {
        assertButtonLinksTo("job/p/", "job/p/api/");
    }

    @Test
    void classicBuildPageHasNoButton() throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().login("classic")) {
            assertThat(wc.goTo("job/p/1/").querySelector(BUTTON), nullValue());
        }
    }

    private void assertButtonLinksTo(String page, String api) throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().login("experimental")) {
            // The button is rendered on the server, and HtmlUnit cannot run the scripts of the experimental job page
            wc.getOptions().setJavaScriptEnabled(false);
            HtmlAnchor button = wc.goTo(page).querySelector(BUTTON);
            assertThat(button, notNullValue());
            assertThat(button.getHrefAttribute(), is(j.contextPath + "/" + api));
            HtmlPage apiPage = button.click();
            assertThat(apiPage.getWebResponse().getStatusCode(), is(200));
        }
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
