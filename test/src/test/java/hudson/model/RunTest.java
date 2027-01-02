/*
 * The MIT License
 *
 * Copyright (c) 2004-2009, Sun Microsystems, Inc., Kohsuke Kawaguchi, Jorg Heymans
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

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.isA;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.ExtensionList;
import hudson.FilePath;
import hudson.Launcher;
import hudson.XmlFile;
import hudson.model.listeners.RunListener;
import hudson.model.listeners.SaveableListener;
import hudson.remoting.Callable;
import hudson.tasks.ArtifactArchiver;
import hudson.tasks.BuildTrigger;
import hudson.tasks.Builder;
import hudson.tasks.Fingerprinter;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import jenkins.model.ArtifactManager;
import jenkins.model.ArtifactManagerConfiguration;
import jenkins.model.ArtifactManagerFactory;
import jenkins.model.ArtifactManagerFactoryDescriptor;
import jenkins.model.Jenkins;
import jenkins.model.Tab;
import jenkins.model.details.KeptForeverDetail;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import jenkins.util.VirtualFile;
import net.sf.json.JSONArray;
import net.sf.json.JSONObject;
import org.htmlunit.ScriptResult;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.SleepBuilder;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.kohsuke.stapler.DataBoundConstructor;
import org.mockito.MockedStatic;

@Tag("SmokeTest")
@WithJenkins
class RunTest  {

    private static final Logger LOGGER = Logger.getLogger(RunTest.class.getName());

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    @Issue("JENKINS-17935")
    @Test
    void getDynamicInvisibleTransientAction() throws Exception {
        TransientBuildActionFactory.all().add(0, new TransientBuildActionFactory() {
            @Override public Collection<? extends Action> createFor(Run target) {
                return Collections.singleton(new Action() {
                    @Override public String getDisplayName() {
                        return "Test";
                    }

                    @Override public String getIconFileName() {
                        return null;
                    }

                    @Override public String getUrlName() {
                        return null;
                    }
                });
            }
        });
        j.buildAndAssertSuccess(j.createFreeStyleProject("stuff"));
        j.createWebClient().assertFails("job/stuff/1/nonexistent", HttpURLConnection.HTTP_NOT_FOUND);
    }

    @Issue("JENKINS-40281")
    @Test
    void getBadgeActions() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild b = j.buildAndAssertSuccess(p);
        assertEquals(0, b.getBadgeActions().size());
        assertTrue(b.canToggleLogKeep());
        b.keepLog();
        assertEquals(0, b.getBadgeActions().size());
        assertEquals("symbol-lock-closed", new KeptForeverDetail(b).getIconClassName());
    }

    @Issue("JENKINS-51819")
    @Test
    void deleteArtifactsCustom() throws Exception {
        ArtifactManagerConfiguration.get().getArtifactManagerFactories().add(new Mgr.Factory());
        FreeStyleProject p = j.createFreeStyleProject();
        j.jenkins.getWorkspaceFor(p).child("f").write("", null);
        p.getPublishersList().add(new ArtifactArchiver("f"));
        FreeStyleBuild b = j.buildAndAssertSuccess(p);
        b.delete();
        assertTrue(Mgr.deleted.get());
        assertTrue(ExtensionList.lookupSingleton(SaveableListenerImpl.class).deleted);
    }

    @Issue("JENKINS-28076")
    @Test
    void deleteCanBeRetriedAfterArtifactDeletionFailure() throws Exception {
        RetryMgr.attempts.set(0);
        ArtifactManagerConfiguration.get().getArtifactManagerFactories().add(new RetryMgr.Factory());

        FreeStyleProject p = j.createFreeStyleProject();
        j.jenkins.getWorkspaceFor(p).child("f").write("", null);
        p.getPublishersList().add(new ArtifactArchiver("f"));
        FreeStyleBuild b = j.buildAndAssertSuccess(p);

        AtomicInteger runDeletedCalls = new AtomicInteger();
        AtomicInteger saveableDeletedCalls = new AtomicInteger();
        AtomicBoolean runListenerSawRootDir = new AtomicBoolean();
        AtomicBoolean saveableListenerSawRootDir = new AtomicBoolean();

        ExtensionList.lookup(RunListener.class).add(new RunListener<FreeStyleBuild>(FreeStyleBuild.class) {
            @Override
            public void onDeleted(FreeStyleBuild run) {
                runDeletedCalls.incrementAndGet();
                runListenerSawRootDir.set(run.getRootDir().exists());
            }
        });

        ExtensionList.lookup(SaveableListener.class).add(new SaveableListener() {
            @Override
            public void onDeleted(hudson.model.Saveable saveable, XmlFile file) {
                if (saveable == b) {
                    saveableDeletedCalls.incrementAndGet();
                    saveableListenerSawRootDir.set(b.getRootDir().exists());
                }
            }
        });

        assertThrows(IOException.class, b::delete);

        assertEquals(1, RetryMgr.attempts.get());
        assertEquals(1, runDeletedCalls.get());
        assertTrue(runListenerSawRootDir.get());
        assertEquals(0, saveableDeletedCalls.get());

        b.delete();

        assertEquals(2, RetryMgr.attempts.get());
        assertFalse(b.getRootDir().exists());
        assertEquals(1, runDeletedCalls.get());
        assertEquals(1, saveableDeletedCalls.get());
        assertFalse(saveableListenerSawRootDir.get());
    }

    @Issue("JENKINS-28076")
    @Test
    void deleteIgnoresConcurrentDeletionAttempt() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild b = j.buildAndAssertSuccess(p);

        CountDownLatch deletionStarted = new CountDownLatch(1);
        CountDownLatch allowDeletionToContinue = new CountDownLatch(1);
        AtomicInteger runDeletedCalls = new AtomicInteger();
        AtomicReference<Throwable> deletionFailure = new AtomicReference<>();

        RunListener<FreeStyleBuild> listener = new RunListener<>(FreeStyleBuild.class) {
            @Override
            public void onDeleted(FreeStyleBuild run) {
                if (run == b) {
                    runDeletedCalls.incrementAndGet();
                    deletionStarted.countDown();
                    try {
                        if (!allowDeletionToContinue.await(10, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("Timed out waiting to continue deletion");
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(e);
                    }
                }
            }
        };

        ExtensionList.lookup(RunListener.class).add(listener);

        Thread deletionThread = new Thread(() -> {
            try {
                b.delete();
            } catch (Throwable t) {
                deletionFailure.set(t);
            }
        });

        try {
            deletionThread.start();

            assertTrue(deletionStarted.await(10, TimeUnit.SECONDS),
                    "First deletion did not reach the RunListener");

            b.delete();

            assertEquals(1, runDeletedCalls.get());
        } finally {
            allowDeletionToContinue.countDown();
            deletionThread.join(TimeUnit.SECONDS.toMillis(15));
            ExtensionList.lookup(RunListener.class).remove(listener);
        }

        assertFalse(deletionThread.isAlive(), "First deletion thread did not finish");
        assertNull(deletionFailure.get());
        assertEquals(1, runDeletedCalls.get());
        assertFalse(b.getRootDir().exists());
    }

    @Issue("JENKINS-28076")
    @Test
    void deleteCleansUpTemporaryDirectoryWhenRootDirectoryIsMissing() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild b = j.buildAndAssertSuccess(p);

        var rootDir = b.getRootDir();
        var tmpDir = new java.io.File(rootDir.getParentFile(), "." + rootDir.getName());

        assertTrue(rootDir.renameTo(tmpDir));

        b.delete();

        assertFalse(tmpDir.exists());
    }

    @Issue("JENKINS-28076")
    @Test
    void deleteSchedulesTemporaryDirectoryForDeletionOnExit() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild b = j.buildAndAssertSuccess(p);

        var rootDir = b.getRootDir();
        var tmpDir = new java.io.File(rootDir.getParentFile(), "." + rootDir.getName());

        assertFalse(tmpDir.exists());

        try (MockedStatic<hudson.Util> mocked =
                     mockStatic(hudson.Util.class, CALLS_REAL_METHODS)) {

            mocked.when(() -> hudson.Util.deleteRecursive(tmpDir)).thenAnswer(invocation -> null);
            mocked.clearInvocations();

            b.delete();

            mocked.verify(() -> hudson.Util.deleteRecursive(tmpDir), times(1));
            assertTrue(tmpDir.exists());
        } finally {
            if (tmpDir.exists()) {
                hudson.Util.deleteRecursive(tmpDir);
            }
        }
    }

    @Issue("JENKINS-28076")
    @Test
    void deleteHandlesMissingRootDirectoryWithoutTemporaryDirectory() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild b = j.buildAndAssertSuccess(p);

        var rootDir = b.getRootDir();
        var tmpDir = new java.io.File(rootDir.getParentFile(), "." + rootDir.getName());

        hudson.Util.deleteRecursive(rootDir);

        assertFalse(rootDir.exists());
        assertFalse(tmpDir.exists());

        b.delete();
    }

    @TestExtension("deleteArtifactsCustom")
    public static class SaveableListenerImpl extends SaveableListener {
        boolean deleted;

        @Override
        public void onDeleted(Saveable o, XmlFile file) {
            deleted = true;
        }
    }

    @Issue("JENKINS-73835")
    @Test
    void buildsMayNotBeDeletedWhileRunning() throws Exception {
        var p = j.createFreeStyleProject();
        p.getBuildersList().add(new SleepBuilder(999999));
        var b = p.scheduleBuild2(0).waitForStart();
        var ex = assertThrows(IOException.class, b::delete);
        assertThat(ex.getMessage(), containsString("Unable to delete " + b + " because it is still running"));
        b.getExecutor().interrupt();
        j.waitForCompletion(b);
        b.delete(); // Works fine.
    }

    @Issue("SECURITY-1902")
    @Test
    void preventXssInBadgeTooltip() throws Exception {
        j.jenkins.setQuietPeriod(0);
        /*
         * The scenario to trigger is to have a build protected from deletion because of an upstream protected build.
         * Once we have that condition, we need to ensure the upstream project has a dangerous name
         */
        FreeStyleProject up = j.createFreeStyleProject("up");
        up.getBuildersList().add(new WriteFileStep());
        up.getPublishersList().add(new Fingerprinter("**/*"));

        FullNameChangingProject down = j.createProject(FullNameChangingProject.class, "down");
        down.getBuildersList().add(new WriteFileStep());
        down.getPublishersList().add(new Fingerprinter("**/*"));
        // protected field, we are in the same package
        down.keepDependencies = true;

        up.getPublishersList().add(new BuildTrigger(down.getFullName(), false));

        j.jenkins.rebuildDependencyGraph();

        FreeStyleBuild upBuild = j.buildAndAssertSuccess(up);
        j.waitUntilNoActivity();
        CustomBuild downBuild = down.getBuilds().getLastBuild();
        assertNotNull(downBuild, "The down build must exist, otherwise the up's one is not protected.");

        // updating the name before the build is problematic under Windows
        // so we are updating internal stuff manually
        String newName = "Down<img src=x onerror=alert(123)>Project";
        down.setVirtualName(newName);
        Fingerprint f = upBuild.getAction(Fingerprinter.FingerprintAction.class).getFingerprints().get("test.txt");
        f.add(newName, 1);

        // keeping the minimum to validate it's working and it's not exploitable as there are some modifications
        // like adding double quotes
        // Some test flakes due to JavaScript objects not yet available
        // Wait 2 seconds before checking the assertion
        Thread.sleep(2003);
        ensureXssIsPrevented(up, "Down", "<img");
    }

    private void ensureXssIsPrevented(FreeStyleProject upProject, String validationPart, String dangerousPart) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient();
        HtmlPage htmlPage = wc.goTo(upProject.getUrl());
        String tooltipIcon = "#jenkins-build-history .jenkins-item-list__item__description svg[tooltip]";
        for (int i = 0; i < 50 && htmlPage.querySelector(tooltipIcon) == null; i++) {
            wc.waitForBackgroundJavaScript(200);
        }

        // trigger the tooltip display
        htmlPage.executeJavaScript("document.querySelector('" + tooltipIcon + "')._tippy.show()");
        wc.waitForBackgroundJavaScript(500);
        ScriptResult result = htmlPage.executeJavaScript("document.querySelector('.tippy-content').innerHTML;");
        Object jsResult = result.getJavaScriptResult();
        assertThat(jsResult, instanceOf(String.class));
        String jsResultString = (String) jsResult;

        assertThat("The tooltip does not work as expected", jsResultString, containsString(validationPart));
        assertThat("XSS not prevented", jsResultString, not(containsString(dangerousPart)));
    }

    public static class WriteFileStep extends Builder {
        @Override
        public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener) throws InterruptedException, IOException {
            build.getWorkspace().child("test.txt").write("123", StandardCharsets.UTF_8.name());
            return true;
        }
    }

    public static class CustomBuild extends Build<FullNameChangingProject, CustomBuild> {
        @SuppressWarnings("checkstyle:redundantmodifier")
        public CustomBuild(FullNameChangingProject job) throws IOException {
            super(job);
        }
    }

    static class FullNameChangingProject extends Project<FullNameChangingProject, CustomBuild> implements TopLevelItem {
        private volatile String virtualName;

        FullNameChangingProject(ItemGroup parent, String name) {
            super(parent, name);
        }

        public void setVirtualName(String virtualName) {
            this.virtualName = virtualName;
        }

        @NonNull
        @Override
        public String getName() {
            return Objects.requireNonNullElseGet(virtualName, super::getName);
        }

        @Override
        protected Class<CustomBuild> getBuildClass() {
            return CustomBuild.class;
        }

        @Override
        public TopLevelItemDescriptor getDescriptor() {
            return (FreeStyleProject.DescriptorImpl) Jenkins.get().getDescriptorOrDie(getClass());
        }

        @TestExtension("preventXssInBadgeTooltip")
        public static class DescriptorImpl extends AbstractProjectDescriptor {

            @Override
            public FullNameChangingProject newInstance(ItemGroup parent, String name) {
                return new FullNameChangingProject(parent, name);
            }
        }
    }

    public static final class Mgr extends ArtifactManager {
        static final AtomicBoolean deleted = new AtomicBoolean();

        @Override public boolean delete() {
            return !deleted.getAndSet(true);
        }

        @Override public void onLoad(Run<?, ?> build) {}

        @Override public void archive(FilePath workspace, Launcher launcher, BuildListener listener, Map<String, String> artifacts) {}

        @Override public VirtualFile root() {
            return VirtualFile.forFile(Jenkins.get().getRootDir()); // irrelevant
        }

        public static final class Factory extends ArtifactManagerFactory {
            @SuppressWarnings("checkstyle:redundantmodifier") @DataBoundConstructor public Factory() {}

            @Override public ArtifactManager managerFor(Run<?, ?> build) {
                return new Mgr();
            }

            @TestExtension("deleteArtifactsCustom") public static final class DescriptorImpl extends ArtifactManagerFactoryDescriptor {}
        }
    }

    public static final class RetryMgr extends ArtifactManager {
        static final AtomicInteger attempts = new AtomicInteger();

        @Override
        public boolean delete() throws IOException {
            if (attempts.incrementAndGet() == 1) {
                throw new IOException("Simulated artifact deletion failure");
            }
            return true;
        }

        @Override
        public void onLoad(Run<?, ?> build) {}

        @Override
        public void archive(FilePath workspace, Launcher launcher, BuildListener listener,
                            Map<String, String> artifacts) {}

        @Override
        public VirtualFile root() {
            return VirtualFile.forFile(Jenkins.get().getRootDir());
        }

        public static final class Factory extends ArtifactManagerFactory {
            @SuppressWarnings("checkstyle:redundantmodifier")
            @DataBoundConstructor
            public Factory() {}

            @Override
            public ArtifactManager managerFor(Run<?, ?> build) {
                return new RetryMgr();
            }

            @TestExtension("deleteCanBeRetriedAfterArtifactDeletionFailure")
            public static final class DescriptorImpl extends ArtifactManagerFactoryDescriptor {}
        }
    }

    @Test
    void slowArtifactManager() throws Exception {
        ArtifactManagerConfiguration.get().getArtifactManagerFactories().add(new SlowMgr.Factory());
        var p = j.createFreeStyleProject();
        j.jenkins.getWorkspaceFor(p).child("f").write("", null);
        p.getPublishersList().add(new ArtifactArchiver("f"));
        var b = j.buildAndAssertSuccess(p);
        assertThat(b.getArtifactManager(), isA(SlowMgr.class));
        var wc = j.createWebClient();
        wc.getOptions().setJavaScriptEnabled(false);
        wc.getPage(b);
        wc.getPage(p);
    }

    /**
     * Only tabs with icons should appear
     */
    @Test
    void getRunTabs() throws Exception {
        var project = j.createFreeStyleProject();
        var run = project.scheduleBuild2(0).get();
        run.addAction(new Tab(run) {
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
        });
        run.addAction(new Tab(run) {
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

        var response = run.getRunTabs();

        assertThat(response, hasSize(1));
        assertThat(response.getFirst().getDisplayName(), equalTo("Test"));
    }

    @Test
    void searchScopeSuggestsRunTabs() throws Exception {
        var project = j.createFreeStyleProject("my project");
        j.buildAndAssertSuccess(project);
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        User.getById("alice", true).addProperty(new UserExperimentalFlagsProperty(Map.of("new-build-page.flag", "true")));
        JenkinsRule.WebClient wc = j.createWebClient().login("alice");

        assertEquals(List.of("Overview"), names(scopedSearch(j.createWebClient(), "")));

        JSONArray all = scopedSearch(wc, "");
        assertThat(names(all), hasItems("Overview", "Console"));
        assertEquals("/job/my%20project/1/", findByName(all, "Overview").getString("url"));

        JSONArray filtered = scopedSearch(wc, "cons");
        assertEquals(List.of("Console"), names(filtered));
        String url = filtered.getJSONObject(0).getString("url");
        assertEquals("/job/my%20project/1/console", url);
        j.assertGoodStatus(wc.goTo(url.substring(1)));
    }

    private static JSONArray scopedSearch(JenkinsRule.WebClient wc, String query) throws Exception {
        return wc.getJSON("job/my%20project/1/search/suggest?scoped=true&query=" + query).getJSONObject().getJSONArray("suggestions");
    }

    private static List<String> names(JSONArray suggestions) {
        return suggestions.stream().map(o -> ((JSONObject) o).getString("name")).toList();
    }

    private static JSONObject findByName(JSONArray suggestions, String name) {
        return suggestions.stream().map(JSONObject.class::cast).filter(o -> name.equals(o.getString("name"))).findFirst().orElseThrow();
    }

    public static final class SlowMgr extends ArtifactManager {
        static final AtomicBoolean deleted = new AtomicBoolean();

        @Override public boolean delete() {
            return !deleted.getAndSet(true);
        }

        @Override public void onLoad(Run<?, ?> build) {}

        @Override public void archive(FilePath workspace, Launcher launcher, BuildListener listener, Map<String, String> artifacts) {
            LOGGER.info(() -> "Pretending to archive " + artifacts);
        }

        @Override public VirtualFile root() {
            return new VirtualFile() {
                @Override public <V> V run(Callable<V, IOException> callable) throws IOException {
                    LOGGER.info("Sleeping");
                    try {
                        Thread.sleep(Long.MAX_VALUE);
                    } catch (InterruptedException x) {
                        throw new IOException(x);
                    }
                    throw new IllegalStateException();
                }

                @Override public String getName() {
                    return "";
                }

                @Override public URI toURI() {
                    return URI.create("no://where");
                }

                @Override public VirtualFile getParent() {
                    return null;
                }

                @Override public boolean isDirectory() throws IOException {
                    return true;
                }

                @Override public boolean isFile() throws IOException {
                    return false;
                }

                @Override public boolean exists() throws IOException {
                    return true;
                }

                @Override public VirtualFile[] list() throws IOException {
                    return new VirtualFile[0];
                }

                @Override public VirtualFile child(String name) {
                    return null;
                }

                @Override public long length() throws IOException {
                    return 0;
                }

                @Override public long lastModified() throws IOException {
                    return 0;
                }

                @Override public boolean canRead() throws IOException {
                    return true;
                }

                @Override public InputStream open() throws IOException {
                    throw new FileNotFoundException();
                }
            };
        }

        public static final class Factory extends ArtifactManagerFactory {
            @SuppressWarnings("checkstyle:redundantmodifier") @DataBoundConstructor public Factory() {}

            @Override public ArtifactManager managerFor(Run<?, ?> build) {
                LOGGER.info(() -> "Picking manager for " + build);
                return new SlowMgr();
            }

            @TestExtension("slowArtifactManager") public static final class DescriptorImpl extends ArtifactManagerFactoryDescriptor {}
        }
    }

}
