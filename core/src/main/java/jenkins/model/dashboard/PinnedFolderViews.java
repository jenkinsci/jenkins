/*
 * The MIT License
 *
 * Copyright (c) 2026, Tim Jacomb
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

package jenkins.model.dashboard;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.XmlFile;
import hudson.model.Item;
import hudson.model.ItemGroup;
import hudson.model.Saveable;
import hudson.model.View;
import hudson.model.ViewGroup;
import hudson.model.listeners.ItemListener;
import hudson.model.listeners.SaveableListener;
import hudson.security.ACL;
import hudson.security.ACLContext;
import java.util.ArrayList;
import java.util.List;
import jenkins.model.Jenkins;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * The views of folders, and of other items with views, that are {@linkplain PinnedByDefaultViewProperty pinned by
 * default}, so that the dashboard need not go through every item for them on every page. They are worked out again,
 * when next asked for, after an item with views or items changes.
 */
@Restricted(NoExternalUse.class)
final class PinnedFolderViews {

    private PinnedFolderViews() {}

    /**
     * The {@linkplain ViewTab#keyOf(View, boolean) keys} of the views, or {@code null} until they are worked out.
     */
    private static List<String> keys;

    /**
     * Counts the changes, so that keys worked out from items that changed meanwhile are not kept.
     */
    private static long changes;

    private static final Object LOCK = new Object();

    /**
     * The keys of the views of folders that are pinned by default for anyone, whether or not the current user can see
     * them.
     */
    static @NonNull List<String> keys() {
        long changesBefore;
        synchronized (LOCK) {
            if (keys != null) {
                return keys;
            }
            changesBefore = changes;
        }
        List<String> found = new ArrayList<>();
        try (ACLContext ignored = ACL.as2(ACL.SYSTEM2)) {
            for (Item item : Jenkins.get().allItems(Item.class, item -> item instanceof ViewGroup)) {
                for (View view : ((ViewGroup) item).getViews()) {
                    if (PinnedByDefaultViewProperty.isApplicable(view)
                            && view.getProperties().get(PinnedByDefaultViewProperty.class) != null) {
                        found.add(ViewTab.keyOf(view, false));
                    }
                }
            }
        }
        List<String> result = List.copyOf(found);
        synchronized (LOCK) {
            if (changes == changesBefore) {
                keys = result;
            }
        }
        return result;
    }

    private static void changed(Object item) {
        if (item instanceof ViewGroup || item instanceof ItemGroup) {
            synchronized (LOCK) {
                changes++;
                keys = null;
            }
        }
    }

    /**
     * Notices items with views or items that are created, loaded, deleted, moved or configured, and keeps the views of
     * a folder that moves pinned.
     */
    @Extension
    public static final class Listener extends ItemListener {

        @Override
        public void onCreated(Item item) {
            changed(item);
        }

        @Override
        public void onCopied(Item src, Item item) {
            changed(item);
        }

        @Override
        public void onLoaded() {
            changed(Jenkins.get());
        }

        @Override
        public void onDeleted(Item item) {
            changed(item);
        }

        @Override
        public void onUpdated(Item item) {
            changed(item);
        }

        @Override
        public void onLocationChanged(Item item, String oldFullName, String newFullName) {
            changed(item);
            if (item instanceof ItemGroup) {
                ViewTab.onMoved(oldFullName, newFullName);
            }
        }
    }

    /**
     * Notices views of items that are configured, as they are saved with their item.
     */
    @Extension
    public static final class SaveListener extends SaveableListener {

        @Override
        public void onChange(Saveable o, XmlFile file) {
            if (o instanceof Item) {
                changed(o);
            }
        }
    }
}
