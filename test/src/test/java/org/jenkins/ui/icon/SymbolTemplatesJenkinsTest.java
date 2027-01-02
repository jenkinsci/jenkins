package org.jenkins.ui.icon;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;

import hudson.model.InvisibleAction;
import hudson.model.RootAction;
import java.net.HttpURLConnection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import jenkins.model.Jenkins;
import org.htmlunit.WebResponse;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class SymbolTemplatesJenkinsTest {

    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("data-symbol-template=\"([^\"]+)\"");
    private static final Pattern TEMPLATE_PATTERN = Pattern.compile("<template id=\"(jenkins-symbol-[^\"]+)\">");

    @Test
    void normalPageRendersTemplatesForEveryPlaceholder(JenkinsRule r) throws Exception {
        JenkinsRule.WebClient wc = webClient(r);
        String html = wc.goTo("").getWebResponse().getContentAsString();

        assertAllPlaceholdersHaveTemplates(html);
    }

    @Test
    void oopsErrorRedispatchHasTemplatesAndDropsAbortedPageTemplates(JenkinsRule r) throws Exception {
        JenkinsRule.WebClient wc = webClient(r);
        wc.setThrowExceptionOnFailingStatusCode(false);

        WebResponse response = wc.goTo("symbol-template-test/").getWebResponse();
        String html = response.getContentAsString();

        assertThat(response.getStatusCode(), is(HttpURLConnection.HTTP_INTERNAL_ERROR));
        assertAllPlaceholdersHaveTemplates(html);
        // The aborted page requested symbol-flask before throwing; oops.jelly must not inherit it
        assertThat(html, not(containsString(IconSet.toTemplateId("core", "flask"))));
    }

    @Test
    void accessDeniedRedispatchHasTemplatesForEveryPlaceholder(JenkinsRule r) throws Exception {
        r.jenkins.setSecurityRealm(r.createDummySecurityRealm());
        r.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy().grant(Jenkins.READ).everywhere().to("alice"));

        JenkinsRule.WebClient wc = webClient(r).login("alice");
        wc.setThrowExceptionOnFailingStatusCode(false);

        WebResponse response = wc.goTo("configure").getWebResponse();
        String html = response.getContentAsString();

        assertThat(response.getStatusCode(), is(HttpURLConnection.HTTP_FORBIDDEN));
        assertAllPlaceholdersHaveTemplates(html);
    }

    @Test
    void standaloneAjaxRendersInlineSvgsWithoutTrailingTemplates(JenkinsRule r) throws Exception {
        JenkinsRule.WebClient wc = webClient(r);
        String html = wc.goTo("symbol-template-test/ajax").getWebResponse().getContentAsString();

        assertThat(html, containsString("<svg"));
        assertThat(html, not(containsString("data-symbol-template")));
        assertThat(html, not(containsString("<template id=\"jenkins-symbol-")));
    }

    private static JenkinsRule.WebClient webClient(JenkinsRule r) {
        JenkinsRule.WebClient wc = r.createWebClient();
        wc.getOptions().setJavaScriptEnabled(false);
        return wc;
    }

    private static void assertAllPlaceholdersHaveTemplates(String html) {
        Set<String> placeholders = new LinkedHashSet<>();
        Matcher pm = PLACEHOLDER_PATTERN.matcher(html);
        while (pm.find()) {
            placeholders.add(pm.group(1));
        }

        Set<String> templates = new LinkedHashSet<>();
        Matcher tm = TEMPLATE_PATTERN.matcher(html);
        while (tm.find()) {
            templates.add(tm.group(1));
        }

        assertThat("expected layout page to emit symbol placeholders", placeholders.isEmpty(), is(false));
        Set<String> missing = new LinkedHashSet<>(placeholders);
        missing.removeAll(templates);
        assertThat("symbol placeholders missing <template> definitions", missing, is(empty()));
    }

    @TestExtension
    public static final class FailingAction extends InvisibleAction implements RootAction {
        @Override
        public String getUrlName() {
            return "symbol-template-test";
        }

        public String fail() {
            throw new IllegalStateException("Intentional failure to test oops redispatch");
        }
    }
}
