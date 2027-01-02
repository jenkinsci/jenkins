package jenkins.model;

import static jenkins.model.Security3594Test.ActionImpl.ROOT_ACTION_URL_NAME;
import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.CoreMatchers.not;
import static org.hamcrest.MatcherAssert.assertThat;

import hudson.model.InvisibleAction;
import hudson.model.UnprotectedRootAction;
import java.io.IOException;
import java.util.List;
import jenkins.model.dashboard.DashboardFlag;
import org.htmlunit.Page;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.xml.sax.SAXException;

@WithJenkins
public class Security3594Test {
    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule j) {
        this.j = j;
    }

    @Issue("SECURITY-3594")
    @Test
    public void signupPageNeverHasSidepanel() throws Exception {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy().grant(Jenkins.ADMINISTER).everywhere().to("authenticated"));

        try (JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false)) {
            String content = getSignupPageContent(wc);
            assertThat(content, not(containsString("Build Executor Status")));
            assertThat(content, not(containsString("Build Queue")));
            assertThat(content, not(containsString("Build History")));
            assertThat(content, not(containsString("RSS 2.0"))); // Feed links in header

            wc.login("alice");

            content = getSignupPageContent(wc);

            // we removed the sidepanel from this page entirely
            assertThat(content, not(containsString("Build Executor Status")));
            assertThat(content, not(containsString("Build Queue")));
            assertThat(content, not(containsString("Build History")));
            assertThat(content, not(containsString("RSS 2.0"))); // Feed links in header
        }
    }

    private static String getSignupPageContent(JenkinsRule.WebClient wc) throws IOException, SAXException {
        Page page = wc.goTo("securityRealm/signup");
        String content = page.getWebResponse().getContentAsString();
        assertThat(content, containsString("This is not supported in the current configuration"));
        return content;
    }

    @Issue("SECURITY-3594")
    @Test
    public void sidepanelIsEmptyWithoutOverallRead() throws Exception {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy().grant(Jenkins.ADMINISTER).everywhere().to("alice"));
        // Both signed-in users get the classic page, whatever the default is. Anonymous users can't be pinned to it,
        // so bob is the one without Overall/Read whose page must not show the side panel's contents.
        DashboardFlag.forUser("alice", false);
        DashboardFlag.forUser("bob", false);

        // signing in as bob, who lacks Overall/Read, ends on a page that refuses him
        try (JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false)) {
            for (String user : List.of("anonymous", "bob")) {
                if (!user.equals("anonymous")) {
                    wc.login(user);
                }
                String content = getSecurity3594ActionContent(wc);

                assertThat(user, content, not(containsString("Build Executor Status")));
                assertThat(user, content, not(containsString("Build Queue")));
                assertThat(user, content, not(containsString("Build History")));
                assertThat(user, content, not(containsString("RSS 2.0"))); // Feed links in header
            }

            wc.login("alice");

            String content = getSecurity3594ActionContent(wc);

            // this page has a sidepanel, so this content shows with Overall/Read:
            assertThat(content, containsString("Build Executor Status"));
            assertThat(content, containsString("Build Queue"));
            assertThat(content, containsString("Build History"));
            assertThat(content, containsString("RSS 2.0")); // Feed links in header
        }
    }

    @Issue("SECURITY-3594")
    @Test
    public void newDashboardShowsNothingWithoutOverallRead() throws Exception {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy().grant(Jenkins.ADMINISTER).everywhere().to("alice"));
        DashboardFlag.forUser("alice", true);
        DashboardFlag.forUser("bob", true);
        j.createFreeStyleProject("secret-project");

        try (AutoCloseable ignored = DashboardFlag.byDefault(); JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false)) {
            // The new dashboard leaves out the side panel's widgets for everyone; only the feed links in the header
            // depend on Overall/Read here
            for (String user : List.of("anonymous", "bob")) {
                if (!user.equals("anonymous")) {
                    wc.login(user);
                }
                assertThat(user, getSecurity3594ActionContent(wc), not(containsString("RSS 2.0")));

                // the pages and fragments of the dashboard's tabs, which send those without Overall/Read to sign in
                // or refuse them
                for (String url : List.of("", "recent/", "recent/rows", "all/", "all/items", "computer/queue/data")) {
                    Page page = wc.goTo(url, null);
                    assertThat(user + " " + url, page.getWebResponse().getContentAsString(), not(containsString("secret-project")));
                }
            }

            // with Overall/Read, the feed links show and the dashboard lists the project
            wc.login("alice");
            assertThat(getSecurity3594ActionContent(wc), containsString("RSS 2.0"));
            assertThat(wc.goTo("all/").getWebResponse().getContentAsString(), containsString("secret-project"));
        }
    }

    private static String getSecurity3594ActionContent(JenkinsRule.WebClient wc) throws IOException, SAXException {
        Page page = wc.goTo(ROOT_ACTION_URL_NAME);
        String content = page.getWebResponse().getContentAsString();
        assertThat(content, containsString(Security3594Test.class.getSimpleName()));
        return content;
    }

    @TestExtension
    public static class ActionImpl extends InvisibleAction implements UnprotectedRootAction {
        public static final String ROOT_ACTION_URL_NAME = "security3594";

        @Override
        public String getUrlName() {
            return ROOT_ACTION_URL_NAME;
        }
    }
}
