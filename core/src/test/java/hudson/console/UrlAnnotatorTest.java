/*
 * The MIT License
 *
 * Copyright (c) 2004-2010, Sun Microsystems, Inc., Alan Harder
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

package hudson.console;

import static org.junit.jupiter.api.Assertions.assertEquals;

import hudson.MarkupText;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;

/**
 * @author Alan Harder
 */
class UrlAnnotatorTest {

    private ConsoleAnnotator<?> ca = new UrlAnnotator().newInstance(null);

    @Test
    void testAnnotate() {
        assertEquals("Hello &lt;foo&gt;<a href='http://foo/'>http://foo/</a>&lt;/foo&gt; Bye",
                     annotate("Hello <foo>http://foo/</foo> Bye"));

        assertEquals("Hello [foo]<a href='http://foo/bar.txt'>http://foo/bar.txt</a>[/foo] Bye",
                     annotate("Hello [foo]http://foo/bar.txt[/foo] Bye"));

        assertEquals("Hello '<a href='http://foo'>http://foo</a>' or \"<a href='ftp://bar'>"
                + "ftp://bar</a>\" or &lt;<a href='https://baz/'>https://baz/</a>&gt; or (<a "
                + "href='http://a.b.c/x.y'>http://a.b.c/x.y</a>) Bye",
                annotate("Hello 'http://foo' or \"ftp://bar\" or <https://baz/> or (http://a.b.c/x.y) Bye"));

        assertEquals("Fake '<a href='http://foo'>http://foo</a> or \"<a href='ftp://bar'>"
                + "ftp://bar</a> or &lt;<a href='https://baz/'>https://baz/</a> or (<a "
                + "href='http://a.b.c/x.y'>http://a.b.c/x.y</a> Bye",
                annotate("Fake 'http://foo or \"ftp://bar or <https://baz/ or (http://a.b.c/x.y Bye"));

        assertEquals("Punctuation: <a href='http://foo/'>http://foo/</a>.", annotate("Punctuation: http://foo/."));
    }

    @Test
    @Issue("JENKINS-19866")
    void annotateFileScheme() {
        assertEquals(
                "Get this <a href='file://here/in/this/folder/'>file://here/in/this/folder/</a>.",
                annotate("Get this file://here/in/this/folder/.")
        );
    }

    @Test
    @Issue("https://github.com/jenkinsci/jenkins/issues/28197")
    void annotateNextToAnsiEscapeSequences() {
        assertEquals(
                "see <a href='http://foo/'>http://foo/</a>\u001B[0m",
                annotate("see http://foo/\u001B[0m"));
        assertEquals(
                "\u001B[1;32m<a href='http://foo/'>http://foo/</a>\u001B[0m.",
                annotate("\u001B[1;32mhttp://foo/\u001B[0m."));
        assertEquals(
                "(\u001B[m<a href='https://foo/bar'>https://foo/bar</a>\u001B[m)",
                annotate("(\u001B[mhttps://foo/bar\u001B[m)"));
        // GCC and grep follow a color with ESC[K
        assertEquals(
                "\u001B[01m\u001B[K<a href='http://foo/'>http://foo/</a>\u001B[m",
                annotate("\u001B[01m\u001B[Khttp://foo/\u001B[m"));
        String trueColor = "\u001B[1;38;2;255;255;255;48;2;255;255;255m";
        assertEquals(trueColor + "<a href='http://foo/'>http://foo/</a>", annotate(trueColor + "http://foo/"));
        assertEquals("barhttp://foo/", annotate("barhttp://foo/"));
        assertEquals("\u00e9http://foo/", annotate("\u00e9http://foo/"));
    }

    @Test
    void linkStaysOutsideOfMarkupHidingEscapeSequences() {
        // a later annotator, such as the one of the AnsiColor plugin, hides the sequences in comments
        String start = "\u001B[32m";
        String url = "http://foo/";
        MarkupText text = new MarkupText(start + url + "\u001B[0m");
        ca.annotate(null, text);
        text.addMarkup(0, start.length(), "<!--", "-->");
        text.addMarkup(start.length() + url.length(), text.length(), "<!--", "-->");

        assertEquals(
                "<!--\u001B[32m--><a href='http://foo/'>http://foo/</a><!--\u001B[0m-->",
                text.toString(true));
    }

    private String annotate(String plain) {
        MarkupText text = new MarkupText(plain);
        ca.annotate(null, text);
        return text.toString(true);
    }
}
