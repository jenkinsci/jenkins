package jenkins.model;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.model.FreeStyleProject;
import hudson.model.Label;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;
import jenkins.model.dashboard.DashboardFlag;
import org.htmlunit.html.DomElement;
import org.htmlunit.html.HtmlAnchor;
import org.htmlunit.html.HtmlElementUtil;
import org.htmlunit.html.HtmlForm;
import org.htmlunit.html.HtmlFormUtil;
import org.htmlunit.html.HtmlInput;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.JenkinsSessionExtension;
import org.jvnet.hudson.test.recipes.LocalData;

/**
 * @author Kohsuke Kawaguchi
 */
class JenkinsLocationConfigurationTest {

    private static String lastRootUrlReturned;
    private static boolean lastRootUrlSet;

    @RegisterExtension
    public JenkinsSessionExtension session = new CustomJenkinsSessionExtension();

    /**
     * Makes sure the use of "localhost" in the Hudson URL reports a warning.
     */
    @Test
    void localhostWarning() throws Throwable {
        session.then(j -> {
            HtmlPage p = j.createWebClient().goTo("configure");
            HtmlInput url = p.getFormByName("config").getInputByName("_.url");
            url.setValue("http://localhost:1234/");
            assertThat(p.getDocumentElement().getTextContent(), containsString("instead of localhost"));
        });
    }

    @Test
    @Issue("SECURITY-1471")
    void doNotAcceptNonHttpBasedRootURL_fromUI() throws Throwable {
        session.then(j -> {
            // in JenkinsRule, the URL is set to the current URL
            JenkinsLocationConfiguration.getOrDie().setUrl(null);

            JenkinsRule.WebClient wc = j.createWebClient();

            assertNull(JenkinsLocationConfiguration.getOrDie().getUrl());

            settingRootURL(j, "javascript:alert(123);//");

            // no impact on the url in memory
            assertNull(JenkinsLocationConfiguration.getOrDie().getUrl());

            Path configFile = j.jenkins.getRootDir().toPath().resolve("jenkins.model.JenkinsLocationConfiguration.xml");
            String configFileContent = Files.readString(configFile, StandardCharsets.UTF_8);
            assertThat(configFileContent, containsString("JenkinsLocationConfiguration"));
            assertThat(configFileContent, not(containsString("javascript:alert(123);//")));
        });
    }

    @Test
    @Issue("SECURITY-1471")
    void escapeHatch_acceptNonHttpBasedRootURL_fromUI() throws Throwable {
        session.then(j -> {
            boolean previousValue = JenkinsLocationConfiguration.DISABLE_URL_VALIDATION;
            JenkinsLocationConfiguration.DISABLE_URL_VALIDATION = true;

            try {
                // in JenkinsRule, the URL is set to the current URL
                JenkinsLocationConfiguration.getOrDie().setUrl(null);

                JenkinsRule.WebClient wc = j.createWebClient();

                assertNull(JenkinsLocationConfiguration.getOrDie().getUrl());

                String expectedUrl = "weirdSchema:somethingAlsoWeird";
                settingRootURL(j, expectedUrl);

                // the method ensures there is an trailing slash
                assertEquals(expectedUrl + "/", JenkinsLocationConfiguration.getOrDie().getUrl());

                Path configFile = j.jenkins.getRootDir().toPath().resolve("jenkins.model.JenkinsLocationConfiguration.xml");
                String configFileContent = Files.readString(configFile, StandardCharsets.UTF_8);
                assertThat(configFileContent, containsString("JenkinsLocationConfiguration"));
                assertThat(configFileContent, containsString(expectedUrl));
            } finally {
                JenkinsLocationConfiguration.DISABLE_URL_VALIDATION = previousValue;
            }
        });
    }

    @Test
    @Issue("SECURITY-1471")
    @LocalData("xssThroughConfigXml")
    void doNotAcceptNonHttpBasedRootURL_fromConfigXml() throws Throwable {
        session.then(j -> {
            // in JenkinsRule, the URL is set to the current URL, even if coming from LocalData
            // so we need to catch the last value before the getUrl from the JenkinsRule that will be used to set the rootUrl
            assertNull(lastRootUrlReturned);
            assertTrue(lastRootUrlSet);

            assertThat(JenkinsLocationConfiguration.getOrDie().getUrl(), not(containsString("javascript")));
        });
    }

    @Test
    @Issue("SECURITY-1471")
    void cannotInjectJavaScriptUsingRootUrl_inNewViewLink() throws Throwable {
        session.then(j -> {
            j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
            DashboardFlag.forUser("alice", false);
            JenkinsRule.WebClient wc = j.createWebClient().login("alice");
            j.createFreeStyleProject();

            settingRootURL(j, "javascript:alert(123);//");

            // setup the victim
            AtomicReference<Boolean> alertAppeared = new AtomicReference<>(false);
            wc.setAlertHandler((page, s) -> alertAppeared.set(true));
            HtmlPage page = wc.goTo("");

            HtmlAnchor newViewLink = newViewLink(page);

            // last verification
            assertFalse(alertAppeared.get());

            HtmlElementUtil.click(newViewLink);

            assertFalse(alertAppeared.get());
        });
    }

