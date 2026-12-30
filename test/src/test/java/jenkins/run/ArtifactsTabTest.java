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

package jenkins.run;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.FilePath;
import hudson.Launcher;
import hudson.Util;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.DirectoryBrowserSupport;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Item;
import hudson.model.Run;
import hudson.model.TaskListener;
import hudson.model.User;
import hudson.remoting.Callable;
import hudson.tasks.ArtifactArchiver;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import jenkins.model.ArtifactManager;
import jenkins.model.ArtifactManagerConfiguration;
import jenkins.model.ArtifactManagerFactory;
import jenkins.model.ArtifactManagerFactoryDescriptor;
import jenkins.model.Jenkins;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import jenkins.security.ResourceDomainConfiguration;
import jenkins.security.csp.CspBuilder;
import jenkins.util.FileIconProvider;
import jenkins.util.FileRenderer;
import jenkins.util.VirtualFile;
import net.sf.json.JSONArray;
import net.sf.json.JSONObject;
import org.htmlunit.Page;
import org.htmlunit.WebResponse;
import org.htmlunit.html.DomElement;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;

@WithJenkins
@Issue("https://github.com/jenkinsci/jenkins/issues/26490")
class ArtifactsTabTest {

    private static final List<String> FILES = List.of("notes.txt", "build/libs/app.jar", "reports/tests/index.html", "reports/coverage.xml");

    private JenkinsRule j;
    private int treeLimit;
    private long renderLimit;

    @BeforeEach
    void setUp(JenkinsRule rule) throws IOException {
        j = rule;
        treeLimit = DirectoryBrowserSupport.TREE_LIMIT;
        renderLimit = DirectoryBrowserSupport.RENDER_LIMIT;
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        User.getById("alice", true).addProperty(new UserExperimentalFlagsProperty(Map.of("new-build-page.flag", "true")));
        User.getById("bob", true);
    }

    @AfterEach
    void tearDown() {
        DirectoryBrowserSupport.TREE_LIMIT = treeLimit;
        DirectoryBrowserSupport.RENDER_LIMIT = renderLimit;
        System.clearProperty("hudson.security.ArtifactsPermission");
        GatedStorage.offline = false;
        GatedStorage.shownLength = -1;
    }

