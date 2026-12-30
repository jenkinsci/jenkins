package hudson.widgets;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.lessThan;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.ExtensionList;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Job;
import hudson.model.User;
import java.util.List;
import java.util.Map;
import jenkins.model.HistoricalBuild;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import jenkins.widgets.DescriptionHistoryPageEntryDecorator;
import jenkins.widgets.HistoryPageEntry;
import jenkins.widgets.HistoryPageEntryDecorator;
import org.htmlunit.html.DomNode;
import org.htmlunit.html.HtmlElement;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class HistoryWidgetTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    @Test
    @Issue("JENKINS-15499")
    void moreLink() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        for (int x = 0; x < 3; x++) {
            j.buildAndAssertSuccess(p);
        }

        JenkinsRule.WebClient wc = j.createWebClient();
        wc.setJavaScriptEnabled(false);
        wc.goTo("job/" + p.getName() + "/buildHistory/all");
    }

    @Test
    void displayFilterInput() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        JenkinsRule.WebClient wc = j.createWebClient();

        { // Filter input shouldn't display when there's no build
            DomNode searchInputContainer = buildHistorySearch(wc, p);
            assertTrue(searchInputContainer.getAttributes().getNamedItem("class").getNodeValue().contains("jenkins-hidden"));
        }

        j.buildAndAssertSuccess(p);  // Add a build

        { // Filter input should display when there's a build
            DomNode searchInputContainer = buildHistorySearch(wc, p);
            assertFalse(searchInputContainer.getAttributes().getNamedItem("class").getNodeValue().contains("jenkins-hidden"));
        }
    }

    @Test
    void newJobPageRendersBuildHistoryWithNewJobPageEnabled() throws Exception {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());

        User.getById("alice", true)
                .addProperty(new UserExperimentalFlagsProperty(
                        Map.of("new-job-page.flag", "true")));

        FreeStyleProject project = j.createFreeStyleProject();
        for (int i = 0; i < 11; i++) {
            j.buildAndAssertSuccess(project);
        }

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage workspace = wc.goTo("job/" + project.getName());
            assertThat(workspace.getElementById("buildHistoryPage"), notNullValue());
            assertThat(workspace.getElementById("jenkins-builds"), notNullValue());
            assertThat(workspace.getWebResponse().getContentAsString(), containsString("builds-card-new.js"));

            HtmlPage legacyResponse = wc.goTo("job/" + project.getName() + "/buildHistory/ajax?newUi=false");
            String legacyHtml = legacyResponse.getWebResponse().getContentAsString();
            assertThat(legacyHtml, containsString("app-builds-container__item"));
            assertFalse(legacyHtml.contains("app-build-item--columns"));
            assertEquals(
                    11,
                    legacyResponse
                            .getByXPath("//div[contains(concat(' ', normalize-space(@class), ' '), ' app-builds-container__item ')]")
                            .size());

            HtmlPage newResponse = wc.goTo("job/" + project.getName() + "/buildHistory/ajax?newUi=true");
            String newHtml = newResponse.getWebResponse().getContentAsString();
            assertThat(newHtml, containsString("app-build-item--columns"));
            assertEquals(10, newHtml.split("app-build-item--columns", -1).length - 1);
        }
    }

    private static DomNode buildHistorySearch(JenkinsRule.WebClient wc, FreeStyleProject p) throws Exception {
        HtmlPage page = wc.goTo("job/" + p.getName());
        HtmlElement loading = page.getHtmlElementById("loading-builds");
        for (int i = 0; i < 50 && !loading.getAttribute("style").contains("display: none"); i++) {
            wc.waitForBackgroundJavaScript(200);
        }
        return page.getFirstByXPath("//div[contains(@class, 'jenkins-search-container')][.//*[@id='build-history-search']]");
    }

    /** Each build gets one entry per decorator, in extension order, with {@code null} for an inapplicable decorator. */
    @Test
    void entryDecorators() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild first = j.buildAndAssertSuccess(p);
        FreeStyleBuild second = j.buildAndAssertSuccess(p);

        ExtensionList<HistoryPageEntryDecorator> registered = HistoryPageEntryDecorator.all();
        AlwaysDecorator always = registered.get(AlwaysDecorator.class);
        FirstBuildOnlyDecorator firstOnly = registered.get(FirstBuildOnlyDecorator.class);
        assertThat(always, notNullValue());
        assertThat(firstOnly, notNullValue());
        int descriptionIndex = registered.indexOf(registered.get(DescriptionHistoryPageEntryDecorator.class));
        assertThat(registered.indexOf(always), lessThan(descriptionIndex));
        assertThat(registered.indexOf(firstOnly), lessThan(descriptionIndex));

        j.executeOnServer(() -> {
            HistoryWidget<FreeStyleProject, FreeStyleBuild> widget = new HistoryWidget<>(p, p.getBuilds(), Job.HISTORY_ADAPTER);
            HistoryPageEntry<HistoricalBuild> firstEntry = new HistoryPageEntry<>(first);
            HistoryPageEntry<HistoricalBuild> secondEntry = new HistoryPageEntry<>(second);

            List<HistoryPageEntryDecorator.EntryContext> firstContexts = widget.getEntryDecorators(firstEntry);
            List<HistoryPageEntryDecorator.EntryContext> secondContexts = widget.getEntryDecorators(secondEntry);
            assertThat(firstContexts, hasSize(registered.size()));
            assertThat(secondContexts, hasSize(registered.size()));

            for (int i = 0; i < registered.size(); i++) {
                HistoryPageEntryDecorator.EntryContext context = firstContexts.get(i);
                if (context != null) {
                    assertThat(context.getDecorator(), sameInstance(registered.get(i)));
                    assertThat(context.getWidget(), sameInstance(widget));
                    assertThat(context.getPageEntry(), sameInstance(firstEntry));
                    assertThat(context.getBuild(), sameInstance(first));
                }
            }

            int alwaysIndex = registered.indexOf(always);
            int firstOnlyIndex = registered.indexOf(firstOnly);
            assertThat(firstContexts.get(alwaysIndex), notNullValue());
            assertThat(firstContexts.get(firstOnlyIndex), notNullValue());
            assertThat(firstContexts.get(firstOnlyIndex).getDecorator(), sameInstance(firstOnly));
            assertThat(secondContexts.get(alwaysIndex).getDecorator(), sameInstance(always));
            assertThat(secondContexts.get(alwaysIndex).getBuild(), sameInstance(second));
            assertThat(secondContexts.get(firstOnlyIndex), nullValue());
            return null;
        });
    }

    @TestExtension("entryDecorators")
    public static class AlwaysDecorator extends HistoryPageEntryDecorator {
    }

    @TestExtension("entryDecorators")
    public static class FirstBuildOnlyDecorator extends HistoryPageEntryDecorator {
        @Override
        public boolean isApplicable(@NonNull HistoryWidget<?, ?> widget, @NonNull HistoricalBuild build) {
            return build.getNumber() == 1;
        }
    }
}
