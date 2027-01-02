/*
 * The MIT License
 *
 * Copyright 2014 Jesse Glick.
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

package lib.layout;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.model.Action;
import hudson.model.RootAction;
import java.util.List;
import jenkins.views.JenkinsHeader;
import org.htmlunit.html.DomElement;
import org.htmlunit.html.HtmlLink;
import org.htmlunit.html.HtmlPage;
import org.jenkins.ui.icon.IconSpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class LayoutTest {

    private JenkinsRule r;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        r = rule;
    }

    @Test
    @Issue("JENKINS-21254")
    void rejectedLinks() throws Exception {
        r.jenkins.setSecurityRealm(r.createDummySecurityRealm());
        r.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy());
        JenkinsRule.WebClient wc = r.createWebClient();
        String prefix = r.contextPath + '/';
        for (DomElement e : wc.goTo("login").getElementsByTagName("link")) {
            String href = ((HtmlLink) e).getHrefAttribute();
            if (!href.startsWith(prefix)) {
                System.err.println("ignoring " + href);
                continue;
            }
            System.err.println("checking " + href);
            wc.goTo(href.substring(prefix.length()), null);
        }
    }

    @Test
    void fullScreen() throws Exception {
        // Example page using <l:layout type="full-screen">:
        r.createWebClient().goTo("setupWizard/proxy-configuration");
    }

    @Test
    void noSecondaryActions() throws Exception {
        HtmlPage page = r.createWebClient().goTo("");
        assertNull(page.getElementById("header-more-actions"));
    }

    @Test
    void oneSecondaryAction() throws Exception {
        HtmlPage page = r.createWebClient().goTo("");
        assertNotNull(page.getElementById("root-action-FirstAction"));
        assertNull(page.getElementById("header-more-actions"));
    }

    @Test
    void multipleSecondaryActions() throws Exception {
        HtmlPage page = r.createWebClient().goTo("");

        DomElement hamburger = page.getElementById("header-more-actions");
        assertNotNull(hamburger);
        assertTrue(page.asXml().contains("data-dropdown-text=\"First action\""));
        assertTrue(page.asXml().contains("data-dropdown-text=\"Second action\""));
    }

    @TestExtension("noSecondaryActions")
    public static class NoSecondaryActionsHeader extends JenkinsHeader {
        @Override
        public List<Action> getActions() {
            return List.of();
        }
    }

    @TestExtension("oneSecondaryAction")
    public static class OneSecondaryActionHeader extends JenkinsHeader {
        @Override
        public List<Action> getActions() {
            return List.of(new FirstAction());
        }
    }

    @TestExtension("multipleSecondaryActions")
    public static class MultipleSecondaryActionsHeader extends JenkinsHeader {
        @Override
        public List<Action> getActions() {
            return List.of(new FirstAction(), new SecondAction());
        }
    }

    public static class FirstAction implements RootAction, IconSpec {
        @Override
        public String getDisplayName() {
            return "First action";
        }

        @Override
        public String getIconFileName() {
            return null;
        }

        @Override
        public String getIconClassName() {
            return "symbol-settings";
        }

        @Override
        public String getUrlName() {
            return "first-action";
        }
    }

    public static class SecondAction implements RootAction, IconSpec {
        @Override
        public String getDisplayName() {
            return "Second action";
        }

        @Override
        public String getIconFileName() {
            return null;
        }

        @Override
        public String getIconClassName() {
            return "symbol-help";
        }

        @Override
        public String getUrlName() {
            return "second-action";
        }
    }
}
