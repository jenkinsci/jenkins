/*
 * The MIT License
 *
 * Copyright (c) 2004-2009, Sun Microsystems, Inc., Kohsuke Kawaguchi
 * Copyright (c) 2015 Christopher Simons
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
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.ExtensionList;
import hudson.Functions;
import hudson.model.queue.QueueTaskFuture;
import hudson.slaves.RetentionStrategy;
import hudson.util.TextFile;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.MessageFormat;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import jenkins.model.Jenkins;
import jenkins.model.ProjectNamingStrategy;
import jenkins.model.Tab;
import jenkins.model.TransientActionFactory;
import org.hamcrest.Matchers;
import org.htmlunit.HttpMethod;
import org.htmlunit.Page;
import org.htmlunit.TextPage;
import org.htmlunit.WebAssert;
import org.htmlunit.WebRequest;
import org.htmlunit.WebResponse;
import org.htmlunit.html.HtmlForm;
import org.htmlunit.html.HtmlPage;
import org.htmlunit.util.NameValuePair;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.jvnet.hudson.test.FailureBuilder;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.JenkinsRule.WebClient;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.RunLoadCounter;
import org.jvnet.hudson.test.SleepBuilder;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.jvnet.hudson.test.recipes.LocalData;

/**
 * @author Kohsuke Kawaguchi
 */
