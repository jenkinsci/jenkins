/*
 * The MIT License
 *
 * Copyright 2017 CloudBees, Inc.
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

package hudson.cli;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.emptyArray;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class InstallPluginCommandTest {

    private JenkinsRule r;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        r = rule;
    }

    @Issue("JENKINS-41745")
    @Test
    void fromStdin() {
        assertNull(r.jenkins.getPluginManager().getPlugin("token-macro"));
        assertThat(new CLICommandInvoker(r, "install-plugin").
                withStdin(InstallPluginCommandTest.class.getResourceAsStream("/plugins/token-macro.hpi")).
                invokeWithArgs("-deploy", "="),
            CLICommandInvoker.Matcher.succeeded());
        assertNotNull(r.jenkins.getPluginManager().getPlugin("token-macro"));
    }

    @Issue("JENKINS-32705")
    @Test
    void invalidPluginFromStdinLeavesNoTemporaryFile() {
        assertThat(new CLICommandInvoker(r, "install-plugin").
                withStdin(new ByteArrayInputStream("not a plugin".getBytes(StandardCharsets.UTF_8))).
                invokeWithArgs("="),
            not(CLICommandInvoker.Matcher.succeeded()));
        assertThat(temporaryFiles(), emptyArray());
    }

    @Issue("JENKINS-32705")
    @Test
    void invalidPluginFromUrlLeavesNoTemporaryFile(@TempDir Path tmp) throws Exception {
        Path notAPlugin = Files.writeString(tmp.resolve("not-a-plugin.jpi"), "not a plugin");
        assertThat(new CLICommandInvoker(r, "install-plugin").
                invokeWithArgs(notAPlugin.toUri().toURL().toString()),
            not(CLICommandInvoker.Matcher.succeeded()));
        assertThat(temporaryFiles(), emptyArray());
    }

    private String[] temporaryFiles() {
        return r.jenkins.getPluginManager().rootDir.list((dir, name) -> name.endsWith(".jpi.tmp"));
    }

}
