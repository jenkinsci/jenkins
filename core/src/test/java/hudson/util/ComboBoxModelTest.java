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

package hudson.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.List;
import org.junit.jupiter.api.Test;

class ComboBoxModelTest {

    @Test
    void plainValuesAreStrings() {
        assertEquals("[\"a\",\"b\"]", new ComboBoxModel("a", "b").toJSON().toString());
    }

    @Test
    void namedValuesAreObjects() {
        ComboBoxModel m = new ComboBoxModel("plain")
                .add("claude-opus-5-6", "Claude Opus 5.6", "1M context")
                .add("claude-haiku-5-5", "Claude Haiku 5.5", null)
                .add("described", null, "Only a description")
                .add("bare", null, null);
        assertEquals(
                "[\"plain\","
                        + "{\"value\":\"claude-opus-5-6\",\"displayName\":\"Claude Opus 5.6\",\"description\":\"1M context\"},"
                        + "{\"value\":\"claude-haiku-5-5\",\"displayName\":\"Claude Haiku 5.5\"},"
                        + "{\"value\":\"described\",\"description\":\"Only a description\"},"
                        + "\"bare\"]",
                m.toJSON().toString());
    }

    @Test
    void stillAListOfValues() {
        ComboBoxModel m = new ComboBoxModel().add("claude-opus-5-6", "Claude Opus 5.6", null);
        assertEquals(List.of("claude-opus-5-6"), m);
        assertEquals(m, List.of("claude-opus-5-6"));
        assertEquals(new ComboBoxModel("claude-opus-5-6"), m);
    }

    @Test
    void labelBelongsToItsEntryOnly() {
        ComboBoxModel m = new ComboBoxModel("id").add("id", "Friendly", null);
        assertEquals("[\"id\",{\"value\":\"id\",\"displayName\":\"Friendly\"}]", m.toJSON().toString());
    }

    @Test
    void reAddedPlainValueStaysPlain() {
        ComboBoxModel m = new ComboBoxModel().add("id", "Friendly", "Old");
        m.clear();
        m.add("id");
        assertEquals("[\"id\"]", m.toJSON().toString());

        m = new ComboBoxModel().add("id", "Friendly", "Old");
        m.remove("id");
        m.add("id");
        assertEquals("[\"id\"]", m.toJSON().toString());
    }

    @Test
    void addingALabelledEntryAgainGivesAPlainEntry() {
        ComboBoxModel m = new ComboBoxModel().add("id", "Friendly", null);
        m.add(m.get(0));
        m.add(m.get(0), null, null);
        assertEquals("[{\"value\":\"id\",\"displayName\":\"Friendly\"},\"id\",\"id\"]", m.toJSON().toString());
    }

    @Test
    void cloneHasItsOwnLabels() {
        ComboBoxModel original = new ComboBoxModel().add("id", "Original", null);
        ComboBoxModel copy = (ComboBoxModel) original.clone();
        assertNotSame(original, copy);
        assertEquals(original.toJSON().toString(), copy.toJSON().toString());
        copy.clear();
        copy.add("id", "Copy", null);
        assertEquals("[{\"value\":\"id\",\"displayName\":\"Original\"}]", original.toJSON().toString());
        assertEquals("[{\"value\":\"id\",\"displayName\":\"Copy\"}]", copy.toJSON().toString());
    }

    @Test
    void labelsSurviveSerialization() throws Exception {
        ComboBoxModel m = new ComboBoxModel("id").add("id", "Friendly", "Described");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(m);
        }
        ComboBoxModel read;
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            read = (ComboBoxModel) in.readObject();
        }
        assertEquals(m.toJSON().toString(), read.toJSON().toString());
    }
}
