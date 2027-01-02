/*
 * The MIT License
 *
 * Copyright (c) 2004-2009, CollabNet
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

import static java.util.Arrays.asList;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import net.sf.json.JSONArray;
import net.sf.json.JSONObject;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.HttpResponse;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;
import org.kohsuke.stapler.export.Flavor;

/**
 * Model object for dynamically filed combo box, which is really just {@code ArrayList<String>}.
 *
 * <p>Each value is what the field is set to when it is picked. A value added with
 * {@link #add(String, String, String)} is listed under its display name, with an optional description,
 * and typing matches either the value or the display name.
 *
 * @author Kohsuke Kawaguchi
 */
public class ComboBoxModel extends ArrayList<String> implements HttpResponse {

    /**
     * Labels of the entries added with {@link #add(String, String, String)}, keyed by the entry itself rather than by
     * its value, so a label belongs to that one entry: an equal value added without a label stays plain.
     * If the same entry is in the list more than once, only its first occurrence is labelled.
     */
    private Map<String, Label> labels = new IdentityHashMap<>();

    private record Label(@CheckForNull String displayName, @CheckForNull String description) implements Serializable {}

    public ComboBoxModel(int initialCapacity) {
        super(initialCapacity);
    }

    public ComboBoxModel() {
    }

    public ComboBoxModel(Collection<? extends String> c) {
        super(c);
    }

    public ComboBoxModel(String... values) {
        this(asList(values));
    }

    /**
     * Adds a value that is listed under a friendlier name, such as a model ID listed as the model's name.
     *
     * @param value what the field is set to when this item is picked
     * @param displayName what the list shows, or {@code null} to show the value
     * @param description a second line under the display name, or {@code null} for none
     * @return this model
     * @since TODO
     */
    @NonNull
    @SuppressFBWarnings(value = "DM_STRING_CTOR", justification = "A distinct instance identifies the labelled entry")
    public ComboBoxModel add(@NonNull String value, @CheckForNull String displayName, @CheckForNull String description) {
        String entry = new String(value);
        add(entry);
        if (displayName != null || description != null) {
            labels.put(entry, new Label(displayName, description));
        }
        return this;
    }

    @Override
    public void clear() {
        super.clear();
        labels.clear();
    }

    @Override
    public Object clone() {
        ComboBoxModel copy = (ComboBoxModel) super.clone();
        copy.labels = new IdentityHashMap<>(labels);
        return copy;
    }

    /**
     * Compares the values only, as for any {@link java.util.List}, so a model equals a list of the same values.
     */
    @Override
    public boolean equals(Object o) {
        return super.equals(o);
    }

    @Override
    public int hashCode() {
        return super.hashCode();
    }

    @Override
    public void generateResponse(StaplerRequest2 req, StaplerResponse2 rsp, Object node) throws IOException, ServletException {
        rsp.setContentType(Flavor.JSON.contentType);
        PrintWriter w = rsp.getWriter();
        toJSON().write(w);
    }

    /**
     * Plain values as strings, and values with a display name or description as objects
     * with {@code value}, {@code displayName} and {@code description}.
     */
    @Restricted(NoExternalUse.class)
    public JSONArray toJSON() {
        JSONArray items = new JSONArray();
        Set<String> labelled = Collections.newSetFromMap(new IdentityHashMap<>());
        for (String value : this) {
            Label label = labels.containsKey(value) && labelled.add(value) ? labels.get(value) : null;
            if (label == null) {
                items.add(value);
                continue;
            }
            JSONObject item = new JSONObject().element("value", value);
            if (label.displayName() != null) {
                item.element("displayName", label.displayName());
            }
            if (label.description() != null) {
                item.element("description", label.description());
            }
            items.add(item);
        }
        return items;
    }
}
