/*
 * The MIT License
 *
 * Copyright (c) 2018, suren <zxjlwt@126.com>
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */

package hudson.slaves;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import hudson.Functions;
import hudson.model.Computer;
import hudson.model.Node;
import hudson.model.TaskListener;
import hudson.model.User;
import hudson.remoting.Launcher;
import hudson.security.ACL;
import hudson.security.ACLContext;
import java.io.IOError;
import java.io.IOException;
import java.net.URL;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import jenkins.model.Jenkins;
import jenkins.slaves.InboundAgentSecretStore;
import net.sf.json.JSONNull;
import net.sf.json.JSONObject;
import org.htmlunit.HttpMethod;
import org.htmlunit.WebRequest;
import org.htmlunit.WebResponse;
import org.htmlunit.html.HtmlAnchor;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.SimpleCommandLauncher;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.xml.sax.SAXException;

/**
 * @author suren
 */
@WithJenkins
class SlaveComputerTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    @Test
    void testAgentLogs() throws Exception {
        DumbSlave node = j.createOnlineSlave();
        String log = node.getComputer().getLog();
        assertTrue(log.contains("Remoting version: " + Launcher.VERSION));
        assertTrue(log.contains("Launcher: " + SimpleCommandLauncher.class.getSimpleName()));
        assertTrue(log.contains("Communication Protocol: Standard in/out"));
        assertTrue(log.contains(String.format("This is a %s agent", Functions.isWindows() ? "Windows" : "Unix")));
    }

    @Test
    void testGetAbsoluteRemotePath() throws Exception {
        //default auth
        DumbSlave nodeA = j.createOnlineSlave();
        String path = nodeA.getComputer().getAbsoluteRemotePath();
        assertNotNull(path);
        assertEquals(getRemoteFS(nodeA, null), path);

        //not auth
        String userAlice = "alice";
        MockAuthorizationStrategy authStrategy = new MockAuthorizationStrategy();
        authStrategy.grant(Computer.CONFIGURE, Jenkins.READ).everywhere().to(userAlice);

        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(authStrategy);
        try (ACLContext context = ACL.as(User.getById(userAlice, true))) {
            path = nodeA.getComputer().getAbsoluteRemotePath();
            assertNull(path);
            assertNull(getRemoteFS(nodeA, userAlice));
        }

        //with auth
        String userBob = "bob";
        authStrategy.grant(Computer.CONNECT, Jenkins.READ).everywhere().to(userBob);
        try (ACLContext context = ACL.as(User.getById(userBob, true))) {
            path = nodeA.getComputer().getAbsoluteRemotePath();
            assertNotNull(path);
            assertNotNull(getRemoteFS(nodeA, userBob));
        }
    }

    @Test
    void fetchingTheJnlpFileLogsAnEndpointDeprecationWarning() throws Exception {
        DumbSlave nodeA = j.createOnlineSlave();

        List<LogRecord> records = new CopyOnWriteArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
                    records.add(record);
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        Logger slaveComputerLogger = Logger.getLogger(SlaveComputer.class.getName());
        slaveComputerLogger.addHandler(handler);

        try {
            JenkinsRule.WebClient wc = j.createWebClient();
            WebResponse response = wc.goTo("computer/" + nodeA.getNodeName() + "/jenkins-agent.jnlp",
                    "application/x-java-jnlp-file").getWebResponse();
            assertEquals(200, response.getStatusCode());
            assertThat(response.getContentAsString(), containsString(nodeA.getNodeName()));

            List<String> warnings = records.stream().map(r -> r.getLevel() + ": " + r.getMessage()).toList();
            assertThat(warnings, hasItem(allOf(
                    containsString("deprecated"),
                    containsString("jenkins-agent.jnlp"))));
            // the warning must not blame an agent connection, which did not happen
            assertThat(warnings, not(hasItem(containsString("is connecting"))));
        } finally {
            slaveComputerLogger.removeHandler(handler);
        }
    }

    @Test
    @Issue("JENKINS-57111")
    void startupShouldNotFailOnExceptionOnlineListener() throws Exception {
        DumbSlave nodeA = j.createOnlineSlave();
        assertThat(nodeA.getComputer(), instanceOf(SlaveComputer.class));

        int retries = 10;
        while (IOExceptionOnOnlineListener.onOnlineCount == 0 && retries > 0) {
            retries--;
            Thread.sleep(500);
        }
        assertTrue(retries > 0);
        Thread.sleep(500);

        assertFalse(nodeA.getComputer().isOffline());
        assertTrue(nodeA.getComputer().isOnline());

        // Both listeners should fire and not cause the other not to fire.
        assertEquals(1, IOExceptionOnOnlineListener.onOnlineCount);
        assertEquals(1, RuntimeExceptionOnOnlineListener.onOnlineCount);

        // We should get the stack trace too.
        assertThat(nodeA.getComputer().getLog(), allOf(
                containsString("\tat " + IOExceptionOnOnlineListener.class.getName() + ".onOnline"),
                containsString("\tat " + RuntimeExceptionOnOnlineListener.class.getName() + ".onOnline")));
    }

    @TestExtension(value = "startupShouldNotFailOnExceptionOnlineListener")
    public static final class IOExceptionOnOnlineListener extends ComputerListener {

        static int onOnlineCount = 0;

        @Override
        public void onOnline(Computer c, TaskListener listener) throws IOException {
            if (c instanceof SlaveComputer) {
                onOnlineCount++;
                throw new IOException("Something happened (the listener always throws this exception)");
            }
        }
    }

    @TestExtension(value = "startupShouldNotFailOnExceptionOnlineListener")
    public static final class RuntimeExceptionOnOnlineListener extends ComputerListener {

        static int onOnlineCount = 0;

        @Override
        public void onOnline(Computer c, TaskListener listener) {
            if (c instanceof SlaveComputer) {
                onOnlineCount++;
                throw new RuntimeException("Something happened (the listener always throws this exception)");
            }
        }
    }

    @Test
    @Issue("JENKINS-57111")
    void startupShouldFailOnErrorOnlineListener() throws Exception {
        assumeFalse(Functions.isWindows() && System.getenv("CI") != null, "TODO: Windows container agents do not have enough resources to run this test");
        DumbSlave nodeA = j.createSlave();
        assertThat(nodeA.getComputer(), instanceOf(SlaveComputer.class));
        int retries = 10;
        while (ErrorOnOnlineListener.onOnlineCount == 0 && retries > 0) {
            retries--;
            Thread.sleep(500);
        }
        assertTrue(retries > 0);
        Thread.sleep(500);

        assertEquals(1, ErrorOnOnlineListener.onOnlineCount);

        assertTrue(nodeA.getComputer().isOffline());
        assertFalse(nodeA.getComputer().isOnline());
    }

    @TestExtension(value = "startupShouldFailOnErrorOnlineListener")
    public static final class ErrorOnOnlineListener extends ComputerListener {

        static volatile int onOnlineCount = 0;

        @Override
        public void onOnline(Computer c, TaskListener listener) {
            if (c instanceof SlaveComputer) {
                onOnlineCount++;
                throw new IOError(new Exception("Something happened (the listener always throws this exception)"));
            }
        }
    }


    /**
     * Get remote path through json api
     * @param node agent node
     * @param user the user for webClient
     * @return remote path
     * @throws IOException in case of communication problem.
     * @throws SAXException in case of config format problem.
     */
    private String getRemoteFS(Node node, String user) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient();
        if (user != null) {
            wc.login(user);
        }

        WebResponse response = wc.goTo("computer/" + node.getNodeName() + "/api/json",
                "application/json").getWebResponse();
        JSONObject json = JSONObject.fromObject(response.getContentAsString());

        Object pathObj = json.get("absoluteRemotePath");
        if (pathObj instanceof JSONNull) {
            return null; // the value is null in here
        } else {
            return pathObj.toString();
        }
    }

    @Test
    @Issue("JENKINS-27192")
    void rotateInboundSecretRejectsNonInboundAgentsAndSupportsWrappedJnlpLauncher() throws Exception {
        DumbSlave nonInbound = j.createSlave("non-inbound-agent", null, null);
        nonInbound.setLauncher(new SimpleCommandLauncher("echo hi"));
        j.jenkins.updateNode(nonInbound);

        InboundAgentSecretStore store = InboundAgentSecretStore.get();
        String nonInboundSaltBefore = store.getSalt("non-inbound-agent");

        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            wc.getOptions().setThrowExceptionOnFailingStatusCode(false);
            WebRequest req = new WebRequest(new URL(j.getURL(), "computer/non-inbound-agent/rotateInboundSecret"), HttpMethod.POST);
            wc.addCrumb(req);
            int status = wc.getPage(req).getWebResponse().getStatusCode();
            assertEquals(400, status);
        }
        assertEquals(nonInboundSaltBefore, store.getSalt("non-inbound-agent"));
        assertNull(nonInbound.toComputer().getOfflineCause());

        // Wrapped JNLPLauncher via DelegatingComputerLauncher must be accepted
        DumbSlave wrapped = new DumbSlave("wrapped-jnlp-agent", j.createTmpDir().getPath(), new DelegatingComputerLauncher(new JNLPLauncher()) {});
        j.jenkins.addNode(wrapped);
        String wrappedSaltBefore = store.getSalt("wrapped-jnlp-agent");

        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            WebRequest req = new WebRequest(new URL(j.getURL(), "computer/wrapped-jnlp-agent/rotateInboundSecret"), HttpMethod.POST);
            wc.addCrumb(req);
            int status = wc.getPage(req).getWebResponse().getStatusCode();
            assertEquals(200, status);
        }
        assertNotEquals(wrappedSaltBefore, store.getSalt("wrapped-jnlp-agent"));
        assertNotNull(wrapped.toComputer().getOfflineCause());
    }

    @Test
    @Issue("JENKINS-27192")
    void rotateInboundSecretAuthorizationCsrfAndConfirmationUi() throws Exception {
        DumbSlave agent = new DumbSlave("ui-jnlp-agent", j.createTmpDir().getPath(), new JNLPLauncher());
        j.jenkins.addNode(agent);
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        MockAuthorizationStrategy auth = new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Computer.CONNECT).everywhere().to("connector")
                .grant(Jenkins.READ, Computer.CONFIGURE).everywhere().to("configurer");
        j.jenkins.setAuthorizationStrategy(auth);

        InboundAgentSecretStore store = InboundAgentSecretStore.get();
        String initialSalt = store.getSalt("ui-jnlp-agent");

        // User without Computer.CONFIGURE sees no confirmation link and gets 403 on POST
        try (JenkinsRule.WebClient wc = j.createWebClient().login("connector")) {
            HtmlPage computerPage = wc.goTo("computer/ui-jnlp-agent/");
            assertNull(computerPage.querySelector("a.confirmation-link[data-url='rotateInboundSecret']"));

            wc.getOptions().setThrowExceptionOnFailingStatusCode(false);
            WebRequest req = new WebRequest(new URL(j.getURL(), "computer/ui-jnlp-agent/rotateInboundSecret"), HttpMethod.POST);
            wc.addCrumb(req);
            assertEquals(403, wc.getPage(req).getWebResponse().getStatusCode());
        }
        assertEquals(initialSalt, store.getSalt("ui-jnlp-agent"));

        // Non-admin user with Computer.CONFIGURE sees confirmation control, fails without crumb, succeeds with crumb
        try (JenkinsRule.WebClient wc = j.createWebClient().login("configurer")) {
            HtmlPage computerPage = wc.goTo("computer/ui-jnlp-agent/");
            HtmlAnchor confirmLink = computerPage.querySelector("a.confirmation-link[data-url='rotateInboundSecret']");
            assertNotNull(confirmLink);
            assertEquals("true", confirmLink.getAttribute("data-post"));
            assertEquals("true", confirmLink.getAttribute("data-destructive"));
            assertFalse(confirmLink.getAttribute("data-message").isEmpty());
            assertFalse(confirmLink.getAttribute("data-title").isEmpty());
            assertFalse(confirmLink.getAttribute("data-ok-text").isEmpty());

            wc.getOptions().setThrowExceptionOnFailingStatusCode(false);
            WebRequest noCrumbPost = new WebRequest(new URL(j.getURL(), "computer/ui-jnlp-agent/rotateInboundSecret"), HttpMethod.POST);
            assertEquals(403, wc.getPage(noCrumbPost).getWebResponse().getStatusCode());
            assertEquals(initialSalt, store.getSalt("ui-jnlp-agent"));

            WebRequest getReq = new WebRequest(new URL(j.getURL(), "computer/ui-jnlp-agent/rotateInboundSecret"), HttpMethod.GET);
            assertEquals(405, wc.getPage(getReq).getWebResponse().getStatusCode());
            assertEquals(initialSalt, store.getSalt("ui-jnlp-agent"));

            WebRequest validPost = new WebRequest(new URL(j.getURL(), "computer/ui-jnlp-agent/rotateInboundSecret"), HttpMethod.POST);
            wc.addCrumb(validPost);
            assertEquals(200, wc.getPage(validPost).getWebResponse().getStatusCode());
        }
        assertNotEquals(initialSalt, store.getSalt("ui-jnlp-agent"));
    }
}
