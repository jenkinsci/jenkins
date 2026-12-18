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

package jenkins.model.details;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.Action;
import hudson.model.BuildListener;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.ProminentProjectAction;
import hudson.model.Result;
import hudson.model.Run;
import hudson.model.User;
import hudson.tasks.BuildTrigger;
import hudson.tasks.Fingerprinter;
import java.io.IOException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import jenkins.model.TransientActionFactory;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import org.htmlunit.WebClientUtil;
import org.htmlunit.html.DomElement;
import org.htmlunit.html.DomNode;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Related builds and prominent actions show as details on the new job and build pages, rather than in the Legacy card.
 */
@WithJenkins
class RelatedItemsDetailTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        User.getById("alice", true);
        Fingerprinter.enableFingerprintsInDependencyGraph = true;
    }

    @AfterEach
    void tearDown() {
        Fingerprinter.enableFingerprintsInDependencyGraph = false;
    }

    @Test
    void relatedBuildsAreDetailsOnTheNewBuildPage() throws Exception {
        Builds builds = upstreamAndDownstream();
        newPages();

        HtmlPage downstream = page(builds.downstream.getUrl(), false);
        assertThat(legacyCards(downstream), empty());
        assertThat(detailsText(downstream), containsString("1 upstream build"));
        assertThat(detailsText(downstream), containsString("1 changed dependency"));

        HtmlPage upstream = page(builds.upstream.getUrl(), false);
        assertThat(legacyCards(upstream), empty());
        assertThat(detailsText(upstream), containsString("1 downstream build"));
    }

    @Test
    void relatedBuildsDetailsListTheBuilds() throws Exception {
        Builds builds = upstreamAndDownstream();

        assertThat(new UpstreamBuildsDetail(builds.downstream).getItems().stream().map(RelatedItem::getUrl).toList(),
                contains(builds.upstream.getUrl()));
        assertThat(new DownstreamBuildsDetail(builds.upstream).getItems().stream().map(RelatedItem::getUrl).toList(),
                contains(builds.downstream.getUrl()));
        assertThat(
                "the status of a build is told to screen readers, not only by its icon",
                new DownstreamBuildsDetail(builds.upstream).getItems().get(0).getIconDescription(),
                is("Success"));
        List<RelatedItem> changes = new DependencyChangesDetail(builds.downstream).getItems();
        assertThat(changes.stream().map(RelatedItem::getUrl).toList(),
                contains(builds.upstream.getParent().getUrl() + "changes?from=1&to=2"));
        assertThat(changes.get(0).getDescription(), is("#1 → #2"));
        assertThat(changes.get(0).getIconDescription(), is("Success"));
    }

    @Test
    void relatedBuildsStayInTheClassicBuildPage() throws Exception {
        Builds builds = upstreamAndDownstream();
        classicPages();

        String downstream = page(builds.downstream.getUrl(), false).getWebResponse().getContentAsString();
        assertThat(downstream, containsString("Upstream Builds"));
        assertThat(downstream, containsString("Changes in dependency"));

        String upstream = page(builds.upstream.getUrl(), false).getWebResponse().getContentAsString();
        assertThat(upstream, containsString("Downstream Builds"));
    }

    @Test
    void dialogListsTheItemsBySection() throws Exception {
        FreeStyleBuild b = j.buildAndAssertSuccess(j.createFreeStyleProject("p"));

        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            // the changes page shows every detail of the build, and runs the dialog's JavaScript in HtmlUnit
            HtmlPage page = wc.getPage(b, "changes");
            DomElement button = page.querySelectorAll("button.jenkins-details__item").stream()
                    .map(DomElement.class::cast)
                    .filter(e -> e.getTextContent().contains("4 related things"))
                    .findFirst()
                    .orElseThrow();
            String dialogId = button.getAttribute("data-dialog-id");
            page.executeJavaScript("renderOnDemand(document.querySelector('.render-on-demand.dialog-" + dialogId + "-template'))");
            WebClientUtil.waitForJSExec(wc);

            String template = "document.querySelector('#dialog-" + dialogId + "-template').content";
            assertThat(page.executeJavaScript(template + ".children.length").getJavaScriptResult(), is(1));
            String text = page.executeJavaScript("Array.prototype.map.call(" + template
                            + ".querySelectorAll('.jenkins-section__title, .jenkins-item-list__item__label, .jenkins-item-list__item__description'),"
                            + " function (e) { return e.textContent.trim(); }).join('|')")
                    .getJavaScriptResult()
                    .toString();
            assertThat(text, is("p #1|first in line|Things|p #1|Not a link|People|alice"));
            assertThat(page.executeJavaScript(template + ".querySelectorAll('.jenkins-avatar').length").getJavaScriptResult(), is(1));
            String href = page.executeJavaScript(template + ".querySelector('a').getAttribute('href')").getJavaScriptResult().toString();
            assertThat(href, endsWith("/" + b.getUrl()));
            assertThat(page.executeJavaScript(template + ".querySelectorAll('a').length").getJavaScriptResult(), is(3));
        }
    }

    @Test
    void emptyRelatedItemsDetailIsHidden() throws Exception {
        FreeStyleBuild b = j.buildAndAssertSuccess(j.createFreeStyleProject("p"));

        assertThat(detailsText(page(b.getUrl() + "changes", false)), not(containsString("nothing related")));
    }

    @Test
    void tableDetailShowsItsRowsInADialog() throws Exception {
        FreeStyleBuild b = j.buildAndAssertSuccess(j.createFreeStyleProject("p"));

        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            HtmlPage page = wc.getPage(b, "changes");
            assertThat(detailsText(page), not(containsString("Empty table")));
            DomElement button = page.querySelectorAll("button.jenkins-details__item").stream()
                    .map(DomElement.class::cast)
                    .filter(e -> e.getTextContent().contains("2 images"))
                    .findFirst()
                    .orElseThrow();
            String dialogId = button.getAttribute("data-dialog-id");
            page.executeJavaScript("renderOnDemand(document.querySelector('.render-on-demand.dialog-" + dialogId + "-template'))");
            WebClientUtil.waitForJSExec(wc);

            String template = "document.querySelector('#dialog-" + dialogId + "-template').content";
            String cells = page.executeJavaScript("Array.prototype.map.call(" + template + ".querySelectorAll('th, td'),"
                            + " function (e) { return e.textContent.trim(); }).join('|')")
                    .getJavaScriptResult()
                    .toString();
            assertThat(cells, is("Image|Tag|jenkins/jenkins|lts|alpine|3"));
            String href = page.executeJavaScript(template + ".querySelector('a').getAttribute('href')").getJavaScriptResult().toString();
            assertThat(href, is(j.getURL().getPath() + b.getUrl() + "images/jenkins"));
        }
    }

    @Test
    void linkDetailsResolveTheirLinks() throws Exception {
        FreeStyleBuild b = j.buildAndAssertSuccess(j.createFreeStyleProject("p"));

        HtmlPage page = page(b.getUrl() + "changes", false);
        String contextPath = j.getURL().getPath().replaceAll("/$", "");
        assertThat(link(page, "Relative"), is(contextPath + "/" + b.getUrl() + "report/"));
        assertThat(link(page, "Root"), is(contextPath + "/manage/"));
        assertThat(link(page, "Absolute"), is("https://example.com/dashboard"));
    }

    private static String link(HtmlPage page, String text) {
        return page.querySelectorAll("a.jenkins-details__item").stream()
                .map(DomElement.class::cast)
                .filter(e -> e.getTextContent().contains(text))
                .findFirst()
                .orElseThrow()
                .getAttribute("href");
    }

    @Test
    void prominentActionsAreDetailsOnTheNewJobPage() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("p");
        newPages();

        HtmlPage page = page(p.getUrl(), false);
        assertThat(legacyCards(page), empty());
        DomElement link = page.querySelectorAll("a.jenkins-details__item").stream()
                .map(DomElement.class::cast)
                .filter(e -> e.getTextContent().contains("Published report"))
                .findFirst()
                .orElse(null);
        assertThat(link, notNullValue());
        assertThat(link.getAttribute("href"), endsWith("/" + p.getUrl() + "published-report"));
        assertThat(
                "like the classic job page, no detail for a prominent action without an icon",
                page.querySelectorAll("a.jenkins-details__item").stream()
                        .map(DomElement.class::cast)
                        .filter(e -> e.getTextContent().contains("Data without a page"))
                        .toList(),
                empty());
    }

    @Test
    void prominentActionsStayInTheClassicJobPage() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("p");
        classicPages();

        HtmlPage page = page(p.getUrl(), false);
        assertThat(page.querySelector("#main-panel a[href='published-report']"), notNullValue());
    }

    @Test
    void downstreamBuildsAreCountedWithoutLoadingThem() throws Exception {
        FreeStyleProject upstream = j.createFreeStyleProject("upstream");
        FreeStyleProject downstream = j.createFreeStyleProject("downstream");
        fingerprinted(upstream, build -> "artifact");
        fingerprinted(downstream, build -> "artifact");
        FreeStyleBuild upstreamBuild = j.buildAndAssertSuccess(upstream);
        int builds = DownstreamBuildsDetail.BUILDS_PER_PROJECT + 5;
        for (int i = 0; i < builds; i++) {
            j.buildAndAssertSuccess(downstream);
        }
        j.jenkins.rebuildDependencyGraph();
        downstream.getBuildByNumber(1).delete();
        downstream._getRuns().purgeCache();

        DownstreamBuildsDetail detail = new DownstreamBuildsDetail(upstreamBuild);
        assertThat(detail.isEmpty(), is(false));
        assertThat("deleted builds are not counted", detail.getDisplayName(), is((builds - 1) + " downstream builds"));
        assertThat("shown on the page without loading the builds", downstream._getRuns().getLoadedBuilds().keySet(), empty());

        List<RelatedItem> items = detail.getItems();
        assertThat("the newest builds, then a link to the project for the others", items.size(), is(DownstreamBuildsDetail.BUILDS_PER_PROJECT + 1));
        assertThat(items.get(0).getUrl(), is(downstream.getBuildByNumber(builds).getUrl()));
        assertThat(items.get(items.size() - 1).getDisplayName(), is("4 more builds of downstream"));
        assertThat(items.get(items.size() - 1).getUrl(), is(downstream.getUrl()));
    }

    @Test
    void relatedProjectsAndUpstreamBuildsAreCountedWithoutLoadingBuilds() throws Exception {
        Builds builds = upstreamAndDownstream();
        FreeStyleProject upstream = builds.upstream.getParent();
        FreeStyleProject downstream = builds.downstream.getParent();
        upstream.getPublishersList().add(new BuildTrigger("downstream", Result.SUCCESS));
        j.jenkins.rebuildDependencyGraph();
        upstream._getRuns().purgeCache();
        downstream._getRuns().purgeCache();

        assertCounted(new DownstreamProjectsDetail(upstream), "1 downstream project");
        assertCounted(new UpstreamProjectsDetail(downstream), "1 upstream project");
        assertCounted(new UpstreamBuildsDetail(builds.downstream), "1 upstream build");
        assertThat(upstream._getRuns().getLoadedBuilds().keySet(), empty());
        assertThat(downstream._getRuns().getLoadedBuilds().keySet(), empty());
    }

    private static void assertCounted(RelatedItemsDetail detail, String displayName) {
        assertThat(detail.isEmpty(), is(false));
        assertThat(detail.getDisplayName(), is(displayName));
        assertThat(detail.getIconClassName(), notNullValue());
    }

    @Test
    void downstreamBuildsThatWereAllDeletedAreNotShown() throws Exception {
        Builds builds = upstreamAndDownstream();
        for (FreeStyleBuild b : List.copyOf(builds.downstream.getParent().getBuilds())) {
            b.delete();
        }
        newPages();

        assertThat(new DownstreamBuildsDetail(builds.upstream).isEmpty(), is(true));
        assertThat(detailsText(page(builds.upstream.getUrl(), false)), not(containsString("downstream build")));
    }

    private record Builds(FreeStyleBuild upstream, FreeStyleBuild downstream) {}

    /**
     * Two builds each of an upstream project and of a downstream project that uses its artifact,
     * so the second downstream build's dependency changed from the first upstream build to the second.
     */
    private Builds upstreamAndDownstream() throws Exception {
        FreeStyleProject upstream = j.createFreeStyleProject("upstream");
        FreeStyleProject downstream = j.createFreeStyleProject("downstream");
        fingerprinted(upstream, build -> "artifact of #" + build.getNumber());
        fingerprinted(downstream, build -> "artifact of #" + upstream.getLastBuild().getNumber());

        for (int i = 0; i < 2; i++) {
            j.buildAndAssertSuccess(upstream);
            j.buildAndAssertSuccess(downstream);
        }
        j.jenkins.rebuildDependencyGraph();
        return new Builds(upstream.getBuildByNumber(2), downstream.getBuildByNumber(2));
    }

    private static void fingerprinted(FreeStyleProject project, Function<AbstractBuild<?, ?>, String> content) {
        project.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener) throws InterruptedException, IOException {
                build.getWorkspace().child("artifact.txt").write(content.apply(build), "UTF-8");
                return true;
            }
        });
        project.getPublishersList().add(new Fingerprinter("artifact.txt"));
    }

    private static void newPages() throws IOException {
        pages("true");
    }

    private static void classicPages() throws IOException {
        pages("false");
    }

    private static void pages(String newPages) throws IOException {
        User.getById("alice", false).addProperty(new UserExperimentalFlagsProperty(Map.of(
                "new-job-page.flag", newPages,
                "new-build-page.flag", newPages)));
    }

    private HtmlPage page(String url, boolean javaScript) throws Exception {
        // JenkinsRule closes the web client after the test
        return j.createWebClient().withJavaScriptEnabled(javaScript).login("alice").goTo(url);
    }

    private static String detailsText(HtmlPage page) {
        return page.querySelectorAll(".jenkins-details").stream()
                .map(DomNode::getTextContent)
                .reduce("", String::concat)
                .replaceAll("\\s+", " ");
    }

    private static List<DomNode> legacyCards(HtmlPage page) {
        return page.querySelectorAll(".jenkins-card").stream()
                .filter(card -> card.querySelector(".jenkins-card__title").getTextContent().strip().equals("Legacy"))
                .toList();
    }

    @TestExtension({"dialogListsTheItemsBySection", "emptyRelatedItemsDetailIsHidden"})
    public static class RelatedThingsFactory extends DetailFactory<Run> {
        @Override
        public Class<Run> type() {
            return Run.class;
        }

        @NonNull
        @Override
        public List<? extends Detail> createFor(@NonNull Run target) {
            return List.of(new RelatedThingsDetail(target), new NothingRelatedDetail(target));
        }
    }

    private static final class RelatedThingsDetail extends RelatedItemsDetail {
        RelatedThingsDetail(Run<?, ?> run) {
            super(run);
        }

        @NonNull
        @Override
        protected List<RelatedItem> computeItems() {
            Run<?, ?> run = (Run<?, ?>) getObject();
            return List.of(
                    RelatedItem.of(run).withSection("Things"),
                    RelatedItem.of(run).withDescription("first in line"),
                    new RelatedItem("Not a link", null, "symbol-help-circle").withSection("Things"),
                    RelatedItem.of(User.getById("alice", false)).withSection("People"));
        }

        @Override
        public String getIconClassName() {
            return "symbol-link";
        }

        @Override
        public String getDisplayName() {
            return getItems().size() + " related things";
        }
    }

    private static final class NothingRelatedDetail extends RelatedItemsDetail {
        NothingRelatedDetail(Run<?, ?> run) {
            super(run);
        }

        @NonNull
        @Override
        protected List<RelatedItem> computeItems() {
            return List.of();
        }

        @Override
        public String getIconClassName() {
            return "symbol-link";
        }

        @Override
        public String getDisplayName() {
            return "nothing related";
        }
    }

    @TestExtension("tableDetailShowsItsRowsInADialog")
    public static class TablesFactory extends DetailFactory<Run> {
        @Override
        public Class<Run> type() {
            return Run.class;
        }

        @NonNull
        @Override
        public List<? extends Detail> createFor(@NonNull Run target) {
            return List.of(new ImagesDetail(target, List.of(
                            List.of(TableDetail.Cell.link("jenkins/jenkins", "images/jenkins"), TableDetail.Cell.of("lts")),
                            List.of(TableDetail.Cell.of("alpine"), TableDetail.Cell.of("3")))),
                    new ImagesDetail(target, List.of()));
        }
    }

    private static final class ImagesDetail extends TableDetail {
        private final List<List<Cell>> rows;

        ImagesDetail(Run<?, ?> run, List<List<Cell>> rows) {
            super(run);
            this.rows = rows;
        }

        @NonNull
        @Override
        public List<String> getColumns() {
            return List.of("Image", "Tag");
        }

        @NonNull
        @Override
        protected List<List<Cell>> computeRows() {
            return rows;
        }

        @Override
        public String getIconClassName() {
            return "symbol-cube";
        }

        @Override
        public String getDisplayName() {
            return rows.isEmpty() ? "Empty table" : getRows().size() + " images";
        }
    }

    @TestExtension("linkDetailsResolveTheirLinks")
    public static class LinksFactory extends DetailFactory<Run> {
        @Override
        public Class<Run> type() {
            return Run.class;
        }

        @NonNull
        @Override
        public List<? extends Detail> createFor(@NonNull Run target) {
            return List.of(
                    new LinkDetail(target, "symbol-document-text", "Relative", "report/"),
                    new LinkDetail(target, "symbol-settings", "Root", "/manage/"),
                    new LinkDetail(target, "symbol-link", "Absolute", "https://example.com/dashboard"));
        }
    }

    @TestExtension({"prominentActionsAreDetailsOnTheNewJobPage", "prominentActionsStayInTheClassicJobPage"})
    public static class PublishedReportFactory extends TransientActionFactory<FreeStyleProject> {
        @Override
        public Class<FreeStyleProject> type() {
            return FreeStyleProject.class;
        }

        @NonNull
        @Override
        public Collection<? extends Action> createFor(@NonNull FreeStyleProject target) {
            return List.of(new PublishedReport(), new DataWithoutPage());
        }
    }

    public static class PublishedReport implements ProminentProjectAction {
        @Override
        public String getIconFileName() {
            return "symbol-document-text";
        }

        @Override
        public String getDisplayName() {
            return "Published report";
        }

        @Override
        public String getUrlName() {
            return "published-report";
        }
    }

    /**
     * A prominent action without an icon, such as one that only exposes data in the API.
     */
    public static class DataWithoutPage implements ProminentProjectAction {
        @Override
        public String getIconFileName() {
            return null;
        }

        @Override
        public String getDisplayName() {
            return "Data without a page";
        }

        @Override
        public String getUrlName() {
            return "data";
        }
    }
}
