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

package lib.form;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.ExtensionList;
import hudson.model.Describable;
import hudson.model.Descriptor;
import hudson.model.UnprotectedRootAction;
import java.util.List;
import java.util.Objects;
import jenkins.model.Jenkins;
import org.htmlunit.html.HtmlAnchor;
import org.htmlunit.html.HtmlElement;
import org.htmlunit.html.HtmlElementUtil;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.kohsuke.stapler.HttpResponse;
import org.kohsuke.stapler.HttpResponses;
import org.kohsuke.stapler.QueryParameter;

@WithJenkins
class HelpAreaTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    @Test
    @Issue("JENKINS-72749")
    void helpTextRendersInOwnHelpAreaForNestedAndRepeatedEntries() throws Exception {
        RootActionImpl root = ExtensionList.lookupSingleton(RootActionImpl.class);
        root.items = List.of(new TraitOne(), new TraitTwo());
        root.descriptors = List.of(
                ExtensionList.lookupSingleton(TraitOne.DescriptorImpl.class),
                ExtensionList.lookupSingleton(TraitTwo.DescriptorImpl.class));

        JenkinsRule.WebClient wc = j.createWebClient();
        HtmlPage page = wc.goTo("help-area-test");

        clickAndAssertHelp(
                wc,
                page,
                "#outer-behaviours > .jenkins-form-item > .jenkins-form-label > a.jenkins-help-button",
                "#outer-behaviours > .jenkins-form-item > .help-area",
                "Help: outer");

        clickAndAssertHelp(
                wc,
                page,
                "#outer-behaviours .repeated-chunk:nth-of-type(1) > .repeated-chunk__header > a.jenkins-help-button",
                "#outer-behaviours .repeated-chunk:nth-of-type(1) > .help-area",
                "Help: trait1");

        clickAndAssertHelp(
                wc,
                page,
                "#outer-behaviours .repeated-chunk:nth-of-type(2) > .repeated-chunk__header > a.jenkins-help-button",
                "#outer-behaviours .repeated-chunk:nth-of-type(2) > .help-area",
                "Help: trait2");

        clickAndAssertHelp(
                wc,
                page,
                "#outer-behaviours .repeated-chunk:nth-of-type(1) .jenkins-repeated-chunk__content a.jenkins-help-button",
                "#outer-behaviours .repeated-chunk:nth-of-type(1) .jenkins-repeated-chunk__content .help-area",
                "Help: nested");

        clickAndAssertHelp(
                wc,
                page,
                "#titleless-outer > .jenkins-form-item > .setting-main.help-sibling > a.jenkins-help-button",
                "#titleless-outer > .jenkins-form-item > .help-area",
                "Help: titleless");

        clickAndAssertHelp(
                wc,
                page,
                "#radio-outer > .jenkins-form-item > .jenkins-form-label > a.jenkins-help-button",
                "#radio-outer > .jenkins-form-item > .help-area",
                "Help: radio-outer");

        clickAndAssertHelp(
                wc,
                page,
                "#wrapped-chunks .repeated-chunk:nth-of-type(2) a.jenkins-help-button",
                "#wrapped-chunks .repeated-chunk:nth-of-type(2) > .help-area",
                "Help: wrapped-2");

        Object validationMatch = page.executeJavaScript(
                        "findFollowingTR(document.getElementById('outer-validation-input'), 'validation-error-area')"
                                + " === document.querySelector('#validation-outer > .jenkins-form-item > .validation-error-area')")
                .getJavaScriptResult();
        assertEquals(Boolean.TRUE, validationMatch);
    }

    private static void clickAndAssertHelp(
            JenkinsRule.WebClient wc,
            HtmlPage page,
            String buttonSelector,
            String expectedAreaSelector,
            String expectedText)
            throws Exception {
        HtmlAnchor button = Objects.requireNonNull(page.querySelector(buttonSelector), buttonSelector);
        HtmlElement area = Objects.requireNonNull(page.querySelector(expectedAreaSelector), expectedAreaSelector);
        HtmlElementUtil.click(button);
        wc.waitForBackgroundJavaScript(5000);
        assertTrue(area.isDisplayed(), () -> "Expected help-area visible for " + expectedAreaSelector);
        assertThat(area.getTextContent(), containsString(expectedText));
    }

    public static class TraitOne implements Describable<TraitOne> {
        public String getValue() {
            return "";
        }

        @Override
        public Descriptor<TraitOne> getDescriptor() {
            return Jenkins.get().getDescriptorByType(DescriptorImpl.class);
        }

        @TestExtension
        public static class DescriptorImpl extends Descriptor<TraitOne> {
            @NonNull
            @Override
            public String getDisplayName() {
                return "Trait One";
            }

            @Override
            public String getHelpFile() {
                return "/help-area-test/help?id=trait1";
            }
        }
    }

    public static class TraitTwo implements Describable<TraitTwo> {
        @Override
        public Descriptor<TraitTwo> getDescriptor() {
            return Jenkins.get().getDescriptorByType(DescriptorImpl.class);
        }

        @TestExtension
        public static class DescriptorImpl extends Descriptor<TraitTwo> {
            @NonNull
            @Override
            public String getDisplayName() {
                return "Trait Two";
            }

            @Override
            public String getHelpFile() {
                return "/help-area-test/help?id=trait2";
            }
        }
    }

    @TestExtension
    public static class RootActionImpl implements UnprotectedRootAction {
        public List<Describable<?>> items = List.of();
        public List<Descriptor<?>> descriptors = List.of();

        public HttpResponse doHelp(@QueryParameter String id) {
            return HttpResponses.html("<div>Help: " + id + "</div>");
        }

        @Override
        @CheckForNull
        public String getIconFileName() {
            return null;
        }

        @Override
        @CheckForNull
        public String getDisplayName() {
            return null;
        }

        @Override
        public String getUrlName() {
            return "help-area-test";
        }
    }
}
