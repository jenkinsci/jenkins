package hudson.slaves;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.model.User;
import java.util.Map;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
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

    /**
     * Availability policies must not hide the connection instructions of inbound agents, since these instructions are
     * needed to start the agent in the first place.
     */
    @Test
    void inboundAgentShowsConnectionInstructionsWhileOfflineOutsideSchedule() throws Exception {
        DumbSlave agent = createInboundAgentOutsideSchedule();

        SlaveComputer computer = agent.getComputer();
        assertTrue(computer.isOffline());
        assertFalse(computer.isManualLaunchAllowed());

        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            String text = wc.goTo("computer/" + agent.getNodeName() + "/").asNormalizedText();
            assertTrue(text.contains("java -jar agent.jar"), text);
        }
    }

    /**
     * Same as {@link #inboundAgentShowsConnectionInstructionsWhileOfflineOutsideSchedule} for the new agent page.
     */
    @Test
    void inboundAgentShowsConnectionInstructionsWhileOfflineOutsideScheduleOnNewAgentPage() throws Exception {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        User alice = User.getById("alice", true);
        alice.addProperty(new UserExperimentalFlagsProperty(Map.of("new-agent-page.flag", "true")));

        DumbSlave agent = createInboundAgentOutsideSchedule();

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            wc.getOptions().setJavaScriptEnabled(false);
            String text = wc.goTo("computer/" + agent.getNodeName() + "/").asNormalizedText();
            assertTrue(text.contains("java -jar agent.jar"), text);
        }
    }

    /**
     * Creates an inbound agent that the controller can never launch itself, with a schedule that never matches, so it
     * stays offline.
     */
    private DumbSlave createInboundAgentOutsideSchedule() throws Exception {
        DumbSlave agent = new DumbSlave("inbound-agent", j.createTmpDir().getAbsolutePath(), new JNLPLauncher());
        agent.setRetentionStrategy(new SimpleScheduledRetentionStrategy("0 0 31 2 *", 60, false));
        j.jenkins.addNode(agent);
        return agent;
    }
}
