package jenkins.model;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;

import hudson.model.Action;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.InvisibleAction;
import hudson.model.User;
import hudson.slaves.DumbSlave;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import org.htmlunit.html.DomNode;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * The "Legacy" card on the experimental job, build and agent pages appears only when it has something to show.
 */
@WithJenkins
class LegacyCardTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        User.getById("alice", true)
                .addProperty(new UserExperimentalFlagsProperty(Map.of(
                        "new-job-page.flag", "true",
                        "new-build-page.flag", "true",
                        "new-agent-page.flag", "true")));
    }

    @Test
    void jobWithNothingLegacyHasNoCard() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();

        assertThat(legacyCards(p.getUrl()), empty());
    }

    @Test
    void disabledJobHasNoCard() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        p.disable();

        assertThat(legacyCards(p.getUrl()), empty());
    }

    @Test
    void jobWithActionFragmentShowsCard() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();

        List<DomNode> cards = legacyCards(p.getUrl());
        assertThat(cards, hasSize(1));
        assertThat(cards.get(0).getTextContent(), containsString("Job fragment from an action"));
    }

    @Test
    void buildWithNothingLegacyHasNoCard() throws Exception {
        FreeStyleBuild b = j.buildAndAssertSuccess(j.createFreeStyleProject());

        assertThat(legacyCards(b.getUrl()), empty());
    }

    @Test
    void buildWithActionSummaryShowsCard() throws Exception {
        FreeStyleBuild b = j.buildAndAssertSuccess(j.createFreeStyleProject());
        b.addAction(new LegacySummaryAction());
        b.save();

        List<DomNode> cards = legacyCards(b.getUrl());
        assertThat(cards, hasSize(1));
        assertThat(cards.get(0).getTextContent(), containsString("Summary from an action"));
    }

    @Test
    void agentWithNothingLegacyHasNoCard() throws Exception {
        DumbSlave agent = j.createOnlineSlave();

        assertThat(legacyCards(agent.toComputer().getUrl()), empty());
    }

    private List<DomNode> legacyCards(String url) throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().withJavaScriptEnabled(false).login("alice")) {
            HtmlPage page = wc.goTo(url);
            return page.querySelectorAll(".jenkins-card").stream()
                    .filter(card -> card.querySelector(".jenkins-card__title")
                            .getTextContent()
                            .strip()
                            .equals("Legacy"))
                    .toList();
        }
    }

    public static class LegacySummaryAction extends InvisibleAction {}

    @TestExtension("jobWithActionFragmentShowsCard")
    public static class LegacyJobActionFactory extends TransientActionFactory<FreeStyleProject> {
        @Override
        public Class<FreeStyleProject> type() {
            return FreeStyleProject.class;
        }

        @Override
        public Collection<? extends Action> createFor(FreeStyleProject target) {
            return List.of(new LegacySummaryAction());
        }
    }
}
