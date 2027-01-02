/*
 * The MIT License
 *
 * Copyright (c) 2026, Jenkins contributors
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

package hudson.inmemoryplugin;

import hudson.model.RootAction;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import jenkins.security.MasterToSlaveCallable;

public class PluginFixture implements RootAction {
    @Override
    public String getIconFileName() {
        return null;
    }

    @Override
    public String getDisplayName() {
        return "Memory probe";
    }

    @Override
    public String getUrlName() {
        return "memory-probe";
    }

    public static final class Payload implements Serializable {
        private final String value;

        public Payload(String value) {
            this.value = value;
        }

        public String value() {
            return value;
        }
    }

    public static final class Call extends MasterToSlaveCallable<Payload, Exception> {
        @Override public Payload call() throws Exception {
            try (var stream = getClass().getResourceAsStream("probe.txt")) {
                return new Payload(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
    }
}
