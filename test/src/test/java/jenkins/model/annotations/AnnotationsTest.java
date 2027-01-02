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

package jenkins.model.annotations;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Functions;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.InvisibleAction;
import hudson.model.Job;
import hudson.model.PaneStatusProperties;
import hudson.model.Run;
import hudson.model.User;
import hudson.security.ACL;
import hudson.security.ACLContext;
import java.net.URL;
import java.util.List;
import java.util.Map;
import jenkins.management.Badge;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;
import org.htmlunit.HttpMethod;
import org.htmlunit.WebRequest;
import org.htmlunit.html.DomElement;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * The annotations card on the overviews of the new job and build pages.
 */
@WithJenkins
class AnnotationsTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        User.getById("alice", true)
                .addProperty(new UserExperimentalFlagsProperty(Map.of("new-build-page.flag", "true")));
        User.getById("legacy", true)
                .addProperty(new UserExperimentalFlagsProperty(Map.of("new-job-page.flag", "false", "new-build-page.flag", "false")));
    }

    @Test
    void annotationsAreSortedBySeverity() throws Exception {
        FreeStyleBuild b = j.buildAndAssertSuccess(j.createFreeStyleProject());
        b.addAction(new Marker());

        assertThat(
                Functions.getAnnotationsFor(b).stream().map(Annotation::getDisplayName).toList(),
                contains("Build danger", "Build warning", "Build info"));
    }

    @Test
    void objectWithoutAnnotationsHasNoCard() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        FreeStyleBuild b = j.buildAndAssertSuccess(p);

        assertThat(Functions.getAnnotationsFor(b), empty());
        assertThat(card(p.getUrl()), nullValue());
        assertThat(card(b.getUrl()), nullValue());
    }

    @Test
    void buildPageShowsAnnotations() throws Exception {
        FreeStyleBuild b = j.buildAndAssertSuccess(j.createFreeStyleProject());
        b.addAction(new Marker());

        DomElement card = card(b.getUrl());

        assertThat(card, notNullValue());
        assertThat(card.getTextContent(), containsString("Annotations"));
        assertThat(
                card.querySelectorAll(".app-annotations__title").stream()
                        .map(e -> e.getTextContent().strip())
                        .toList(),
                contains("Build danger", "Build warning", "Build info"));
        assertThat(
                ((DomElement) card.querySelector(".app-annotations__icon")).getAttribute("class"),
                containsString("jenkins-!-danger-color"));
        assertThat(
                "the severity is told to screen readers, not only by color and icon",
                card.querySelectorAll(".app-annotations__icon .jenkins-visually-hidden").stream()
                        .map(e -> e.getTextContent().strip())
                        .toList(),
                contains("Error", "Warning", "Information"));
        DomElement link = card.querySelector(".app-annotations__title a");
        assertThat(link.getTextContent().strip(), is("Build info"));
        assertThat(link.getAttribute("href"), is("https://example.com/info"));
    }

    @Test
    void cardIsExpandedUntilTheUserCollapsesIt() throws Exception {
        FreeStyleBuild b = j.buildAndAssertSuccess(j.createFreeStyleProject());
        b.addAction(new Marker());

        DomElement details = card(b.getUrl()).querySelector(".app-annotations__details");
        assertThat(details.hasAttribute("open"), is(true));
        assertThat(details.getAttribute("data-collapsed"), is("false"));

        try (ACLContext ignored = ACL.as(User.getById("alice", false))) {
            PaneStatusProperties.forCurrentUser().toggleCollapsed("annotations");
        }

        details = card(b.getUrl()).querySelector(".app-annotations__details");
        assertThat(details.hasAttribute("open"), is(false));
        assertThat(details.getAttribute("data-collapsed"), is("true"));
        DomElement count = details.querySelector(".app-annotations__count");
        assertThat(((DomElement) count.querySelector(".app-annotations__number")).getTextContent(), is("3"));
        assertThat(count.getAttribute("title"), is("3 annotations"));
        assertThat(count.getAttribute("class"), containsString("jenkins-!-danger-color"));
        assertThat(
                ((DomElement) count.querySelector(".jenkins-visually-hidden")).getTextContent(),
                is("3 annotations, most severe: Error"));
    }

    @Test
    void collapsingTheCardInSeveralPagesKeepsItCollapsed() throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().login("alice")) {
            for (int i = 0; i < 2; i++) {
                toggleCollapse(wc, "&collapsed=true");
            }
            assertThat(isCollapsedFor("alice"), is(true));

            toggleCollapse(wc, "&collapsed=false");
            assertThat(isCollapsedFor("alice"), is(false));

            toggleCollapse(wc, "");
            assertThat("without the state, the pane is toggled", isCollapsedFor("alice"), is(true));
        }
    }

    private void toggleCollapse(JenkinsRule.WebClient wc, String state) throws Exception {
        WebRequest request = new WebRequest(new URL(j.getURL(), "toggleCollapse?paneId=annotations" + state), HttpMethod.POST);
        wc.addCrumb(request);
        wc.setRedirectEnabled(false);
        wc.getOptions().setThrowExceptionOnFailingStatusCode(false);
        wc.getPage(request);
    }

    private static boolean isCollapsedFor(String user) {
        try (ACLContext ignored = ACL.as(User.getById(user, false))) {
            return PaneStatusProperties.forCurrentUser().isCollapsed("annotations");
        }
    }

    @Test
    void jobPageShowsAnnotations() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        p.addProperty(new MarkerProperty());

        DomElement card = card(p.getUrl());

        assertThat(card, notNullValue());
        assertThat(
                card.querySelector(".app-annotations__title").getTextContent().strip(), is("Job warning"));
    }

    @Test
    void classicPagesShowNoCard() throws Exception {
        FreeStyleProject p = j.createFreeStyleProject();
        p.addProperty(new MarkerProperty());
        FreeStyleBuild b = j.buildAndAssertSuccess(p);
        b.addAction(new Marker());

        try (JenkinsRule.WebClient wc = j.createWebClient().withJavaScriptEnabled(false).login("legacy")) {
            for (String url : List.of(p.getUrl(), b.getUrl())) {
                assertThat(wc.goTo(url).querySelector(".app-annotations"), nullValue());
            }
        }
    }

    private DomElement card(String url) throws Exception {
        return page(url).querySelector(".app-annotations");
    }

    /**
     * HtmlUnit cannot compile the scripts of the new pages, so the tests read the markup without JavaScript.
     */
    private HtmlPage page(String url) throws Exception {
        try (JenkinsRule.WebClient wc = j.createWebClient().withJavaScriptEnabled(false).login("alice")) {
            return wc.goTo(url);
        }
    }

    public static class Marker extends InvisibleAction {}

    public static class MarkerProperty extends hudson.model.JobProperty<Job<?, ?>> {
        @TestExtension
        public static class DescriptorImpl extends hudson.model.JobPropertyDescriptor {}
    }

    private static final class TestAnnotation extends Annotation {
        private final String name;
        private final Badge.Severity severity;

        private final String link;

        TestAnnotation(hudson.model.Actionable object, String name, Badge.Severity severity) {
            this(object, name, severity, null);
        }

        TestAnnotation(hudson.model.Actionable object, String name, Badge.Severity severity, String link) {
            super(object);
            this.name = name;
            this.severity = severity;
            this.link = link;
        }

        @Override
        public String getLink() {
            return link;
        }

        @NonNull
        @Override
        public String getDisplayName() {
            return name;
        }

        @NonNull
        @Override
        public Badge.Severity getSeverity() {
            return severity;
        }
    }

    @TestExtension
    public static class BuildAnnotations extends AnnotationFactory<Run> {
        @Override
        public Class<Run> type() {
            return Run.class;
        }

        @NonNull
        @Override
        public List<? extends Annotation> createFor(@NonNull Run target) {
            if (target.getAction(Marker.class) == null) {
                return List.of();
            }
            return List.of(
                    new TestAnnotation(target, "Build info", Badge.Severity.INFO, "https://example.com/info"),
                    new TestAnnotation(target, "Build warning", Badge.Severity.WARNING),
                    new TestAnnotation(target, "Build danger", Badge.Severity.DANGER));
        }
    }

    @TestExtension
    public static class JobAnnotations extends AnnotationFactory<Job> {
        @Override
        public Class<Job> type() {
            return Job.class;
        }

        @NonNull
        @Override
        public List<? extends Annotation> createFor(@NonNull Job target) {
            if (target.getProperty(MarkerProperty.class) == null) {
                return List.of();
            }
            return List.of(new TestAnnotation(target, "Job warning", Badge.Severity.WARNING));
        }
    }
}
