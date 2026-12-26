package jenkins.model.dashboard;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Run;
import hudson.model.User;
import hudson.util.OneShotEvent;
import hudson.widgets.HistoryWidget;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.StreamSupport;
import jenkins.model.HistoricalBuild;
import jenkins.model.Jenkins;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import jenkins.widgets.HistoryPageEntryDecorator;
import org.htmlunit.html.DomElement;
import org.htmlunit.html.DomNode;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Build history entry decorators on the Recent tab's rows.
 */
@WithJenkins
class RecentTabEntryDecoratorTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy().grant(Jenkins.ADMINISTER).everywhere().to("admin"));
        RecentRuns.get().reset(false);
    }

    @Test
    void recentRowsShowTheDecoratorsOfTheBuildHistory() throws Exception {
        User.getById("admin", true).addProperty(new UserExperimentalFlagsProperty(Map.of("new-dashboard-page.flag", "true")));
        FreeStyleProject plain = j.createFreeStyleProject("plain");
        j.buildAndAssertSuccess(plain);
        FreeStyleProject decorated = j.createFreeStyleProject("decorated");
        j.buildAndAssertSuccess(decorated);

        Blocker blocker = new Blocker();
        decorated.getBuildersList().add(blocker);
        FreeStyleBuild running = decorated.scheduleBuild2(0).waitForStart();
        blocker.started.block(TimeUnit.SECONDS.toMillis(30));
        try (JenkinsRule.WebClient wc = j.createWebClient().login("admin")) {
            HtmlPage page = wc.goTo("");
            // A running and a finished build of the decorated job, each with what the decorator renders for it
            assertThat(decorations(page, "running"), contains("decorated#2 2"));
            assertThat(decorations(page, "finished"), contains("decorated#1 1"));
            // The widget has the job's URL, as on the job's page
            assertThat(page.querySelector("[data-section=finished] .test-decoration-url").getTextContent().trim(),
                    is(j.contextPath + "/job/decorated"));
            // Every row has a column for each decorator, so the columns line up, even where it doesn't apply
            int decorators = HistoryPageEntryDecorator.all().size();
            List<Integer> columns = page.querySelectorAll("[data-section] .app-build-item--columns").stream()
                    .map(row -> (int) StreamSupport.stream(((DomElement) row).getChildElements().spliterator(), false)
                            .filter(cell -> cell.getAttribute("class").equals("app-build-item__column"))
                            .count())
                    .toList();
            assertThat(columns, hasSize(3));
            assertThat(columns, everyItem(is(decorators)));
            // The decorator's page resources are included once, not per row
            assertThat(page.querySelectorAll(".test-decoration-resources"), hasSize(1));

            // The refresh renders the same rows
            wc.getOptions().setJavaScriptEnabled(false);
            HtmlPage rows = (HtmlPage) wc.goTo("defaultTab/rows", null);
            assertThat(decorations(rows, "running"), contains("decorated#2 2"));
            assertThat(decorations(rows, "finished"), contains("decorated#1 1"));
            assertThat(rows.querySelectorAll(".test-decoration-resources"), hasSize(0));
        } finally {
            blocker.release.signal();
            j.waitForCompletion(running);
        }
    }

    @Test
    void buildHistoryShowsTheSameDecorators() throws Exception {
        User.getById("admin", true).addProperty(new UserExperimentalFlagsProperty(Map.of("new-job-page.flag", "true")));
        FreeStyleProject decorated = j.createFreeStyleProject("decorated");
        j.buildAndAssertSuccess(decorated);
        try (JenkinsRule.WebClient wc = j.createWebClient().login("admin")) {
            wc.getOptions().setJavaScriptEnabled(false);
            HtmlPage job = wc.goTo("job/decorated/");
            assertThat(job.getWebResponse().getContentAsString(), containsString("buildHistory/ajax"));
            // Only the dashboard includes the page resources
            assertThat(job.querySelectorAll(".test-decoration-resources"), hasSize(0));

            String entries = wc.goTo("job/decorated/buildHistory/ajax", null).getWebResponse().getContentAsString();
            assertThat(entries, containsString("<span class=\"test-decoration\">decorated#1 1</span>"));
            assertThat(entries, containsString("<span class=\"test-decoration-url\">" + j.contextPath + "/job/decorated</span>"));
            assertThat(entries, not(containsString("test-decoration-resources")));
        }
    }

    private static List<String> decorations(HtmlPage page, String section) {
        return page.querySelectorAll("[data-section=" + section + "] .app-build-item__column .test-decoration").stream()
                .map(DomNode::getTextContent)
                .map(String::trim)
                .toList();
    }

    private static final class Blocker extends TestBuilder {
        final OneShotEvent started = new OneShotEvent();
        final OneShotEvent release = new OneShotEvent();

        @Override
        public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener) throws InterruptedException {
            started.signal();
            release.block();
            return true;
        }
    }

    /**
     * Renders the build's ID and number, the latter from the {@code build} variable the build history sets, on
     * builds of the job named {@code decorated}.
     */
    @TestExtension
    public static final class JobNameDecorator extends HistoryPageEntryDecorator {
        @Override
        public boolean isApplicable(@NonNull HistoryWidget<?, ?> widget, @NonNull HistoricalBuild build) {
            return build instanceof Run<?, ?> run && run.getParent().getFullName().equals("decorated");
        }
    }
}
