/*
 * The MIT License
 *
 * Copyright (c) 2015 Red Hat, Inc.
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

import static org.junit.jupiter.api.Assertions.assertEquals;

import hudson.model.UnprotectedRootAction;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import org.htmlunit.html.HtmlElementUtil;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.JenkinsRule.WebClient;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;
import org.kohsuke.stapler.interceptor.RequirePOST;

@WithJenkins
public class TaskTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    @Test
    void postLink() throws Exception {
        WebClient wc = j.createWebClient();
        HtmlPage page = wc.goTo(postLink.getUrlName());
        HtmlElementUtil.click(page.getAnchorByText("POST"));
        wc.waitForBackgroundJavaScript(5000);
        assertEquals(1, postLink.calls.get(), "Action method should be invoked once");
    }

    @TestExtension("postLink") public static final MockAction postLink = new MockAction();

    @Test
    @Issue("JENKINS-76241")
    void postLinkClickedBeforeBehaviourIsApplied() throws Exception {
        WebClient wc = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
        HtmlPage page = wc.goTo(postLinkBeforeBehaviour.getUrlName());
        // A copy of the link has no handler from Behaviour.apply(), like a link that is clicked before the page has finished loading
        page.executeJavaScript("const link = document.querySelector('a.task-link-no-confirm'); link.replaceWith(link.cloneNode(true));");
        HtmlElementUtil.click(page.getAnchorByText("POST"));
        wc.waitForBackgroundJavaScript(5000);
        assertEquals(1, postLinkBeforeBehaviour.calls.get(), "Action method should be invoked once");
    }

    @TestExtension("postLinkClickedBeforeBehaviourIsApplied") public static final MockAction postLinkBeforeBehaviour = new MockAction();

    @Test
    void callbackLinkCalledOnce() throws Exception {
        WebClient wc = j.createWebClient();
        HtmlPage page = wc.goTo(callbackOnce.getUrlName());
        // A callback that does not cancel the click, like Build with Parameters
        page.executeJavaScript("window.taskTestCallbacks = 0; window.taskTestCallback = function () { window.taskTestCallbacks++; };");
        HtmlElementUtil.click(page.getAnchorByText("CALLBACK"));
        assertEquals(1, ((Number) page.executeJavaScript("window.taskTestCallbacks").getJavaScriptResult()).intValue(), "Callback should be called once");
    }

    @TestExtension("callbackLinkCalledOnce") public static final MockAction callbackOnce = new MockAction();

    @Test
    @Issue("JENKINS-76241")
    void postLinkScriptLoadedAgain() throws Exception {
        WebClient wc = j.createWebClient();
        HtmlPage page = wc.goTo(postLinkScriptLoadedAgain.getUrlName());
        // Copies of the links have no handler from Behaviour.apply(), so the listener on the document handles them.
        // Scripts in content loaded later, for example with renderOnDemand, are loaded again.
        page.executeJavaScript("document.querySelectorAll('a.task-link-no-confirm').forEach(function (link) { link.replaceWith(link.cloneNode(true)); });"
                + " window.clickListenersAdded = 0; (function () { const add = document.addEventListener;"
                + " document.addEventListener = function (type, listener, options) { if (type === 'click') { window.clickListenersAdded++; } return add.call(document, type, listener, options); }; })();"
                + " loadScript(document.querySelector('script[src$=\"/lib/layout/task/task.js\"]').src);");
        wc.waitForBackgroundJavaScript(5000);
        assertEquals(0, ((Number) page.executeJavaScript("window.clickListenersAdded").getJavaScriptResult()).intValue(), "Loading the script again should not add another listener");
        HtmlElementUtil.click(page.getAnchorByText("POST"));
        wc.waitForBackgroundJavaScript(5000);
        assertEquals(1, postLinkScriptLoadedAgain.calls.get(), "Action method should be invoked once");

        page.executeJavaScript("window.taskTestCallbacks = 0; window.taskTestCallback = function () { window.taskTestCallbacks++; };");
        HtmlElementUtil.click(page.getAnchorByText("CALLBACK"));
        assertEquals(1, ((Number) page.executeJavaScript("window.taskTestCallbacks").getJavaScriptResult()).intValue(), "Callback should be called once");
    }

    @TestExtension("postLinkScriptLoadedAgain") public static final MockAction postLinkScriptLoadedAgain = new MockAction();

    @Test
    @Issue("JENKINS-76241")
    void postLinkScriptIsIncludedBeforeTheLink() throws Exception {
        WebClient wc = j.createWebClient();
        HtmlPage page = wc.goTo(postLinkScriptBeforeLink.getUrlName());
        Object following = page.executeJavaScript(
                "const script = document.querySelector('script[src$=\"/lib/layout/task/task.js\"]');"
                        + "!!(script.compareDocumentPosition(document.querySelector('a.task-link-no-confirm')) & Node.DOCUMENT_POSITION_FOLLOWING);")
                .getJavaScriptResult();
        assertEquals(true, following, "task.js should be included before the link, so that its click listener exists when the link can be clicked");
    }

    @TestExtension("postLinkScriptIsIncludedBeforeTheLink") public static final MockAction postLinkScriptBeforeLink = new MockAction();

    @Test
    void postLinkClickedEarlyAndCancelledByAnotherHandler() throws Exception {
        WebClient wc = j.createWebClient();
        HtmlPage page = wc.goTo(postLinkCancelled.getUrlName());
        page.executeJavaScript("const link = document.querySelector('a.task-link-no-confirm'); const copy = link.cloneNode(true); link.replaceWith(copy);"
                + " copy.addEventListener('click', (e) => e.preventDefault());");
        HtmlElementUtil.click(page.getAnchorByText("POST"));
        wc.waitForBackgroundJavaScript(5000);
        assertEquals(0, postLinkCancelled.calls.get(), "Action method should not be invoked");
    }

    @TestExtension("postLinkClickedEarlyAndCancelledByAnotherHandler") public static final MockAction postLinkCancelled = new MockAction();

    @Test
    @Issue("JENKINS-76241")
    void linksClickedWhileThePageIsParsed() throws Exception {
        WebClient wc = j.createWebClient();
        // The page clicks its links from an inline script, before Behaviour.apply(), the deferred app.js and DOMContentLoaded
        HtmlPage page = wc.goTo(linksClickedEarly.getUrlName() + "/early");
        wc.waitForBackgroundJavaScript(5000);
        assertEquals("undefined", page.executeJavaScript("window.notificationBarAtClick").getJavaScriptResult(), "The links should be clicked before app.js has run");
        assertEquals(1, linksClickedEarly.calls.get(), "Action method should be invoked once");
        assertEquals("Done.", page.executeJavaScript("(document.getElementById('notification-bar') || {}).textContent").getJavaScriptResult(),
                "Notification should be shown once app.js has run");
        assertEquals("object", page.executeJavaScript("window.notificationBarAtCallback").getJavaScriptResult(),
                "Callback should be called once app.js has run");
        assertEquals(true, page.executeJavaScript("window.earlyCallbackCurrentTargetIsLink").getJavaScriptResult(),
                "Callback should get the click on the link, as after the page has loaded");
        assertEquals(1, ((Number) page.executeJavaScript("window.lateCallbacks").getJavaScriptResult()).intValue(),
                "Callback defined later in the page should be called once, although its link was clicked twice");
        assertEquals(1, ((Number) page.executeJavaScript("window.navigateCallbacks").getJavaScriptResult()).intValue(),
                "Callback that does not cancel the click should be called once");
        assertEquals("#navigated", page.executeJavaScript("window.location.hash").getJavaScriptResult(),
                "Link should be followed when its callback does not cancel the click");
        assertEquals(1, ((Number) page.executeJavaScript("window.duringCallbacks || 0").getJavaScriptResult()).intValue(),
                "Callback of a link clicked from a DOMContentLoaded listener should be called once");
    }

    @TestExtension("linksClickedWhileThePageIsParsed") public static final MockAction linksClickedEarly = new MockAction();

    public static class MockAction implements UnprotectedRootAction {
        private final AtomicInteger calls = new AtomicInteger();

        @RequirePOST public void doPost(StaplerRequest2 req, StaplerResponse2 rsp) throws ServletException, IOException {
            calls.incrementAndGet();
            rsp.forwardToPreviousPage(req);
        }

        @Override
        public String getIconFileName() {
            return null;
        }

        @Override
        public String getDisplayName() {
            return null;
        }

        @Override
        public String getUrlName() {
            return "post-link";
        }
    }
}
