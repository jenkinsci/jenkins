package hudson.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import org.junit.jupiter.api.Test;

class HeadBufferingStreamTest {
    @Test
    void fillSideLeavesRemainingBytesAfterShortRead() throws IOException {
        var input = new ByteArrayInputStream(new byte[] {1, 2, 3, 4}) {
            @Override
            public int read(byte[] b, int off, int len) {
                return super.read(b, off, Math.min(len, 2));
            }
        };
        try (var stream = new HeadBufferingStream(input, 3)) {
            stream.fillSide();
            assertArrayEquals(new byte[] {1, 2, 3}, stream.getSideBuffer());
            assertEquals(4, stream.read());
        }
    }
}
