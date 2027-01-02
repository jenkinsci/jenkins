package hudson.console;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.MarkupText;
import hudson.MarkupText.SubText;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jenkinsci.Symbol;

/**
 * Annotates URLs in the console output to hyperlink.
 *
 * @author Kohsuke Kawaguchi
 */
@Extension @Symbol("url")
public class UrlAnnotator extends ConsoleAnnotatorFactory<Object> {
    @Override
    public ConsoleAnnotator newInstance(Object context) {
        return new UrlConsoleAnnotator();
    }

    private static class UrlConsoleAnnotator extends ConsoleAnnotator {
        @Override
        public ConsoleAnnotator annotate(@NonNull Object context, @NonNull MarkupText text) {
            // not text.findTokens(), which skips a match that follows a letter, such as the one ending an escape sequence
            Matcher m = URL.matcher(text.getText());
            while (m.find()) {
                SubText t = text.subText(m.start(), m.end());
                int prev = t.start() - 1;
                char ch = prev >= 0 ? text.charAt(prev) : ' ';
                int idx = OPEN.indexOf(ch);
                if (idx >= 0) { // if inside a bracket, exclude the end bracket.
                    t = t.subText(0, t.getText().indexOf(CLOSE.charAt(idx)));
                }
                t.href(t.getText());
            }
            return this;
        }

        private static final long serialVersionUID = 1L;

        /**
         * Starts with a word boundary, or the end of an ANSI escape sequence, and a protocol identifier,
         * don't include any whitespace, escape character, '&lt;', nor '>'.
         * In addition, the last character shouldn't be ',' ':', '"', etc, as often those things show up right next
         * to URL in plain text (e.g., test="http://www.example.com/")
         */
        private static final Pattern URL = Pattern.compile(
                // Every scheme starts with 'h' or 'f', which is much cheaper to check first than the lookbehind.
                // The letter ending an escape sequence such as ESC[32m or ESC[K is not followed by a word boundary.
                "(?=[hf])(?:\\b(?<![\\p{L}\\p{Nd}])|(?<=\\x1B\\[[0-9;]{0,64}[mK]))(http|https|file|ftp)://"
                        + "[^\\s<>\\x1B]+[^\\s<>\\x1B,\\.:\"'()\\[\\]=]");

        private static final String OPEN = "'\"()[]<>";
        private static final String CLOSE = "'\")(][><";
    }
}
