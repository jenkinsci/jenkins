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
import static org.hamcrest.Matchers.is;

import hudson.util.ListBoxModel;
import jenkins.model.GlobalConfiguration;
import org.htmlunit.html.HtmlPage;
import org.htmlunit.html.HtmlSelect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.kohsuke.stapler.QueryParameter;

@WithJenkins
class SelectTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    @Test
    void selfDependentSelectKeepsFirstChoiceOfEmptyValue() throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            HtmlPage page = wc.goTo("manage/configure");
            wc.waitForBackgroundJavaScript(2000);
            HtmlSelect select = page.getFormByName("config").getSelectByName("_.provider");
            assertThat(select.getOptionSize(), is(3));
            assertThat(select.getSelectedOptions().get(0).getValueAttribute(), is("local"));

            select.setSelectedAttribute("", true);
            wc.waitForBackgroundJavaScript(2000);

            assertThat(select.getSelectedOptions().get(0).getValueAttribute(), is(""));
        }
    }

    @TestExtension("selfDependentSelectKeepsFirstChoiceOfEmptyValue")
    public static class SelfDependentConfiguration extends GlobalConfiguration {

        public String getProvider() {
            return "local";
        }

        public ListBoxModel doFillProviderItems(@QueryParameter String provider) {
            ListBoxModel items = new ListBoxModel();
            items.add("Default", "");
            items.add("claude", "claude");
            items.add("local", "local");
            return items;
        }
    }
}
