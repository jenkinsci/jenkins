package lib.layout.header;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;

import hudson.model.RootAction;
import java.util.List;
import jenkins.management.Badge;
import org.htmlunit.html.DomElement;
import org.htmlunit.html.DomNode;
import org.htmlunit.html.HtmlElement;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class SecondaryActionTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    @Test
    @Issue("JENKINS-75727")
    void jumplistIsShownAsSubmenu() throws Exception {
        HtmlPage page = openMoreActions();

        HtmlElement item = menuItem(page, "With jumplist");
        assertThat(item.getAttribute("href"), is(j.contextPath + "/with-jumplist"));
        assertThat(item.querySelectorAll(".jenkins-dropdown__item__chevron"), hasSize(1));
        assertThat(item.querySelector(".jenkins-dropdown__item__badge").getTextContent(), is("7"));

        // HtmlUnit doesn't support hover, so clicking opens the submenu instead of following the link
        item.click();
        page.getWebClient().waitForBackgroundJavaScript(1000);

        assertThat(menuItem(page, "First entry").getAttribute("href"), is(j.contextPath + "/with-jumplist/first"));
        assertThat(page.asXml(), containsString("custom-entry"));
    }

    @Test
    void actionWithoutJumplistIsPlainItem() throws Exception {
        HtmlPage page = openMoreActions();

        HtmlElement item = menuItem(page, "Without jumplist");
        assertThat(item.getAttribute("href"), is(j.contextPath + "/without-jumplist"));
        assertThat(item.querySelectorAll(".jenkins-dropdown__item__chevron"), hasSize(0));
    }

    private HtmlPage openMoreActions() throws Exception {
        HtmlPage page = j.createWebClient().goTo("");
        DomElement button = page.getElementById("header-more-actions");
        button.fireEvent("mouseenter");
        ((HtmlElement) button).click();
        page.getWebClient().waitForBackgroundJavaScript(1000);
        return page;
    }

    private static HtmlElement menuItem(HtmlPage page, String label) {
        List<DomNode> labels = page.querySelectorAll(".jenkins-dropdown__item__label").stream()
                .filter(node -> node.getTextContent().equals(label))
                .toList();
        assertThat(labels.stream().map(DomNode::getTextContent).toList(), contains(label));
        return (HtmlElement) labels.get(0).getParentNode();
    }

    @TestExtension
    public static class JumplistAction implements RootAction {
        @Override
        public String getIconFileName() {
            return "symbol-settings";
        }

        @Override
        public String getDisplayName() {
            return "With jumplist";
        }

        @Override
        public String getUrlName() {
            return "with-jumplist";
        }

        @Override
        public Badge getBadge() {
            return new Badge("7", "Seven things", Badge.Severity.WARNING);
        }
    }

    @TestExtension
    public static class PlainAction implements RootAction {
        @Override
        public String getIconFileName() {
            return "symbol-help-circle";
        }

        @Override
        public String getDisplayName() {
            return "Without jumplist";
        }

        @Override
        public String getUrlName() {
            return "without-jumplist";
        }
    }
}
