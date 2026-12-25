package executable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

@ResourceLock(value = Resources.SYSTEM_OUT, mode = ResourceAccessMode.READ_WRITE)
@ResourceLock(value = "java.lang.System.in", mode = ResourceAccessMode.READ_WRITE)
class MainTest {

    @Test
    void unsupported() {
        assertJavaCheckFails(8, false);
        assertJavaCheckFails(8, true);
        assertJavaCheckFails(11, false);
        assertJavaCheckFails(11, true);
        assertJavaCheckFails(17, false);
        assertJavaCheckFails(17, true);
    }

    @Test
    void supported() {
        assertJavaCheckPasses(21, false);
        assertJavaCheckPasses(21, true);
        assertJavaCheckPasses(25, false);
        assertJavaCheckPasses(25, true);
    }

    @Test
    void future() {
        assertJavaCheckFails(22, false);
        assertJavaCheckFails(23, false);
        assertJavaCheckFails(24, false);
        assertJavaCheckPasses(22, true);
        assertJavaCheckPasses(23, true);
        assertJavaCheckPasses(24, true);
    }

    @Test
    void versionCanBeRequestedDirectly() throws Exception {
        String output = runMain(new String[] {"--version"}, "");

        var lines = output.lines().toList();

        assertEquals(1, lines.size());
        assertFalse(lines.get(0).isBlank());
    }

    @Test
    void versionCanBeRequestedThroughStandardInput() throws Exception {
        String output = runMain(
                new String[] {"--paramsFromStdIn"},
                "--version");

        var lines = output.lines().toList();

        assertEquals(2, lines.size());
        assertTrue(lines.get(0).startsWith("--paramsFromStdIn detected."));
        assertFalse(lines.get(1).isBlank());
    }

    private static void assertJavaCheckFails(int releaseVersion, boolean enableFutureJava) {
        assertJavaCheckFails(null, releaseVersion, enableFutureJava);
    }

    private static void assertJavaCheckFails(
            @CheckForNull String message, int releaseVersion, boolean enableFutureJava) {
        if (message == null) {
            message = String.format(
                    "Java version check should have failed for Java version %d and enableFutureJava=%b",
                    releaseVersion, enableFutureJava);
        }

        assertThrows(
                UnsupportedClassVersionError.class,
                () -> Main.verifyJavaVersion(releaseVersion, enableFutureJava),
                message);
    }

    private static void assertJavaCheckPasses(int releaseVersion, boolean enableFutureJava) {
        assertJavaCheckPasses(null, releaseVersion, enableFutureJava);
    }

    private static void assertJavaCheckPasses(
            @CheckForNull String message, int releaseVersion, boolean enableFutureJava) {
        if (message == null) {
            message = String.format(
                    "Java version check should have passed for Java version %d and enableFutureJava=%b",
                    releaseVersion, enableFutureJava);
        }
        try {
            Main.verifyJavaVersion(releaseVersion, enableFutureJava);
        } catch (UnsupportedClassVersionError e) {
            throw new AssertionError(message, e);
        }
    }

    private static String runMain(String[] args, String stdin) throws Exception {
        InputStream originalIn = System.in;
        PrintStream originalOut = System.out;
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        try (PrintStream capturedOut =
                     new PrintStream(output, true, StandardCharsets.UTF_8)) {
            try {
                System.setIn(new ByteArrayInputStream(stdin.getBytes(StandardCharsets.UTF_8)));
                System.setOut(capturedOut);

                Main.main(args);
            } finally {
                System.setIn(originalIn);
                System.setOut(originalOut);
            }
        }

        return output.toString(StandardCharsets.UTF_8);
    }
}
