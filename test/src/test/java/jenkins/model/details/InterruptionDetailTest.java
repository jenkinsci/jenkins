package jenkins.model.details;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;

import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Result;
import hudson.model.User;
import java.util.List;
import java.util.Map;
import jenkins.model.CauseOfInterruption;
import jenkins.model.InterruptedBuildAction;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.FailureBuilder;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.SleepBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class InterruptionDetailTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        User.getById("alice", true)
                .addProperty(new UserExperimentalFlagsProperty(Map.of("new-build-page.flag", "true")));
        User.getById("bob", true)
                .addProperty(new UserExperimentalFlagsProperty(Map.of("new-build-page.flag", "false")));
    }

    @Test
    void abortedBuildShowsWhoAbortedIt() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        p.getBuildersList().add(new SleepBuilder(Long.MAX_VALUE));
        FreeStyleBuild b = p.scheduleBuild2(0).waitForStart();
        b.getExecutor().interrupt(Result.ABORTED, new CauseOfInterruption.UserInterruption("alice"));
        j.assertBuildStatus(Result.ABORTED, j.waitForCompletion(b));

        HtmlPage page = overview(b, "alice");
        assertThat(details(page), contains(containsString("Aborted by user alice")));
        assertThat(cardTitles(page), not(hasItem("Legacy")));
    }

    @Test
    void repeatedCausesAreMerged() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        p.getBuildersList().add(new FailureBuilder());
        FreeStyleBuild b = j.buildAndAssertStatus(Result.FAILURE, p);
        interrupt(b, "Agent was removed", "Agent was removed", "Other");

        HtmlPage page = overview(b, "alice");
        assertThat(details(page), contains(containsString("Agent was removed (2 times)"), containsString("Other")));
        assertThat(cardTitles(page), not(hasItem("Legacy")));
    }

    @Test
    void successfulBuildRecoveredFromItsInterruptions() throws Exception {
        FreeStyleBuild b = j.buildAndAssertSuccess(j.createFreeStyleProject());
        interrupt(b, "Agent was removed");

        HtmlPage page = overview(b, "alice");
        assertThat(details(page), empty());
        assertThat(cardTitles(page), not(hasItem("Legacy")));
    }

    @Test
    void classicPageShowsSummary() throws Exception {
        FreeStyleBuild b = j.buildAndAssertSuccess(j.createFreeStyleProject());
        interrupt(b, "Agent was removed");

        assertThat(overview(b, "bob").asNormalizedText(), containsString("Agent was removed"));
    }

    private static void interrupt(FreeStyleBuild b, String... descriptions) {
        for (String description : descriptions) {
            b.addAction(new InterruptedBuildAction(List.of(new CauseWithoutEquals(description))));
        }
    }

    private HtmlPage overview(FreeStyleBuild b, String user) throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().withJavaScriptEnabled(false).login(user)) {
            return wc.getPage(b);
        }
    }

    /**
     * Text of the details which are about an interruption.
     */
    private static List<String> details(HtmlPage page) {
        return page.querySelectorAll(".jenkins-details__item").stream()
                .map(item -> item.getTextContent().strip())
                .filter(text -> text.contains("Aborted by") || text.contains("Agent was removed") || text.contains("Other"))
                .toList();
    }

    private static List<String> cardTitles(HtmlPage page) {
        return page.querySelectorAll(".jenkins-card__title").stream()
                .map(title -> title.getTextContent().strip())
                .toList();
    }

    public static class CauseWithoutEquals extends CauseOfInterruption {

        private final String description;

        CauseWithoutEquals(String description) {
            this.description = description;
        }

        @Override
        public String getShortDescription() {
            return description;
        }
    }
}
