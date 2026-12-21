/*
 * The MIT License
 *
 * Copyright (c) 2013 Red Hat, Inc.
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

package hudson.util;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.logging.Level;
import java.util.logging.LogRecord;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;

class RingBufferLogHandlerTest {

    @Test
    void viewChecksIndicesAgainstTheCurrentSize() {
        RingBufferLogHandler handler = new RingBufferLogHandler(2);
        var view = handler.getView();
        handler.publish(new LogRecord(Level.INFO, "first"));
        LogRecord second = new LogRecord(Level.INFO, "second");
        handler.publish(second);
        LogRecord third = new LogRecord(Level.INFO, "third");
        handler.publish(third);

        assertSame(third, view.get(0));
        assertSame(second, view.get(1));
        assertThrows(IndexOutOfBoundsException.class, () -> view.get(-1));
        assertThrows(IndexOutOfBoundsException.class, () -> view.get(view.size()));

        handler.clear();
        assertThrows(IndexOutOfBoundsException.class, () -> view.get(1));
    }

    @Test
    @Issue("JENKINS-9120")
    void tooMuchRecordsShouldNotCrashHandler() {
        final RingBufferLogHandler handler = new RingBufferLogHandler();
        LogRecord lr = new LogRecord(Level.INFO, "xxx");
        for (long i = 0; i < (long) Integer.MAX_VALUE + 300; i++) {
            // throws ArrayIndexOutOfBoundsException after int-overflow
            handler.publish(lr);
        }
    }
}
