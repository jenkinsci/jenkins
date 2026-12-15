package jenkins.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

class ScriptListenerTest {

    @Test
    void listenerOutputStreamWriteWithNonZeroOffsetAndShorterLength() throws IOException {
        byte[] input = "01234abcde".getBytes(StandardCharsets.UTF_8);
        // off = 5, len = 3 (len <= off) previously threw StringIndexOutOfBoundsException
        assertWriteSlice(input, 5, 3, "abc");
    }

    @Test
    void listenerOutputStreamWriteWithNonZeroOffsetAndLongerLength() throws IOException {
        byte[] input = "01234abcdefghij".getBytes(StandardCharsets.UTF_8);
        // off = 5, len = 10 previously produced "" via substring(5, 5)
        assertWriteSlice(input, 5, 10, "abcdefghij");
    }

    @Test
    void listenerOutputStreamWriteWithNonZeroOffsetAndMultiByteUtf8() throws IOException {
        byte[] prefix = "pre:".getBytes(StandardCharsets.UTF_8);
        String payload = "héllo🚀";
        byte[] payloadBytes = payload.getBytes(StandardCharsets.UTF_8);
        byte[] suffix = ":post".getBytes(StandardCharsets.UTF_8);

        byte[] input = new byte[prefix.length + payloadBytes.length + suffix.length];
        System.arraycopy(prefix, 0, input, 0, prefix.length);
        System.arraycopy(payloadBytes, 0, input, prefix.length, payloadBytes.length);
        System.arraycopy(suffix, 0, input, prefix.length + payloadBytes.length, suffix.length);

        assertWriteSlice(input, prefix.length, payloadBytes.length, payload);
    }

    private static void assertWriteSlice(byte[] input, int off, int len, String expected) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        List<String> fired = new ArrayList<>();

        try (MockedStatic<ScriptListener> mocked = mockStatic(ScriptListener.class);
                ScriptListener.ListenerOutputStream out = new ScriptListener.ListenerOutputStream(
                        baos, StandardCharsets.UTF_8, "feature", "context", "corr-1", null)) {
            mocked.when(() -> ScriptListener.fireScriptOutput(
                            anyString(), eq("feature"), eq("context"), eq("corr-1"), eq(null)))
                    .thenAnswer(invocation -> {
                        fired.add(invocation.getArgument(0));
                        return null;
                    });

            out.write(input, off, len);
        }

        assertEquals(List.of(expected), fired);
        assertArrayEquals(expected.getBytes(StandardCharsets.UTF_8), baos.toByteArray());
    }
}
