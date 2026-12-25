/*
 * The MIT License
 *
 * Copyright 2011, OHTAKE Tomohiro.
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

package hudson;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.emptyString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import hudson.console.ConsoleAnnotatorFactory.RootAction;
import hudson.model.Action;
import hudson.model.Computer;
import hudson.model.Item;
import hudson.model.ItemGroup;
import hudson.model.TopLevelItem;
import hudson.model.View;
import hudson.model.ViewGroup;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import jenkins.model.Jenkins;
import jenkins.model.menu.Group;
import jenkins.model.menu.event.ConfirmationEvent;
import jenkins.model.menu.event.Event;
import net.sf.json.JSONNull;
import net.sf.json.JSONObject;
import org.jenkins.ui.icon.IconSpec;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.jvnet.hudson.test.Issue;
import org.kohsuke.stapler.Ancestor;
import org.kohsuke.stapler.Stapler;
import org.kohsuke.stapler.StaplerRequest2;
import org.mockito.MockedStatic;

class FunctionsTest {

    @Test
    void testGetActionUrl_absoluteUriWithAuthority() {
        String[] uris = {
            "http://example.com/foo/bar",
            "https://example.com/foo/bar",
            "ftp://example.com/foo/bar",
            "svn+ssh://nobody@example.com/foo/bar",
        };
        for (String uri : uris) {
            String result = Functions.getActionUrl(null, createMockAction(uri));
            assertEquals(uri, result);
        }
    }

    @Test
    @Issue("JENKINS-7725")
    void testGetActionUrl_absoluteUriWithoutAuthority() {
        String[] uris = {
            "mailto:nobody@example.com",
            "mailto:nobody@example.com?subject=hello",
            "javascript:alert('hello')",
        };
        for (String uri : uris) {
            String result = Functions.getActionUrl(null, createMockAction(uri));
            assertEquals(uri, result);
        }
    }

    @Test
    void testGetActionUrl_absolutePath() {
        String contextPath = "/jenkins";
        StaplerRequest2 req = createMockRequest(contextPath);
        String[] paths = {
            "/",
            "/foo/bar",
        };

        try (MockedStatic<Stapler> mocked = mockStatic(Stapler.class)) {
            mocked.when(Stapler::getCurrentRequest2).thenReturn(req);
            for (String path : paths) {
                String result = Functions.getActionUrl(null, createMockAction(path));
                assertEquals(contextPath + path, result);
            }
        }
    }

    @Test
    void testGetActionUrl_relativePath() {
        String contextPath = "/jenkins";
        String itUrl = "iturl/";
        StaplerRequest2 req = createMockRequest(contextPath);
        String[] paths = {
            "foo/bar",
            "./foo/bar",
            "../foo/bar",
        };
        try (MockedStatic<Stapler> mocked = mockStatic(Stapler.class)) {
            mocked.when(Stapler::getCurrentRequest2).thenReturn(req);
            for (String path : paths) {
                String result = Functions.getActionUrl(itUrl, createMockAction(path));
                assertEquals(contextPath + "/" + itUrl + path, result);
            }
        }
    }

    @Test
    void testGetRelativeLinkTo_JobContainedInView() {
        String contextPath = "/jenkins";
        StaplerRequest2 req = createMockRequest(contextPath);
        try (
                MockedStatic<Stapler> mocked = mockStatic(Stapler.class);
                MockedStatic<Jenkins> mockedJenkins = mockStatic(Jenkins.class)
        ) {
            Jenkins j = createMockJenkins(mockedJenkins);
            ItemGroup parent = j;
            mocked.when(Stapler::getCurrentRequest2).thenReturn(req);
            View view = mock(View.class);
            when(view.getOwner()).thenReturn(j);
            when(j.getItemGroup()).thenReturn(j);
            createMockAncestors(req, createAncestor(view, "."), createAncestor(j, "../.."));
            TopLevelItem i = createMockItem(parent, "job/i/");
            when(view.getItems()).thenReturn(List.of(i));
            String result = Functions.getRelativeLinkTo(i);
            assertEquals("job/i/", result);
        }
    }

    @Test
    void testGetRelativeLinkTo_JobFromComputer() {
        String contextPath = "/jenkins";
        StaplerRequest2 req = createMockRequest(contextPath);
        try (
                MockedStatic<Stapler> mocked = mockStatic(Stapler.class);
                MockedStatic<Jenkins> mockedJenkins = mockStatic(Jenkins.class)
        ) {
            Jenkins j = createMockJenkins(mockedJenkins);
            ItemGroup parent = j;
            mocked.when(Stapler::getCurrentRequest2).thenReturn(req);
            Computer computer = mock(Computer.class);
            createMockAncestors(req, createAncestor(computer, "."), createAncestor(j, "../.."));
            TopLevelItem i = createMockItem(parent, "job/i/");
            String result = Functions.getRelativeLinkTo(i);
            assertEquals("/jenkins/job/i/", result);
        }
    }

    @Disabled("too expensive to make it correct")
    @Test
    void testGetRelativeLinkTo_JobNotContainedInView() {
        String contextPath = "/jenkins";
        StaplerRequest2 req = createMockRequest(contextPath);
        try (
                MockedStatic<Stapler> mocked = mockStatic(Stapler.class);
                MockedStatic<Jenkins> mockedJenkins = mockStatic(Jenkins.class)
        ) {
            Jenkins j = createMockJenkins(mockedJenkins);
            ItemGroup parent = j;
            mocked.when(Stapler::getCurrentRequest2).thenReturn(req);
            View view = mock(View.class);
            when(view.getOwner().getItemGroup()).thenReturn(parent);
            createMockAncestors(req, createAncestor(j, "../.."), createAncestor(view, "."));
            TopLevelItem i = createMockItem(parent, "job/i/");
            when(view.getItems()).thenReturn(Collections.emptyList());
            String result = Functions.getRelativeLinkTo(i);
            assertEquals("/jenkins/job/i/", result);
        }
    }

    private interface TopLevelItemAndItemGroup<T extends TopLevelItem> extends TopLevelItem, ItemGroup<T>, ViewGroup {}

    @Test
    void testGetRelativeLinkTo_JobContainedInViewWithinItemGroup() {
        String contextPath = "/jenkins";
        StaplerRequest2 req = createMockRequest(contextPath);
        try (
                MockedStatic<Stapler> mocked = mockStatic(Stapler.class);
                MockedStatic<Jenkins> mockedJenkins = mockStatic(Jenkins.class)
        ) {
            Jenkins j = createMockJenkins(mockedJenkins);
            TopLevelItemAndItemGroup parent = mock(TopLevelItemAndItemGroup.class);
            when(parent.getShortUrl()).thenReturn("parent/");
            mocked.when(Stapler::getCurrentRequest2).thenReturn(req);
            View view = mock(View.class);
            when(view.getOwner()).thenReturn(parent);
            when(parent.getItemGroup()).thenReturn(parent);
            createMockAncestors(req, createAncestor(j, "../../.."), createAncestor(parent, "../.."), createAncestor(view, "."));
            TopLevelItem i = createMockItem(parent, "job/i/", "parent/job/i/");
            when(view.getItems()).thenReturn(List.of(i));
            String result = Functions.getRelativeLinkTo(i);
            assertEquals("job/i/", result);
        }
    }

    @Issue("JENKINS-17713")
    @Test
    void getRelativeLinkTo_MavenModules() {
        StaplerRequest2 req = createMockRequest("/jenkins");
        try (
                MockedStatic<Stapler> mocked = mockStatic(Stapler.class);
                MockedStatic<Jenkins> mockedJenkins = mockStatic(Jenkins.class)
        ) {
            Jenkins j = createMockJenkins(mockedJenkins);
            mocked.when(Stapler::getCurrentRequest2).thenReturn(req);
            TopLevelItemAndItemGroup ms = mock(TopLevelItemAndItemGroup.class);
            when(ms.getShortUrl()).thenReturn("job/ms/");
            // TODO "." (in second ancestor) is what Stapler currently fails to do. Could edit test to use ".." but set a different request path?
            createMockAncestors(req, createAncestor(j, "../.."), createAncestor(ms, "."));
            Item m = mock(Item.class);
            when(m.getParent()).thenReturn(ms);
            when(m.getShortUrl()).thenReturn("grp$art/");
            assertEquals("grp$art/", Functions.getRelativeLinkTo(m));
        }
    }

    @Test
    void testGetRelativeDisplayName() {
        Item i = mock(Item.class);
        when(i.getName()).thenReturn("jobName");
        when(i.getFullDisplayName()).thenReturn("displayName");
        assertEquals("displayName", Functions.getRelativeDisplayNameFrom(i, null));
    }

    @Test
    void testGetRelativeDisplayNameInsideItemGroup() {
        Item i = mock(Item.class);
        when(i.getName()).thenReturn("jobName");
        when(i.getDisplayName()).thenReturn("displayName");
        TopLevelItemAndItemGroup ig = mock(TopLevelItemAndItemGroup.class);
        ItemGroup j = mock(Jenkins.class);
        when(ig.getName()).thenReturn("parent");
        when(ig.getDisplayName()).thenReturn("parentDisplay");
        when(ig.getParent()).thenReturn(j);
        when(i.getParent()).thenReturn(ig);
        Item i2 = mock(Item.class);
        when(i2.getDisplayName()).thenReturn("top");
        when(i2.getParent()).thenReturn(j);

        assertEquals("displayName", Functions.getRelativeDisplayNameFrom(i, ig));
        assertEquals("parentDisplay » displayName", Functions.getRelativeDisplayNameFrom(i, j));
        assertEquals(".. » top", Functions.getRelativeDisplayNameFrom(i2, ig));
    }

    private void createMockAncestors(StaplerRequest2 req, Ancestor... ancestors) {
        List<Ancestor> ancestorsList = Arrays.asList(ancestors);
        when(req.getAncestors()).thenReturn(ancestorsList);
    }

    private TopLevelItem createMockItem(ItemGroup p, String shortUrl) {
        return createMockItem(p, shortUrl, shortUrl);
    }

    private TopLevelItem createMockItem(ItemGroup p, String shortUrl, String url) {
        TopLevelItem i = mock(TopLevelItem.class);
        when(i.getShortUrl()).thenReturn(shortUrl);
        when(i.getUrl()).thenReturn(url);
        when(i.getParent()).thenReturn(p);
        return i;
    }

    private Jenkins createMockJenkins(MockedStatic<Jenkins> mockedJenkins) {
        Jenkins j = mock(Jenkins.class);
        mockedJenkins.when(Jenkins::get).thenReturn(j);
        return j;
    }

    private static Ancestor createAncestor(Object o, String relativePath) {
        Ancestor a = mock(Ancestor.class);
        when(a.getObject()).thenReturn(o);
        when(a.getRelativePath()).thenReturn(relativePath);
        return a;
    }

    @Test
    void testGetActionUrl_unparseable() {
        assertNull(Functions.getActionUrl(null, createMockAction("http://example.net/stuff?something=^woohoo")));
    }

    private static Action createMockAction(String uri) {
        Action action = mock(Action.class);
        when(action.getUrlName()).thenReturn(uri);
        return action;
    }

    private static RootAction createMockRootAction(String uri, boolean primary) {
        RootAction action = mock(RootAction.class);
        when(action.getUrlName()).thenReturn(uri);
        when(action.isPrimaryAction()).thenReturn(primary);
        return action;
    }

    @ParameterizedTest(name = "[{index}] {0} matches")
    @ValueSource(strings = {
            "/jenkins/job/x/50/coverage",
            "/jenkins/job/x/50/coverage/",
            "/jenkins/job/x/50/coverage/overview",
            "/jenkins/job/x/50/coverage/overview/",
            "/jenkins/job/x/50/coverage/source.123/"
    })
    void hyperlinkMatchesCurrentPageOrChildShouldMatchPageAndChildren(String requestUri) {
        assertTrue(matchesCurrentPageOrChild(requestUri, "/jenkins/job/x/50/coverage"));
        assertTrue(matchesCurrentPageOrChild(requestUri, "/jenkins/job/x/50/coverage/"));
    }

    @ParameterizedTest(name = "[{index}] {0} does not match")
    @ValueSource(strings = {
            "/jenkins/job/x/50/",
            "/jenkins/job/x/50/coverage-jacoco/",
            "/jenkins/job/x/50/coveragefoo",
            "/jenkins/job/x/50/testReport/coverage/",
            "/jenkins/job/x/51/coverage/",
            "/jenkins/job/coverage/50/"
    })
    void hyperlinkMatchesCurrentPageOrChildShouldNotMatchOtherPages(String requestUri) {
        assertFalse(matchesCurrentPageOrChild(requestUri, "/jenkins/job/x/50/coverage"));
    }

    @Test
    void hyperlinkMatchesCurrentPageOrChildShouldDecodeUrls() {
        assertTrue(matchesCurrentPageOrChild("/jenkins/job/my%20job/50/coverage/overview/", "/jenkins/job/my job/50/coverage"));
        assertTrue(matchesCurrentPageOrChild("/jenkins/job/my job/50/coverage/", "/jenkins/job/my%20job/50/coverage"));
    }

    @Test
    void hyperlinkMatchesCurrentPageOrChildShouldPreserveLiteralPlusSigns() {
        assertTrue(matchesCurrentPageOrChild("/jenkins/job/a+b/50/coverage/overview/", "/jenkins/job/a+b/50/coverage"));
        assertTrue(matchesCurrentPageOrChild("/jenkins/job/a+b/50/coverage/overview/", "/jenkins/job/a%2Bb/50/coverage"));
        assertTrue(matchesCurrentPageOrChild("/jenkins/job/a%2Bb/50/coverage/", "/jenkins/job/a+b/50/coverage"));

        assertFalse(matchesCurrentPageOrChild("/jenkins/job/a+b/50/coverage/", "/jenkins/job/a%20b/50/coverage"));
        assertFalse(matchesCurrentPageOrChild("/jenkins/job/a%20b/50/coverage/", "/jenkins/job/a+b/50/coverage"));
        assertFalse(matchesCurrentPageOrChild("/jenkins/job/a b/50/coverage/", "/jenkins/job/a+b/50/coverage"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"/", "//"})
    void hyperlinkMatchesCurrentPageOrChildShouldNotMatchEmptyLinks(String href) {
        assertFalse(matchesCurrentPageOrChild("/jenkins/job/x/50/", href));
    }

    private static boolean matchesCurrentPageOrChild(String requestUri, String href) {
        StaplerRequest2 req = createMockRequest("/jenkins");
        when(req.getRequestURI()).thenReturn(requestUri);
        try (MockedStatic<Stapler> mocked = mockStatic(Stapler.class)) {
            mocked.when(Stapler::getCurrentRequest2).thenReturn(req);
            return new Functions().hyperlinkMatchesCurrentPageOrChild(href);
        }
    }

    private static StaplerRequest2 createMockRequest(String contextPath) {
        StaplerRequest2 req = mock(StaplerRequest2.class);
        when(req.getContextPath()).thenReturn(contextPath);
        return req;
    }

    @Test
    @Issue("JENKINS-16630")
    void testHumanReadableFileSize() {
        Locale defaultLocale = Locale.getDefault();
        try {
            Locale.setDefault(Locale.ENGLISH);
            assertEquals("0 B", Functions.humanReadableByteSize(0));
            assertEquals("1023 B", Functions.humanReadableByteSize(1023));
            assertEquals("1.00 KiB", Functions.humanReadableByteSize(1024));
            assertEquals("1.50 KiB", Functions.humanReadableByteSize(1536));
            assertEquals("20.00 KiB", Functions.humanReadableByteSize(20480));
            assertEquals("1023.00 KiB", Functions.humanReadableByteSize(1047552));
            assertEquals("1.00 MiB", Functions.humanReadableByteSize(1048576));
            assertEquals("1.50 GiB", Functions.humanReadableByteSize(1610612700));
            assertEquals("1.50 TiB", Functions.humanReadableByteSize(1649267441664L));
            assertEquals("1023.99 KiB", Functions.humanReadableByteSize(1048570));
            assertEquals("1.00 MiB", Functions.humanReadableByteSize(1048575));
            assertEquals("1.00 GiB", Functions.humanReadableByteSize(1073741823));
            assertEquals("1.00 TiB", Functions.humanReadableByteSize(1099511627775L));
        } finally {
            Locale.setDefault(defaultLocale);
        }
    }

    @Issue("JENKINS-17030")
    @Test
    void testBreakableString() {

        assertBrokenAs("Hello world!", "Hello world!");
        assertBrokenAs("Hello-world!", "Hello", "-world!");
        assertBrokenAs("ALongStringThatCanNotBeBrokenByDefaultAndNeedsToUseTheBreakableElement",
                "ALongStringThatCanNo", "tBeBrokenByDefaultAn", "dNeedsToUseTheBreaka", "bleElement");
        assertBrokenAs("DontBreakShortStringBefore-Hyphen", "DontBreakShortStringBefore", "-Hyphen");
        assertBrokenAs("jenkins_main_trunk", "jenkins", "_main", "_trunk");

        assertBrokenAs("&lt;&lt;&lt;&lt;&lt;", "", "&lt;", "&lt;", "&lt;", "&lt;", "&lt;");
        assertBrokenAs("&amp;&amp;&amp;&amp;&amp;", "", "&amp;", "&amp;", "&amp;", "&amp;", "&amp;");
        assertBrokenAs("&thetasym;&thetasym;&thetasym;", "", "&thetasym;", "&thetasym;", "&thetasym;");
        assertBrokenAs("Crazy &lt;ha ha&gt;", "Crazy ", "&lt;ha ha", "&gt;");
        assertBrokenAs("A;String>Full]Of)Weird}Punctuation", "A;String", ">Full", "]Of", ")Weird", "}Punctuation");
        assertBrokenAs("&lt;&lt;a&lt;bc&lt;def&lt;ghi&lt;", "", "&lt;", "&lt;a", "&lt;bc", "&lt;def", "&lt;ghi", "&lt;");
        assertBrokenAs("H,e.l/l:o=w_o+|d", "H", ",e", ".l", "/l", ":o", "=w", "_o", "+|d");
        assertBrokenAs("a¶‱ﻷa¶‱ﻷa¶‱ﻷa¶‱ﻷa¶‱ﻷa¶‱ﻷa¶‱ﻷa¶‱ﻷ", "a¶‱ﻷa¶‱ﻷa¶‱ﻷa¶‱ﻷa¶‱ﻷ", "a¶‱ﻷa¶‱ﻷa¶‱ﻷ");
        assertNull(Functions.breakableString(null));
    }

    private void assertBrokenAs(String plain, String... chunks) {
        assertEquals(
                String.join("<wbr>", chunks),
                Functions.breakableString(plain)
        );
    }

    @Issue("JENKINS-20800")
    @Test
    void printLogRecordHtml() {
        LogRecord lr = new LogRecord(Level.INFO, "Bad input <xml/>");
        lr.setLoggerName("test");
        assertEquals("Bad input &lt;xml/&gt;\n", Functions.printLogRecordHtml(lr, null)[3]);
    }

    @Test
    void printLogRecordHtmlNoLogger() {
        LogRecord lr = new LogRecord(Level.INFO, "<discarded/>");
        assertEquals("&lt;discarded/&gt;\n", Functions.printLogRecordHtml(lr, null)[3]);
    }

    @Issue("SECURITY-3967")
    @Test
    void printLogRecordHtmlEscapesMetadata() {
        LogRecord lr = new LogRecord(Level.SEVERE, "routine message");
        lr.setLoggerName("hudson.remoting");
        lr.setSourceClassName("<svg onload=alert(1)>");
        lr.setSourceMethodName(null);
        String[] parts = Functions.printLogRecordHtml(lr, null);
        // parts[0]=timestamp, parts[1]=source, parts[2]=level — all written unescaped by logRecords.jelly
        assertThat("source (parts[1]) must not contain raw HTML tags", parts[1], not(containsString("<svg")));
        assertThat("source (parts[1]) must contain escaped HTML", parts[1], containsString("&lt;svg"));

        // loggerName fallback (sourceClassName == null)
        LogRecord lr2 = new LogRecord(Level.INFO, "msg");
        lr2.setSourceClassName(null);
        lr2.setSourceMethodName(null);
        lr2.setLoggerName("<img src=x onerror=alert(2)>");
        String[] parts2 = Functions.printLogRecordHtml(lr2, null);
        assertThat("loggerName used as source must be escaped", parts2[1], not(containsString("<img")));
        assertThat("loggerName used as source must contain escaped HTML", parts2[1], containsString("&lt;img"));

        // sourceClassName + sourceMethodName combined path
        LogRecord lr3 = new LogRecord(Level.INFO, "msg");
        lr3.setSourceClassName("safe.ClassName");
        lr3.setSourceMethodName("<script>alert(3)</script>");
        String[] parts3 = Functions.printLogRecordHtml(lr3, null);
        assertThat("sourceMethodName must be escaped", parts3[1], not(containsString("<script")));
        assertThat("sourceMethodName must contain escaped HTML", parts3[1], containsString("&lt;script"));
    }

    @Test
    void extractPluginNameFromIconSrcHandlesNull() {
        String result = Functions.extractPluginNameFromIconSrc(null);

        assertThat(result, is(emptyString()));
    }

    @Test
    void extractPluginNameFromIconSrcHandlesEmptyString() {
        String result = Functions.extractPluginNameFromIconSrc("");

        assertThat(result, is(emptyString()));
    }

    @Test
    void extractPluginNameFromIconSrcOnlyReturnsPluginFromStart() {
        String result = Functions.extractPluginNameFromIconSrc("symbol-plugin-mailer plugin-design-library");

        assertThat(result, is(equalTo("design-library")));
    }

    @Test
    void extractPluginNameFromIconSrcExtractsPlugin() {
        String result = Functions.extractPluginNameFromIconSrc("symbol-padlock plugin-design-library");

        assertThat(result, is(equalTo("design-library")));
    }

    @Test
    void extractPluginNameFromIconSrcWhichContainsPluginWordInThePluginName() {
        String result = Functions.extractPluginNameFromIconSrc("symbol-padlock plugin-design-library-plugin");

        assertThat(result, is(equalTo("design-library-plugin")));
    }

    @Issue("JDK-6507809")
    @Test
    void printThrowable() {
        // Basics: a single exception. No change.
        assertPrintThrowable(new Stack("java.lang.NullPointerException: oops", "p.C.method1:17", "m.Main.main:1"),
                """
                        java.lang.NullPointerException: oops
                        \tat p.C.method1(C.java:17)
                        \tat m.Main.main(Main.java:1)
                        """,
                """
                        java.lang.NullPointerException: oops
                        \tat p.C.method1(C.java:17)
                        \tat m.Main.main(Main.java:1)
                        """);
        // try {…} catch (Exception x) {throw new IllegalStateException(x);}
        assertPrintThrowable(new Stack("java.lang.IllegalStateException: java.lang.NullPointerException: oops", "p.C.method1:19", "m.Main.main:1").
                       cause(new Stack("java.lang.NullPointerException: oops", "p.C.method2:23", "p.C.method1:17", "m.Main.main:1")),
                """
                        java.lang.IllegalStateException: java.lang.NullPointerException: oops
                        \tat p.C.method1(C.java:19)
                        \tat m.Main.main(Main.java:1)
                        Caused by: java.lang.NullPointerException: oops
                        \tat p.C.method2(C.java:23)
                        \tat p.C.method1(C.java:17)
                        \t... 1 more
                        """,
                """
                        java.lang.NullPointerException: oops
                        \tat p.C.method2(C.java:23)
                        \tat p.C.method1(C.java:17)
                        Caused: java.lang.IllegalStateException
                        \tat p.C.method1(C.java:19)
                        \tat m.Main.main(Main.java:1)
                        """);
        // try {…} catch (Exception x) {throw new IllegalStateException("more info");}
        assertPrintThrowable(new Stack("java.lang.IllegalStateException: more info", "p.C.method1:19", "m.Main.main:1").
                       cause(new Stack("java.lang.NullPointerException: oops", "p.C.method2:23", "p.C.method1:17", "m.Main.main:1")),
                """
                        java.lang.IllegalStateException: more info
                        \tat p.C.method1(C.java:19)
                        \tat m.Main.main(Main.java:1)
                        Caused by: java.lang.NullPointerException: oops
                        \tat p.C.method2(C.java:23)
                        \tat p.C.method1(C.java:17)
                        \t... 1 more
                        """,
                """
                        java.lang.NullPointerException: oops
                        \tat p.C.method2(C.java:23)
                        \tat p.C.method1(C.java:17)
                        Caused: java.lang.IllegalStateException: more info
                        \tat p.C.method1(C.java:19)
                        \tat m.Main.main(Main.java:1)
                        """);
        // try {…} catch (Exception x) {throw new IllegalStateException("more info: " + x);}
        assertPrintThrowable(new Stack("java.lang.IllegalStateException: more info: java.lang.NullPointerException: oops", "p.C.method1:19", "m.Main.main:1").
                       cause(new Stack("java.lang.NullPointerException: oops", "p.C.method2:23", "p.C.method1:17", "m.Main.main:1")),
                """
                        java.lang.IllegalStateException: more info: java.lang.NullPointerException: oops
                        \tat p.C.method1(C.java:19)
                        \tat m.Main.main(Main.java:1)
                        Caused by: java.lang.NullPointerException: oops
                        \tat p.C.method2(C.java:23)
                        \tat p.C.method1(C.java:17)
                        \t... 1 more
                        """,
                """
                        java.lang.NullPointerException: oops
                        \tat p.C.method2(C.java:23)
                        \tat p.C.method1(C.java:17)
                        Caused: java.lang.IllegalStateException: more info
                        \tat p.C.method1(C.java:19)
                        \tat m.Main.main(Main.java:1)
                        """);
        // Synthetic stack showing an exception made elsewhere, such as happens with hudson.remoting.Channel.attachCallSiteStackTrace.
        Throwable t = new Stack("remote.Exception: oops", "remote.Place.method:17", "remote.Service.run:9");
        StackTraceElement[] callSite = new Stack("wrapped.Exception", "local.Side.call:11", "local.Main.main:1").getStackTrace();
        StackTraceElement[] original = t.getStackTrace();
        StackTraceElement[] combined = new StackTraceElement[original.length + 1 + callSite.length];
        System.arraycopy(original, 0, combined, 0, original.length);
        combined[original.length] = new StackTraceElement(".....", "remote call", null, -2);
        System.arraycopy(callSite, 0, combined, original.length + 1, callSite.length);
        t.setStackTrace(combined);
        assertPrintThrowable(t,
                """
                        remote.Exception: oops
                        \tat remote.Place.method(Place.java:17)
                        \tat remote.Service.run(Service.java:9)
                        \tat ......remote call(Native Method)
                        \tat local.Side.call(Side.java:11)
                        \tat local.Main.main(Main.java:1)
                        """,
                """
                        remote.Exception: oops
                        \tat remote.Place.method(Place.java:17)
                        \tat remote.Service.run(Service.java:9)
                        \tat ......remote call(Native Method)
                        \tat local.Side.call(Side.java:11)
                        \tat local.Main.main(Main.java:1)
                        """);
        // Same but now using a cause on the remote side.
        t = new Stack("remote.Wrapper: remote.Exception: oops", "remote.Place.method2:19", "remote.Service.run:9").cause(new Stack("remote.Exception: oops", "remote.Place.method1:11", "remote.Place.method2:17", "remote.Service.run:9"));
        callSite = new Stack("wrapped.Exception", "local.Side.call:11", "local.Main.main:1").getStackTrace();
        original = t.getStackTrace();
        combined = new StackTraceElement[original.length + 1 + callSite.length];
        System.arraycopy(original, 0, combined, 0, original.length);
        combined[original.length] = new StackTraceElement(".....", "remote call", null, -2);
        System.arraycopy(callSite, 0, combined, original.length + 1, callSite.length);
        t.setStackTrace(combined);
        assertPrintThrowable(t,
                """
                        remote.Wrapper: remote.Exception: oops
                        \tat remote.Place.method2(Place.java:19)
                        \tat remote.Service.run(Service.java:9)
                        \tat ......remote call(Native Method)
                        \tat local.Side.call(Side.java:11)
                        \tat local.Main.main(Main.java:1)
                        Caused by: remote.Exception: oops
                        \tat remote.Place.method1(Place.java:11)
                        \tat remote.Place.method2(Place.java:17)
                        \tat remote.Service.run(Service.java:9)
                        """,
            "remote.Exception: oops\n" +
            "\tat remote.Place.method1(Place.java:11)\n" +
            "\tat remote.Place.method2(Place.java:17)\n" +
            "\tat remote.Service.run(Service.java:9)\n" + // we do not know how to elide the common part in this case
            "Caused: remote.Wrapper\n" +
            "\tat remote.Place.method2(Place.java:19)\n" +
            "\tat remote.Service.run(Service.java:9)\n" +
            "\tat ......remote call(Native Method)\n" +
            "\tat local.Side.call(Side.java:11)\n" +
            "\tat local.Main.main(Main.java:1)\n");
        // Suppressed exceptions:
        assertPrintThrowable(new Stack("java.lang.IllegalStateException: java.lang.NullPointerException: oops", "p.C.method1:19", "m.Main.main:1").
                       cause(new Stack("java.lang.NullPointerException: oops", "p.C.method2:23", "p.C.method1:17", "m.Main.main:1")).
                  suppressed(new Stack("java.io.IOException: could not close", "p.C.close:99", "p.C.method1:18", "m.Main.main:1"),
                             new Stack("java.io.IOException: java.lang.NullPointerException", "p.C.flush:77", "p.C.method1:18", "m.Main.main:1").
                       cause(new Stack("java.lang.NullPointerException", "p.C.findFlushee:70", "p.C.flush:75", "p.C.method1:18", "m.Main.main:1"))),
                """
                        java.lang.IllegalStateException: java.lang.NullPointerException: oops
                        \tat p.C.method1(C.java:19)
                        \tat m.Main.main(Main.java:1)
                        \tSuppressed: java.io.IOException: could not close
                        \t\tat p.C.close(C.java:99)
                        \t\tat p.C.method1(C.java:18)
                        \t\t... 1 more
                        \tSuppressed: java.io.IOException: java.lang.NullPointerException
                        \t\tat p.C.flush(C.java:77)
                        \t\tat p.C.method1(C.java:18)
                        \t\t... 1 more
                        \tCaused by: java.lang.NullPointerException
                        \t\tat p.C.findFlushee(C.java:70)
                        \t\tat p.C.flush(C.java:75)
                        \t\t... 2 more
                        Caused by: java.lang.NullPointerException: oops
                        \tat p.C.method2(C.java:23)
                        \tat p.C.method1(C.java:17)
                        \t... 1 more
                        """,
                """
                        java.lang.NullPointerException: oops
                        \tat p.C.method2(C.java:23)
                        \tat p.C.method1(C.java:17)
                        Also:   java.io.IOException: could not close
                        \t\tat p.C.close(C.java:99)
                        \t\tat p.C.method1(C.java:18)
                        Also:   java.lang.NullPointerException
                        \t\tat p.C.findFlushee(C.java:70)
                        \t\tat p.C.flush(C.java:75)
                        \tCaused: java.io.IOException
                        \t\tat p.C.flush(C.java:77)
                        \t\tat p.C.method1(C.java:18)
                        Caused: java.lang.IllegalStateException
                        \tat p.C.method1(C.java:19)
                        \tat m.Main.main(Main.java:1)
                        """);
        // Custom printStackTrace implementations:
        assertPrintThrowable(new Throwable() {
            @Override
            public void printStackTrace(PrintWriter s) {
                s.println("Some custom exception");
            }
        }, "Some custom exception\n", "Some custom exception\n");
        // Circular references:
        Stack stack1 = new Stack("p.Exc1", "p.C.method1:17");
        Stack stack2 = new Stack("p.Exc2", "p.C.method2:27");
        stack1.cause(stack2);
        stack2.cause(stack1);
        assertPrintThrowable(stack1,
                    """
                            p.Exc1
                            \tat p.C.method1(C.java:17)
                            Caused by: p.Exc2
                            \tat p.C.method2(C.java:27)
                            Caused by: [CIRCULAR REFERENCE: p.Exc1]
                            """,
                    """
                            <cycle to p.Exc1>
                            Caused: p.Exc2
                            \tat p.C.method2(C.java:27)
                            Caused: p.Exc1
                            \tat p.C.method1(C.java:17)
                            """);
    }

    private static void assertPrintThrowable(Throwable t, String traditional, String custom) {
        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        assertThat(sw.toString().replace(System.lineSeparator(), "\n"), is(traditional));
        String actual = Functions.printThrowable(t);
        System.out.println(actual);
        assertThat(actual.replace(System.lineSeparator(), "\n"), is(custom));
    }

    private static final class Stack extends Throwable {
        private static final Pattern LINE = Pattern.compile("(.+)[.](.+)[.](.+):(\\d+)");
        private final String toString;

        Stack(String toString, String... stack) {
            this.toString = toString;
            StackTraceElement[] lines = new StackTraceElement[stack.length];
            for (int i = 0; i < stack.length; i++) {
                Matcher m = LINE.matcher(stack[i]);
                assertTrue(m.matches());
                lines[i] = new StackTraceElement(m.group(1) + "." + m.group(2), m.group(3), m.group(2) + ".java", Integer.parseInt(m.group(4)));
            }
            setStackTrace(lines);
        }

        @Override
        public String toString() {
            return toString;
        }

        synchronized Stack cause(Throwable cause) {
            return (Stack) initCause(cause);
        }

        synchronized Stack suppressed(Throwable... suppressed) {
            for (Throwable t : suppressed) {
                addSuppressed(t);
            }
            return this;
        }
    }

    @Test
    void tryGetIcon_shouldReturnNullForNull() {
        assertThat(Functions.tryGetIcon(null), is(nullValue()));
    }

    @Test
    void tryGetIcon_shouldReturnNullForSymbol() {
        assertThat(Functions.tryGetIcon("symbol-search"), is(nullValue()));
    }

    @Test
    void tryGetIcon_shouldReturnMetadataForExactSpec() {
        assertThat(Functions.tryGetIcon("icon-help icon-sm"), is(not(nullValue())));
    }

    @Test
    void tryGetIcon_shouldReturnMetadataForExtraSpec() {
        assertThat(Functions.tryGetIcon("icon-help icon-sm extra-class"), is(not(nullValue())));
    }

    @Test
    void tryGetIcon_shouldReturnMetadataForFilename() {
        assertThat(Functions.tryGetIcon("help.svg"), is(not(nullValue())));
    }

    @Test
    void tryGetIcon_shouldReturnMetadataForUrl() {
        assertThat(Functions.tryGetIcon("48x48/green.gif"), is(not(nullValue())));
    }

    @Test
    void tryGetIcon_shouldReturnNullForUnknown() {
        assertThat(Functions.tryGetIcon("icon-nosuchicon"), is(nullValue()));
    }

    @Test
    void guessIcon() {
        Jenkins.RESOURCE_PATH = "/static/12345678";
        assertEquals("/jenkins/static/12345678/images/48x48/green.gif", Functions.guessIcon("jenkins/images/48x48/green.gif", "/jenkins"));
        assertEquals("/jenkins/static/12345678/images/48x48/green.gif", Functions.guessIcon("/jenkins/images/48x48/green.gif", "/jenkins"));
        assertEquals("/static/12345678/images/48x48/green.gif", Functions.guessIcon("images/48x48/green.gif", ""));
        assertEquals("/jenkins/static/12345678/images/48x48/green.gif", Functions.guessIcon("images/48x48/green.gif", "/jenkins"));
        assertEquals("/jenkins/static/12345678/images/48x48/green.gif", Functions.guessIcon("/images/48x48/green.gif", "/jenkins"));
        assertEquals("/images/static/12345678/images/48x48/green.gif", Functions.guessIcon("/images/48x48/green.gif", "/images"));
        assertEquals("/static/12345678/plugin/myartifactId/images/48x48/green.gif", Functions.guessIcon("/plugin/myartifactId/images/48x48/green.gif", ""));
        assertEquals("/jenkins/static/12345678/plugin/myartifactId/images/48x48/green.gif", Functions.guessIcon("/plugin/myartifactId/images/48x48/green.gif", "/jenkins"));
        assertEquals("/jenkins/static/12345678/plugin/myartifactId/images/48x48/green.gif", Functions.guessIcon("/jenkins/plugin/myartifactId/images/48x48/green.gif", "/jenkins"));
        assertEquals("/plugin/static/12345678/plugin/myartifactId/images/48x48/green.gif", Functions.guessIcon("/plugin/myartifactId/images/48x48/green.gif", "/plugin"));
        assertEquals("/plugin/static/12345678/plugin/myartifactId/images/48x48/green.gif", Functions.guessIcon("/plugin/plugin/myartifactId/images/48x48/green.gif", "/plugin"));
        assertEquals("http://acme.com/icon.svg", Functions.guessIcon("http://acme.com/icon.svg", "/jenkins"));
        assertEquals("https://acme.com/icon.svg", Functions.guessIcon("https://acme.com/icon.svg", "/jenkins"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/myAction", "/myAction/", "/myAction/subPath"})
    void showInPrimaryHeader_shouldReturnTrueForCurrentAction(String path) {
        StaplerRequest2 req = mock(StaplerRequest2.class);
        when(req.getPathInfo()).thenReturn(path);

        Action action = createMockAction("myAction");
        try (MockedStatic<Stapler> mocked = mockStatic(Stapler.class)) {
            mocked.when(Stapler::getCurrentRequest2).thenReturn(req);
            assertTrue(Functions.showInPrimaryHeader(action));
        }
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"/myAction", "/myAction/", "/myAction/subPath"})
    void showInPrimaryHeader_shouldReturnTrueForPrimaryActions(String path) {
        StaplerRequest2 req = mock(StaplerRequest2.class);
        when(req.getPathInfo()).thenReturn(path);

        RootAction action = createMockRootAction("anything", true);

        try (MockedStatic<Stapler> mocked = mockStatic(Stapler.class)) {
            mocked.when(Stapler::getCurrentRequest2).thenReturn(req);
            assertTrue(Functions.showInPrimaryHeader(action));
        }
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"/myAction", "/myAction/", "/myAction/subPath"})
    void showInPrimaryHeader_shouldReturnFalseForNonPrimaryNonCurrentAction(String path) {
        StaplerRequest2 req = mock(StaplerRequest2.class);
        when(req.getPathInfo()).thenReturn(path);

        Action action = createMockRootAction("myAct", false);
        try (MockedStatic<Stapler> mocked = mockStatic(Stapler.class)) {
            mocked.when(Stapler::getCurrentRequest2).thenReturn(req);
            assertFalse(Functions.showInPrimaryHeader(action));
        }
    }


    @Test
    void getElapsedSinceMeasuresFromEpochMillis() {
        long elapsed = Functions.getElapsedSince(System.currentTimeMillis() - 60_000);
        assertTrue(elapsed >= 60_000 && elapsed < 70_000, "gave " + elapsed);
    }

    @Test
    void timeSpanPatternsContainEveryUnit() {
        JSONObject patterns = JSONObject.fromObject(Functions.getTimeSpanPatterns());
        for (String unit : List.of("locale", "second", "minute", "hour", "day", "month", "year")) {
            assertTrue(patterns.has(unit), unit);
            assertFalse(patterns.getString(unit).contains("{0}"), unit);
        }
        assertEquals("1 min 0 sec", Functions.formatTimeSpan(-60_000));
        assertEquals("5 sec", Functions.formatTimeSpan(5_900));
        assertEquals("0 sec", Functions.formatTimeSpan(50));
    }

    @Test
    void formatTimeSpanToMinuteDropsSeconds() {
        assertEquals("3 min", Functions.formatTimeSpanToMinute(3 * 60_000 + 4_000));
        assertEquals("59 min", Functions.formatTimeSpanToMinute(-(59 * 60_000 + 59_000)));
        assertEquals("2 hr 5 min", Functions.formatTimeSpanToMinute(125 * 60_000 + 30_000));
    }

    @Test
    void convertActionsToJsonKeepsMissingDescriptionNull() {
        JSONObject json = JSONObject.fromObject(Functions.convertActionsToJson("/job/a", List.of(new AppBarAction(null))));

        JSONObject item = json.getJSONArray("items").getJSONObject(0);
        assertEquals(JSONNull.getInstance(), item.get("description"));
        assertEquals(JSONNull.getInstance(), item.getJSONObject("event").get("description"));
        assertEquals("/job/a/", json.getString("url"));
    }

    @Test
    void convertActionsToJsonKeepsDescription() {
        JSONObject json = JSONObject.fromObject(Functions.convertActionsToJson("/job/a/", List.of(new AppBarAction("Stops the build"))));

        JSONObject event = json.getJSONArray("items").getJSONObject(0).getJSONObject("event");
        assertEquals("Cancel?", event.getString("title"));
        assertEquals("Stops the build", event.getString("description"));
        assertEquals("stop", event.getString("postTo"));
    }

    private static final class AppBarAction implements Action, IconSpec {
        private final String description;

        AppBarAction(String description) {
            this.description = description;
        }

        @Override
        public String getIconFileName() {
            return null;
        }

        @Override
        public String getIconClassName() {
            return "icon-cancel";
        }

        @Override
        public String getDisplayName() {
            return "Cancel";
        }

        @Override
        public String getUrlName() {
            return null;
        }

        @Override
        public Group getGroup() {
            return Group.FIRST_IN_APP_BAR;
        }

        @Override
        public Event getEvent() {
            return ConfirmationEvent.of("Cancel?", description, "stop");
        }
    }

    @Test
    void isEmptyMarkup() {
        assertTrue(Functions.isEmptyMarkup(null));
        assertTrue(Functions.isEmptyMarkup(""));
        assertTrue(Functions.isEmptyMarkup("  \n\t "));
        assertTrue(Functions.isEmptyMarkup("<!-- nothing -->"));
        assertTrue(Functions.isEmptyMarkup("<div style=\"float:right\">\n</div>\n<table style=\"margin-top: 1em\">\n  \n</table>"));
        assertTrue(Functions.isEmptyMarkup("<div><table><tbody></tbody></table><span/></div><br>"));
        assertTrue(Functions.isEmptyMarkup("<div class=\"x\" title=\"only an attribute\"><!-- <img src=\"x.png\"> --></div>"));

        assertFalse(Functions.isEmptyMarkup("text"));
        assertFalse(Functions.isEmptyMarkup("<div><table><tr><td>text</td></tr></table></div>"));
        assertFalse(Functions.isEmptyMarkup("<div><img src=\"x.png\"></div>"));
        assertFalse(Functions.isEmptyMarkup("<div><svg><path d=\"M0\"/></svg></div>"));
        assertFalse(Functions.isEmptyMarkup("<tbody class=\"artifact-list\"></tbody><script src=\"artifactList.js\"></script>"));
        assertFalse(Functions.isEmptyMarkup("<p>\u00a0</p>"));
    }
}
