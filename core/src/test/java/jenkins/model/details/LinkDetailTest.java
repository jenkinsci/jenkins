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

package jenkins.model.details;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import hudson.model.Actionable;
import hudson.model.labels.LabelAtom;
import org.junit.jupiter.api.Test;

class LinkDetailTest {

    private static final Actionable OBJECT_WITHOUT_URL = new Actionable() {
        @Override
        public String getDisplayName() {
            return "without URL";
        }

        @Override
        public String getSearchUrl() {
            return "";
        }
    };

    @Test
    void relativeLinkOfObjectWithUrl() {
        assertEquals("/label/linux/report/", LinkDetail.resolve(new LabelAtom("linux"), "report/"));
    }

    @Test
    void relativeLinkOfObjectWithoutUrlHasNoTarget() {
        assertNull(LinkDetail.resolve(OBJECT_WITHOUT_URL, "report/"));
        assertNull(new LinkDetail(OBJECT_WITHOUT_URL, "symbol-document-text", "Report", "report/").getLink());
    }

    @Test
    void absoluteAndRootRelativeLinks() {
        assertEquals("https://sonar.example.com/dashboard", LinkDetail.resolve(OBJECT_WITHOUT_URL, "https://sonar.example.com/dashboard"));
        assertEquals("/manage/", LinkDetail.resolve(OBJECT_WITHOUT_URL, "/manage/"));
    }
}
