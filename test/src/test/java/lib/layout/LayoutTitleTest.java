package lib.layout;

import static org.junit.jupiter.api.Assertions.assertEquals;

import hudson.model.FreeStyleProject;
import jenkins.model.Jenkins;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Pages rendered with {@code <l:layout>} have a browser tab title that names the page.
 */
@WithJenkins
class LayoutTitleTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    @Test
    void noWorkspace() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("p");
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            wc.setThrowExceptionOnFailingStatusCode(false);
            HtmlPage page = wc.getPage(p, "ws/");
            assertEquals(404, page.getWebResponse().getStatusCode());
            assertEquals("Error: no workspace - Jenkins", page.getTitleText());
        }
    }

    @Test
    void deleteConfirmation() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("p");
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            assertEquals("Delete - Jenkins", wc.getPage(p, "delete").getTitleText());
        }
    }

    @Test
    void projectRelationshipHelp() throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            assertEquals("What’s \"project relationship\"? - Jenkins", wc.goTo("projectRelationship-help").getTitleText());
        }
    }

    @Test
    void accessDenied() throws Exception {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy().grant(Jenkins.READ).everywhere().to("alice"));
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            wc.setThrowExceptionOnFailingStatusCode(false);
            HtmlPage page = wc.goTo("manage/configure");
            assertEquals(403, page.getWebResponse().getStatusCode());
            assertEquals("Access Denied - Jenkins", page.getTitleText());
        }
    }
}
