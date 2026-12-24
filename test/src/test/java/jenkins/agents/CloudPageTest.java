package jenkins.agents;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.model.Action;
import hudson.model.Descriptor;
import hudson.model.Label;
import hudson.slaves.AbstractCloudImpl;
import hudson.slaves.Cloud;
import hudson.slaves.NodeProvisioner;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import jenkins.model.Jenkins;
import jenkins.model.Tab;
import jenkins.model.TransientActionFactory;
import org.htmlunit.html.DomElement;
import org.htmlunit.html.DomNode;
import org.htmlunit.html.HtmlAnchor;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.kohsuke.stapler.StaplerResponse2;

/**
 * A cloud's page, and the clouds page.
 */
@WithJenkins
class CloudPageTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.ADMINISTER).everywhere().to("admin"));
        j.jenkins.clouds.add(new ACloud("a"));
    }

    @Test
    void cloudPageHasTabsUnderManageJenkins() throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().login("admin")) {
            HtmlPage page = wc.goTo("cloud/a/");
            assertThat(page.querySelector(".app-build-bar h1").getTextContent(), is("a"));
            assertThat(tabs(page), contains("Overview " + j.contextPath + "/cloud/a/",
                    "Report " + j.contextPath + "/cloud/a/report"));
            assertThat(page.querySelector(".jenkins-tabs__tab--selected").getTextContent().trim(), is("Overview"));
            // the side panel of Manage Jenkins, with the boxes of the cloud's actions
            assertThat(page.querySelector("#settings-search-bar"), notNullValue());
            assertThat(page.querySelector("#side-panel").getTextContent(), containsString("Agents of this cloud"));

            HtmlPage configure = wc.goTo("cloud/a/configure");
            assertThat(configure.querySelector(".app-build-bar h1").getTextContent(), is("a"));
            assertThat(configure.getFormByName("config"), notNullValue());
            // the cloud's actions, Configure and Delete, are on its other pages, but not on its configuration page
            assertThat(page.querySelector(".app-build-bar__controls"), notNullValue());
            assertThat(configure.querySelector(".app-build-bar__controls"), nullValue());
        }
    }

    @Test
    void cloudWithItsOwnSidePanelKeepsIt() throws Exception {
        j.jenkins.clouds.add(new SidePanelCloud("b"));
        try (JenkinsRule.WebClient wc = j.createWebClient().login("admin")) {
            HtmlPage page = wc.goTo("cloud/b/");
            assertThat(page.querySelector("h1").getTextContent().trim(), is("Cloud b"));
            assertThat(page.querySelector(".jenkins-tabs"), nullValue());
            assertThat(page.getAnchorByText("Templates").getHrefAttribute(), is("templates"));

            HtmlPage configure = wc.goTo("cloud/b/configure");
            assertThat(configure.querySelector(".app-build-bar"), nullValue());
            assertThat(configure.getAnchorByText("Templates"), notNullValue());

            String items = wc.goTo("cloud/b/contextMenu", "application/json").getWebResponse().getContentAsString();
            assertThat(items, containsString("Templates"));
        }
    }

    @Test
    void cloudsPageShowsButtonsOfPlugins() throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().login("admin")) {
            HtmlPage page = wc.goTo("manage/cloud/");
            assertThat(page.getAnchorByText("Report on all clouds").getHrefAttribute(),
                    is(j.contextPath + "/manage/cloud-report/"));
            // an action with a relative URL has its page below the clouds page
            HtmlAnchor summary = page.getAnchorByText("Summary");
            // an action without an icon is hidden
            assertThat(page.getAnchors().stream().map(HtmlAnchor::getTextContent).map(String::trim).toList(),
                    not(hasItem("Hidden")));
            assertThat(summary.getHrefAttribute(), is(j.contextPath + "/manage/cloud/summary"));
            assertThat(summary.click().getWebResponse().getContentAsString(), containsString("summary of all clouds"));
            // and so does one without an icon
            assertThat(wc.goTo("manage/cloud/hidden", "text/plain").getWebResponse().getContentAsString(),
                    is("hidden page"));
            // a cloud is still found by its name
            assertThat(wc.goTo("manage/cloud/a/").getWebResponse().getStatusCode(), is(200));
        }
    }

    @Test
    void cloudsPageRowMenuHasTheCloudPageMenu() throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().login("admin")) {
            HtmlPage page = wc.goTo("manage/cloud/");
            DomElement menu = page.querySelector(".app-cloud-item__actions .jenkins-jumplist-link");
            assertThat(menu.getAttribute("data-jumplist-type"), is("menu"));
            String items = wc.goTo("cloud/a/contextMenu?menu-only=true", "application/json")
                    .getWebResponse().getContentAsString();
            assertThat(items, containsString("Delete Cloud"));
        }
    }

    // without an icon, as an action is when the user may not use it
    public static final class HiddenAction implements Action {

        @Override
        public String getIconFileName() {
            return null;
        }

        @Override
        public String getDisplayName() {
            return "Hidden";
        }

        @Override
        public String getUrlName() {
            return "hidden";
        }

        public void doIndex(StaplerResponse2 rsp) throws IOException {
            rsp.setContentType("text/plain");
            rsp.getWriter().print("hidden page");
        }
    }

    public static final class SummaryAction implements Action {

        @Override
        public String getIconFileName() {
            return "symbol-analytics";
        }

        @Override
        public String getDisplayName() {
            return "Summary";
        }

        @Override
        public String getUrlName() {
            return "summary";
        }

        public void doIndex(StaplerResponse2 rsp) throws IOException {
            rsp.setContentType("text/plain");
            rsp.getWriter().print("summary of all clouds");
        }
    }

    public static final class BoxAction implements Action {

        @Override
        public String getIconFileName() {
            return null;
        }

        @Override
        public String getDisplayName() {
            return "Box";
        }

        @Override
        public String getUrlName() {
            return null;
        }
    }

    private static List<String> tabs(HtmlPage page) {
        List<String> tabs = new ArrayList<>();
        for (DomNode tab : page.querySelectorAll(".jenkins-tabs__tab")) {
            tabs.add(tab.getTextContent().trim() + " " + tab.getAttributes().getNamedItem("href").getNodeValue());
        }
        return tabs;
    }

    public static final class ACloud extends AbstractCloudImpl {

        ACloud(String name) {
            super(name, "0");
        }

        @Override
        public Collection<NodeProvisioner.PlannedNode> provision(Label label, int excessWorkload) {
            return Collections.emptyList();
        }

        @Override
        public boolean canProvision(Label label) {
            return false;
        }

        // The clouds page lists the clouds only when a kind of cloud is installed
        @TestExtension("cloudsPageRowMenuHasTheCloudPageMenu")
        public static final class DescriptorImpl extends Descriptor<Cloud> {}
    }

    public static final class SidePanelCloud extends AbstractCloudImpl {

        SidePanelCloud(String name) {
            super(name, "0");
        }

        @Override
        public Collection<NodeProvisioner.PlannedNode> provision(Label label, int excessWorkload) {
            return Collections.emptyList();
        }

        @Override
        public boolean canProvision(Label label) {
            return false;
        }
    }

    public static final class ReportTab extends Tab {

        ReportTab(Cloud cloud) {
            super(cloud);
        }

        @Override
        public String getIconFileName() {
            return "symbol-analytics";
        }

        @Override
        public String getDisplayName() {
            return "Report";
        }

        @Override
        public String getUrlName() {
            return "report";
        }
    }

    @TestExtension
    public static final class ReportTabFactory extends TransientActionFactory<Cloud> {

        @Override
        public Class<Cloud> type() {
            return Cloud.class;
        }

        @NonNull
        @Override
        public Collection<? extends Action> createFor(@NonNull Cloud target) {
            return Set.of(new ReportTab(target), new BoxAction());
        }
    }

    @TestExtension
    public static final class ReportButtonFactory extends TransientActionFactory<CloudSet> {

        @Override
        public Class<CloudSet> type() {
            return CloudSet.class;
        }

        @NonNull
        @Override
        public Collection<? extends Action> createFor(@NonNull CloudSet target) {
            return Set.of(new SummaryAction(), new HiddenAction(), new Action() {
                @Override
                public String getIconFileName() {
                    return "symbol-analytics";
                }

                @Override
                public String getDisplayName() {
                    return "Report on all clouds";
                }

                @Override
                public String getUrlName() {
                    return "/manage/cloud-report/";
                }
            });
        }
    }
}
