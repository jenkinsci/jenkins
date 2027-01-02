/*
 * The MIT License
 *
 * Copyright (c) 2026, Jenkins project contributors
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

package jenkins.model.queue;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.AbstractProject;
import hudson.model.BuildListener;
import hudson.model.ComputerSet;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Item;
import hudson.model.Label;
import hudson.model.ParametersAction;
import hudson.model.ParametersDefinitionProperty;
import hudson.model.Queue;
import hudson.model.RunParameterValue;
import hudson.model.StringParameterDefinition;
import hudson.model.queue.SubTask;
import hudson.model.queue.SubTaskContributor;
import hudson.slaves.DumbSlave;
import hudson.slaves.OfflineCause;
import hudson.slaves.SlaveComputer;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import jenkins.model.IComputer;
import jenkins.model.Jenkins;
import net.sf.json.JSONArray;
import net.sf.json.JSONObject;
import org.htmlunit.HttpMethod;
import org.htmlunit.Page;
import org.htmlunit.WebRequest;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class QueueOverviewTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
        // Read the queue on every request, so a test sees the change it just made
        QueueOverview.REFRESH_MILLIS = 0;
        QueueOverview.reset();
        Blocking.reset();
    }

    @AfterEach
    void tearDown() throws Exception {
        QueueOverview.REFRESH_MILLIS = 1000;
        QueueOverview.MAX_QUEUE_ITEMS = 1000;
        QueueOverview.reset();
        Blocking.release();
        // Builds still running would write to JENKINS_HOME while it is deleted
        j.jenkins.getQueue().clear();
        j.waitUntilNoActivity();
    }

    @Test
    void nodesPageLinksToTheQueuePage() throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            HtmlPage nodes = wc.goTo("computer/");
            assertThat(nodes.getElementById("button-build-queue"), notNullValue());

            HtmlPage queue = wc.goTo("computer/queue/");
            assertThat(queue.getElementById("queue-overview"), notNullValue());
            assertThat(queue.getTitleText(), containsString("Build Queue"));

            // The script loads the data from the URL the page gives it
            String dataUrl = queue.getElementById("queue-overview").getAttribute("data-url");
            assertEquals(j.contextPath + "/computer/queue/data", dataUrl);
            JSONObject data = wc.getJSON(dataUrl.substring(j.contextPath.length() + 1)).getJSONObject();
            assertThat(data.getJSONArray("agents").size(), is(1));

            // and the queue's own URL leads to the page
            HtmlPage redirected = wc.goTo("queue/");
            assertThat(redirected.getUrl().toString(), containsString("/computer/queue/"));
        }
    }

    @Test
    void itemWaitingForALabelWithoutAgentsIsStuckAndExplained() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("needs-gpu");
        p.setAssignedLabel(Label.get("gpu"));
        p.scheduleBuild2(0);
        waitForBuildable(p);

        JSONObject data = data(null);
        JSONObject item = only(data.getJSONArray("queue"));
        assertEquals("needs-gpu", item.getString("name"));
        assertEquals("job/needs-gpu/", item.getString("url"));
        assertEquals("buildable", item.getString("state"));
        assertEquals("gpu", item.getString("label"));
        assertTrue(item.getBoolean("stuck"), "no agent has the label, so it can't be built");
        assertThat(item.getString("why"), containsString("gpu"));
        assertTrue(item.getBoolean("cancellable"));

        JSONObject label = only(data.getJSONArray("labels"));
        assertEquals("gpu", label.getString("name"));
        assertEquals(1, label.getInt("queued"));
        assertEquals(1, label.getInt("stuck"));
        assertEquals(0, label.getInt("nodes"));

        JSONObject summary = data.getJSONObject("summary");
        assertEquals(1, summary.getInt("queued"));
        assertEquals(1, summary.getInt("stuck"));
        assertEquals(1, summary.getInt("buildable"));
    }

    @Test
    void atomAndExpressionWithTheSameNameAreListedSeparately() throws Exception {
        FreeStyleProject atom = j.createFreeStyleProject("atom");
        atom.setAssignedLabel(Label.get("\"a&&b\""));
        FreeStyleProject expression = j.createFreeStyleProject("expression");
        expression.setAssignedLabel(Label.get("a&&b"));
        for (FreeStyleProject p : List.of(atom, expression)) {
            p.scheduleBuild2(0);
            waitForBuildable(p);
        }

        JSONArray labels = data(null).getJSONArray("labels");
        List<String> found = new ArrayList<>();
        for (int i = 0; i < labels.size(); i++) {
            JSONObject label = labels.getJSONObject(i);
            found.add(label.getString("name") + " " + label.getInt("queued") + " " + label.getString("url"));
        }
        assertThat(found, containsInAnyOrder("a&&b 1 label/%22a&&b%22/", "a&&b 1 label/a&&b/"));
    }

    @Test
    void itemInItsQuietPeriodSendsWhenItEnds() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("quiet");
        long before = System.currentTimeMillis();
        p.scheduleBuild2(3600);

        JSONObject item = only(data(null).getJSONArray("queue"));
        assertEquals("waiting", item.getString("state"));
        long until = item.getLong("quietUntil");
        assertTrue(until >= before + TimeUnit.MINUTES.toMillis(59), "quiet period ends in about an hour");
        // The countdown is rendered in the browser, so the data doesn't change every second
        assertFalse(item.has("why"));
    }

    @Test
    void runningAndBlockedBuildsAreShown() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("slow");
        p.getBuildersList().add(new Blocking());
        p.setConcurrentBuild(false);
        FreeStyleBuild running = p.scheduleBuild2(0).waitForStart();
        Blocking.awaitStarted();
        p.scheduleBuild2(0);
        waitFor(() -> Jenkins.get().getQueue().getItem(p) instanceof Queue.BlockedItem);

        JSONObject data = data(null);
        JSONObject item = only(data.getJSONArray("queue"));
        assertEquals("blocked", item.getString("state"));
        assertEquals(1, data.getJSONObject("summary").getInt("blocked"));

        JSONObject run = runningOn(data, "");
        assertEquals("slow", run.getString("task"));
        assertEquals("job/slow/", run.getString("taskUrl"));
        assertEquals("#1", run.getString("build"));
        assertEquals(running.getUrl(), run.getString("buildUrl"));
        assertTrue(run.getLong("startedAt") <= System.currentTimeMillis());
        assertThat(run.getString("stopUrl"), containsString("stopBuild?runExtId="));

        // The stop button posts to the URL it was given
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            // It redirects to the page it was posted from, which there isn't
            wc.getOptions().setThrowExceptionOnFailingStatusCode(false);
            wc.getPage(wc.addCrumb(new WebRequest(new URI(j.getURL() + run.getString("stopUrl")).toURL(), HttpMethod.POST)));
        }
        j.assertBuildStatus(hudson.model.Result.ABORTED, j.waitForCompletion(running));
    }

    @Test
    void aViewerOnlySeesWhatTheyMayRead() throws Exception {
        FreeStyleProject secret = j.createFreeStyleProject("secret");
        secret.getBuildersList().add(new Blocking());
        FreeStyleProject open = j.createFreeStyleProject("open");
        open.setAssignedLabel(Label.get("nowhere"));
        secret.scheduleBuild2(0).waitForStart();
        Blocking.awaitStarted();
        FreeStyleProject secretQueued = j.createFreeStyleProject("secret-queued");
        secretQueued.setAssignedLabel(Label.get("nowhere"));
        secretQueued.scheduleBuild2(0);
        open.scheduleBuild2(0);
        waitForBuildable(open);
        waitForBuildable(secretQueued);

        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.ADMINISTER).everywhere().to("admin")
                .grant(Jenkins.READ).everywhere().to("viewer")
                .grant(Item.READ).onItems(open).to("viewer"));

        JSONObject data = dataAs("viewer", null);
        JSONArray queue = data.getJSONArray("queue");
        JSONObject item = only(queue);
        assertEquals("open", item.getString("name"));
        assertFalse(item.has("cancellable"), "the viewer may not cancel it");
        assertEquals(1, data.getJSONObject("summary").getInt("queued"));
        // The label's count leaves out the job the viewer can't see
        JSONObject label = only(data.getJSONArray("labels"));
        assertEquals("nowhere", label.getString("name"));
        assertEquals(1, label.getInt("queued"));

        JSONObject run = runningOn(data, "");
        assertTrue(run.getBoolean("hidden"));
        assertFalse(run.has("task"));
        assertFalse(run.has("stopUrl"));

        JSONObject asAdmin = dataAs("admin", null);
        assertEquals(2, asAdmin.getJSONArray("queue").size());
        assertEquals(2, only(asAdmin.getJSONArray("labels")).getInt("queued"));
        assertEquals("secret", runningOn(asAdmin, "").getString("task"));

        // Within one read of the queue, each viewer still gets their own response
        QueueOverview.REFRESH_MILLIS = 60_000;
        QueueOverview.reset();
        assertEquals(2, dataAs("admin", null).getJSONArray("queue").size());
        assertEquals(1, dataAs("viewer", null).getJSONArray("queue").size());
        assertEquals(2, dataAs("admin", null).getJSONArray("queue").size());
    }

    @Test
    void parametersAreDescribedAsTheViewerMaySeeThem() throws Exception {
        FreeStyleProject source = j.createFreeStyleProject("source");
        FreeStyleBuild build = j.buildAndAssertSuccess(source);
        build.setDisplayName("Project Falcon");
        FreeStyleProject consumer = j.createFreeStyleProject("consumer");
        consumer.addProperty(new ParametersDefinitionProperty(new StringParameterDefinition("SOURCE", "")));
        consumer.setAssignedLabel(Label.get("nowhere"));
        consumer.scheduleBuild2(0, new ParametersAction(new RunParameterValue("SOURCE", build.getExternalizableId())));
        waitForBuildable(consumer);

        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.ADMINISTER).everywhere().to("admin")
                .grant(Jenkins.READ).everywhere().to("viewer")
                .grant(Item.READ).onItems(consumer).to("viewer"));

        // The viewer can't read the build the parameter names, so they don't see its name, or find the item by it
        assertThat(only(dataAs("viewer", null).getJSONArray("queue")).getString("params"), is("SOURCE=source #1"));
        assertThat(dataAs("viewer", "falcon").getJSONArray("queue"), empty());
        assertThat(only(dataAs("admin", null).getJSONArray("queue")).getString("params"),
                containsString("Project Falcon"));
        assertThat(names(dataAs("admin", "falcon").getJSONArray("queue")), is(List.of("consumer")));
    }

    @Test
    void aSubtaskOfAJobTheViewerCantReadIsHidden() throws Exception {
        FreeStyleProject secret = j.createFreeStyleProject("secret");
        secret.scheduleBuild2(0);
        SubTaskBlocker.STARTED.acquire();
        try {
            j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
            j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                    .grant(Jenkins.ADMINISTER).everywhere().to("admin")
                    .grant(Jenkins.READ).everywhere().to("viewer"));

            assertThat(dataAs("viewer", null).toString(), not(containsString("secret")));
            assertThat(dataAs("viewer", "secret").getJSONArray("agents"), empty());
            assertThat(dataAs("admin", null).toString(), containsString("Helper of secret"));
        } finally {
            SubTaskBlocker.RELEASE.release();
        }
        j.waitUntilNoActivity();
    }

    /** Adds a subtask to each job that runs until the test lets it finish, as plugins can. */
    @TestExtension("aSubtaskOfAJobTheViewerCantReadIsHidden")
    public static final class SubTaskBlocker extends SubTaskContributor {
        static final Semaphore STARTED = new Semaphore(0);
        static final Semaphore RELEASE = new Semaphore(0);

        @Override
        public Collection<? extends SubTask> forProject(AbstractProject<?, ?> p) {
            return List.of(new SubTask() {
                private final SubTask self = this;

                @Override
                public Queue.Executable createExecutable() {
                    return new Queue.Executable() {
                        @Override
                        public SubTask getParent() {
                            return self;
                        }

                        @Override
                        public void run() {
                            STARTED.release();
                            try {
                                RELEASE.acquire();
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                        }

                        @Override
                        public long getEstimatedDuration() {
                            return 1000;
                        }
                    };
                }

                @Override
                public Queue.Task getOwnerTask() {
                    return p;
                }

                @Override
                public String getDisplayName() {
                    return "Helper of " + p.getDisplayName();
                }
            });
        }
    }

    @Test
    void agentsAreThoseTheNodesPageListsForTheViewer() throws Exception {
        j.createSlave("shared", null, null);
        j.createSlave("private", null, null);
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.ADMINISTER).everywhere().to("admin")
                .grant(Jenkins.READ).everywhere().to("viewer"));

        assertThat(agentNames(dataAs("viewer", null)), is(List.of("", "shared")));
        assertThat(agentNames(dataAs("admin", null)), is(List.of("", "private", "shared")));
    }

    /** Hides the agent named private from everyone but admin, as a plugin could. */
    @TestExtension("agentsAreThoseTheNodesPageListsForTheViewer")
    public static final class HidingComputerSource implements ComputerSet.ComputerSource {
        @Override
        public Collection<? extends IComputer> get() {
            boolean admin = Jenkins.get().hasPermission(Jenkins.ADMINISTER);
            return Jenkins.get().getComputersCollection().stream()
                    .filter(c -> admin || !c.getName().equals("private"))
                    .toList();
        }
    }

    @Test
    void searchMatchesJobsLabelsReasonsAndAgents() throws Exception {
        DumbSlave agent = j.createSlave("linux-1", "linux docker", null);
        j.waitOnline(agent);
        agent.toComputer().setTemporaryOfflineCause(new OfflineCause.UserCause(null, "disk full, < 5% & falling"));
        FreeStyleProject a = j.createFreeStyleProject("frontend-build");
        a.setAssignedLabel(Label.get("linux"));
        FreeStyleProject b = j.createFreeStyleProject("backend-build");
        b.setAssignedLabel(Label.get("windows"));
        a.scheduleBuild2(0);
        b.scheduleBuild2(0);
        waitForBuildable(a);
        waitForBuildable(b);

        assertThat(names(data("frontend").getJSONArray("queue")), is(List.of("frontend-build")));
        assertThat(names(data("windows").getJSONArray("queue")), is(List.of("backend-build")));
        assertThat(names(data("build windows").getJSONArray("queue")), is(List.of("backend-build")));
        // Words are split on any space, as the page splits them
        assertThat(names(data("build\u00A0windows").getJSONArray("queue")), is(List.of("backend-build")));
        assertThat(names(data("nothing-like-this").getJSONArray("queue")), empty());

        JSONArray agents = data("disk full").getJSONArray("agents");
        JSONObject linux = only(agents);
        assertEquals("linux-1", linux.getString("name"));
        assertEquals("offline", linux.getString("state"));
        // The reason is text, though offline causes give it as HTML
        assertThat(linux.getString("offlineReason"), containsString("disk full, < 5% & falling"));
        assertThat(names(data("< 5%").getJSONArray("agents")), is(List.of("linux-1")));
        assertThat(linux.getJSONArray("labels"), hasItem("docker"));
    }

    @Test
    void aLongQueueIsCutShortButCountedInFull() throws Exception {
        QueueOverview.MAX_QUEUE_ITEMS = 2;
        for (int i = 0; i < 5; i++) {
            FreeStyleProject p = j.createFreeStyleProject("p" + i);
            p.setAssignedLabel(Label.get("nowhere"));
            p.scheduleBuild2(0);
        }
        waitFor(() -> Jenkins.get().getQueue().getBuildableItems().size() == 5);

        JSONObject data = data(null);
        assertEquals(2, data.getJSONArray("queue").size());
        assertEquals(5, data.getJSONObject("summary").getInt("queued"));
        // A search is applied before the queue is cut short
        assertThat(names(data("p4").getJSONArray("queue")), is(List.of("p4")));
        // and says how many matched, so the page can tell when the matches are cut short too
        JSONObject searched = data("p");
        assertEquals(2, searched.getJSONArray("queue").size());
        assertEquals(5, searched.getJSONObject("summary").getInt("matched"));
        // The page's state filters are applied before the queue is cut short too
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            JSONObject blocked = wc.getJSON("computer/queue/data?queue=blocked").getJSONObject();
            assertThat(blocked.getJSONArray("queue"), empty());
            assertEquals(0, blocked.getJSONObject("summary").getInt("matched"));
            JSONObject waiting = wc.getJSON("computer/queue/data?queue=buildable&q=p4").getJSONObject();
            assertThat(names(waiting.getJSONArray("queue")), is(List.of("p4")));
        }
    }

    @Test
    void executorsOfAnAgentTakenOfflineDuringABuildStillCount() throws Exception {
        DumbSlave agent = j.createSlave("closing", null, null);
        j.waitOnline(agent);
        FreeStyleProject p = j.createFreeStyleProject("long");
        p.setAssignedNode(agent);
        p.getBuildersList().add(new Blocking());
        p.scheduleBuild2(0).waitForStart();
        Blocking.awaitStarted();
        agent.toComputer().setTemporaryOfflineCause(new OfflineCause.UserCause(null, "draining"));

        JSONObject data = data(null);
        JSONObject summary = data.getJSONObject("summary");
        // Still connected and finishing its build, so its executor counts
        assertEquals(3, summary.getInt("executors"));
        assertEquals(1, summary.getInt("busy"));
        assertEquals(1, summary.getInt("offline"));
        assertEquals("long", runningOn(data, "closing").getString("task"));
    }

    @Test
    void executorsOfAnAgentNotAcceptingTasksStillCount() throws Exception {
        DumbSlave agent = j.createSlave("draining", null, null);
        j.waitOnline(agent);
        FreeStyleProject p = j.createFreeStyleProject("long");
        p.setAssignedNode(agent);
        p.getBuildersList().add(new Blocking());
        p.scheduleBuild2(0).waitForStart();
        Blocking.awaitStarted();
        ((SlaveComputer) agent.toComputer()).setAcceptingTasks(false);

        JSONObject summary = data(null).getJSONObject("summary");
        // Built-in node's 2 executors and the agent's 1, of which the agent's is busy
        assertEquals(3, summary.getInt("executors"));
        assertEquals(1, summary.getInt("busy"));
    }

    @Test
    void readsAreKeptForAFewLocalesAtMost() {
        for (Locale locale : Locale.getAvailableLocales()) {
            QueueOverview.snapshot(locale, System.currentTimeMillis());
        }
        assertThat(QueueOverview.cachedLocales(), lessThanOrEqualTo(QueueOverview.MAX_LOCALES));
    }

    @Test
    void unchangedDataIsNotSentAgain() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("idle");
        p.setAssignedLabel(Label.get("nowhere"));
        p.scheduleBuild2(0);
        waitForBuildable(p);

        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            Page first = wc.getPage(new WebRequest(new URI(j.getURL() + "computer/queue/data").toURL()));
            String etag = first.getWebResponse().getResponseHeaderValue("ETag");
            assertThat(etag, notNullValue());

            wc.getOptions().setThrowExceptionOnFailingStatusCode(false);
            WebRequest again = new WebRequest(new URI(j.getURL() + "computer/queue/data").toURL());
            again.setAdditionalHeader("If-None-Match", etag);
            Page second = wc.getPage(again);
            assertEquals(304, second.getWebResponse().getStatusCode());

            p.setAssignedLabel(Label.get("elsewhere"));
            Jenkins.get().getQueue().cancel(p);
            p.scheduleBuild2(0);
            waitForBuildable(p);
            Page changed = wc.getPage(again);
            assertEquals(200, changed.getWebResponse().getStatusCode());
            assertThat(changed.getWebResponse().getResponseHeaderValue("ETag"), not(etag));
        }
    }

    @Test
    void viewersShareOneReadOfTheQueue() {
        QueueOverview.REFRESH_MILLIS = 60_000;
        QueueOverview.Snapshot first = QueueOverview.snapshot(Locale.ENGLISH, System.currentTimeMillis());
        QueueOverview.Snapshot second = QueueOverview.snapshot(Locale.ENGLISH, System.currentTimeMillis());
        assertThat(second, sameInstance(first));
        // another read, though it may equal the first when both are in the same millisecond
        QueueOverview.Snapshot german = QueueOverview.snapshot(Locale.GERMAN, System.currentTimeMillis());
        assertThat(german, not(sameInstance(first)));
    }

    @Test
    void anonymousWithoutReadCannotSeeTheData() throws Exception {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy());
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            wc.getOptions().setThrowExceptionOnFailingStatusCode(false);
            Page page = wc.getPage(new WebRequest(new URI(j.getURL() + "computer/queue/data").toURL()));
            assertThat(page.getWebResponse().getContentAsString(), not(containsString("\"queue\"")));
        }
    }

    // ---------------------------------------------------------------------------------------------------------

    private JSONObject data(String q) throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            return fetch(wc, q);
        }
    }

    private JSONObject dataAs(String user, String q) throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().login(user)) {
            return fetch(wc, q);
        }
    }

    private JSONObject fetch(JenkinsRule.WebClient wc, String q) throws Exception {
        String path = "computer/queue/data" + (q == null ? "" : "?q=" + java.net.URLEncoder.encode(q, java.nio.charset.StandardCharsets.UTF_8));
        return wc.getJSON(path).getJSONObject();
    }

    private static JSONObject runningOn(JSONObject data, String agentName) {
        for (Object o : data.getJSONArray("agents")) {
            JSONObject agent = (JSONObject) o;
            if (agent.getString("name").equals(agentName)) {
                return only(agent.getJSONArray("running"));
            }
        }
        throw new AssertionError("no agent " + agentName + " in " + data);
    }

    private static JSONObject only(JSONArray array) {
        assertEquals(1, array.size(), array::toString);
        return array.getJSONObject(0);
    }

    private static List<String> agentNames(JSONObject data) {
        List<String> names = new ArrayList<>();
        for (Object o : data.getJSONArray("agents")) {
            names.add(((JSONObject) o).getString("name"));
        }
        return names;
    }

    private static List<String> names(JSONArray queue) {
        List<String> names = new ArrayList<>();
        for (Object o : queue) {
            names.add(((JSONObject) o).getString("name"));
        }
        return names;
    }

    private static void waitForBuildable(FreeStyleProject p) throws InterruptedException {
        waitFor(() -> Jenkins.get().getQueue().getItem(p) instanceof Queue.BuildableItem);
    }

    private static void waitFor(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 30_000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("timed out");
            }
            Jenkins.get().getQueue().maintain();
            Thread.sleep(50);
        }
    }

    /** A build step that runs until the test ends or the build is stopped. */
    private static final class Blocking extends TestBuilder {
        private static final Object LOCK = new Object();
        private static boolean started;
        private static boolean released;

        @Override
        public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener) throws InterruptedException {
            synchronized (LOCK) {
                started = true;
                LOCK.notifyAll();
                while (!released) {
                    LOCK.wait();
                }
            }
            return true;
        }

        static void awaitStarted() throws InterruptedException {
            synchronized (LOCK) {
                long deadline = System.currentTimeMillis() + 30_000;
                while (!started && System.currentTimeMillis() < deadline) {
                    LOCK.wait(1000);
                }
                assertTrue(started, "build started");
            }
        }

        static void reset() {
            synchronized (LOCK) {
                released = false;
                started = false;
            }
        }

        static void release() {
            synchronized (LOCK) {
                released = true;
                started = false;
                LOCK.notifyAll();
            }
        }
    }
}
