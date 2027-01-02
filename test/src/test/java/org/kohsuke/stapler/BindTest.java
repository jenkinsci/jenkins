package org.kohsuke.stapler;

import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.CoreMatchers.endsWith;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.startsWith;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import hudson.ExtensionList;
import hudson.model.AbstractDescribableImpl;
import hudson.model.Descriptor;
import hudson.model.InvisibleAction;
import hudson.model.RootAction;
import org.apache.commons.lang3.Strings;
import org.htmlunit.Page;
import org.htmlunit.ScriptException;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.Parameter;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.provider.ValueSource;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.kohsuke.stapler.bind.JavaScriptMethod;
import org.kohsuke.stapler.bind.WithWellKnownURL;

@ParameterizedClass
@ValueSource(strings = { "/jenkins", "" })
@WithJenkins
class BindTest {

    @Parameter
    private String contextPath;

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Throwable {
        j = rule;

        j.contextPath = contextPath;
        j.restart();
    }

    @Test
    void bindNormal() throws Exception {
        final RootActionImpl root = ExtensionList.lookupSingleton(RootActionImpl.class);
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            final HtmlPage htmlPage = wc.goTo(root.getUrlName());
            final String scriptUrl = htmlPage
                    .getElementsByTagName("script")
                    .stream()
                    .filter(it -> it.getAttribute("src").startsWith(j.contextPath + "/$stapler/bound/script" + j.contextPath + "/$stapler/bound/"))
                    .findFirst()
                    .orElseThrow()
                    .getAttribute("src");

            final Page script = wc.goTo(Strings.CS.removeStart(scriptUrl, j.contextPath + "/"), "text/javascript");
            final String content = script.getWebResponse().getContentAsString();
            assertThat(content, startsWith("varname = makeStaplerProxy('" + j.contextPath + "/$stapler/bound/"));
            assertThat(content, endsWith("',document.head.dataset.crumbValue,['annotatedJsMethod1','byName1']);"));
        }
        assertThat(root.invocations, is(1));
    }

    @Test
    void bindWithWellKnownURL() throws Exception {
        final RootActionWithWellKnownURL root = ExtensionList.lookupSingleton(RootActionWithWellKnownURL.class);
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            final HtmlPage htmlPage = wc.goTo(root.getUrlName());
            final String scriptUrl = htmlPage
                    .getElementsByTagName("script")
                    .stream()
                    .filter(it -> it.getAttribute("src").startsWith(j.contextPath + "/$stapler/bound/script" + j.contextPath + "/theWellKnownRoot?"))
                    .findFirst()
                    .orElseThrow()
                    .getAttribute("src");

            final Page script = wc.goTo(Strings.CS.removeStart(scriptUrl, j.contextPath + "/"), "text/javascript");
            assertThat(script.getWebResponse().getContentAsString(), is("varname = makeStaplerProxy('" + j.contextPath + "/theWellKnownRoot',document.head.dataset.crumbValue,['annotatedJsMethod2','byName2']);"));
        }
        assertThat(root.invocations, is(1));
    }

    @Test
    void bindDescriptor() throws Exception {
        final RootActionWithDescriptor root = ExtensionList.lookupSingleton(RootActionWithDescriptor.class);
        final Thing.DescriptorImpl descriptor = ExtensionList.lookupSingleton(Thing.DescriptorImpl.class);
        final String url = j.contextPath + "/descriptorByName/" + descriptor.getId();
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            final HtmlPage htmlPage = wc.goTo(root.getUrlName());
            final String scriptUrl = htmlPage
                    .getElementsByTagName("script")
                    .stream()
                    .filter(it -> it.getAttribute("src").startsWith(j.contextPath + "/$stapler/bound/script" + url + "?"))
                    .findFirst()
                    .orElseThrow()
                    .getAttribute("src");

            final Page script = wc.goTo(Strings.CS.removeStart(scriptUrl, j.contextPath + "/"), "text/javascript");
            assertThat(script.getWebResponse().getContentAsString(), is("varname = makeStaplerProxy('" + url + "',document.head.dataset.crumbValue,['annotatedJsMethod3','byName3']);"));
        }
        assertThat(descriptor.invocations, is(1));
    }

    @Test
    void bindWithWellKnownURLWithQuotes() throws Exception {
        final RootActionWithWellKnownURLWithQuotes root = ExtensionList.lookupSingleton(RootActionWithWellKnownURLWithQuotes.class);
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            // Browsers treat an unencoded backslash in the path as a slash
            final HtmlPage htmlPage = wc.goTo(root.getUrlName().replace("\\", "%5C"));
            final String scriptUrl = htmlPage
                    .getElementsByTagName("script")
                    .stream()
                    .filter(it -> it.getAttribute("src").startsWith(j.contextPath + "/$stapler/bound/script" + j.contextPath + "/the'Well'Known\\'Root'With'Quotes?"))
                    .findFirst()
                    .orElseThrow()
                    .getAttribute("src");

            final Page script = wc.goTo(Strings.CS.removeStart(scriptUrl, j.contextPath + "/").replace("\\", "%5C"), "text/javascript");
            assertThat(script.getWebResponse().getContentAsString(), is("varname = makeStaplerProxy('" + j.contextPath
                    + "/the\\'Well\\'Known\\\\\\'Root\\'With\\'Quotes',document.head.dataset.crumbValue,['annotatedJsMethod2','byName2']);"));
        }
        // The page loads the bound script from a URL with an unencoded backslash, which browsers send as a slash,
        // so varname is not bound to this action and the adjunct's call never reaches it
    }

    @Test
    void bindNull() throws Exception {
        final RootActionImpl root = ExtensionList.lookupSingleton(RootActionImpl.class);
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            final ScriptException exception = assertThrows(ScriptException.class, () -> wc.goTo(root.getUrlName() + "/null"));
            assertThat(exception.getFailingLineNumber(), is(2));
            assertThat(exception.getFailingColumnNumber(), is(0));
            assertThat(exception.getMessage(), containsString("TypeError: Cannot call method \"byName1\" of null"));

            final HtmlPage htmlPage = exception.getPage();
            final String scriptUrl = htmlPage.getElementsByTagName("script").stream().filter(it -> it.getAttribute("src").equals(j.contextPath + "/$stapler/bound/script/null?var=varname")).findFirst().orElseThrow().getAttribute("src");

            final Page script = wc.goTo(Strings.CS.removeStart(scriptUrl, j.contextPath + "/"), "text/javascript");
            final String content = script.getWebResponse().getContentAsString();
            assertThat(content, is("varname = null;"));
        }
        assertThat(root.invocations, is(0));
    }

    @Test
    void bindUnsafe() throws Exception {
        final RootActionImpl root = ExtensionList.lookupSingleton(RootActionImpl.class);
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            // A var that is not a plain identifier is bound in an inline script, which the Content-Security-Policy set in tests blocks
            wc.getOptions().setContentSecurityPolicyEnabled(false);
            final HtmlPage htmlPage = wc.goTo(root.getUrlName() + "/unsafe-var");
            final String content = htmlPage
                    .getElementsByTagName("script")
                    .stream()
                    .filter(it -> it.getTextContent().contains("makeStaplerProxy"))
                    .findFirst()
                    .orElseThrow()
                    .getTextContent();

            assertThat(content, startsWith("window['varname']=makeStaplerProxy('" + j.contextPath + "/$stapler/bound/"));
            assertThat(content, endsWith("',document.head.dataset.crumbValue,['annotatedJsMethod1','byName1']);"));
        }
        assertThat(root.invocations, is(1));
    }

    @Test
    void bindInlineNull() throws Exception {
        final RootActionImpl root = ExtensionList.lookupSingleton(RootActionImpl.class);
        try (JenkinsRule.WebClient wc = j.createWebClient()) {
            final HtmlPage htmlPage = wc.goTo(root.getUrlName() + "/inline-null");
            final String content = htmlPage
                    .getElementsByTagName("script")
                    .stream()
                    .filter(it -> it.getTextContent().contains("var inline"))
                    .findFirst()
                    .orElseThrow()
                    .getTextContent();

            assertThat(content, containsString("var inline = null"));
        }
        assertThat(root.invocations, is(0));
    }

    @TestExtension
    public static class RootActionImpl extends InvisibleAction implements RootAction {
        private int invocations;

        @Override
        public String getUrlName() {
            return "theRoot";
        }

        @JavaScriptMethod
        public void annotatedJsMethod1(String foo) {}

        public void jsByName1() {
            invocations++;
        }
    }

    @TestExtension
    public static class RootActionWithWellKnownURL extends InvisibleAction implements RootAction, WithWellKnownURL {
        private int invocations;

        @Override
        public String getUrlName() {
            return "theWellKnownRoot";
        }

        @Override
        public String getWellKnownUrl() {
            return "/" + getUrlName();
        }

        @JavaScriptMethod
        public void annotatedJsMethod2(String foo) {}

        public void jsByName2() {
            invocations++;
        }
    }

    @TestExtension
    public static class RootActionWithWellKnownURLWithQuotes extends InvisibleAction implements RootAction, WithWellKnownURL {
        @Override
        public String getUrlName() {
            return "the'Well'Known\\'Root'With'Quotes";
        }

        @Override
        public String getWellKnownUrl() {
            return "/" + getUrlName();
        }

        @JavaScriptMethod
        public void annotatedJsMethod2(String foo) {}

        public void jsByName2() {}
    }

    @TestExtension
    public static class RootActionWithDescriptor extends InvisibleAction implements RootAction {
        @Override
        public String getUrlName() {
            return "theDescriptorRoot";
        }

        public Thing.DescriptorImpl getBound() {
            return ExtensionList.lookupSingleton(Thing.DescriptorImpl.class);
        }
    }

    public static class Thing extends AbstractDescribableImpl<Thing> {
        @TestExtension
        public static class DescriptorImpl extends Descriptor<Thing> {
            private int invocations;

            @JavaScriptMethod
            public void annotatedJsMethod3(String foo) {}

            public void jsByName3() {
                invocations++;
            }
        }
    }
}
