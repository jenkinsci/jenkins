/*
 * The MIT License
 *
 * Copyright (c) 2026, Jenkins contributors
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

package hudson.model;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.htmlunit.WebRequest;
import org.htmlunit.WebResponse;
import org.htmlunit.html.HtmlPage;
import org.htmlunit.html.HtmlSelect;
import org.htmlunit.util.WebConnectionWrapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class LoadStatisticsWebTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    @Test
    @Issue("JENKINS-75692")
    void loadStatisticsLinksHonorTypeQueryParameter() throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            List<String> requestedUrls = new CopyOnWriteArrayList<>();
            wc.setWebConnection(new WebConnectionWrapper(wc.getWebConnection()) {
                @Override
                public WebResponse getResponse(WebRequest request) throws IOException {
                    requestedUrls.add(request.getUrl().toString());
                    return super.getResponse(request);
                }
            });

            // Default (no type parameter) selects "min" without adding ?type= to the URL.
            HtmlPage defaultPage = wc.goTo("load-statistics");
            wc.waitForBackgroundJavaScript(2000);
            HtmlSelect defaultSelect = defaultPage.getHtmlElementById("timespan-select");
            assertEquals(List.of("min"), defaultSelect.getSelectedOptions().stream().map(o -> o.getValueAttribute()).toList());
            assertNull(defaultPage.getUrl().getQuery());
            assertThat(defaultPage.querySelector(".jenkins-load-graph svg"), notNullValue());
            assertThat(requestedUrls, hasItem(containsString("/overallLoad/graphSvg?type=min")));

            // Explicit ?type=sec10 selects "sec10" and fetches the sec10 graph.
            requestedUrls.clear();
            HtmlPage sec10Page = wc.goTo("load-statistics?type=sec10");
            wc.waitForBackgroundJavaScript(2000);
            HtmlSelect sec10Select = sec10Page.getHtmlElementById("timespan-select");
            assertEquals(List.of("sec10"), sec10Select.getSelectedOptions().stream().map(o -> o.getValueAttribute()).toList());
            assertThat(sec10Page.querySelector(".jenkins-load-graph svg"), notNullValue());
            assertThat(requestedUrls, hasItem(containsString("/overallLoad/graphSvg?type=sec10")));

            // Invalid ?type= falls back to "min" without error.
            requestedUrls.clear();
            HtmlPage invalidPage = wc.goTo("load-statistics?type=bogus");
            wc.waitForBackgroundJavaScript(2000);
            HtmlSelect invalidSelect = invalidPage.getHtmlElementById("timespan-select");
            assertEquals(List.of("min"), invalidSelect.getSelectedOptions().stream().map(o -> o.getValueAttribute()).toList());
            assertThat(requestedUrls, hasItem(containsString("/overallLoad/graphSvg?type=min")));

            // Changing the dropdown updates the URL query parameter and loads the new duration graph.
            requestedUrls.clear();
            invalidSelect.setSelectedAttribute("hour", true);
            wc.waitForBackgroundJavaScript(2000);
            assertEquals("type=hour", invalidPage.getUrl().getQuery());
            assertThat(requestedUrls, hasItem(containsString("/overallLoad/graphSvg?type=hour")));

            // Agent load-statistics view also honors ?type=.
            requestedUrls.clear();
            HtmlPage nodePage = wc.goTo("computer/(built-in)/load-statistics?type=hour");
            wc.waitForBackgroundJavaScript(2000);
            HtmlSelect nodeSelect = nodePage.getHtmlElementById("timespan-select");
            assertEquals(List.of("hour"), nodeSelect.getSelectedOptions().stream().map(o -> o.getValueAttribute()).toList());
            assertThat(requestedUrls, hasItem(containsString("/computer/(built-in)/loadStatistics/graphSvg?type=hour")));

            // Label load-statistics view also honors ?type=.
            j.jenkins.getLabelAtom("test-label");
            requestedUrls.clear();
            HtmlPage labelPage = wc.goTo("label/test-label/load-statistics?type=sec10");
            wc.waitForBackgroundJavaScript(2000);
            HtmlSelect labelSelect = labelPage.getHtmlElementById("timespan-select");
            assertEquals(List.of("sec10"), labelSelect.getSelectedOptions().stream().map(o -> o.getValueAttribute()).toList());
            assertThat(requestedUrls, hasItem(containsString("/label/test-label/loadStatistics/graphSvg?type=sec10")));

            // Changing the dropdown preserves unrelated query parameters.
            HtmlPage extraQueryPage = wc.goTo("load-statistics?foo=bar");
            wc.waitForBackgroundJavaScript(2000);
            HtmlSelect extraSelect = extraQueryPage.getHtmlElementById("timespan-select");
            extraSelect.setSelectedAttribute("hour", true);
            wc.waitForBackgroundJavaScript(2000);
            assertEquals("foo=bar&type=hour", extraQueryPage.getUrl().getQuery());
        }
    }
}
