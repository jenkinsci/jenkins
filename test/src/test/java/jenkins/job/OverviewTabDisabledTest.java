package jenkins.job;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import hudson.model.FreeStyleProject;
import hudson.model.Item;
import hudson.model.User;
import java.util.Map;
import jenkins.model.Jenkins;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import org.htmlunit.html.DomElement;
import org.htmlunit.html.HtmlCheckBoxInput;
import org.htmlunit.html.HtmlForm;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class OverviewTabDisabledTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.ADMINISTER).everywhere().to("alice", "legacy")
                .grant(Jenkins.READ, Item.READ).everywhere().to("reader"));
        for (String user : new String[] {"alice", "reader"}) {
            User.getById(user, true)
                    .addProperty(new UserExperimentalFlagsProperty(Map.of("new-job-page.flag", "true")));
        }
        User.getById("legacy", true)
                .addProperty(new UserExperimentalFlagsProperty(Map.of("new-job-page.flag", "false")));
    }

    /**
     * HtmlUnit cannot compile the new job page's builds card script, so its tests read the markup without JavaScript.
     */
    private JenkinsRule.WebClient newJobPageClient(String user) throws Exception {
        JenkinsRule.WebClient wc = j.createWebClient().login(user);
        wc.getOptions().setJavaScriptEnabled(false);
        return wc;
    }

    @Test
    void newJobPageShowsBannerInsteadOfLegacyNotice() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("p");
        p.disable();

        try (JenkinsRule.WebClient wc = newJobPageClient("alice")) {
            HtmlPage page = wc.getPage(p);
            DomElement banner = page.getElementById("disabled-banner");
            assertThat(banner, notNullValue());
            assertThat(banner.getTextContent(), containsString("This project is currently disabled"));
            assertThat(page.querySelectorAll(".warning"), empty());

            HtmlForm form = (HtmlForm) page.getElementById("enable-project");
            assertThat(form.getMethodAttribute(), is("post"));
            assertThat(form.getActionAttribute(), is(j.contextPath + "/" + p.getUrl() + "enable"));
            HtmlCheckBoxInput toggle = page.querySelector("#disabled-banner #enable-disable-project");
            assertThat(toggle.isChecked(), is(false));
        }
    }

    @Test
    void newJobPageToggleEnablesProject() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("p");
        p.disable();

        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            // HtmlUnit cannot compile the builds card script, which the toggle does not need
            wc.getOptions().setThrowExceptionOnScriptError(false);
            HtmlPage page = wc.getPage(p);
            HtmlCheckBoxInput toggle = page.querySelector("#disabled-banner #enable-disable-project");
            toggle.click();
            wc.waitForBackgroundJavaScript(5000);
            assertThat(p.isDisabled(), is(false));
        }
    }

    @Test
    void newJobPageHidesEnableButtonWithoutConfigure() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("p");
        p.disable();

        try (JenkinsRule.WebClient wc = newJobPageClient("reader")) {
            HtmlPage page = wc.getPage(p);
            assertThat(page.getElementById("disabled-banner"), notNullValue());
            assertThat(page.getElementById("enable-project"), nullValue());
            assertThat(page.getElementById("enable-disable-project"), nullValue());
        }
    }

    @Test
    void newJobPageShowsNoBannerWhenEnabled() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("p");

        try (JenkinsRule.WebClient wc = newJobPageClient("alice")) {
            HtmlPage page = wc.getPage(p);
            assertThat(page.getElementById("disabled-banner"), nullValue());
            assertThat(page.asNormalizedText(), not(containsString("This project is currently disabled")));
        }
    }

    @Test
    void legacyJobPageKeepsNotice() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject("p");
        p.disable();

        try (JenkinsRule.WebClient wc = j.createWebClient().login("legacy")) {
            HtmlPage page = wc.getPage(p);
            assertThat(page.getElementById("disabled-banner"), nullValue());
            assertThat(page.querySelectorAll(".warning #enable-project"), hasSize(1));
            assertThat(page.asNormalizedText(), containsString("This project is currently disabled"));

            j.submit((HtmlForm) page.getElementById("enable-project"));
            assertThat(p.isDisabled(), is(false));
        }
    }
}