    @Test
    @Issue("SECURITY-1471")
    void cannotInjectJavaScriptUsingRootUrl_inNewViewLinkOfNewDashboard() throws Throwable {
        session.then(j -> {
            boolean previousValue = JenkinsLocationConfiguration.DISABLE_URL_VALIDATION;
            JenkinsLocationConfiguration.DISABLE_URL_VALIDATION = true;
            try {
                j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
                DashboardFlag.forUser("alice", true);
                JenkinsRule.WebClient wc = j.createWebClient().login("alice");
                j.createFreeStyleProject();

                // without validation, the root URL is really set to it
                settingRootURL(j, "javascript:alert(123);//");
                assertThat(JenkinsLocationConfiguration.getOrDie().getUrl(), startsWith("javascript:"));

                AtomicReference<Boolean> alertAppeared = new AtomicReference<>(false);
                wc.setAlertHandler((page, s) -> alertAppeared.set(true));

                // the Customize dialog of the dashboard creates views
                HtmlPage page = wc.goTo("");
                assertNoJavaScriptUrls(page);
                HtmlElementUtil.click(page.querySelector("#dashboard-pin-views"));
                wc.waitForBackgroundJavaScript(2_000);
                HtmlElementUtil.click(page.querySelector("dialog .app-dashboard-pin-views__new"));
                wc.waitForBackgroundJavaScript(2_000);
                HtmlForm create = page.querySelector("dialog .app-dashboard-pin-views__create");
                assertThat(create.getActionAttribute(), endsWith("/createView"));
                assertNoJavaScriptUrls(page);
                assertFalse(alertAppeared.get());
            } finally {
                JenkinsLocationConfiguration.DISABLE_URL_VALIDATION = previousValue;
            }
        });
    }

    private static HtmlAnchor newViewLink(HtmlPage page) {
        return page.getAnchors().stream()
                .filter(a -> a.getHrefAttribute().endsWith("newView"))
                .findFirst().orElseThrow(() -> new AssertionError("no link to create a view"));
    }

    private static void assertNoJavaScriptUrls(HtmlPage page) {
        List<String> attributes = List.of("href", "action", "formaction", "src", "data-url", "data-href",
                "data-rows-url", "data-items-url", "data-build-progress-url");
        for (DomElement element : page.getDocumentElement().getDomElementDescendants()) {
            for (String attribute : attributes) {
                assertThat(attribute, element.getAttribute(attribute).toLowerCase(Locale.ROOT), not(containsString("javascript:")));
            }
        }
    }

    @Test
    @Issue("SECURITY-1471")
    void cannotInjectJavaScriptUsingRootUrl_inLabelAbsoluteLink() throws Throwable {
        session.then(j -> {
            String builtInLabel = "builtin-node";
            j.jenkins.setLabelString(builtInLabel);

            JenkinsRule.WebClient wc = j.createWebClient();

            settingRootURL(j, "javascript:alert(123);//");

            // setup the victim
            AtomicReference<Boolean> alertAppeared = new AtomicReference<>(false);
            wc.setAlertHandler((page, s) -> alertAppeared.set(true));

            FreeStyleProject p = j.createFreeStyleProject();
            p.setAssignedLabel(Label.get(builtInLabel));

            HtmlPage projectConfigurePage = wc.getPage(p, "/configure");

            HtmlAnchor labelAnchor = projectConfigurePage.getDocumentElement().getElementsByTagName("a").stream()
                    .filter(HtmlAnchor.class::isInstance).map(HtmlAnchor.class::cast)
                    .filter(a -> a.getHrefAttribute().contains("/label/"))
                    .findFirst().orElseThrow(AssertionError::new);

            assertFalse(alertAppeared.get());
            HtmlElementUtil.click(labelAnchor);
            assertFalse(alertAppeared.get());

            String labelHref = labelAnchor.getHrefAttribute();
            assertThat(labelHref, not(containsString("javascript:alert(123)")));

            String responseContent = projectConfigurePage.getWebResponse().getContentAsString();
            assertThat(responseContent, not(containsString("javascript:alert(123)")));
        });
    }

    private void settingRootURL(JenkinsRule j, String desiredRootUrl) throws Exception {
        HtmlPage configurePage = j.createWebClient().goTo("configure");
        HtmlForm configForm = configurePage.getFormByName("config");
        HtmlInput url = configForm.getInputByName("_.url");
        url.setValue(desiredRootUrl);
        HtmlFormUtil.submit(configForm);
    }

    private static final class CustomJenkinsSessionExtension extends JenkinsSessionExtension {

        private int port;
        private org.junit.runner.Description description;

        @Override
        public void beforeEach(ExtensionContext context) {
            super.beforeEach(context);
            description = org.junit.runner.Description.createTestDescription(
                    context.getTestClass().map(Class::getName).orElse(null),
                    context.getTestMethod().map(Method::getName).orElse(null),
                    context.getTestMethod().map(Method::getAnnotations).orElse(null));
        }

        @Override
        public void then(Step s) {
            CustomJenkinsRule r = new CustomJenkinsRule(getHome(), port);
            try {
                r.apply(
                                new org.junit.runners.model.Statement() {
                                    @Override
                                    public void evaluate() throws Throwable {
                                        port = r.getPort();
                                        s.run(r);
                                    }
                                },
                                description)
                        .evaluate();
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable t) {
                throw new RuntimeException(t);
            }
        }

        private static final class CustomJenkinsRule extends JenkinsRule {

            CustomJenkinsRule(File home, int port) {
                with(() -> home);
                localPort = port;
            }

            int getPort() {
                return localPort;
            }

            @Override
            public URL getURL() throws IOException {
                // first call for the "Running on xxx" log message, Jenkins not being set at that point
                // and the second call is to set the rootUrl of the JLC inside the JenkinsRule#init
                if (Jenkins.getInstanceOrNull() != null) {
                    // only useful for doNotAcceptNonHttpBasedRootURL_fromConfigXml
                    lastRootUrlReturned = JenkinsLocationConfiguration.getOrDie().getUrl();
                    lastRootUrlSet = true;
                }
                return super.getURL();
            }
        }
    }
}
