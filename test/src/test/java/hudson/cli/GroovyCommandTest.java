package hudson.cli;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;

import hudson.security.ACL;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class GroovyCommandTest {

    @Test
    void groovyFromStdinUsesClientCharset(JenkinsRule j) {
        String message = "héllo 日本語";
        String script = "println '" + message + "'";

        GroovyCommand cmd = new GroovyCommand();
        cmd.setTransportAuth2(ACL.SYSTEM2);
        cmd.setClientCharset(StandardCharsets.UTF_16BE);

        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exit = cmd.main(
                List.of("="),
                Locale.ENGLISH,
                new ByteArrayInputStream(script.getBytes(StandardCharsets.UTF_16BE)),
                new PrintStream(stdout, false, StandardCharsets.UTF_16BE),
                new PrintStream(stderr, true, StandardCharsets.UTF_16BE));

        assertThat(stderr.toString(StandardCharsets.UTF_16BE), exit, equalTo(0));
        assertThat(stdout.toString(StandardCharsets.UTF_16BE), containsString(message));
    }
}
