/*
 * The MIT License
 *
 * Copyright (c) 2026, Jenkins project contributors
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

package hudson.tasks;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import hudson.FilePath;
import java.io.File;
import java.util.List;
import org.junit.jupiter.api.Test;

class ShellCommandLineTest {

    private static final FilePath SCRIPT = new FilePath(new File("jenkins.sh"));

    @Test
    void shebangWithoutWhitespace() {
        assertArrayEquals(
                new String[] {"/bin/sh", "-xe", SCRIPT.getRemote()},
                new Shell("#!/bin/sh -xe\necho hello").buildCommandLine(SCRIPT));
    }

    @Test
    void shebangWithWhitespaceAfterPrefix() {
        assertArrayEquals(
                new String[] {"/bin/bash", SCRIPT.getRemote()},
                new Shell("#! /bin/bash\necho hello").buildCommandLine(SCRIPT));

        assertArrayEquals(
                new String[] {"/usr/bin/env", "python3", "-u", SCRIPT.getRemote()},
                new Shell("#!\t /usr/bin/env python3 -u\nprint(1)").buildCommandLine(SCRIPT));
    }

    @Test
    void singleLineShebangWithWhitespace() {
        assertArrayEquals(
                new String[] {"/bin/sh", "-xe", SCRIPT.getRemote()},
                new Shell("#! /bin/sh -xe").buildCommandLine(SCRIPT));
    }

    @Test
    void quotedShebangWithSpaces() {
        assertArrayEquals(
                new String[] {"/path with spaces/bash", "-e", SCRIPT.getRemote()},
                new Shell("#!\"/path with spaces/bash\" -e\necho hello").buildCommandLine(SCRIPT));

        assertArrayEquals(
                new String[] {"/path with spaces/bash", "-e", SCRIPT.getRemote()},
                new Shell("#! \"/path with spaces/bash\" -e\necho hello").buildCommandLine(SCRIPT));

        assertArrayEquals(
                new String[] {"/path with spaces/bash", "-e", SCRIPT.getRemote()},
                new Shell("#! '/path with spaces/bash' -e\necho hello").buildCommandLine(SCRIPT));
    }

    @Test
    void leadingBackslashEscapingPreserved() {
        assertArrayEquals(
                new String[] {" bin/sh", SCRIPT.getRemote()},
                new Shell("#!\\ bin/sh\necho hello").buildCommandLine(SCRIPT));

        assertArrayEquals(
                new String[] {" bin/sh", "-e", SCRIPT.getRemote()},
                new Shell("#! \\ bin/sh -e\necho hello").buildCommandLine(SCRIPT));
    }

    @Test
    void emptyAndBlankShebangsFallBackToDefaultShell() {
        for (String command : List.of(
                "echo hello", "#!", "#!   ", "#!\necho hello", "#!   \necho hello", "#!\t\necho hello", "#!\\")) {
            assertArrayEquals(
                    new String[] {"/bin/sh", "-xe", SCRIPT.getRemote()},
                    shellWithDefaultShell(command).buildCommandLine(SCRIPT),
                    command);
        }
    }

    @Test
    void emptyQuotesShebangHandledCleanly() {
        for (String command : List.of("#!\"\"\necho hello", "#!''\necho hello", "#!\"\" /bin/sh\necho hello")) {
            assertArrayEquals(
                    new String[] {"/bin/sh", "-xe", SCRIPT.getRemote()},
                    shellWithDefaultShell(command).buildCommandLine(SCRIPT),
                    command);
        }
    }

    private static Shell shellWithDefaultShell(String command) {
        return new Shell(command) {
            @Override
            public DescriptorImpl getDescriptor() {
                return new DescriptorImpl() {
                    @Override
                    public String getShellOrDefault(hudson.remoting.VirtualChannel channel) {
                        return "/bin/sh";
                    }
                };
            }
        };
    }
}
