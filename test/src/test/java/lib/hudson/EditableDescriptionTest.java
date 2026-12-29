/*
 * The MIT License
 *
 * Copyright (c) 2026, Tim Jacomb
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

package lib.hudson;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

import hudson.model.InvisibleAction;
import hudson.model.RootAction;
import java.util.List;
import org.htmlunit.html.DomElement;
import org.htmlunit.html.DomNode;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class EditableDescriptionTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    @Test
    void submitsTheDescriptionToTheGivenUrl() throws Exception {
        HtmlPage page = j.createWebClient().goTo("editable-description");
        List<DomElement> buttons = buttons(page);
        assertThat(buttons.get(0).getAttribute("data-url"), is(j.contextPath + "/somewhere/submitDescription"));
        // Without one, to that of the page
        assertThat(buttons.get(1).getAttribute("data-url"), is("submitDescription"));
    }

    @Test
    void compactButtonIsNamedByItsLabel() throws Exception {
        HtmlPage page = j.createWebClient().goTo("editable-description");
        List<DomElement> buttons = buttons(page);
        assertThat(buttons.get(1).getAttribute("aria-label"), is("Add description"));
        assertThat(buttons.get(0).hasAttribute("aria-label"), is(false));
    }

    private static List<DomElement> buttons(HtmlPage page) {
        return page.querySelectorAll("a[data-add-label]").stream().map(DomNode.class::cast).map(DomElement.class::cast).toList();
    }

    @TestExtension
    public static class TestRootAction extends InvisibleAction implements RootAction {

        @Override
        public String getUrlName() {
            return "editable-description";
        }
    }
}