@WithJenkins
class JobTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    @SuppressWarnings("unchecked")
    @Test
    void jobPropertySummaryIsShownInMainPage() throws Exception {
        AbstractProject project = j.createFreeStyleProject();
        project.addProperty(new JobPropertyImpl("NeedleInPage"));

        HtmlPage page = j.createWebClient().getPage(project);
        WebAssert.assertTextPresent(page, "NeedleInPage");
    }

    @Test
    void buildNumberSynchronization() throws Exception {
        AbstractProject project = j.createFreeStyleProject();
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch stopLatch = new CountDownLatch(2);
        BuildNumberSyncTester test1 = new BuildNumberSyncTester(project, startLatch, stopLatch, true);
        BuildNumberSyncTester test2 = new BuildNumberSyncTester(project, startLatch, stopLatch, false);
        new Thread(test1).start();
        new Thread(test2).start();

        startLatch.countDown();
        stopLatch.await();

        assertTrue(test2.passed, test1.message);
        assertTrue(test2.passed, test2.message);
    }

    @Test
    void updateNextBuildNumberDoesNotRewindOntoAssignedNumber() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        // Models a build that holds its number but is not yet visible to getLastBuild().
        int assigned = p.assignBuildNumber();
        assertEquals(assigned + 1, p.getNextBuildNumber());

        p.updateNextBuildNumber(assigned);
        assertEquals(assigned + 1, p.getNextBuildNumber());
        assertEquals(String.valueOf(assigned + 1), p.getNextBuildNumberFile().readTrim());

        p.updateNextBuildNumber(assigned + 5);
        assertEquals(assigned + 5, p.getNextBuildNumber());
    }

    @Test
    void renameWaitsForInFlightBuildNumberAssignment() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("before");
        BlockingBuildNumberAssigner assigner = ExtensionList.lookupSingleton(BlockingBuildNumberAssigner.class);
        AtomicReference<Integer> assigned = new AtomicReference<>();
        Thread assigning = new Thread(() -> {
            try {
                assigned.set(p.assignBuildNumber());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, "assigning");
        Thread renaming = new Thread(() -> {
            try {
                p.renameTo("after");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, "renaming");
        assigning.setDaemon(true);
        renaming.setDaemon(true);
        try {
            assigning.start();
            assertTrue(assigner.entered.await(30, TimeUnit.SECONDS), "assigner was not called");
            renaming.start();
            // The rename must wait for the assignment (which holds the build-number lock) rather than move the
            // root directory while the next build number may still be written into it.
            await().atMost(30, TimeUnit.SECONDS).until(() -> {
                var info = ManagementFactory.getThreadMXBean().getThreadInfo(renaming.threadId());
                return info != null && info.getLockOwnerId() == assigning.threadId();
            });
            assertEquals("before", p.getName());
        } finally {
            assigner.release.countDown();
        }
        assigning.join(30_000);
        renaming.join(30_000);
        assertEquals("after", p.getName());
        assertEquals(String.valueOf(assigned.get() + 1), p.getNextBuildNumberFile().readTrim());
    }

    /**
     * Reproduces the lock-ordering deadlock this change exists to prevent, using the real
     * {@link Job#DefaultBuildNumberAssigner} rather than a test double: one thread holds the
     * project's own monitor and then needs {@link Queue#lock} (modeling any code that acquires
     * the monitor first, the same shape {@code QueueTest}'s own disabling-deadlock test uses by
     * hand rather than going through a specific caller), while another holds {@link Queue#lock}
     * (as {@link Executor#run} does via {@link Queue#callWithLock}) and calls
     * {@link AbstractProject#newBuild} -- which, before this change, was {@code synchronized} and
     * internally assigned the build number under the project's monitor too. Fails via the JVM's
     * own deadlock detection ({@code ThreadMXBean#findDeadlockedThreads}) on timeout; passes once
     * neither {@code newBuild} nor build-number assignment needs the project's monitor.
     */
    @Test
    @Timeout(10)
    void buildNumberAssignmentDoesNotDeadlockWithConcurrentMonitorHolder() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();

        CountDownLatch monitorHeld = new CountDownLatch(1);
        CountDownLatch queueLockHeld = new CountDownLatch(1);
        AtomicReference<Boolean> monitorHolderAcquiredQueueLock = new AtomicReference<>();
        AtomicReference<Throwable> monitorHolderError = new AtomicReference<>();

        Thread monitorHolder = new Thread(() -> {
            synchronized (p) {
                monitorHeld.countDown();
                try {
                    queueLockHeld.await();
                    // Bounded, not Queue#runWithLock: on an actual regression this lets the thread
                    // give up and release the project monitor rather than block forever holding
                    // Queue#lock on a daemon thread nothing else interrupts -- which would otherwise
                    // make Jenkins' own teardown (e.g. Queue#save, which also needs Queue#lock) hang
                    // instead of this test reporting a clean failure.
                    monitorHolderAcquiredQueueLock.set(Queue.tryWithLock(() -> { }, Duration.ofSeconds(3)));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (Throwable t) {
                    monitorHolderError.set(t);
                }
            }
        }, "simulated monitor-holder for " + p.getName());

        AtomicReference<FreeStyleBuild> createdBuild = new AtomicReference<>();
        AtomicReference<Throwable> buildCreatorError = new AtomicReference<>();
        Thread buildCreator = new Thread(() ->
            Queue.callWithLock(() -> { // what Executor#run does to grab Queue#lock
                queueLockHeld.countDown();
                try {
                    monitorHeld.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
                try {
                    createdBuild.set(p.newBuild());
                } catch (Throwable t) {
                    buildCreatorError.set(t);
                }
                return null;
            }), "simulated Executor building " + p.getName());

        buildCreator.setDaemon(true);
        monitorHolder.setDaemon(true);

        buildCreator.start();
        monitorHolder.start();

        monitorHolder.join(4000);
        buildCreator.join(4000);

        if (monitorHolder.isAlive() || buildCreator.isAlive()) {
            long[] deadlocked = ManagementFactory.getThreadMXBean().findDeadlockedThreads();
            String message = "build-number assignment deadlocked against a concurrent monitor holder "
                    + "(Queue#lock and the project monitor acquired in opposite order); "
                    + "JVM-reported deadlocked thread ids: " + Arrays.toString(deadlocked);
            System.err.println(message);
            fail(message);
        }

        // A thrown exception on either worker thread terminates it quietly (daemon threads don't
        // surface uncaught exceptions to the test) -- without these checks, newBuild() failing for
        // an unrelated reason would make both threads exit and this test pass without ever having
        // proven the two sides don't deadlock.
        if (buildCreatorError.get() != null) {
            throw new AssertionError("Build creation failed", buildCreatorError.get());
        }
        if (monitorHolderError.get() != null) {
            throw new AssertionError("Monitor holder failed", monitorHolderError.get());
        }
        assertNotNull(createdBuild.get(), "Build should have been created.");
        assertEquals(Boolean.TRUE, monitorHolderAcquiredQueueLock.get(),
                "Monitor holder should have acquired Queue#lock within the bounded wait.");
    }

    @Test
    void renameRefusedWhileBuildIsBeingCreated() throws Exception {
        PausingProject p = j.createProject(PausingProject.class, "before");
        PausingBuild.entered = new CountDownLatch(1);
        PausingBuild.release = new CountDownLatch(1);
        AtomicReference<Throwable> creationError = new AtomicReference<>();
        Thread creating = new Thread(() -> {
            try {
                p.newBuild();
            } catch (Throwable t) {
                creationError.set(t);
            }
        }, "creating");
        creating.setDaemon(true);
        try {
            creating.start();
            // The build has its number (the build-number lock is free again) but is still inside newBuild().
            assertTrue(PausingBuild.entered.await(30, TimeUnit.SECONDS), "build constructor was not reached");
            Failure failure = assertThrows(Failure.class, () -> p.renameTo("after"));
            assertEquals(Messages.Job_NoRenameWhileBuilding(), failure.getMessage());
            assertEquals("before", p.getName());
            PausingBuild.release.countDown();
            creating.join(30_000);
            assertNull(creationError.get());
            p.renameTo("after");
            assertEquals("after", p.getName());

            // A failed creation must not leave the job permanently unrenamable.
            PausingBuild.failNext = true;
            assertThrows(IOException.class, p::newBuild);
            p.renameTo("again");
            assertEquals("again", p.getName());
        } finally {
            PausingBuild.release.countDown();
            PausingBuild.entered = null;
            PausingBuild.release = null;
            PausingBuild.failNext = false;
        }
    }

    public static class PausingBuild extends Build<PausingProject, PausingBuild> {
        static volatile CountDownLatch entered;
        static volatile CountDownLatch release;
        static volatile boolean failNext;

        @SuppressWarnings("checkstyle:redundantmodifier")
        public PausingBuild(PausingProject job) throws IOException {
            super(job);
            if (failNext) {
                failNext = false;
                throw new IOException("simulated build creation failure");
            }
            CountDownLatch e = entered;
            CountDownLatch r = release;
            if (e != null && r != null) {
                e.countDown();
                try {
                    r.await();
                } catch (InterruptedException x) {
                    Thread.currentThread().interrupt();
                    throw new IOException(x);
                }
            }
        }
    }

    public static class PausingProject extends Project<PausingProject, PausingBuild> implements TopLevelItem {
        @SuppressWarnings("checkstyle:redundantmodifier")
        public PausingProject(ItemGroup parent, String name) {
            super(parent, name);
        }

        @Override
        protected Class<PausingBuild> getBuildClass() {
            return PausingBuild.class;
        }

        @Override
        public TopLevelItemDescriptor getDescriptor() {
            return (TopLevelItemDescriptor) Jenkins.get().getDescriptorOrDie(getClass());
        }

        @TestExtension("renameRefusedWhileBuildIsBeingCreated")
        public static class DescriptorImpl extends AbstractProjectDescriptor {
            @Override
            public PausingProject newInstance(ItemGroup parent, String name) {
                return new PausingProject(parent, name);
            }
        }
    }

    @TestExtension("renameWaitsForInFlightBuildNumberAssignment")
    public static final class BlockingBuildNumberAssigner implements Job.BuildNumberAssigner {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        @Override
        public int assignBuildNumber(Job<?, ?> job, SaveNextBuildNumber saveNextBuildNumber) throws IOException {
            entered.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
            int r = job.getNextBuildNumber();
            job.fastUpdateNextBuildNumber(r + 1);
            saveNextBuildNumber.call();
            return r;
        }
    }

    public static class BuildNumberSyncTester implements Runnable {
        private final AbstractProject p;
        private final CountDownLatch start;
        private final CountDownLatch stop;
        private final boolean assign;

        String message;
        boolean passed;

        BuildNumberSyncTester(AbstractProject p, CountDownLatch l1, CountDownLatch l2, boolean b) {
            this.p = p;
            this.start = l1;
            this.stop = l2;
            this.assign = b;
            this.message = null;
            this.passed = false;
        }

        @Override
        public void run() {
            try {
                start.await();

                for (int i = 0; i < 100; i++) {
                    int buildNumber = -1, savedBuildNumber = -1;
                    TextFile f;

                    synchronized (p) {
                        if (assign) {
                            buildNumber = p.assignBuildNumber();
                            f = p.getNextBuildNumberFile();
                            if (f == null) {
                                this.message = "Could not get build number file";
                                this.passed = false;
                                return;
                            }
                            savedBuildNumber = Integer.parseInt(f.readTrim());
                            if (buildNumber != savedBuildNumber - 1) {
                                this.message = "Build numbers don't match (" + buildNumber + ", " + (savedBuildNumber - 1) + ")";
                                this.passed = false;
                                return;
                            }
                        } else {
                            buildNumber = p.getNextBuildNumber() + 100;
                            p.updateNextBuildNumber(buildNumber);
                            f = p.getNextBuildNumberFile();
                            if (f == null) {
                                this.message = "Could not get build number file";
                                this.passed = false;
                                return;
                            }
                            savedBuildNumber = Integer.parseInt(f.readTrim());
                            if (buildNumber != savedBuildNumber) {
                                this.message = "Build numbers don't match (" + buildNumber + ", " + savedBuildNumber + ")";
                                this.passed = false;
                                return;
                            }
                        }
                    }
                }

                this.passed = true;
            }
            catch (InterruptedException e) { }
            catch (IOException e) {
                throw new AssertionError("Failed to assign build number", e);
            }
            finally {
                stop.countDown();
            }
        }
    }

    public static class JobPropertyImpl extends JobProperty<Job<?, ?>> {
        public static DescriptorImpl DESCRIPTOR = new DescriptorImpl();
        private final String testString;

        @SuppressWarnings("checkstyle:redundantmodifier")
        public JobPropertyImpl(String testString) {
            this.testString = testString;
        }

        public String getTestString() {
            return testString;
        }

        @Override
        public JobPropertyDescriptor getDescriptor() {
            return DESCRIPTOR;
        }

        private static final class DescriptorImpl extends JobPropertyDescriptor {
            @NonNull
            @Override
            public String getDisplayName() {
                return "";
            }
        }
    }

    @Test
    void readPermission() throws Exception {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        FreeStyleProject p = j.createFreeStyleProject("testJob");
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy().
            grant(Jenkins.READ).everywhere().toEveryone().
            grant(Item.READ).onItems(p).to("joe"));
        JenkinsRule.WebClient wc = j.createWebClient();
        wc.assertFails("job/testJob/", HttpURLConnection.HTTP_NOT_FOUND);
        wc.assertFails("jobCaseInsensitive/testJob/", HttpURLConnection.HTTP_NOT_FOUND);
        wc.withBasicCredentials("joe");
        // Verify we can access both URLs:
        wc.goTo("job/testJob/");
        wc.goTo("jobCaseInsensitive/TESTJOB/");
    }

    @LocalData
    @Test
    void configDotXmlPermission() throws Exception {
        j.jenkins.setCrumbIssuer(null);
        JenkinsRule.WebClient wc = j.createWebClient();
        boolean saveEnabled = Item.EXTENDED_READ.getEnabled();
        Item.EXTENDED_READ.setEnabled(true);
        try {
            wc.assertFails("job/testJob/config.xml", HttpURLConnection.HTTP_FORBIDDEN);

            wc.setThrowExceptionOnFailingStatusCode(false);

            // Has CONFIGURE and EXTENDED_READ permission
            wc.withBasicApiToken(User.getById("alice", true));
            tryConfigDotXml(wc, HttpURLConnection.HTTP_INTERNAL_ERROR, "Both perms; should get 500");

            // Has only CONFIGURE permission (this should imply EXTENDED_READ)
            wc.withBasicApiToken(User.getById("bob", true));
            tryConfigDotXml(wc, HttpURLConnection.HTTP_INTERNAL_ERROR, "Config perm should imply EXTENDED_READ");

            // Has only EXTENDED_READ permission
            wc.withBasicApiToken(User.getById("charlie", true));
            tryConfigDotXml(wc, HttpURLConnection.HTTP_FORBIDDEN, "No permission, should get 403");
        } finally {
            Item.EXTENDED_READ.setEnabled(saveEnabled);
        }
    }

    private static void tryConfigDotXml(JenkinsRule.WebClient wc, int status, String msg) throws Exception {
        // Verify we can GET the config.xml:
        Page p = wc.goTo("job/testJob/config.xml", "application/xml");
        assertEquals(HttpURLConnection.HTTP_OK, p.getWebResponse().getStatusCode(), "Retrieving config.xml should be ok");

        // POST invalid data to /job/testJob/config.xml, so we expect 500 if we have permission, 403 if not
        WebRequest post = new WebRequest(new URL(wc.getContextPath() + "job/testJob/config.xml"), HttpMethod.POST);
        post.setRequestParameters(List.of(new NameValuePair("this_will", "fail")));
        p = wc.getPage(post);
        assertEquals(status, p.getWebResponse().getStatusCode(), msg);

        p = wc.goTo("logout");
        assertEquals(HttpURLConnection.HTTP_OK, p.getWebResponse().getStatusCode(), "To logout should be ok");
    }

    @LocalData
    @Issue("JENKINS-6371")
    @Test
    void getArtifactsUpTo() {
        // There was a bug where intermediate directories were counted,
        // so too few artifacts were returned.
        Run r = j.jenkins.getItemByFullName("testJob", Job.class).getLastCompletedBuild();
        assertEquals(3, r.getArtifacts().size());
        assertEquals(3, r.getArtifactsUpTo(3).size());
        assertEquals(2, r.getArtifactsUpTo(2).size());
        assertEquals(1, r.getArtifactsUpTo(1).size());
    }

    @Issue("JENKINS-10182")
    @Test
    void emptyDescriptionReturnsEmptyPage() throws Exception {
        // A NPE was thrown if a job had a null (empty) description.
        JenkinsRule.WebClient wc = j.createWebClient();
        FreeStyleProject project = j.createFreeStyleProject("project");
        project.setDescription("description");
        assertEquals("description", ((TextPage) wc.goTo("job/project/description", "text/plain")).getContent());
        project.setDescription(null);
        assertEquals("", ((TextPage) wc.goTo("job/project/description", "text/plain")).getContent());
    }

    @Issue("27800")
    @Test
    void setDescriptionViaPostReturnsNoContent() throws Exception {
        FreeStyleProject project = j.createFreeStyleProject("project");
        JenkinsRule.WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
        WebRequest req = new WebRequest(new URL(j.getURL(), project.getUrl() + "description"), HttpMethod.POST);
        req.setRequestParameters(List.of(new NameValuePair("description", "Updated description")));
        WebResponse response = wc.loadWebResponse(wc.addCrumb(req));
        assertEquals(HttpURLConnection.HTTP_NO_CONTENT, response.getStatusCode());
        assertEquals("", response.getContentAsString());
        assertEquals("Updated description", project.getDescription());
    }

    @Test
    void projectNamingStrategy() throws Exception {
        j.jenkins.setProjectNamingStrategy(new ProjectNamingStrategy.PatternProjectNamingStrategy("DUMMY.*", false));
        try {
            final FreeStyleProject p = j.createFreeStyleProject("DUMMY_project");
            assertNotNull(p, "no project created");
            assertThrows(Failure.class, () -> j.createFreeStyleProject("project"));
        } finally {
            // set it back to the default naming strategy, otherwise all other tests would fail to create jobs!
            j.jenkins.setProjectNamingStrategy(ProjectNamingStrategy.DEFAULT_NAMING_STRATEGY);
        }
        j.createFreeStyleProject("project");
    }

    @Issue("JENKINS-16023")
    @Test
    void getLastFailedBuild() throws Exception {
        final FreeStyleProject p = j.createFreeStyleProject();
        p.getBuildersList().add(new FailureBuilder());
        j.buildAndAssertStatus(Result.FAILURE, p);
        j.buildAndAssertStatus(Result.FAILURE, p);
        j.buildAndAssertStatus(Result.FAILURE, p);
        p.getBuildersList().remove(FailureBuilder.class);
        j.buildAndAssertSuccess(p);
        j.buildAndAssertSuccess(p);
        j.buildAndAssertSuccess(p);
        assertEquals(6, p.getLastSuccessfulBuild().getNumber());
        assertEquals(3, RunLoadCounter.assertMaxLoads(p, 1, () -> p.getLastFailedBuild().getNumber()).intValue());
    }

    @Issue("JENKINS-30502")
    @Test
    void testRenameTrimsLeadingSpace() throws Exception {
        tryRename("myJob1", " foo", "foo");
    }

    @Issue("JENKINS-30502")
    @Test
    void testRenameTrimsTrailingSpace() throws Exception {
        tryRename("myJob2", "foo ", "foo");
    }

    @Issue("JENKINS-30502")
    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Unix-only test.")
    void testAllowTrimmingByUser() throws Exception {
        tryRename("myJob3 ", "myJob3", "myJob3");
    }

    @Issue("JENKINS-30502")
    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Unix-only test.")
    void testRenameWithLeadingSpaceTrimsLeadingSpace() throws Exception {
        tryRename(" myJob4", " foo", "foo");
    }

    @Issue("JENKINS-30502")
    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Unix-only test.")
    void testRenameWithLeadingSpaceTrimsTrailingSpace()
            throws Exception {
        tryRename(" myJob5", "foo ", "foo");
    }

    @Issue("JENKINS-30502")
    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Unix-only test.")
    void testRenameWithTrailingSpaceTrimsTrailingSpace()
            throws Exception {
        tryRename("myJob6 ", "foo ", "foo");
    }

    @Issue("JENKINS-30502")
    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Unix-only test.")
    void testRenameWithTrailingSpaceTrimsLeadingSpace()
            throws Exception {
        tryRename("myJob7 ", " foo", "foo");
    }

    @Issue("JENKINS-63899")
    @Test
    void testRenameNonLatin() throws Exception {
        tryRename("myJob8", "блины", "блины");
    }

    @Test
    void testRenameSpaceInBetween() throws Exception {
        tryRename("myJob9", "my Job9", "my Job9");
    }

    @Issue("JENKINS-35160")
    @Test
    @DisabledIfEnvironmentVariable(named = "WORKSPACE",   // Defined on CI agents
                                   matches = "^[C-Z]:.*", // Windows CI workspace path
                                   disabledReason = "Windows CI agents do not have enough resources to run this test")
    void interruptOnDelete() throws Exception {
        j.jenkins.setNumExecutors(2);
        Queue.getInstance().maintain();
        final FreeStyleProject p = j.createFreeStyleProject();
        p.addProperty(new ParametersDefinitionProperty(
                new StringParameterDefinition("dummy", "0")));
        p.setConcurrentBuild(true);
        p.getBuildersList().add(new SleepBuilder(Long.MAX_VALUE));  // we want the uninterrupted job to run for long time
        FreeStyleBuild build1 = p.scheduleBuild2(0).getStartCondition().get();
        FreeStyleBuild build2 = p.scheduleBuild2(0).getStartCondition().get();
        QueueTaskFuture<FreeStyleBuild> build3 = p.scheduleBuild2(0);
        long start = System.nanoTime();
        p.delete();
        long end = System.nanoTime();
        assertThat(end - start, Matchers.lessThan(TimeUnit.SECONDS.toNanos(1)));
        j.assertBuildStatus(Result.ABORTED, j.waitForCompletion(build1));
        j.assertBuildStatus(Result.ABORTED, j.waitForCompletion(build2));
        assertTrue(build3.isCancelled());
    }

    @Issue("SECURITY-1868")
    @Test
    @DisabledIfEnvironmentVariable(named = "WORKSPACE",   // Defined on CI agents
                                   matches = "^[C-Z]:.*", // Windows CI workspace path
                                   disabledReason = "Windows CI agents do not have enough resources to run this test")
    void noXssPossible() throws Exception {
        String desiredNodeName = "agent is a better name2 <script>alert(123)</script>";
        String initialNodeName = "agent is a better name";

        NameChangingNode node = new NameChangingNode(j, initialNodeName);
        j.jenkins.addNode(node);

        j.waitOnline(node);

        j.jenkins.setNumExecutors(0);

        FreeStyleProject p = j.createFreeStyleProject();
        j.buildAndAssertSuccess(p);

        node.setVirtualName(desiredNodeName);

        JenkinsRule.WebClient wc = j.createWebClient();
        AtomicReference<String> alertContent = new AtomicReference<>("");

        wc.setAlertHandler((page, s1) ->
                alertContent.set(s1)
        );

        wc.withThrowExceptionOnFailingStatusCode(false);
        wc.getPage(p, "buildTimeTrend");

        assertEquals("", alertContent.get());
    }

    @TestExtension("getJobTabs")
    public static class TabFactory extends TransientActionFactory<Actionable> {

        @Override
        public Class<Actionable> type() {
            return Actionable.class;
        }

        @NonNull
        @Override
        public Collection<? extends Action> createFor(@NonNull Actionable target) {
            return Set.of(new Tab(target) {
                @Override
                public String getIconFileName() {
                    return "test";
                }

                @Override
                public String getDisplayName() {
                    return "Test";
                }

                @Override
                public String getUrlName() {
                    return "test";
                }
            }, new Tab(target) {
                @Override
                public String getIconFileName() {
                    return null;
                }

                @Override
                public String getDisplayName() {
                    return "I do not appear";
                }

                @Override
                public String getUrlName() {
                    return "doNotAppear";
                }
            });
        }
    }

    /**
     * Only tabs with icons should appear
     */
    @Test
    void getJobTabs() throws Exception {
        var project = j.createFreeStyleProject();

        var response = project.getJobTabs();

        assertThat(response, hasSize(2));
        assertThat(response.get(0).getDisplayName(), equalTo("Overview"));
        assertThat(response.get(1).getDisplayName(), equalTo("Test"));
    }

    /**
     * This special class was created just to avoid running the test on unix only
     * as the only limitation is the file path, if we change only the name, the XSS is possible also under windows
     */
    static class NameChangingNode extends Slave {
        private String virtualName;

        NameChangingNode(JenkinsRule j, String name) throws Exception {
            super(name, "dummy", j.createTmpDir().getPath(), "1", Node.Mode.NORMAL, "", j.createComputerLauncher(null), RetentionStrategy.NOOP, Collections.emptyList());
        }

        public void setVirtualName(String virtualName) {
            this.virtualName = virtualName;
        }

        @NonNull
        @Override
        public String getNodeName() {
            return Objects.requireNonNullElseGet(virtualName, super::getNodeName);
        }
    }

    private void tryRename(String initialName, String submittedName,
            String correctResult) throws Exception {
        j.jenkins.setCrumbIssuer(null);

        FreeStyleProject job = j.createFreeStyleProject(initialName);
        WebClient wc = j.createWebClient();
        HtmlForm form = wc.getPage(job, "confirm-rename").getFormByName("config");
        form.getInputByName("newName").setValue(submittedName);
        HtmlPage resultPage = j.submit(form);

        String urlString = MessageFormat.format(
                "/job/{0}/", Functions.encode(correctResult));

        assertThat(resultPage.getUrl().toString(), endsWith(urlString));
    }
}
