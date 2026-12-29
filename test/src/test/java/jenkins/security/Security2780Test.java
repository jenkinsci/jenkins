package jenkins.security;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertFalse;

import hudson.model.FreeStyleProject;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import jenkins.model.dashboard.DashboardFlag;
import org.htmlunit.ScriptResult;
import org.htmlunit.html.DomNode;
import org.htmlunit.html.HtmlElement;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class Security2780Test {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    @Test
    void buildButtonTooltipHasNoXss() throws Exception {
        FreeStyleProject project = this.j.createFreeStyleProject();
        project.setDisplayName("<img src=x onerror=alert(1)>");
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        DashboardFlag.forUser("alice", false);
        JenkinsRule.WebClient wc = this.j.createWebClient().login("alice");

        AtomicBoolean alertTriggered = new AtomicBoolean(false);
        wc.setAlertHandler((p, s) -> alertTriggered.set(true));
        HtmlPage page = wc.goTo("");
        page.executeJavaScript("document.querySelector('.jenkins-table a.jenkins-button')._tippy.show()");
        wc.waitForBackgroundJavaScript(2000L);
        ScriptResult result = page.executeJavaScript("document.querySelector('.tippy-content').innerHTML;");
        Object jsResult = result.getJavaScriptResult();
        assertThat(jsResult, instanceOf(String.class));
        String jsResultString = (String) jsResult;

        assertThat("No unsafe HTML expected in the tooltip", jsResultString, not(containsString("<img")));
        assertThat("Safe HTML expected in the tooltip", jsResultString, containsString("Schedule a Build for &lt;img"));
        assertFalse(alertTriggered.get(), "No alert expected");
    }

    @Test
    void newDashboardHasNoXss() throws Exception {
        FreeStyleProject project = j.createFreeStyleProject();
        project.setDisplayName(PAYLOAD);
        j.buildAndAssertSuccess(project);
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        DashboardFlag.forUser("alice", true);
        JenkinsRule.WebClient wc = j.createWebClient().login("alice");

        AtomicBoolean alertTriggered = new AtomicBoolean(false);
        wc.setAlertHandler((p, s) -> alertTriggered.set(true));
        // the Recent tab lists its build, the All tab the project
        for (String url : new String[] {"", "all/"}) {
            HtmlPage page = wc.goTo(url);
            wc.waitForBackgroundJavaScript(2000L);
            List<DomNode> labels = page.querySelectorAll(".jenkins-item-list__item__label");
            assertThat(url, labels, not(empty()));
            assertThat("the name shows as text on " + url, labels.get(0).getTextContent(), containsString(PAYLOAD));
            assertThat(url, page.querySelector("img[src='x']"), nullValue());
            assertFalse(alertTriggered.get(), "No alert expected on " + url);
        }

        // the dialog that confirms deleting it from its row's menu, whose title the script sets from the name
        HtmlPage page = wc.goTo("all/");
        wc.waitForBackgroundJavaScript(2000L);
        HtmlElement menuButton = page.querySelector(".jenkins-item-list__item [data-testid='app-bar-overflow-button']");
        assertThat(menuButton, notNullValue());
        menuButton.click();
        wc.waitForBackgroundJavaScript(1000L);
        HtmlElement delete = page.querySelectorAll(".jenkins-dropdown__item").stream()
                .filter(HtmlElement.class::isInstance)
                .map(HtmlElement.class::cast)
                .filter(e -> e.getTextContent().contains("Delete"))
                .findFirst().orElseThrow(() -> new AssertionError("the row's menu offers to delete it"));
        delete.click();
        wc.waitForBackgroundJavaScript(1000L);
        DomNode title = page.querySelector("dialog .jenkins-dialog__title span");
        assertThat(title, notNullValue());
        assertThat(title.getTextContent(), containsString(PAYLOAD));
        assertThat(page.querySelector("img[src='x']"), nullValue());
        assertFalse(alertTriggered.get(), "No alert expected in the delete dialog");
    }

    private static final String PAYLOAD = "<img src=x onerror=alert(1)>";
}
