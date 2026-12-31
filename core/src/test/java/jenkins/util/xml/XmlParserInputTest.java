package jenkins.util.xml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class XmlParserInputTest {

    @ParameterizedTest
    @ValueSource(strings = {"", "]", "]]]]]]]]]]", "a", "a]", "a]]]]]]]]]]b", "abc]def", "abc]]]", "]abcde]]]]f]", "abcd]]]]]]]"})
    void contentIsUnchanged(String text) throws IOException {
        for (int size = 1; size <= 12; size++) {
            InputStream in = XmlParserInput.wrap(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
            StringBuilder bytes = new StringBuilder();
            byte[] b = new byte[size];
            for (int n; (n = in.read(b, 0, size)) != -1; ) {
                bytes.append(new String(b, 0, n, StandardCharsets.UTF_8));
                checkEnd(bytes, n, size, text);
            }
            assertEquals(text, bytes.toString());

            Reader reader = XmlParserInput.wrap(new StringReader(text));
            StringBuilder chars = new StringBuilder();
            char[] c = new char[size];
            for (int n; (n = reader.read(c, 0, size)) != -1; ) {
                chars.append(c, 0, n);
                checkEnd(chars, n, size, text);
            }
            assertEquals(text, chars.toString());
        }
    }

    /** A read may end with a bracket only if the buffer is full or the input ends. */
    private static void checkEnd(StringBuilder read, int count, int size, String text) {
        if (count < size && read.length() < text.length()) {
            assertNotEquals(']', read.charAt(read.length() - 1));
        }
    }
}
