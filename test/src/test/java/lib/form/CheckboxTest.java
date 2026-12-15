package lib.form;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.model.InvisibleAction;
import hudson.model.RootAction;
import java.io.IOException;
import org.htmlunit.html.DomNodeUtil;
import org.htmlunit.html.HtmlElement;
import org.htmlunit.html.HtmlForm;
import org.htmlunit.html.HtmlInput;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.xml.sax.SAXException;

/**
 * Tests the accessible name of checkboxes rendered by {@code lib/form/checkbox.jelly}.
 */
@WithJenkins
class CheckboxTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    @Test
    @Issue("28081")
    void accessibleNames() throws IOException, SAXException {
        HtmlPage page = j.createWebClient().goTo("accessibleName");
        HtmlForm form = page.getFormByName("config");

        assertAll(
                () -> assertAccessibleName(page, form, "ownTitle", "Own title"),
                () -> assertAccessibleName(page, form, "entryTitle", "Entry title"),
                () -> assertAccessibleName(page, form, "feature", "Enable feature"),
                () -> {
                    HtmlInput noText = form.getInputByName("noText");
                    assertFalse(noText.hasAttribute("aria-label"),
                            "a checkbox without visible text must not get an empty accessible name");
                },
                () -> {
                    HtmlInput tooltipOnly = form.getInputByName("tooltipOnly");
                    assertFalse(tooltipOnly.hasAttribute("aria-label"),
                            "a tooltip must not become the accessible name");
                    assertEquals("Tooltip text", tooltipOnly.getAttribute("title"));
                });
    }

    @Test
    @Issue("28081")
    void labelClickTogglesCheckboxExactlyOnce() throws IOException, SAXException {
        HtmlPage page = j.createWebClient().goTo("accessibleName");
        HtmlInput feature = page.getFormByName("config").getInputByName("feature");
        HtmlElement label = getLabel(page, "feature");

        assertFalse(feature.isChecked());
        label.click();
        assertTrue(feature.isChecked(), "clicking the label must toggle the checkbox exactly once");
        label.click();
        assertFalse(feature.isChecked(), "clicking the label again must toggle the checkbox exactly once");
    }

    private static void assertAccessibleName(HtmlPage page, HtmlForm form, String name, String expected) {
        HtmlInput input = form.getInputByName(name);
        assertEquals(expected, getLabel(page, name).getTextContent().trim(),
                "visible label text for " + name);
        assertEquals(expected, input.getAttribute("aria-label"), "accessible name for " + name);
    }

    private static HtmlElement getLabel(HtmlPage page, String name) {
        return DomNodeUtil.selectSingleNode(page, "//INPUT[@name='" + name + "']/following-sibling::LABEL");
    }

    @TestExtension({"accessibleNames", "labelClickTogglesCheckboxExactlyOnce"})
    public static class AccessibleName extends InvisibleAction implements RootAction {
        @Override
        public String getUrlName() {
            return "accessibleName";
        }
    }
}
