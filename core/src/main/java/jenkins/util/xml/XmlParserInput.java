package jenkins.util.xml;

import edu.umd.cs.findbugs.annotations.NonNull;
import java.io.FilterInputStream;
import java.io.FilterReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Wraps the input of the XML parser in the JDK, which can otherwise duplicate text when it reads an XML 1.1 document.
 * <p>
 * If a {@code ]} in the text of an element is the last character in the buffer of the parser, then the text before it
 * can be added again when the buffer is refilled: {@code XML11DocumentScannerImpl#scanContent} does not reset
 * {@code fTempString} after using it, unlike the method for XML 1.0 which it overrides.
 * The wrappers read on after a {@code ]}, so that the buffer ends with another character.
 * This fails only if thousands of {@code ]} follow each other.
 * <p>
 * This class can be removed once <a href="https://bugs.openjdk.org/browse/JDK-8396019">JDK-8396019</a> is fixed in all
 * supported Java versions.
 * <p>
 * The wrapper for an {@link InputStream} helps only if the parser decodes the bytes itself, as it does for UTF-8 and
 * UTF-16.
 */
@Restricted(NoExternalUse.class)
public final class XmlParserInput {

    private XmlParserInput() {}

    public static @NonNull InputStream wrap(@NonNull InputStream in) {
        return new FilterInputStream(in) {
            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                // Leave room to read on after a bracket.
                int count = in.read(b, off, (len + 1) / 2);
                // A zero byte is half of a UTF-16 character, the other half can belong to a bracket.
                while (count > 0 && count < len && (b[off + count - 1] == ']' || b[off + count - 1] == 0)) {
                    int next = in.read();
                    if (next < 0) {
                        break;
                    }
                    b[off + count++] = (byte) next;
                }
                return count;
            }
        };
    }

    public static @NonNull Reader wrap(@NonNull Reader in) {
        return new FilterReader(in) {
            @Override
            public int read(char[] b, int off, int len) throws IOException {
                // Leave room to read on after a bracket.
                int count = in.read(b, off, (len + 1) / 2);
                while (count > 0 && count < len && b[off + count - 1] == ']') {
                    int next = in.read();
                    if (next < 0) {
                        break;
                    }
                    b[off + count++] = (char) next;
                }
                return count;
            }
        };
    }
}
