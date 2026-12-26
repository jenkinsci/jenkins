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

package jenkins.model;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.model.FreeStyleProject;
import hudson.model.Job;
import hudson.model.JobProperty;
import hudson.model.JobPropertyDescriptor;
import hudson.model.User;
import java.util.List;
import java.util.Map;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import org.htmlunit.html.DomElement;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * The reasons a job is disabled, in the banner that says it is disabled.
 */
@WithJenkins
class DisabledReasonTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        User.getById("legacy", true)
                .addProperty(new UserExperimentalFlagsProperty(Map.of("new-job-page.flag", "false")));
    }

    @Test
    void newJobPageBannerShowsReasons() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        p.addProperty(new MarkerProperty());
        p.disable();

        DomElement banner = page(p, "alice").getElementById("disabled-banner");

        assertThat(banner, notNullValue());
        assertThat(reasonTitles(banner), contains("Disabled for maintenance", "Disabled by the administrator"));
        DomElement link = banner.querySelector(".app-disabled-banner__reason a");
        assertThat("the description view is rendered", link.getAttribute("href"), is("https://example.com/admin"));
    }

    @Test
    void classicJobPageNoticeShowsReasons() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        p.addProperty(new MarkerProperty());
        p.disable();

        DomElement notice = page(p, "legacy").querySelector(".warning");

        assertThat(notice, notNullValue());
        assertThat(reasonTitles(notice), contains("Disabled for maintenance", "Disabled by the administrator"));
    }

    @Test
    void enabledJobHasNoReasons() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        p.addProperty(new MarkerProperty());

        HtmlPage page = page(p, "alice");

        assertThat(page.getElementById("disabled-banner"), nullValue());
        assertThat(page.querySelectorAll(".app-disabled-banner__reason"), empty());
    }

    @Test
    void disabledJobWithoutReasonsShowsTitleOnly() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        p.disable();

        DomElement banner = page(p, "alice").getElementById("disabled-banner");

        assertThat(banner, notNullValue());
        assertThat(banner.querySelectorAll(".app-disabled-banner__reason"), empty());
    }

    private static List<String> reasonTitles(DomElement container) {
        return container.querySelectorAll(".app-disabled-banner__reason-title").stream()
                .map(e -> e.getTextContent().strip())
                .toList();
    }

    /**
     * HtmlUnit cannot compile the scripts of the new job page, so the tests read the markup without JavaScript.
     */
    private HtmlPage page(Job<?, ?> job, String user) throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().withJavaScriptEnabled(false).login(user)) {
            return wc.getPage(job);
        }
    }

    public static class MarkerProperty extends JobProperty<Job<?, ?>> {
        @TestExtension
        public static class DescriptorImpl extends JobPropertyDescriptor {}
    }

    private static final class TextReason extends DisabledReason {
        TextReason(Job<?, ?> job) {
            super(job);
        }

        @NonNull
        @Override
        public String getDisplayName() {
            return "Disabled for maintenance";
        }
    }

    public static final class LinkedReason extends DisabledReason {
        LinkedReason(Job<?, ?> job) {
            super(job);
        }

        @NonNull
        @Override
        public String getDisplayName() {
            return "Disabled by the administrator";
        }
    }

    @TestExtension
    public static class Reasons extends DisabledReasonFactory {
        @NonNull
        @Override
        public List<? extends DisabledReason> createFor(@NonNull Job<?, ?> job) {
            if (job.getProperty(MarkerProperty.class) == null) {
                return List.of();
            }
            return List.of(new TextReason(job), new LinkedReason(job));
        }
    }
}