    @Test
    void tabLinksToTheArtifactExplorer() throws Exception {
        FreeStyleBuild build = buildWithArtifacts(FILES);

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.getPage(build);
            assertThat(tabLinks(page), hasItem(j.contextPath + "/job/p/1/artifact"));

            page = wc.goTo("job/p/1/artifact/");
            assertThat(page.getElementById("artifacts"), notNullValue());
            DomElement explorer = page.getElementById("artifacts");
            assertThat(explorer.getAttribute("data-url"), is(j.contextPath + "/job/p/1/artifact/"));
            assertThat(explorer.getAttribute("data-path"), is(""));
            // the classic directory listing isn't rendered
            assertThat(page.querySelector("table.fileList"), nullValue());

            page = wc.goTo("job/p/1/artifact/reports/tests/");
            assertThat(page.getElementById("artifacts").getAttribute("data-path"), is("reports/tests"));
        }
    }

    @Test
    void folderWithoutTrailingSlashRedirects() throws Exception {
        buildWithArtifacts(FILES);

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            HtmlPage page = wc.goTo("job/p/1/artifact");
            assertThat(page.getUrl().getPath(), is(j.contextPath + "/job/p/1/artifact/"));
            assertThat(page.getElementById("artifacts"), notNullValue());

            // keeping the search
            assertThat(wc.goTo("job/p/1/artifact?q=notes").getUrl().getQuery(), is("q=notes"));
            HtmlPage reports = wc.goTo("job/p/1/artifact/reports?q=coverage");
            assertThat(reports.getUrl().getPath(), is(j.contextPath + "/job/p/1/artifact/reports/"));
            assertThat(reports.getUrl().getQuery(), is("q=coverage"));
        }
    }

    @Test
    void downloadIsHiddenUntilItLeadsToTheFolder() throws Exception {
        buildWithArtifacts(FILES);

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            // the page as served, before its scripts list the folder
            wc.getOptions().setJavaScriptEnabled(false);
            assertThat(wc.goTo("job/p/1/artifact/").getElementById("artifacts-zip").hasAttribute("hidden"), is(false));
            assertThat(wc.goTo("job/p/1/artifact/reports/").getElementById("artifacts-zip").hasAttribute("hidden"), is(true));
        }
    }

    @Test
    void noTabWithoutArtifacts() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("p");
        FreeStyleBuild build = j.buildAndAssertSuccess(p);

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            assertThat(tabLinks(wc.getPage(build)), not(hasItem(j.contextPath + "/job/p/1/artifact")));
        }
    }

    @Test
    void classicPagesWithoutTheNewBuildPage() throws Exception {
        FreeStyleBuild build = buildWithArtifacts(FILES);

        try (JenkinsRule.WebClient wc = j.createWebClient().login("bob")) {
            assertThat(build.getRunTabs().stream().filter(ArtifactsTab.class::isInstance).toList(), empty());
            HtmlPage page = wc.goTo("job/p/1/artifact/");
            assertThat(page.getElementById("artifacts"), nullValue());
            assertThat(page.querySelector("table.fileList"), notNullValue());
            // no listing for the explorer: the token is an ordinary pattern, which matches nothing
            wc.setThrowExceptionOnFailingStatusCode(false);
            assertThat(wc.goTo("job/p/1/artifact/*tree*", null).getWebResponse().getStatusCode(), is(404));
        }
    }

    @Test
    void filesAndFolderActionsStillWork() throws Exception {
        buildWithArtifacts(FILES);

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            assertThat(wc.goTo("job/p/1/artifact/notes.txt", "text/plain").getWebResponse().getContentAsString(), is("content of notes.txt"));
            assertThat(wc.goTo("job/p/1/artifact/notes.txt/*view*/", "text/plain").getWebResponse().getContentAsString(), is("content of notes.txt"));
            assertThat(wc.goTo("job/p/1/artifact/reports/*zip*/reports.zip", "application/zip").getWebResponse().getContentAsStream().readAllBytes().length, greaterThan(0));
            assertThat(wc.goTo("job/p/1/artifact/*plain*", "text/plain").getWebResponse().getContentAsString(), containsString("reports/"));
            // a pattern is still answered with the classic listing
            HtmlPage glob = wc.goTo("job/p/1/artifact/**/*.xml");
            assertThat(glob.getElementById("artifacts"), nullValue());
            assertThat(glob.getWebResponse().getContentAsString(), containsString("coverage.xml"));
        }
    }

    @Test
    void treeListsEverything() throws Exception {
        buildWithArtifacts(FILES);

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            JSONObject tree = tree(wc, "job/p/1/artifact/*tree*");
            assertThat(tree.getBoolean("truncated"), is(false));
            assertThat(paths(tree), containsInAnyOrder(
                    "build/", "build/libs/", "build/libs/app.jar", "notes.txt",
                    "reports/", "reports/tests/", "reports/tests/index.html", "reports/coverage.xml"));
            JSONObject notes = entry(tree, "notes.txt");
            assertThat(notes.getLong("size"), is((long) "content of notes.txt".length()));
            assertThat(notes.getLong("modified"), greaterThan(0L));

            JSONObject reports = tree(wc, "job/p/1/artifact/reports/*tree*?recursive=false");
            assertThat(paths(reports), containsInAnyOrder("tests/", "coverage.xml"));

            wc.setThrowExceptionOnFailingStatusCode(false);
            assertThat(wc.goTo("job/p/1/artifact/notes.txt/*tree*", null).getWebResponse().getStatusCode(), is(404));
        }
    }

    @Test
    void treeOfABuildWithoutArtifactsIsEmpty() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("empty");
        j.buildAndAssertSuccess(p);

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            JSONObject tree = tree(wc, "job/empty/1/artifact/*tree*");
            assertThat(tree.getJSONArray("entries").size(), is(0));
            assertThat(tree.getBoolean("truncated"), is(false));
            wc.setThrowExceptionOnFailingStatusCode(false);
            assertThat(wc.goTo("job/empty/1/artifact/missing/*tree*", null).getWebResponse().getStatusCode(), is(404));
        }
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Relies on capabilities not available on Windows")
    void treeLeavesOutLinksOutOfTheArtifacts() throws Exception {
        FreeStyleBuild build = buildWithArtifacts(FILES);
        Path outside = Files.createDirectories(j.jenkins.getRootDir().toPath().resolve("outside"));
        Files.writeString(outside.resolve("secret.txt"), "secret");
        Path artifacts = build.getArtifactsDir().toPath();
        Files.createSymbolicLink(artifacts.resolve("secret.txt"), outside.resolve("secret.txt"));
        Files.createSymbolicLink(artifacts.resolve("reports/elsewhere"), outside);

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            assertThat(paths(tree(wc, "job/p/1/artifact/*tree*")), allOf(
                    hasItem("notes.txt"), not(hasItem("secret.txt")),
                    not(hasItem("reports/elsewhere/")), not(hasItem("reports/elsewhere/secret.txt"))));
            assertThat(paths(tree(wc, "job/p/1/artifact/reports/*tree*?recursive=false")), not(hasItem("elsewhere/")));
            wc.setThrowExceptionOnFailingStatusCode(false);
            assertThat(wc.goTo("job/p/1/artifact/reports/elsewhere/*tree*", null).getWebResponse().getStatusCode(), is(404));
        }
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Relies on capabilities not available on Windows")
    void treeListsArtifactsNamedLikeTheListing() throws Exception {
        buildWithArtifacts(List.of("*tree*", "reports/*tree*/index.html"));

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            assertThat(paths(tree(wc, "job/p/1/artifact/*tree*")), containsInAnyOrder(
                    "*tree*", "reports/", "reports/*tree*/", "reports/*tree*/index.html"));
            assertThat(paths(tree(wc, "job/p/1/artifact/reports/*tree*?recursive=false")), containsInAnyOrder("*tree*/"));
            assertThat(paths(tree(wc, "job/p/1/artifact/reports/*tree*/*tree*?recursive=false")), containsInAnyOrder("index.html"));

            // with a slash, the folder of that name
            HtmlPage folder = wc.goTo("job/p/1/artifact/reports/*tree*/");
            assertThat(folder.getElementById("artifacts").getAttribute("data-path"), is("reports/*tree*"));
        }
    }

    @Test
    void treeStopsAtTheLimit() throws Exception {
        buildWithArtifacts(FILES);
        DirectoryBrowserSupport.TREE_LIMIT = 3;

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            JSONObject tree = tree(wc, "job/p/1/artifact/*tree*");
            assertThat(tree.getBoolean("truncated"), is(true));
            assertThat(tree.getInt("limit"), is(3));
            assertThat(tree.getJSONArray("entries").size(), is(3));

            // a folder's own children are listed in full
            DirectoryBrowserSupport.TREE_LIMIT = 1;
            JSONObject reports = tree(wc, "job/p/1/artifact/reports/*tree*?recursive=false");
            assertThat(reports.getBoolean("truncated"), is(false));
            assertThat(paths(reports), containsInAnyOrder("tests/", "coverage.xml"));
        }
    }

    @Test
    void artifactsPermission() throws Exception {
        FreeStyleBuild build = buildWithArtifacts(FILES);
        System.setProperty("hudson.security.ArtifactsPermission", "true");
        User.getById("carol", true).addProperty(new UserExperimentalFlagsProperty(Map.of("new-build-page.flag", "true")));
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.READ).everywhere().to("alice", "carol")
                .grant(Run.ARTIFACTS).everywhere().to("alice"));

        try (JenkinsRule.WebClient wc = j.createWebClient().login("carol")) {
            wc.setThrowExceptionOnFailingStatusCode(false);
            assertThat(tabLinks(wc.getPage(build)), not(hasItem(j.contextPath + "/job/p/1/artifact")));
            assertThat(wc.goTo("job/p/1/artifact/").getWebResponse().getStatusCode(), is(403));
            assertThat(wc.goTo("job/p/1/artifact/*tree*", null).getWebResponse().getStatusCode(), is(403));
        }
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            assertThat(tabLinks(wc.getPage(build)), hasItem(j.contextPath + "/job/p/1/artifact"));
            assertThat(paths(tree(wc, "job/p/1/artifact/*tree*")), hasItem("notes.txt"));
        }
    }

    @Test
    void remoteStorageIsNotReadWhileRendering() throws Exception {
        ArtifactManagerConfiguration.get().getArtifactManagerFactories().add(new GatedStorage.Factory());
        FreeStyleBuild build = buildWithArtifacts(FILES);
        assertThat(build.getArtifactManager(), instanceOf(GatedStorage.class));

        GatedStorage.offline = true;
        GatedStorage.reads.set(0);
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            // only what the server renders: the listing is requested by the page's script
            wc.getOptions().setJavaScriptEnabled(false);
            assertThat(tabLinks(wc.getPage(build)), hasItem(j.contextPath + "/job/p/1/artifact"));
            assertThat(wc.goTo("job/p/1/artifact/").getElementById("artifacts"), notNullValue());
            assertThat(wc.goTo("job/p/1/artifact/reports/").getElementById("artifacts"), notNullValue());
            // a name that could be a pattern
            for (String folder : List.of("reports/a*b/", "reports/*reports*/", "reports/*tree*/nested/", "*zip*s/")) {
                assertThat(folder, wc.goTo("job/p/1/artifact/" + folder).getElementById("artifacts"), notNullValue());
            }
        }
        assertThat(GatedStorage.reads.get(), is(0));

        GatedStorage.offline = false;
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            assertThat(paths(tree(wc, "job/p/1/artifact/*tree*")), hasItem("reports/coverage.xml"));
        }
        assertThat(GatedStorage.reads.get(), greaterThan(0));
    }

    @Test
    void previewsMayLoadFromTheResourceRootUrl() throws Exception {
        String resourceRootUrl = j.getURL().toExternalForm().replace("localhost", "127.0.0.1");
        String origin = resourceRootUrl.replaceAll("^(https?://[^/]+)/.*", "$1");
        assertThat(directive("img-src"), not(containsString(origin)));

        ResourceDomainConfiguration.get().setUrl(resourceRootUrl);
        assertThat(directive("img-src"), allOf(containsString("'self'"), containsString(origin)));
        assertThat(directive("frame-src"), allOf(containsString("'self'"), containsString(origin)));
    }

    @Test
    void downloadsAreSavedWhicheverOriginServesThem() throws Exception {
        buildWithArtifacts(FILES);

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            WebResponse local = wc.goTo("job/p/1/artifact/reports/tests/index.html/*download*/", null).getWebResponse();
            assertThat(local.getContentType(), is("application/octet-stream"));
            assertThat(local.getResponseHeaderValue("Content-Disposition"), startsWith("attachment; filename=\"index.html\""));
            assertThat(local.getContentAsString(), is("content of index.html"));

            String resourceRootUrl = j.getURL().toExternalForm().replace("localhost", "127.0.0.1");
            ResourceDomainConfiguration.get().setUrl(resourceRootUrl);
            wc.getOptions().setRedirectEnabled(false);
            wc.setThrowExceptionOnFailingStatusCode(false);
            WebResponse redirect = wc.goTo("job/p/1/artifact/reports/tests/index.html/*download*/", null).getWebResponse();
            assertThat(redirect.getStatusCode(), is(302));
            String location = redirect.getResponseHeaderValue("Location");
            assertThat(location, allOf(startsWith(resourceRootUrl), endsWith("/index.html/*download*")));

            WebResponse remote = wc.getPage(location).getWebResponse();
            assertThat(remote.getStatusCode(), is(200));
            assertThat(remote.getContentType(), is("application/octet-stream"));
            assertThat(remote.getResponseHeaderValue("Content-Disposition"), startsWith("attachment;"));
        }
    }

    private static String directive(String name) {
        for (String directive : new CspBuilder().withDefaultContributions().build().split(";")) {
            if (directive.trim().startsWith(name + " ")) {
                return directive.trim();
            }
        }
        return "";
    }

    @Test
    void treeMarksImagesAndBinaryFiles() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("p");
        p.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener) throws InterruptedException, IOException {
                FilePath workspace = build.getWorkspace();
                // binary by its type, whatever it holds
                workspace.child("app.jar").write("not really a jar", "UTF-8");
                workspace.child("image.png").write("not really an image", "UTF-8");
                // no known type, but binary content
                try (OutputStream out = workspace.child("plugin.hpi").write()) {
                    out.write(new byte[] {'P', 'K', 3, 4, 0, 0, 1});
                }
                // no known type, text content
                workspace.child("notes.md").write("# Notes", "UTF-8");
                return true;
            }
        });
        p.getPublishersList().add(new ArtifactArchiver("*"));
        j.buildAndAssertSuccess(p);

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            JSONObject tree = tree(wc, "job/p/1/artifact/*tree*");
            assertThat(entry(tree, "app.jar").optBoolean("binary"), is(true));
            assertThat(entry(tree, "image.png").optBoolean("binary"), is(true));
            // only the name is known to the listing, which doesn't read files
            assertThat(entry(tree, "plugin.hpi").optBoolean("binary"), is(false));
            assertThat(entry(tree, "notes.md").optBoolean("binary"), is(false));
            assertThat(entry(tree, "image.png").optBoolean("image"), is(true));
            assertThat(entry(tree, "app.jar").optBoolean("image"), is(false));
        }
    }

    @Test
    void pluginsChooseFileIcons() throws Exception {
        buildWithArtifacts(FILES);

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            JSONObject tree = tree(wc, "job/p/1/artifact/*tree*");
            assertThat(entry(tree, "build/libs/app.jar").getString("icon"), is("symbol-cube"));
            assertThat(entry(tree, "notes.txt").has("icon"), is(false));
            // Jenkins' own symbols may be named with their namespace
            assertThat(entry(tree, "reports/tests/index.html").getString("icon"), is("symbol-cube plugin-core"));
            assertThat(tree.getJSONObject("icons").keySet(), containsInAnyOrder("symbol-cube", "symbol-cube plugin-core"));
            assertThat(tree.getJSONObject("icons").getString("symbol-cube"), containsString("<svg"));
            // a symbol that doesn't exist leaves the file with the generic icon
            assertThat(entry(tree, "reports/coverage.xml").has("icon"), is(false));

            // a tree that stops at the limit is listed again folder by folder, so it has no icons
            DirectoryBrowserSupport.TREE_LIMIT = 3;
            JSONObject truncated = tree(wc, "job/p/1/artifact/*tree*");
            assertThat(truncated.getBoolean("truncated"), is(true));
            assertThat(truncated.getJSONObject("icons").isEmpty(), is(true));
            JSONObject libs = tree(wc, "job/p/1/artifact/build/libs/*tree*?recursive=false");
            assertThat(entry(libs, "app.jar").getString("icon"), is("symbol-cube"));
        }
    }

    @Test
    void pluginsRenderFiles() throws Exception {
        buildWithArtifacts(List.of("README.md", "notes.txt"));

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            JSONObject tree = tree(wc, "job/p/1/artifact/*tree*");
            assertThat(entry(tree, "README.md").optBoolean("render"), is(true));
            assertThat(entry(tree, "notes.txt").optBoolean("render"), is(false));

            Page rendered = wc.goTo("job/p/1/artifact/README.md/*render*/", "text/html");
            assertThat(rendered.getWebResponse().getContentAsString(), containsString("<h1>content of README.md</h1>"));
            // untrusted content, served like the file itself
            assertThat(rendered.getWebResponse().getResponseHeaderValue("Content-Security-Policy"), containsString("sandbox"));

            wc.setThrowExceptionOnFailingStatusCode(false);
            assertThat(wc.goTo("job/p/1/artifact/notes.txt/*render*/", null).getWebResponse().getStatusCode(), is(404));

            // rendering reads the file on the controller, so larger files are previewed as text
            DirectoryBrowserSupport.RENDER_LIMIT = 5;
            assertThat(entry(tree(wc, "job/p/1/artifact/*tree*"), "README.md").optBoolean("render"), is(false));
            assertThat(wc.goTo("job/p/1/artifact/README.md/*render*/", null).getWebResponse().getStatusCode(), is(413));
        }
    }

    @Test
    void renderingMovesToTheResourceRootUrl() throws Exception {
        buildWithArtifacts(List.of("README.md"));
        String resourceRootUrl = j.getURL().toExternalForm().replace("localhost", "127.0.0.1");
        ResourceDomainConfiguration.get().setUrl(resourceRootUrl);
        MarkdownRenderer.renders.set(0);

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            wc.getOptions().setRedirectEnabled(false);
            wc.setThrowExceptionOnFailingStatusCode(false);
            WebResponse redirect = wc.goTo("job/p/1/artifact/README.md/*render*/", null).getWebResponse();
            assertThat(redirect.getStatusCode(), is(302));
            String location = redirect.getResponseHeaderValue("Location");
            assertThat(location, allOf(startsWith(resourceRootUrl), endsWith("/README.md/*render*")));
            assertThat("rendered only where the redirect leads", MarkdownRenderer.renders.get(), is(0));

            WebResponse rendered = wc.getPage(location).getWebResponse();
            assertThat(rendered.getStatusCode(), is(200));
            assertThat(rendered.getContentAsString(), containsString("<h1>content of README.md</h1>"));
            assertThat(MarkdownRenderer.renders.get(), is(1));
        }
    }

    @Test
    void renderersReadAtMostTheLimit() throws Exception {
        ArtifactManagerConfiguration.get().getArtifactManagerFactories().add(new GatedStorage.Factory());
        buildWithArtifacts(List.of("README.md"));
        DirectoryBrowserSupport.RENDER_LIMIT = 5;
        // the file has grown since it was measured
        GatedStorage.shownLength = 1;

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            assertThat(wc.goTo("job/p/1/artifact/README.md/*render*/", "text/html").getWebResponse().getContentAsString(),
                    containsString("<h1>conte</h1>"));
        }
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Relies on capabilities not available on Windows")
    void renderingFollowsLinksOnlyAsServingFilesDoes() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("p");
        j.buildAndAssertSuccess(p);
        File secret = new File(j.jenkins.getRootDir(), "secret.md");
        Files.writeString(secret.toPath(), "secret", StandardCharsets.UTF_8);
        FilePath workspace = j.jenkins.getWorkspaceFor(p);
        workspace.child("notes.md").write("notes", "UTF-8");
        workspace.child("README.md").symlinkTo(secret.getAbsolutePath(), TaskListener.NULL);

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            assertThat(wc.goTo("job/p/ws/notes.md/*render*/", "text/html").getWebResponse().getContentAsString(),
                    containsString("<h1>notes</h1>"));

            wc.setThrowExceptionOnFailingStatusCode(false);
            for (String path : List.of("job/p/ws/README.md", "job/p/ws/README.md/*render*/")) {
                Page page = wc.goTo(path, null);
                assertThat(path, page.getWebResponse().getStatusCode(), is(404));
                assertThat(path, page.getWebResponse().getContentAsString(), not(containsString("secret")));
            }

            // a file swapped for a link after the checks is opened without following it
            workspace.child("swapped.md").write("swapped", "UTF-8");
            RendersMarkdownInWorkspaces.target = secret.toPath();
            RendersMarkdownInWorkspaces.swapped = Path.of(workspace.child("swapped.md").getRemote());
            Page swapped = wc.goTo("job/p/ws/swapped.md/*render*/", null);
            assertThat(RendersMarkdownInWorkspaces.swapped, nullValue());
            assertThat(swapped.getWebResponse().getStatusCode(), is(404));
            assertThat(swapped.getWebResponse().getContentAsString(), not(containsString("secret")));
        }
    }

    public static class MarkdownRenderer extends FileRenderer {
        static final AtomicInteger renders = new AtomicInteger();

        @Override
        public boolean isApplicable(@NonNull String fileName, String contentType) {
            return fileName.endsWith(".md");
        }

        @Override
        public void render(@NonNull String fileName, @NonNull InputStream content, @NonNull StaplerRequest2 req, @NonNull StaplerResponse2 rsp) throws IOException {
            renders.incrementAndGet();
            String text = new String(content.readAllBytes(), StandardCharsets.UTF_8);
            rsp.setContentType("text/html;charset=UTF-8");
            rsp.getWriter().write("<!DOCTYPE html><h1>" + Util.escape(text) + "</h1>");
        }
    }

    @TestExtension("pluginsRenderFiles")
    public static final class RendersMarkdown extends MarkdownRenderer {}

    @TestExtension("pluginsRenderFiles")
    public static final class BrokenRenderer extends FileRenderer {
        @Override
        public boolean isApplicable(@NonNull String fileName, String contentType) {
            if (fileName.endsWith(".txt")) {
                throw new NoClassDefFoundError("a plugin's missing dependency doesn't break the listing");
            }
            throw new IllegalStateException("a plugin's bug doesn't break the listing");
        }

        @Override
        public void render(@NonNull String fileName, @NonNull InputStream content, @NonNull StaplerRequest2 req, @NonNull StaplerResponse2 rsp) {
            throw new AssertionError("never applies");
        }

        @Override
        public String toString() {
            throw new IllegalStateException("nor does a bug in reporting the first one");
        }
    }

    @TestExtension("renderersReadAtMostTheLimit")
    public static final class RendersMarkdownFromStorage extends MarkdownRenderer {}

    @TestExtension("renderingFollowsLinksOnlyAsServingFilesDoes")
    public static final class RendersMarkdownInWorkspaces extends MarkdownRenderer {
        /** A file to replace with a link to the other, once it has been checked and is about to be opened. */
        static volatile Path swapped, target;

        @Override
        public boolean isApplicable(@NonNull String fileName, String contentType) {
            Path file = swapped;
            if (file != null && file.getFileName().toString().equals(fileName)) {
                swapped = null;
                try {
                    Files.delete(file);
                    Files.createSymbolicLink(file, target);
                } catch (IOException x) {
                    throw new UncheckedIOException(x);
                }
            }
            return super.isApplicable(fileName, contentType);
        }
    }

    @TestExtension("renderingMovesToTheResourceRootUrl")
    public static final class RendersMarkdownFromTheResourceRootUrl extends MarkdownRenderer {}

    @TestExtension("pluginsChooseFileIcons")
    public static final class JarIcons extends FileIconProvider {
        @Override
        public String getIcon(@NonNull String fileName, String contentType) {
            if (fileName.endsWith(".xml")) {
                return "symbol-no-such-icon";
            }
            if (fileName.endsWith(".html")) {
                return "symbol-cube plugin-core";
            }
            return "application/java-archive".equals(contentType) ? "symbol-cube" : null;
        }
    }

    @TestExtension("pluginsChooseFileIcons")
    public static final class BrokenIcons extends FileIconProvider {
        @Override
        public String getIcon(@NonNull String fileName, String contentType) {
            if (fileName.endsWith(".txt")) {
                throw new NoClassDefFoundError("a plugin's missing dependency doesn't break the listing");
            }
            throw new IllegalStateException("a plugin's bug doesn't break the listing");
        }

        @Override
        public String toString() {
            throw new IllegalStateException("nor does a bug in reporting the first one");
        }
    }

    private FreeStyleBuild buildWithArtifacts(List<String> files) throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("p");
        p.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener) throws InterruptedException, IOException {
                FilePath workspace = build.getWorkspace();
                for (String file : files) {
                    workspace.child(file).write("content of " + file.substring(file.lastIndexOf('/') + 1), "UTF-8");
                }
                return true;
            }
        });
        p.getPublishersList().add(new ArtifactArchiver("**"));
        return j.buildAndAssertSuccess(p);
    }

    private List<String> tabLinks(HtmlPage page) {
        return page.querySelectorAll(".jenkins-tabs a").stream().map(a -> ((DomElement) a).getAttribute("href")).toList();
    }

    private static JSONObject tree(JenkinsRule.WebClient wc, String url) throws Exception {
        return JSONObject.fromObject(wc.goTo(url, "application/json").getWebResponse().getContentAsString());
    }

    private static List<String> paths(JSONObject tree) {
        JSONArray entries = tree.getJSONArray("entries");
        return entries.stream().map(JSONObject.class::cast)
                .map(e -> e.getString("path") + (e.optBoolean("folder") ? "/" : ""))
                .toList();
    }

    private static JSONObject entry(JSONObject tree, String path) {
        return tree.getJSONArray("entries").stream().map(JSONObject.class::cast)
                .filter(e -> e.getString("path").equals(path)).findFirst().orElseThrow();
    }

    /**
     * Artifacts kept in a folder of the build, read through a {@link VirtualFile} that fails when "offline",
     * standing in for storage such as S3.
     */
    public static final class GatedStorage extends ArtifactManager {
        static volatile boolean offline;
        /** The length files claim, if not negative, as a file that grows after it is measured would. */
        static volatile long shownLength = -1;
        static final AtomicInteger reads = new AtomicInteger();

        private final File dir;

        GatedStorage(File dir) {
            this.dir = dir;
        }

        @Override
        public void onLoad(@NonNull Run<?, ?> build) {}

        @Override
        public void archive(FilePath workspace, Launcher launcher, BuildListener listener, Map<String, String> artifacts) throws IOException, InterruptedException {
            for (Map.Entry<String, String> artifact : artifacts.entrySet()) {
                workspace.child(artifact.getValue()).copyTo(new FilePath(new File(dir, artifact.getKey())));
            }
        }

        @Override
        public boolean delete() {
            return false;
        }

        @Override
        public VirtualFile root() {
            return new Gated(VirtualFile.forFile(dir));
        }

        private static void read() throws IOException {
            reads.incrementAndGet();
            if (offline) {
                throw new IOException("remote storage was read");
            }
        }

        private static final class Gated extends VirtualFile {
            private final VirtualFile delegate;

            Gated(VirtualFile delegate) {
                this.delegate = delegate;
            }

            @NonNull
            @Override
            public String getName() {
                return delegate.getName();
            }

            @NonNull
            @Override
            public URI toURI() {
                return delegate.toURI();
            }

            @Override
            public VirtualFile getParent() {
                return new Gated(delegate.getParent());
            }

            @Override
            public boolean isDirectory() throws IOException {
                read();
                return delegate.isDirectory();
            }

            @Override
            public boolean isFile() throws IOException {
                read();
                return delegate.isFile();
            }

            @Override
            public boolean exists() throws IOException {
                read();
                return delegate.exists();
            }

            @NonNull
            @Override
            public VirtualFile[] list() throws IOException {
                read();
                VirtualFile[] kids = delegate.list();
                VirtualFile[] gated = new VirtualFile[kids.length];
                for (int i = 0; i < kids.length; i++) {
                    gated[i] = new Gated(kids[i]);
                }
                return gated;
            }

            @NonNull
            @Override
            public VirtualFile child(@NonNull String name) {
                return new Gated(delegate.child(name));
            }

            @Override
            public long length() throws IOException {
                read();
                return shownLength < 0 ? delegate.length() : shownLength;
            }

            @Override
            public long lastModified() throws IOException {
                read();
                return delegate.lastModified();
            }

            @Override
            public boolean canRead() throws IOException {
                read();
                return delegate.canRead();
            }

            @Override
            public InputStream open() throws IOException {
                read();
                return delegate.open();
            }

            @Override
            public <V> V run(Callable<V, IOException> callable) throws IOException {
                read();
                return callable.call();
            }
        }

        public static final class Factory extends ArtifactManagerFactory {
            @Override
            public ArtifactManager managerFor(Run<?, ?> build) {
                return new GatedStorage(new File(build.getRootDir(), "remote"));
            }

            @TestExtension("remoteStorageIsNotReadWhileRendering")
            public static final class DescriptorImpl extends ArtifactManagerFactoryDescriptor {}
        }
    }
}
