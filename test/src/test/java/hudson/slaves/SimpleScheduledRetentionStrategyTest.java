package hudson.slaves;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class SimpleScheduledRetentionStrategyTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    /**
     * The help of "Keep online while builds are running" was set on the checkbox, which has no help attribute, so it
     * was never shown.
     */
    @Test
    void keepUpWhenActiveHasHelp() throws Exception {
        DumbSlave agent = j.createSlave();
        agent.setRetentionStrategy(new SimpleScheduledRetentionStrategy("H 8 * * *", 60, true));

        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            HtmlPage page = wc.goTo("computer/" + agent.getNodeName() + "/configure");
            String url = "help/system-config/master-slave/demand/keepUpWhenActive.html";
            assertNotNull(page.querySelector("a.jenkins-help-button[helpURL='" + j.contextPath + "/" + url + "']"));
            String help = wc.goTo(url, "text/html").getWebResponse().getContentAsString();
            assertFalse(help.isBlank());
        }
    }
}
