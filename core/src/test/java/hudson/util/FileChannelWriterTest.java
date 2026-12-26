package hudson.util;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.channels.ClosedChannelException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileChannelWriterTest {

    @TempDir
    private Path dir;
    private Path file;
    private FileChannelWriter writer;

    @BeforeEach
    void setUp() throws Exception {
        file = Files.createTempFile(dir, "junit", null);
        writer = new FileChannelWriter(file, StandardCharsets.UTF_8, true, true,  StandardOpenOption.WRITE);
    }

    @AfterEach
    void tearDown() throws IOException {
        writer.close();
    }

    @Test
    void write() throws Exception {
        writer.write("helloooo");
        writer.close();

        assertContent("helloooo");
    }

    @Test
    void flush() throws Exception {
        writer.write("hello é è à".toCharArray());

        writer.flush();
        assertContent("hello é è à");
    }

    @Test
    void close() throws Exception {
        writer.write("helloooo");
        writer.close();

        assertThrows(ClosedChannelException.class, () -> writer.write("helloooo"));
    }

    @Test
    void preservesSurrogatePairAcrossWrites() throws IOException {
        String emoji = "😀";
        writer.write(emoji.charAt(0));
        writer.flush();
        writer.write(emoji.charAt(1));
        writer.close();

        assertContent(emoji);
    }

    @Test
    void writesUtf16ByteOrderMarkOnlyOnce() throws IOException {
        Path output = dir.resolve("utf16");
        try (var utf16 = new FileChannelWriter(output, StandardCharsets.UTF_16, false, false, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            utf16.write("a");
            utf16.write("b");
        }

        assertArrayEquals("ab".getBytes(StandardCharsets.UTF_16), Files.readAllBytes(output));
    }

    @Test
    void replacesUnpairedSurrogateOnClose() throws IOException {
        writer.write('\uD83D');
        writer.close();

        assertArrayEquals("\uD83D".getBytes(StandardCharsets.UTF_8), Files.readAllBytes(file));
    }

    private void assertContent(String string) throws IOException {
        assertThat(Files.readString(file, StandardCharsets.UTF_8), equalTo(string));
    }
}
