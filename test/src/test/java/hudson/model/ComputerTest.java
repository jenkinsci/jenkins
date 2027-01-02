/*
 * The MIT License
 *
 * Copyright (c) 2015 Red Hat, Inc.; Christopher Simons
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

package hudson.model;

import static org.awaitility.Awaitility.await;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.any;
import static org.hamcrest.Matchers.anyOf;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.isA;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import hudson.ExtensionList;
import hudson.Functions;
import hudson.diagnosis.OldDataMonitor;
import hudson.model.queue.CauseOfBlockage;
import hudson.remoting.Channel;
import hudson.slaves.DumbSlave;
import hudson.slaves.OfflineCause;
import jakarta.servlet.ServletException;
import java.io.File;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import jenkins.model.Jenkins;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import jenkins.widgets.ExecutorsWidget;
import jenkins.widgets.HasWidgetHelper;
import net.sf.json.JSONArray;
import net.sf.json.JSONObject;
import org.htmlunit.FailingHttpStatusCodeException;
import org.htmlunit.HttpMethod;
import org.htmlunit.Page;
import org.htmlunit.WebRequest;
import org.htmlunit.html.HtmlForm;
import org.htmlunit.html.HtmlPage;
import org.htmlunit.util.NameValuePair;
import org.htmlunit.xml.XmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.JenkinsRule.WebClient;
import org.jvnet.hudson.test.LogRecorder;
import org.jvnet.hudson.test.MemoryAssert;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.MockFolder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.kohsuke.stapler.Stapler;

@Tag("SmokeTest")
@WithJenkins
class ComputerTest {

    private final LogRecorder logging = new LogRecorder();

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    @Test
    void discardLogsAfterDeletion() throws Exception {
        DumbSlave delete = j.createOnlineSlave(Jenkins.get().getLabelAtom("delete"));
        DumbSlave keep = j.createOnlineSlave(Jenkins.get().getLabelAtom("keep"));
        File logFile = delete.toComputer().getLogFile();
        assertTrue(logFile.exists());

        Jenkins.get().removeNode(delete);

        assertFalse(logFile.exists(), "Slave log should be deleted");
        assertFalse(logFile.getParentFile().exists(), "Slave log directory should be deleted");

        assertTrue(keep.toComputer().getLogFile().exists(), "Slave log should be kept");
    }

    @Test
    void labelLinksOfTheAgentPageEncodeTheLabelName() throws Exception {
        DumbSlave agent = j.createSlave("agent", "c# windows", null);

        try (WebClient wc = j.createWebClient()) {
            Page label = wc.goTo(agent.toComputer().getUrl()).getAnchorByText("c#").click();

            assertEquals(j.contextPath + "/label/c%23/", label.getUrl().getPath());
        }
    }

    @Test
    void overviewTabEncodesLabelLinks() throws Exception {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        User user = User.getById("viewer", true);
        user.addProperty(new UserExperimentalFlagsProperty(Map.of("new-agent-page.flag", "true")));
        DumbSlave agent = j.createSlave("agent", "c# why?", null);

        try (WebClient wc = j.createWebClient().withBasicCredentials(user.getId())) {
            wc.getOptions().setJavaScriptEnabled(false);
            HtmlPage page = wc.goTo(agent.toComputer().getUrl());
            assertFalse(page.getByXPath("//div[@class='app-agent-overview__labels']").isEmpty());
            assertEquals(j.contextPath + "/label/c%23/", page.getAnchorByText("c#").getHrefAttribute());
            assertEquals(j.contextPath + "/label/why%3F/", page.getAnchorByText("why?").getHrefAttribute());
        }
    }

    @Test
    void queueBlockageSummariesEncodeLabelLinks() throws Exception {
        j.createSlave("agent", "c#", null);
        Label assigned = j.jenkins.getLabelAtom("c#");
        Label missing = j.jenkins.getLabelAtom("why?");
        try (WebClient wc = j.createWebClient()) {
            assertLabelLink(wc, new CauseOfBlockage.BecauseLabelIsBusy(assigned), assigned);
            assertLabelLink(wc, new CauseOfBlockage.BecauseLabelIsOffline(assigned), assigned);
            assertLabelLink(wc, new CauseOfBlockage.BecauseLabelIsOffline(missing), missing);
        }
    }

    private void assertLabelLink(WebClient wc, CauseOfBlockage cause, Label label) throws Exception {
        HtmlPage page = wc.eval(() -> {
            var request = Stapler.getCurrentRequest2();
            var response = Stapler.getCurrentResponse2();
            response.setContentType("text/html");
            try {
                request.getView(cause, "summary.jelly").forward(request, response);
            } catch (ServletException | IOException e) {
                throw new AssertionError(e);
            }
        });
        String href = page.getAnchorByText(label.getName()).getHrefAttribute();
        assertTrue(href.endsWith("/" + label.getUrl()), href);
    }

    /**
     * Verify we can't rename a node over an existing node.
     */
    @Issue("JENKINS-31321")
    @Test
    void testProhibitRenameOverExistingNode() throws Exception {
        final String NOTE = "Rename node to name of another node should fail.";

        Node nodeA = j.createSlave("nodeA", null, null);
        Node nodeB = j.createSlave("nodeB", null, null);

        WebClient wc = j.createWebClient()
                .withThrowExceptionOnFailingStatusCode(false);
        HtmlForm form = wc.getPage(nodeB, "configure").getFormByName("config");
        form.getInputByName("_.name").setValue("nodeA");

        Page page = j.submit(form);
        assertEquals(HttpURLConnection.HTTP_BAD_REQUEST, page.getWebResponse().getStatusCode(), NOTE);
        assertThat(NOTE, page.getWebResponse().getContentAsString(),
                containsString("Agent called ‘nodeA’ already exists"));
    }

    @Test
    void invalidNumExecutorsConfigSubmitReturnsBadRequest() throws Exception {
        DumbSlave agent = j.createSlave("agent", null, null);
        Computer computer = agent.toComputer();
        int initialExecutors = agent.getNumExecutors();

        try (WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false)) {
            for (String invalidValue : List.of("abc", "999999999999", "0", "-1", "")) {
                assertInvalidNumExecutorsRejected(
                        wc,
                        computer,
                        agent.getNodeName(),
                        new JSONObject().element("name", agent.getNodeName()).element("numExecutors", invalidValue),
                        invalidValue);
            }
            assertInvalidNumExecutorsRejected(
                    wc,
                    computer,
                    agent.getNodeName(),
                    new JSONObject().element("name", agent.getNodeName()),
                    "missing numExecutors");
        }

        assertEquals(initialExecutors, agent.getNumExecutors());
    }

    private static void assertInvalidNumExecutorsRejected(
            WebClient wc, Computer computer, String nodeName, JSONObject payload, String caseDescription) throws Exception {
        WebRequest req = new WebRequest(wc.createCrumbedUrl(computer.getUrl() + "configSubmit"), HttpMethod.POST);
        req.setRequestParameters(List.of(new NameValuePair("json", payload.toString())));
        Page page = wc.getPage(req);
        assertEquals(HttpURLConnection.HTTP_BAD_REQUEST, page.getWebResponse().getStatusCode(), caseDescription);
        assertThat(caseDescription, page.getWebResponse().getContentAsString(),
                containsString(Messages.Slave_InvalidConfig_Executors(nodeName)));
    }

    @Test
    void doNotShowUserDetailsInOfflineCause() throws Exception {
        DumbSlave slave = j.createOnlineSlave();
        final Computer computer = slave.toComputer();
        computer.setTemporarilyOffline(true, new OfflineCause.UserCause(User.getOrCreateByIdOrFullName("username"), "msg"));
        verifyOfflineCause(computer);
    }

    @Test
    void offlineCauseRemainsAfterTemporaryCauseRemoved() throws Exception {
        var agent = j.createSlave();
        var computer = agent.toComputer();
        var initialOfflineCause = new OfflineCause.UserCause(User.getOrCreateByIdOrFullName("username"), "Initial cause");
        computer.setOfflineCause(initialOfflineCause);
        assertThat(computer.getOfflineCause(), equalTo(initialOfflineCause));
        var temporaryCause = new OfflineCause.UserCause(User.getOrCreateByIdOrFullName("username"), "msg");
        computer.setTemporarilyOffline(true, temporaryCause);
        assertThat(computer.getOfflineCause(), equalTo(temporaryCause));
        computer.setTemporarilyOffline(false, null);
        assertThat(computer.getOfflineCause(), equalTo(initialOfflineCause));
    }

    @Test
    void computerIconDependsOnOfflineCause() throws Exception {
        var agent = j.createSlave();
        var computer = agent.toComputer();
        assertThat(computer.getIcon(), equalTo("symbol-computer-offline"));
        var cause = new OfflineCause.IdleOfflineCause();
        computer.setOfflineCause(cause);
        assertThat(computer.getIcon(), equalTo(cause.getComputerIcon()));
    }

    @Test
    @Issue("#26146")
    void computerTemporaryOfflineCauseStaysOnConfigRound() throws Exception {
        var agent = j.createSlave();
        var computer = agent.toComputer();
        var offlineCause = new OfflineCause.UserCause(User.getOrCreateByIdOrFullName("username"), "Initial cause");
        computer.setTemporaryOfflineCause(offlineCause);
        j.configRoundtrip(agent);
        agent = (DumbSlave) j.jenkins.getNode(agent.getNodeName());
        assertThat(agent.getTemporaryOfflineCause(), equalTo(offlineCause));
    }

    private void verifyOfflineCause(Computer computer) throws Exception {
        XmlPage page = j.createWebClient().goToXml("computer/" + computer.getName() + "/config.xml");
        String content = page.getWebResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(content, containsString("temporaryOfflineCause"));
        assertThat(content, containsString("<userId>username</userId>"));
        assertThat(content, not(containsString("ApiTokenProperty")));
        assertThat(content, not(containsString("apiToken")));
    }

    @Issue("JENKINS-42969")
    @Test
    void addAction() throws Exception {
        Computer c = j.createSlave().toComputer();
        class A extends InvisibleAction {}

        assertEquals(0, c.getActions(A.class).size());
        c.addAction(new A());
        assertEquals(1, c.getActions(A.class).size());
        c.addAction(new A());
        assertEquals(2, c.getActions(A.class).size());
    }

    @Test
    void tiedJobs() throws Exception {
        DumbSlave s = j.createOnlineSlave();
        Label l = s.getSelfLabel();
        Computer c = s.toComputer();
        FreeStyleProject p = j.createFreeStyleProject();
        p.setAssignedLabel(l);
        FreeStyleProject p2 = j.createFreeStyleProject();
        MockFolder f = j.createFolder("test");
        FreeStyleProject p3 = f.createProject(FreeStyleProject.class, "project");
        p3.setAssignedLabel(l);
        assertThat(c.getTiedJobs(), containsInAnyOrder(p, p3));
    }

    @Test
    void exceptions() {
        logging.record("", Level.WARNING).capture(10);
        boolean ok = false;
        Computer.threadPoolForRemoting.submit(() -> {
            if (!ok) {
                throw new IllegalStateException("oops");
            }
        });
        await().atMost(15, TimeUnit.SECONDS).until(() -> logging, LogRecorder.recorded(Level.WARNING, anyOf(nullValue(), any(String.class)), isA(IllegalStateException.class)));
    }

    @Issue("SECURITY-1923")
    @Test
    void configDotXmlWithValidXmlAndBadField() throws Exception {
        final String CONFIGURATOR = "configure_user";

        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        MockAuthorizationStrategy mas = new MockAuthorizationStrategy();
        mas.grant(Computer.CONFIGURE, Computer.EXTENDED_READ, Jenkins.READ)
                .everywhere()
                .to(CONFIGURATOR);
        j.jenkins.setAuthorizationStrategy(mas);

        Computer computer = j.createSlave().toComputer();

        JenkinsRule.WebClient wc = j.createWebClient();
        wc.login(CONFIGURATOR);
        WebRequest req = new WebRequest(wc.createCrumbedUrl(String.format("%s/config.xml", computer.getUrl())), HttpMethod.POST);
        req.setAdditionalHeader("Content-Type", "application/xml");
        req.setRequestBody(VALID_XML_BAD_FIELD_USER_XML);

        FailingHttpStatusCodeException e = assertThrows(FailingHttpStatusCodeException.class, () -> wc.getPage(req));
        // This really shouldn't return 500, but that's what it does now.
        assertThat(e.getStatusCode(), equalTo(500));

        OldDataMonitor odm = ExtensionList.lookupSingleton(OldDataMonitor.class);
        Map<Saveable, OldDataMonitor.VersionRange> data = odm.getData();

        assertThat(data.size(), equalTo(0));

        odm.doDiscard();

        User.AllUsers.scanAll();
        boolean createUser = false;
        User badUser = User.getById("foo", createUser);

        assertNull(badUser, "Should not have created user.");
    }

    private static final String VALID_XML_BAD_FIELD_USER_XML =
            """
                    <hudson.model.User>
                      <id>foo</id>
                      <fullName>Foo User</fullName>
                      <badField/>
                    </hudson.model.User>
                    """;

    @Test
    void testTerminatedNodeStatusPageDoesNotShowTrace() throws Exception {
        DumbSlave agent = j.createOnlineSlave();
        FreeStyleProject p = j.createFreeStyleProject();
        p.setAssignedNode(agent);

        FreeStyleBuild b = ExecutorTest.startBlockingBuild(p);

        String message = "It went away";
        b.getBuiltOn().toComputer().disconnect(
                new OfflineCause.ChannelTermination(new RuntimeException(message))
        );

        WebClient wc = j.createWebClient();
        Page page = wc.getPage(wc.createCrumbedUrl(agent.toComputer().getUrl()));
        String content = page.getWebResponse().getContentAsString();
        assertThat(content, not(containsString(message)));

        j.assertBuildStatus(Result.FAILURE, j.waitForCompletion(b));
    }

    @Test
    void testTerminatedNodeAjaxExecutorsDoesNotShowTrace() throws Exception {
        DumbSlave agent = j.createOnlineSlave();
        FreeStyleProject p = j.createFreeStyleProject();
        p.setAssignedNode(agent);

        FreeStyleBuild b = ExecutorTest.startBlockingBuild(p);

        String message = "It went away";
        b.getBuiltOn().toComputer().disconnect(
                new OfflineCause.ChannelTermination(new RuntimeException(message))
        );

        WebClient wc = j.createWebClient().withJavaScriptEnabled(false);
        Page page = wc.getPage(wc.createCrumbedUrl(HasWidgetHelper.getWidget(agent.toComputer(), ExecutorsWidget.class).orElseThrow().getUrl() + "ajax"));
        String content = page.getWebResponse().getContentAsString();
        assertThat(content, not(containsString(message)));

        j.assertBuildStatus(Result.FAILURE, j.waitForCompletion(b));
    }

    @Test
    void computersCollected() throws Exception {
        assumeFalse(Functions.isWindows(), "Seems to crash the test JVM at least in CI");
        DumbSlave agent = j.createOnlineSlave();
        FreeStyleProject p = j.createFreeStyleProject();
        p.setAssignedNode(agent);
        j.buildAndAssertSuccess(p);
        Computer computer = agent.toComputer();
        WeakReference<Computer> computerRef = new WeakReference<>(computer);
        WeakReference<Channel> channelRef = new WeakReference<>((Channel) computer.getChannel());
        computer.disconnect(null);
        computer = null;
        j.jenkins.removeNode(agent);
        agent = null;
        MemoryAssert.assertGC(computerRef, true);
        MemoryAssert.assertGC(channelRef, true);
    }

    @Test
    public void isConnectedTest() throws Exception {
        var agent = j.createSlave();
        var computer = agent.toComputer();

        // Verify initial state: computer is not connected
        assertThat(computer.isOnline(), is(false));
        assertThat(computer.isConnected(), is(false));

        // Connect the computer
        computer.connect(false);
        await("computer should be online after connect").atMost(Duration.ofSeconds(30)).until(computer::isOnline, is(true));
        assertThat(computer.isConnected(), is(true));
        assertThat(computer.isOffline(), is(false));

        // Mark computer temporary offline
        computer.doToggleOffline(null);
        assertThat("temporary offline agent is still connected", computer.isConnected(), is(true));
        assertThat("temporary offline agent is not available for scheduling", computer.isOnline(), is(false));
        assertThat(computer.isOffline(), is(true));

        // Bring it back online
        computer.doToggleOffline(null);
        assertThat(computer.isOnline(), is(true));
        assertThat(computer.isConnected(), is(true)); // channel is still there.

        // Disconnect the computer
        computer.disconnect(new OfflineCause.UserCause(null, null));
        // wait for the slave process to be killed
        await("disconnected agent is not available for scheduling").until(computer::isOnline, is(false));
        assertThat(computer.isConnected(), is(false));
        assertThat(computer.isOffline(), is(true));
    }

    @Test
    void searchScopeSuggestsAgentTabs() throws Exception {
        j.createSlave("my agent", null, null);
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        User.getById("alice", true).addProperty(new UserExperimentalFlagsProperty(Map.of("new-agent-page.flag", "true")));
        WebClient wc = j.createWebClient().login("alice");

        assertTrue(scopedSearch(j.createWebClient(), "").isEmpty());

        JSONArray all = scopedSearch(wc, "");
        assertThat(names(all), hasItems("Overview", "Log"));
        assertEquals("/manage/computer/my%20agent/", findByName(all, "Overview").getString("url"));

        String url = findByName(scopedSearch(wc, "log"), "Log").getString("url");
        assertEquals("/manage/computer/my%20agent/log", url);
        j.assertGoodStatus(wc.goTo(url.substring(1)));
    }

    private static JSONArray scopedSearch(WebClient wc, String query) throws Exception {
        return wc.getJSON("computer/my%20agent/search/suggest?scoped=true&query=" + query).getJSONObject().getJSONArray("suggestions");
    }

    private static List<String> names(JSONArray suggestions) {
        return suggestions.stream().map(o -> ((JSONObject) o).getString("name")).toList();
    }

    private static JSONObject findByName(JSONArray suggestions, String name) {
        return suggestions.stream().map(JSONObject.class::cast).filter(o -> name.equals(o.getString("name"))).findFirst().orElseThrow();
    }
}
