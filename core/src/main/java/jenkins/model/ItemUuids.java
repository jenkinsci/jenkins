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

package jenkins.model;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import hudson.BulkChange;
import hudson.Extension;
import hudson.model.AbstractItem;
import hudson.model.Item;
import hudson.model.ItemGroup;
import hudson.model.Items;
import hudson.model.listeners.ItemListener;
import hudson.security.ACL;
import hudson.security.ACLContext;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.util.SystemProperties;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.Beta;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.springframework.security.access.AccessDeniedException;

/**
 * Finds items by {@link Item#getItemUuid}, the identity renames and moves do not change, and pins that identity.
 *
 * @since TODO
 */
@Restricted(Beta.class)
public final class ItemUuids {

    private static final Logger LOGGER = Logger.getLogger(ItemUuids.class.getName());

    /**
     * Whether new items (created, copied or imported) are pinned from the start, so that each has an identity of its own
     * saved with it, rather than one derived from its name until something pins it.
     */
    @SuppressFBWarnings(value = "MS_SHOULD_BE_FINAL", justification = "for script console and tests")
    @Restricted(NoExternalUse.class)
    public static boolean PIN_NEW_ITEMS = SystemProperties.getBoolean(ItemUuids.class.getName() + ".pinNewItems");

    /**
     * The items loaded here by identity. Kept by item rather than by name, so that an item keeps its identity while
     * another takes its old name (or the same name in another case), and a reloaded item's object replaces the old one.
     */
    private static final Map<String, Entry> items = new ConcurrentHashMap<>();

    /**
     * An item indexed under an identity. A pinned identity stays its item's until that item is indexed under another,
     * even while it reads otherwise (as while posted configuration is read into it, which clears it for a moment); one
     * derived from a name is its item's only while it still has that name. Either is kept until the item is deleted
     * or another takes its place, not only while it can be found (as it cannot for a moment while it is moved).
     *
     * @param fullName the item's full name when it was indexed, by which it is found while it is renamed (its own name
     *     changes before its parent knows it by that name)
     */
    private record Entry(Item item, boolean pinned, String fullName) {
        boolean holds(String id) {
            return pinned || id.equals(item.getItemUuid());
        }

        /** Whether the item is still loaded here, and visible to the current user. */
        boolean loaded() {
            Jenkins j = Jenkins.get();
            return j.getItemByFullName(item.getFullName()) == item || j.getItemByFullName(fullName) == item;
        }

        /**
         * Whether another item has taken its place (as when its folder loads it again, making a new object of it),
         * rather than it not being found for a moment (as while it is moved, between its old folder and its new one).
         * Deleted, it is no longer indexed.
         */
        boolean replaced() {
            for (Object i = item; i instanceof Item it; i = it.getParent()) {
                if (moving.containsKey(it) || reloading.containsKey(it)) {
                    return false; // whatever is found where it was, or its folder was, until its new object is indexed
                }
            }
            Jenkins j = Jenkins.get();
            Item now = j.getItemByFullName(item.getFullName());
            if (now == item) {
                return false;
            }
            Item then = j.getItemByFullName(fullName);
            return then != item && (now != null || then != null);
        }
    }

    /** The identity each item is indexed under, so that indexing one under a new one is not a scan. Guarded by {@link #lock}. */
    private static final Map<Item, String> indexed = new IdentityHashMap<>();

    /**
     * Items whose identity may not be saved with them yet (given one of their own as they had another item's, posted
     * one, or pinned within a {@link BulkChange} that may be abandoned), so that {@link #pin} saves it rather than
     * answering with an identity that a restart would lose. Guarded by {@link #lock}.
     */
    private static final Set<Item> unsaved = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * Items being moved, which are not found by name meanwhile, nor replaced by what is, with where they are moved from
     * and to. Guarded by {@link #lock}.
     */
    private static final Map<Item, Move> moving = new IdentityHashMap<>();

    /**
     * @param fullName an item's full name before it is moved
     * @param pinned items pinned while it is moved (it, or items in it), saved once the move ends, as until then they
     *     would be saved where it is moved from
     */
    private record Move(String fullName, ItemGroup<?> destination, List<AbstractItem> pinned) {
        /** The full name an item in the moved item (or the moved item itself), indexed by this one, has once moved. */
        String to(Item moved, String indexed) {
            String folder = destination.getFullName();
            return (folder.isEmpty() ? "" : folder + '/') + moved.getName() + indexed.substring(fullName.length());
        }
    }

    /**
     * Items pinned (or given an identity) being saved, with the thread saving each, so that a move or rename on another
     * thread waits for them: saved after the directory is moved, they would be saved where it was moved from. Guarded by
     * {@link #lock}, which is notified as each is done.
     */
    private static final List<Saving> saving = new ArrayList<>();

    private record Saving(AbstractItem item, Thread thread) {}

    /**
     * Items being renamed, by {@link AbstractItem#renameTo}, with the items in them pinned meanwhile, saved once the
     * rename ends, as until then they would be saved where it is renamed from. Renames of one item that overlap (on
     * other threads, each noted before it takes the item's lock) share the list, saved once the last ends. Guarded by
     * {@link #lock}.
     */
    private static final Map<Item, Renaming> renaming = new IdentityHashMap<>();

    private static final class Renaming {
        final List<AbstractItem> pinned = new ArrayList<>();
        int renames;
    }

    /**
     * Items being loaded again (as a folder reloaded, whose items are new objects), whose identities, and those of the
     * items in them, are kept meanwhile rather than taken by another while the new objects are not indexed yet.
     * Guarded by {@link #lock}.
     */
    private static final Map<Item, Integer> reloading = new IdentityHashMap<>();

    /**
     * New objects (made by a move or a folder reload) handed a pinned identity they do not have yet, until
     * {@link #restore} gives it them: pinning one meanwhile gives it that identity, even if it was loaded with another
     * (as one older, saved before another was posted to it and not saved). Guarded by {@link #lock}.
     */
    private static final Map<AbstractItem, String> handing = new IdentityHashMap<>();

    /**
     * Objects of items no longer loaded here though no other is found where they were: deleted, or moved and made new
     * objects of by their new folder. Guarded by {@link #lock}.
     */
    private static final Set<Item> gone = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * Held while an identity is checked and indexed, so that two items cannot both take one. Taken after an item's own
     * lock (as when configuration is submitted), never before it, so an item is not saved while it is held.
     */
    private static final Object lock = new Object();

    private ItemUuids() {}

    /**
     * The item with this identity, if it is loaded here and the current user may see it.
     * Answers from an in-memory index (no I/O).
     *
     * @return the item, or null (unknown here, not loaded yet, or not visible)
     */
    @CheckForNull
    public static Item get(@NonNull String uuid) {
        Entry entry = items.get(uuid);
        if (entry == null || !entry.holds(uuid)) {
            return null;
        }
        Item item = entry.item();
        try {
            return entry.loaded() ? item : null;
        } catch (AccessDeniedException e) {
            return null; // may be discovered but not read
        }
    }

    /**
     * Pins an item's identity: gives an unpinned item an identity of its own, a new UUID that renames and moves do not
     * change, saved with the item. The identity an unpinned item derives from its name is not kept, as it would also be
     * that of a later item of the same name (once this one is deleted or renamed): data kept elsewhere about an item
     * should be keyed only by its pinned identity. A pinned item keeps its identity, unless another item has it (as
     * configuration posted with another item's, not yet checked), when it is given a new one too. Saves the item if it
     * gets an identity; does nothing otherwise. Every new item is pinned already where {@link #pinsNewItems} holds.
     * An item pinned while it is moved is saved once the move ends, where it is moved to.
     *
     * @return the pinned identity
     * @throws IllegalArgumentException if this kind of item has no identity, or the item is not the one loaded here
     *     (as an object a running build keeps once its job is loaded again), unless it was pinned with the identity of
     *     the one loaded here, which is then returned (once saved with it, if it is not yet); or if it is not loaded
     *     here and its configuration is not saved (as one deleted, or not yet added to its folder)
     */
    @NonNull
    public static String pin(@NonNull Item item) throws IOException {
        if (item instanceof AbstractItem ai) {
            AbstractItem live;
            obsolete: {
                synchronized (ai) { // so it is pinned once; before the index lock, as everywhere
                    String was = ai.isItemUuidPinned() ? ai.getConfiguredItemUuid() : null;
                    String id;
                    boolean retry = false;
                    boolean handedOn = false;
                    Item replaced = null;
                    try (ACLContext ctx = ACL.as2(ACL.SYSTEM2)) {
                        synchronized (lock) {
                            boolean obsolete = isGone(ai) || orphaned(ai);
                            Item instead = obsolete ? holderOf(was) : loadedInstead(ai);
                            if (obsolete || instead != null) { // not saved: it would be saved over the item loaded here, or
                                // bring back one deleted
                                if (was != null && instead instanceof AbstractItem it && it != ai && it.isPublishedItemUuidPinned()
                                        && was.equals(it.getItemUuid())) {
                                    if (!unsaved.contains(it)) {
                                        return was; // the same item, as loaded again or moved, saved with it
                                    }
                                    live = it; // not saved with it yet (as when saving it failed): pinned, which saves it
                                    break obsolete;
                                }
                                throw new IllegalArgumentException(ai.getFullName() + " is not the item loaded here");
                            }
                            if (was == null) {
                                String there = pinnedWhereMoved(ai);
                                if (there != null) {
                                    return there; // what it is moved to: the identity it has once the move ends
                                }
                            }
                            String reserved = reservedFor(ai);
                            if (reserved == null) { // handed on to it (as by a folder reload or a move), not restored yet
                                reserved = handedOn(ai);
                                handedOn = reserved != null;
                            }
                            // what it replaces has the identity reserved, not one it was loaded with (as when another
                            // was posted to it, and not saved): that is what it has once the move or reload ends
                            if (was != null && (reserved == null ? !heldByAnother(was, ai) : was.equals(reserved))) {
                                index(ai, was, true);
                                if (!unsaved.remove(ai)) {
                                    return was; // saved with it already
                                }
                                if (!startSaving(ai)) {
                                    return was; // saved once moved
                                }
                                // given when another item had its last one, and not saved then; no longer noted as unsaved
                                // while it is saved, so that pinning it again meanwhile (as a SaveableListener may) does not
                                // save it again
                                id = was;
                                retry = true;
                            } else {
                                if (handedOn) {
                                    id = reserved;
                                    unsaved.remove(ai); // saved now
                                } else if (reserved != null) {
                                    // what a move puts where this is: its identity, not another the move takes back
                                    id = reserved;
                                    replaced = items.get(reserved).item();
                                    unsaved.remove(replaced); // saved with this now
                                } else {
                                    id = UUID.randomUUID().toString();
                                }
                                ai.setItemUuid(id);
                                index(ai, id, true);
                                if (!startSaving(ai)) {
                                    return id; // saved once moved, not where it is moved from
                                }
                            }
                        }
                    }
                    try {
                        ai.save();
                    } catch (IOException | RuntimeException | Error e) { // as a plugin's LinkageError: no longer saving
                        doneSaving(ai);
                        try (ACLContext ctx = ACL.as2(ACL.SYSTEM2)) {
                            synchronized (lock) {
                                ai.setItemUuid(was); // as it was, and as it is saved
                                if (retry) {
                                    unsaved.add(ai); // still
                                }
                                unindex(ai);
                                if (replaced != null) { // still the moving item's
                                    index(replaced, id, true);
                                    unsaved.add(replaced);
                                }
                                if (handedOn) { // still handed on to it, to be restored
                                    index(ai, id, true);
                                    unsaved.add(ai);
                                } else {
                                    String current = ai.getConfiguredItemUuid();
                                    if (!heldByAnother(current, ai)) {
                                        index(ai, current, ai.isItemUuidPinned());
                                    }
                                }
                            }
                        }
                        throw e;
                    }
                    doneSaving(ai);
                    saved(ai);
                    return id;
                }
            }
            return pin(live); // without the obsolete object's lock, nor the index lock
        }
        String id = item.getItemUuid();
        if (id == null) {
            throw new IllegalArgumentException(item.getFullName() + " has no identity");
        }
        return id; // its own kind of identity: kept as that kind keeps it
    }

    /**
     * Whether a new item is pinned from the start: created, copied or imported, its configuration is first written
     * with an identity of its own.
     */
    @Restricted(NoExternalUse.class)
    public static boolean pinsNewItems() {
        return PIN_NEW_ITEMS;
    }

    /**
     * Indexes every item loaded here again, as at startup, giving one that has another's identity one of its own.
     * For a reload of the whole configuration, which makes new objects of the items and fires no {@link ItemListener}.
     */
    @Restricted(NoExternalUse.class)
    public static void reindex() {
        List<Item> clashing = new ArrayList<>();
        Map<AbstractItem, String> given = new IdentityHashMap<>();
        try (ACLContext ctx = ACL.as2(ACL.SYSTEM2)) {
            List<Item> all = new ArrayList<>();
            Jenkins.get().allItems().forEach(all::add);
            synchronized (lock) {
                Map<Item, String> before = new IdentityHashMap<>(indexed);
                Map<String, Entry> entries = Map.copyOf(items);
                items.clear();
                indexed.clear();
                // by the identity each answers with, checked (as loaded), not what configuration being read into it may
                // hold for a moment, as the item's lock is not held here. A pinned identity is kept by the item it was
                // pinned for, even if it was derived from a name another item has now (as when an item is pinned,
                // renamed, and another made with its old name); of two pinned with the same identity (as when a job's
                // directory is copied), the first found keeps it
                for (Item item : all) {
                    if (isPublishedPinned(item)) {
                        reindex(item, true, clashing);
                    }
                }
                for (Item item : all) {
                    if (!isPublishedPinned(item)) {
                        reindex(item, false, clashing);
                    }
                }
                // and those indexed since they were found (as one created meanwhile), if still loaded and theirs
                Set<Item> found = Collections.newSetFromMap(new IdentityHashMap<>());
                found.addAll(all);
                for (Map.Entry<Item, String> e : before.entrySet()) {
                    Entry entry = entries.get(e.getValue());
                    if (entry == null || entry.item() != e.getKey()) {
                        continue;
                    }
                    // or being moved, or in a folder loaded again, whose identities are kept meanwhile (see moving, reloading)
                    if (!found.contains(e.getKey()) && (entry.loaded() || inTransit(e.getKey()))
                            && !heldByAnother(e.getValue(), e.getKey())) {
                        index(e.getKey(), e.getValue(), entry.pinned());
                    }
                }
                // and pinned identities of objects a new one replaces, loaded without them (as one pinned while the
                // configuration is loaded again, and written after): handed on to it, as a folder reload does
                for (Map.Entry<Item, String> e : before.entrySet()) {
                    Item old = e.getKey();
                    String id = e.getValue();
                    Entry entry = entries.get(id);
                    if (found.contains(old) || entry == null || entry.item() != old || !entry.pinned() || items.containsKey(id)
                            || isGone(old)) {
                        continue;
                    }
                    Item now = Jenkins.get().getItemByFullName(old.getFullName());
                    if (now != old && now instanceof AbstractItem ai && !ai.isItemUuidPinned() && !pinnedHere(now)) {
                        index(now, id, true);
                        given.put(ai, id);
                        handing.put(ai, id);
                    }
                }
            }
        }
        restore(given); // with each one's lock, and saved
        clashing.forEach(ItemUuids::claim); // with each one's lock: given one of its own, and saved
    }

    /** Whether an item, or a folder it is in, is being moved or loaded again. Call with {@link #lock} held. */
    private static boolean inTransit(Item item) {
        if (movedWith(item) != null) {
            return true;
        }
        for (Object i = item; i instanceof Item it; i = it.getParent()) {
            if (reloading.containsKey(it)) {
                return true;
            }
        }
        return false;
    }

    private static void reindex(Item item, boolean pinned, List<Item> clashing) {
        String id = item.getItemUuid();
        if (id == null || isGone(item)) { // or deleted since it was listed, whose identity another may have now
            return;
        }
        if (heldByAnother(id, item)) {
            clashing.add(item);
        } else {
            index(item, id, pinned);
        }
    }

    private static boolean isPublishedPinned(Item item) {
        return !(item instanceof AbstractItem ai) || ai.isPublishedItemUuidPinned();
    }

    /**
     * Checks the identity configuration posted to an item gave it, before the item is saved or anyone is told of it:
     * one another item has is not taken, and the item keeps the one it had (as it does one that is not a UUID).
     * Indexes the item under its identity, so that another item posted the same one meanwhile does not take it either.
     * Call with the item's lock held.
     *
     * @param had the identity the item had pinned before, or null if it had none
     */
    @Restricted(NoExternalUse.class)
    public static void posted(@NonNull AbstractItem item, @CheckForNull String had) {
        try (ACLContext ctx = ACL.as2(ACL.SYSTEM2)) {
            synchronized (lock) {
                String id = item.getConfiguredItemUuid();
                if (heldByAnother(id, item)) {
                    LOGGER.log(Level.FINE, "{0} was posted the identity of {1}; keeping its own",
                            new Object[] {item.getFullName(), items.get(id).item().getFullName()});
                    item.setItemUuid(had);
                    id = item.getConfiguredItemUuid();
                }
                if (!heldByAnother(id, item)) {
                    index(item, id, item.isItemUuidPinned());
                } // else left to claim when it is updated, which gives it one of its own
                if (item.isItemUuidPinned() && !id.equals(had)) {
                    unsaved.add(item); // until the configuration is written: pinning it meanwhile saves it
                }
            }
        }
    }

    /** Notes that an item's configuration, with its identity, was written. Call with the item's lock held. */
    @Restricted(NoExternalUse.class)
    public static void written(@NonNull AbstractItem item) {
        synchronized (lock) {
            unsaved.remove(item);
        }
    }

    /** Notes that an item is being moved, by {@link hudson.model.Items#move}; until {@link #moved}, it keeps its identity. */
    @Restricted(NoExternalUse.class)
    public static void moving(@NonNull Item item, @NonNull ItemGroup<?> destination) {
        synchronized (lock) {
            awaitSaves(item); // pins after are saved once it is moved
            moving.put(item, new Move(item.getFullName(), destination, new ArrayList<>()));
        }
    }

    /**
     * Waits for saves of an item, or of items in it, on other threads: not on this one, as a save listener moving the
     * item it is told of would wait for itself (its configuration is written by then). Call with {@link #lock} held.
     */
    private static void awaitSaves(Item item) {
        Thread self = Thread.currentThread();
        while (saving.stream().anyMatch(s -> s.thread() != self && (s.item() == item || within(s.item(), item)))) {
            try {
                lock.wait();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while waiting to move " + item.getFullName(), e);
            }
        }
    }

    /**
     * Notes that an item is being renamed, by {@link AbstractItem#renameTo}, once saves of the items in it on other
     * threads are done; until {@link #renamed}, items in it pinned are saved once it is renamed. Call without the
     * item's lock or its folder's: a save waited for may need them (as a save listener pinning the item).
     */
    @Restricted(NoExternalUse.class)
    public static void renaming(@NonNull AbstractItem item) {
        synchronized (lock) {
            awaitSaves(item);
            renaming.computeIfAbsent(item, k -> new Renaming()).renames++;
        }
    }

    /** Notes that an item was renamed, or failed to be, and saves the items in it pinned meanwhile, where they are now. */
    @Restricted(NoExternalUse.class)
    public static void renamed(@NonNull AbstractItem item) {
        List<AbstractItem> pinned = new ArrayList<>();
        synchronized (lock) {
            Renaming meanwhile = renaming.get(item);
            if (meanwhile != null && --meanwhile.renames == 0) { // else saved once the other renames end
                renaming.remove(item);
                meanwhile.pinned.stream().filter(unsaved::contains).forEach(pinned::add);
            }
        }
        pinned.forEach(ItemUuids::save);
    }

    /**
     * Notes that an item was deleted, its files removed, before anyone is told: pinning it then does not save it again.
     * Call with the item's lock held.
     */
    @Restricted(NoExternalUse.class)
    public static void deleted(@NonNull AbstractItem item) {
        synchronized (lock) {
            gone.add(item);
        }
    }

    /**
     * Notes that an item was moved, or failed to be.
     *
     * @param moved the item as its new folder has it (which may be another object, which then has its identity), or
     *     null if it was not moved
     */
    @Restricted(NoExternalUse.class)
    public static void moved(@NonNull Item item, @CheckForNull Item moved) {
        Map<AbstractItem, String> given = new IdentityHashMap<>();
        List<AbstractItem> pinned = new ArrayList<>();
        synchronized (lock) {
            Move move = moving.remove(item);
            passOn(item, moved, move, given);
            if (moved != null && moved != item) {
                gone.add(item); // and so the items in it: their new folder made new objects of them
            }
            if (move != null && moved != null) { // pinned while moved, and still indexed so (not passed to a new object)
                for (AbstractItem ai : move.pinned()) {
                    String id = indexed.get(ai);
                    Entry entry = id == null ? null : items.get(id);
                    if (entry != null && entry.item() == ai && unsaved.contains(ai)) {
                        pinned.add(ai);
                    }
                }
            } // else noted as not saved, so pinning it saves it
        }
        pinned.forEach(ItemUuids::save); // where it is now
        restore(given);
    }

    /**
     * Passes the identities of a moved item, and of the items in it, to the new objects its new folder made of them.
     * Call with {@link #lock} held.
     */
    private static void passOn(Item item, @CheckForNull Item moved, @CheckForNull Move move, Map<AbstractItem, String> given) {
        if (moved == null) {
            return;
        }
        String id = indexed.get(item);
        Entry entry = id == null ? null : items.get(id);
        if (moved == item) { // kept, with its identity; the items in it may still be new objects (as its onLoad may make)
            if (move == null) {
                return;
            }
        } else if (entry == null) {
            return;
        } else if (entry.item() == item) {
            pass(item, moved, id, entry, given);
        } else if (entry.item() == moved) { // pinned meanwhile, as what replaces it (see replacing)
            indexed.remove(item);
            if (unsaved.remove(item)) {
                unsaved.add(moved);
            }
        } else {
            return;
        }
        if (moved instanceof ItemGroup) { // and the items in it, which its new folder made new objects of too
            String to = moved.getFullName() + '/';
            try (ACLContext ctx = ACL.as2(ACL.SYSTEM2)) {
                for (Map.Entry<Item, String> e : new ArrayList<>(indexed.entrySet())) {
                    Entry in = items.get(e.getValue());
                    if (in != null && in.item() != e.getKey() && within(e.getKey(), item)) {
                        indexed.remove(e.getKey()); // what replaces it was pinned meanwhile (see replacing)
                    } else if (in != null && in.item() == e.getKey() && within(in.item(), item)) {
                        // by where it is in the moved item, not the name indexed, which may be older (as when a listener
                        // to the folder's rename moves it, before the items in it are told)
                        Item now = Jenkins.get().getItemByFullName(to + pathWithin(in.item(), item));
                        if (now != null && now != in.item()) {
                            pass(in.item(), now, e.getValue(), in, given);
                        }
                    }
                }
            }
        }
    }

    /**
     * Gives new objects the pinned identities passed to them, and saves them. A new object loaded from disk has the
     * identity saved there, not one pinned but not saved yet; its lock is taken before the index lock, not within it.
     */
    private static void restore(Map<AbstractItem, String> given) {
        restore(given, true);
    }

    /** @param save whether to save them (else each is saved when it is pinned) */
    private static void restore(Map<AbstractItem, String> given, boolean save) {
        for (Map.Entry<AbstractItem, String> g : given.entrySet()) {
            AbstractItem to = g.getKey();
            String id = g.getValue();
            synchronized (to) {
                boolean restored = false;
                synchronized (lock) {
                    handing.remove(to, id);
                    Entry entry = items.get(id);
                    if (entry != null && entry.item() == to && !(to.isItemUuidPinned() && id.equals(to.getConfiguredItemUuid()))) {
                        // not pinned with another meanwhile, nor with this one (and saved)
                        to.setItemUuid(id);
                        unsaved.add(to);
                        restored = true;
                    }
                }
                if (restored && save) { // not on disk (as it was not saved, or another was saved meanwhile): a restart would lose it
                    save(to);
                }
            }
        }
    }

    /**
     * The pinned identity an unpinned item is indexed under: handed on to it (see {@link #pass} and {@link #reloaded}),
     * to be set by {@link #restore}. Call with {@link #lock} held.
     *
     * @return the identity, or null if there is none
     */
    private static String handedOn(AbstractItem item) {
        String id = indexed.get(item);
        Entry entry = id == null ? null : items.get(id);
        if (entry == null || entry.item() != item || !entry.pinned()) {
            return null;
        }
        // not one loaded with an identity of its own (as read from disk while it is loaded again), which it keeps,
        // unless the identity handed on replaces that (as an older one a move's new object loads)
        return !item.isItemUuidPinned() || id.equals(handing.get(item)) ? id : null;
    }

    /** An item's path in a folder it is in, by the names its objects have, not those indexed (which may be older). */
    private static String pathWithin(Item item, Item folder) {
        StringBuilder path = new StringBuilder(item.getName());
        for (ItemGroup<?> g = item.getParent(); g instanceof Item i && i != folder; g = i.getParent()) {
            path.insert(0, i.getName() + '/');
        }
        return path.toString();
    }

    /** Whether an item is in a folder, at any depth: not another item made at a path in it meanwhile. */
    private static boolean within(Item item, Item folder) {
        for (ItemGroup<?> g = item.getParent(); g instanceof Item i; g = i.getParent()) {
            if (i == folder) {
                return true;
            }
        }
        return false;
    }

    /**
     * Passes an item's identity to a new object of it. Call with {@link #lock} held.
     *
     * @param given where to note a pinned identity the new object does not have yet
     */
    private static void pass(Item item, Item to, String id, Entry entry, Map<AbstractItem, String> given) {
        if (!entry.pinned() && indexed.containsKey(to)) { // pinned meanwhile (see reservedFor): kept, not unpinned
            unindex(item);
            return;
        }
        unindex(item);
        index(to, id, entry.pinned());
        if (unsaved.remove(item)) {
            unsaved.add(to);
        }
        if (entry.pinned() && to instanceof AbstractItem ai && !id.equals(ai.getConfiguredItemUuid())) {
            given.put(ai, id);
            handing.put(ai, id);
        }
    }

    /**
     * Notes that an item is being loaded again, by {@link AbstractItem#load} (or, for a folder, as its configuration is
     * updated, by {@link AbstractItem#updateByXml}); until {@link #reloaded} or
     * {@link #notReloaded}, its identity and those of the items in it are kept.
     */
    @Restricted(NoExternalUse.class)
    public static void reloading(@NonNull Item item) {
        synchronized (lock) {
            reloading.merge(item, 1, Integer::sum); // by how many loads, which may overlap: kept until the last ends
        }
    }

    /** Call with {@link #lock} held. */
    private static void doneReloading(Item item) {
        reloading.computeIfPresent(item, (k, loads) -> loads == 1 ? null : loads - 1);
    }

    /** Indexes an item reloaded from disk, whose identity may have changed there. */
    @Restricted(NoExternalUse.class)
    public static void reloaded(@NonNull Item item) {
        if (!(item instanceof ItemGroup<?>)) {
            synchronized (lock) {
                doneReloading(item);
            }
        }
        claim(item);
        if (item instanceof ItemGroup<?> group) { // its items are new objects (as a folder loads them again), not told
            reconcile(item, group, true);
        }
    }

    /**
     * Indexes the items of a folder that failed to be reloaded (see {@link #notReloaded}): its {@code onLoad} may have
     * made new objects of some before it failed, which keep their identities. Nothing is saved, as the folder is only
     * partly loaded; an identity not saved with its new object is saved when the object is pinned. Call without the
     * folder's lock.
     */
    @Restricted(NoExternalUse.class)
    public static void itemsNotReloaded(@NonNull AbstractItem item) {
        if (item instanceof ItemGroup<?> group) {
            reconcile(item, group, false);
        }
    }

    /**
     * Passes the identities of a folder's items loaded again to their new objects, and indexes them.
     *
     * @param save whether to save new objects given identities they were not loaded with
     */
    private static void reconcile(Item item, ItemGroup<?> group, boolean save) {
        List<Item> all = new ArrayList<>();
        Map<AbstractItem, String> given = new IdentityHashMap<>();
        try (ACLContext ctx = ACL.as2(ACL.SYSTEM2)) {
            synchronized (lock) {
                for (Map.Entry<Item, String> e : new ArrayList<>(indexed.entrySet())) {
                    Entry in = items.get(e.getValue());
                    if (in != null && in.item() != e.getKey() && within(e.getKey(), item)) {
                        indexed.remove(e.getKey()); // what replaces it was pinned meanwhile (see reservedOnReload)
                        continue;
                    }
                    // in it by object, not by the name indexed, which may be older (as when it is loaded again
                    // while it is renamed, before its items are told)
                    if (in != null && in.item() == e.getKey() && within(in.item(), item) && !in.loaded()) {
                        unindex(in.item()); // the old objects; their identities go to the new ones loaded with them
                        Item now = Jenkins.get().getItemByFullName(in.item().getFullName());
                        if (now == null || pinnedHere(now)) { // pinned meanwhile (see reservedOnReload); not one
                            // indexed under the identity derived from its name (as by a reindex meanwhile)
                            continue;
                        }
                        boolean wasUnsaved = unsaved.remove(in.item());
                        if (e.getValue().equals(configured(now))) {
                            index(now, e.getValue(), in.pinned());
                            if (wasUnsaved) {
                                unsaved.add(now);
                            }
                        } else if (in.pinned() && now instanceof AbstractItem ai && !ai.isItemUuidPinned()) {
                            // pinned but not saved (as within a BulkChange abandoned): kept, and saved
                            index(now, e.getValue(), true);
                            given.put(ai, e.getValue());
                            handing.put(ai, e.getValue());
                        }
                    }
                }
                doneReloading(item);
            }
            Items.allItems2(ACL.SYSTEM2, group, Item.class).forEach(all::add);
        }
        restore(given, save);
        // as at startup: pinned identities first
        all.stream().filter(ItemUuids::isPinned).forEach(i -> claim(i, save));
        all.stream().filter(i -> !isPinned(i)).forEach(i -> claim(i, save));
    }

    /**
     * Whether an item's configuration has the pinned identity of another item loaded here (as configuration posted to
     * make it, copied from that item), which it is not given.
     */
    @Restricted(NoExternalUse.class)
    public static boolean isTaken(@NonNull AbstractItem item) {
        try (ACLContext ctx = ACL.as2(ACL.SYSTEM2)) {
            synchronized (lock) {
                return item.isItemUuidPinned() && heldByAnother(item.getConfiguredItemUuid(), item);
            }
        }
    }

    /** Whether an item is indexed under a pinned identity. Call with {@link #lock} held. */
    private static boolean pinnedHere(Item item) {
        String id = indexed.get(item);
        Entry entry = id == null ? null : items.get(id);
        return entry != null && entry.item() == item && entry.pinned();
    }

    /** Indexes an item, after giving it an identity of its own if it has another item's. */
    private static void claim(Item item) {
        claim(item, true);
    }

    /** @param save whether to save it if it is given an identity of its own (else it is saved when it is pinned) */
    private static void claim(Item item, boolean save) {
        synchronized (item) { // its identity is not changed meanwhile (as by configuration posted); before the index lock, as everywhere
            boolean renewed;
            try (ACLContext ctx = ACL.as2(ACL.SYSTEM2)) {
                synchronized (lock) {
                    renewed = claimLocked(item);
                }
            }
            if (renewed && save) {
                save((AbstractItem) item);
            }
        }
    }

    /**
     * Indexes an item, first giving it an identity of its own if another item has its identity. Call with the item's
     * lock held, then {@link #lock}.
     *
     * @return whether it was given one, and so must be saved
     */
    private static boolean claimLocked(Item item) {
        String id = configured(item);
        if (id == null || isGone(item)) { // not one deleted, or moved and made a new object of, as when told of a
            // rename after that
            return false;
        }
        if (item instanceof AbstractItem ai && handing.containsKey(ai) && handedOn(ai) != null) {
            // a pinned identity handed on to it, not yet set (as when a listener to a sibling's restore updates it
            // first): kept for restore, not replaced by the one its configuration has
            return false;
        }
        if (!heldByAnother(id, item)) {
            index(item, id, isPinned(item));
            return false;
        }
        if (item instanceof AbstractItem ai) {
            LOGGER.log(ai.isItemUuidPinned() ? Level.WARNING : Level.FINE, "{0} has the identity of {1}; giving it one of its own",
                    new Object[] {item.getFullName(), items.get(id).item().getFullName()});
            String own = UUID.randomUUID().toString();
            ai.setItemUuid(own);
            index(item, own, true);
            unsaved.add(item); // until it is saved, as it is next
            return true;
        }
        return false; // not taken from the item that has it
    }

    /**
     * The pinned identity of an item being moved (or in a folder being moved) that an item replaces: its new folder
     * made a new object of it, where the move puts it, before the move ends. Pinning it then gives it that identity,
     * rather than another that the move would take back. So too for an item a folder loaded again made a new object
     * of (see {@link #reservedOnReload}). Call with {@link #lock} held, as {@link ACL#SYSTEM2}.
     *
     * @return the identity, or null if the item replaces none
     */
    private static String reservedFor(AbstractItem item) {
        String reloaded = reservedOnReload(item);
        if (reloaded != null || moving.isEmpty()) {
            return reloaded;
        }
        String name = item.getFullName();
        for (Map.Entry<Item, Move> m : moving.entrySet()) {
            Item it = m.getKey();
            Move move = m.getValue();
            String to = move.to(it, move.fullName());
            String from;
            if (name.equals(to)) {
                from = move.fullName();
            } else if (name.startsWith(to + '/')) {
                from = move.fullName() + name.substring(to.length());
            } else {
                continue;
            }
            for (Map.Entry<Item, String> e : indexed.entrySet()) {
                Entry in = items.get(e.getValue());
                // by where it is as it is moved, or where it was indexed, which may be older (as when a listener to its
                // folder's rename moves it, before it is told of the rename)
                if (in != null && in.item() == e.getKey() && in.item() != item && in.pinned()
                        && (in.item().getFullName().equals(from) || in.fullName().equals(from))
                        && (in.item() == it || within(in.item(), it))) {
                    return e.getValue();
                }
            }
        }
        return null;
    }

    /**
     * The pinned identity of the item an item replaces while a folder it is in is loaded again (as one whose
     * {@code onLoad} makes new objects of its items, and pins one before they are indexed): the old object's, at the
     * same full name, no longer loaded. Call with {@link #lock} held, as {@link ACL#SYSTEM2}.
     *
     * @return the identity, or null if the item replaces none
     */
    private static String reservedOnReload(AbstractItem item) {
        if (reloading.isEmpty()) {
            return null;
        }
        for (ItemGroup<?> g = item.getParent(); g instanceof Item folder; g = folder.getParent()) {
            if (reloading.containsKey(folder)) {
                String name = item.getFullName();
                for (Map.Entry<Item, String> e : indexed.entrySet()) {
                    Entry in = items.get(e.getValue());
                    if (in != null && in.item() == e.getKey() && in.item() != item && in.pinned() && in.item().getFullName().equals(name)
                            && within(in.item(), folder) && !in.loaded()) {
                        // unless loaded with another pinned identity (as edited on disk), which it keeps, as reloaded does
                        return !item.isItemUuidPinned() || e.getValue().equals(item.getConfiguredItemUuid()) ? e.getValue() : null;
                    }
                }
            }
        }
        return null;
    }

    /**
     * The move an item is in, as the item moved or an item in a folder moved, while it is saved where it is moved from.
     * Call with {@link #lock} held.
     *
     * @return the move, or null if it is not being moved
     */
    private static Move movedWith(Item item) {
        if (moving.isEmpty()) {
            return null;
        }
        for (Object i = item; i instanceof Item it; i = it.getParent()) {
            Move move = moving.get(it);
            if (move != null) {
                return move;
            }
        }
        return null;
    }

    /**
     * The pinned identity of the new object a move made of an item (or of a folder it is in) where the move puts it,
     * pinned before the move ends, which the move then keeps. Call with {@link #lock} held, as {@link ACL#SYSTEM2}.
     *
     * @return the identity, or null if it is not being moved or the new object is not pinned
     */
    private static String pinnedWhereMoved(AbstractItem item) {
        if (moving.isEmpty()) {
            return null;
        }
        for (Object i = item; i instanceof Item it; i = it.getParent()) {
            Move move = moving.get(it);
            if (move != null) {
                String name = item.getFullName();
                if (!name.equals(move.fullName()) && !name.startsWith(move.fullName() + '/')) {
                    return null;
                }
                Item there = Jenkins.get().getItemByFullName(move.to(it, name));
                return there != null && there != item && pinnedHere(there) ? indexed.get(there) : null;
            }
        }
        return null;
    }

    /** Whether an item, or a folder it is in, is {@link #gone}. Call with {@link #lock} held. */
    private static boolean isGone(Item item) {
        if (gone.isEmpty()) {
            return false;
        }
        for (Object i = item; i instanceof Item it; i = it.getParent()) {
            if (gone.contains(it)) {
                return true;
            }
        }
        return false;
    }

    /** Whether another object is loaded where an item is (see {@link #loadedInstead}). Call with {@link #lock} held. */
    private static boolean replacedHere(Item item) {
        try (ACLContext ctx = ACL.as2(ACL.SYSTEM2)) {
            return loadedInstead(item) != null;
        }
    }

    /**
     * Whether nothing is loaded where an item is and its configuration is not on disk (as an object a running build
     * keeps once its job's directory was removed and the configuration reloaded), rather than it not being found for a
     * moment (as while it is moved or renamed). Saving it would bring it back. Call with {@link #lock} held, as
     * {@link ACL#SYSTEM2}.
     */
    private static boolean orphaned(AbstractItem item) {
        return savedLater(item) == null && Jenkins.get().getItemByFullName(item.getFullName()) == null
                && !Items.getConfigFile(item).exists();
    }

    /** The item indexed under an identity, or null. Call with {@link #lock} held. */
    private static Item holderOf(@CheckForNull String id) {
        Entry entry = id == null ? null : items.get(id);
        return entry == null ? null : entry.item();
    }

    /**
     * Starts saving an item, unless it is being moved, when it is noted as not saved and saved once the move ends,
     * where it is moved to. Call with {@link #lock} held; if it returns true, call {@link #doneSaving} after saving.
     */
    private static boolean startSaving(AbstractItem item) {
        List<AbstractItem> later = savedLater(item);
        if (later != null) {
            unsaved.add(item);
            later.add(item);
            return false;
        }
        saving.add(new Saving(item, Thread.currentThread()));
        return true;
    }

    /**
     * Where to note an item pinned while it, or a folder it is in, is moved or renamed, to be saved once that ends.
     * Call with {@link #lock} held.
     *
     * @return the list, or null if it is neither moved nor renamed
     */
    private static List<AbstractItem> savedLater(Item item) {
        Move move = movedWith(item);
        if (move != null) {
            return move.pinned();
        }
        if (!renaming.isEmpty()) {
            for (Object i = item; i instanceof Item it; i = it.getParent()) {
                Renaming later = renaming.get(it);
                if (later != null) {
                    return later.pinned;
                }
            }
        }
        return null;
    }

    private static void doneSaving(AbstractItem item) {
        synchronized (lock) {
            Thread self = Thread.currentThread();
            for (int i = saving.size() - 1; i >= 0; i--) {
                if (saving.get(i).item() == item && saving.get(i).thread() == self) {
                    saving.remove(i);
                    break;
                }
            }
            lock.notifyAll();
        }
    }

    /**
     * Another item loaded here where an item is, which then is no longer loaded here (as an object a running build
     * keeps once its job, or its folder, is loaded again, or one deleted and made again), rather than one not found
     * for a moment (as while it is moved or renamed). Call with {@link #lock} held, as {@link ACL#SYSTEM2}.
     *
     * @return the other item, or null if there is none
     */
    private static Item loadedInstead(Item item) {
        if (movedWith(item) != null) {
            return null;
        }
        Item now = Jenkins.get().getItemByFullName(item.getFullName());
        return now == item ? null : now;
    }

    /**
     * Indexes an item that failed to be reloaded under the identity it had, without giving it another or saving it,
     * as it may be only partly loaded. Call with the item's lock held; for a folder, then {@link #itemsNotReloaded}
     * without it, until which the identities of the items in it are kept.
     */
    @Restricted(NoExternalUse.class)
    public static void notReloaded(@NonNull AbstractItem item) {
        try (ACLContext ctx = ACL.as2(ACL.SYSTEM2)) {
            synchronized (lock) {
                if (!(item instanceof ItemGroup<?>)) { // else once its items are indexed, by itemsNotReloaded
                    doneReloading(item);
                }
                String id = item.getConfiguredItemUuid();
                if (!heldByAnother(id, item)) {
                    index(item, id, item.isItemUuidPinned());
                }
            }
        }
    }

    /**
     * Notes that an item's pinned identity is not saved with it (as reloaded from configuration without one), so that
     * {@link #pin} saves it. Call with the item's lock held.
     */
    @Restricted(NoExternalUse.class)
    public static void notSaved(@NonNull AbstractItem item) {
        synchronized (lock) {
            unsaved.add(item);
        }
    }

    /**
     * Whether another item loaded here has this identity: whoever made the change, and whatever they may see, the
     * identity of an item hidden from them is not theirs. Call with {@link #lock} held, as {@link ACL#SYSTEM2}.
     */
    private static boolean heldByAnother(String id, Item item) {
        Entry entry = items.get(id);
        if (entry == null || entry.item() == item || !entry.holds(id)) {
            return false;
        }
        return !entry.replaced();
    }

    /**
     * Indexes an item under this identity, checked to be its own, and no longer under any other.
     * Call with {@link #lock} held.
     *
     * @param pinned whether the identity is pinned, and so stays the item's until it is indexed under another
     */
    private static void index(Item item, String id, boolean pinned) {
        String old = indexed.put(item, id);
        if (old != null && !old.equals(id)) {
            release(old, item);
        }
        items.put(id, new Entry(item, pinned, item.getFullName()));
        if (item instanceof AbstractItem ai) {
            ai.publishItemUuid(pinned ? id : null); // checked: what Item.getItemUuid answers with from now
        }
    }

    /** The identity an item's configuration has, before it is checked. */
    private static String configured(Item item) {
        return item instanceof AbstractItem ai ? ai.getConfiguredItemUuid() : item.getItemUuid();
    }

    /** No longer indexes an item. Call with {@link #lock} held. */
    private static void unindex(Item item) {
        String old = indexed.remove(item);
        if (old != null) {
            release(old, item);
        }
    }

    private static void release(String id, Item item) {
        items.computeIfPresent(id, (k, entry) -> entry.item() == item ? null : entry);
    }

    private static void save(AbstractItem item) {
        synchronized (item) { // so what is noted is what was saved, not an identity given it meanwhile
            synchronized (lock) {
                if (isGone(item) || replacedHere(item)) {
                    return; // deleted meanwhile (as by a listener to an earlier save), not brought back, or loaded
                    // again, not saved over the object loaded instead (which its identity is passed to)
                }
                if (!startSaving(item)) {
                    return; // once moved
                }
            }
            try {
                item.save();
                doneSaving(item);
                saved(item);
            } catch (IOException | RuntimeException | Error e) {
                doneSaving(item); // so that renames and moves do not wait for it
                synchronized (lock) {
                    unsaved.add(item); // pinning it saves it
                }
                if (e instanceof Error error) {
                    throw error;
                }
                LOGGER.log(Level.WARNING, "Could not save the new identity of " + item.getFullName(), e);
            }
        }
    }

    /** Notes that an item was saved, unless within a {@link BulkChange}, which may be abandoned. */
    private static void saved(AbstractItem item) {
        synchronized (lock) {
            if (BulkChange.contains(item)) {
                unsaved.add(item);
            } else {
                unsaved.remove(item);
            }
        }
    }

    private static boolean isPinned(Item item) {
        return !(item instanceof AbstractItem ai) || ai.isItemUuidPinned();
    }

    /** Keeps the index, and gives an item that has another's identity (as from posted configuration) one of its own. */
    @Restricted(NoExternalUse.class)
    @Extension
    public static final class Listener extends ItemListener {
        @Override
        public void onLoaded() {
            reindex();
        }

        @Override
        public void onCreated(Item item) {
            claim(item);
        }

        @Override
        public void onUpdated(Item item) {
            claim(item); // as for configuration posted with another item's identity
        }

        @Override
        public void onLocationChanged(Item item, String oldFullName, String newFullName) {
            claim(item); // under its new derived identity if it is not pinned
        }

        @Override
        public void onDeleted(Item item) {
            synchronized (lock) {
                String prefix = item.getFullName() + '/';
                gone.add(item); // and so the items in it
                try (ACLContext ctx = ACL.as2(ACL.SYSTEM2)) {
                    unindex(item);
                    if (item instanceof ItemGroup) { // and the items in it, which are not told
                        for (Item i : new ArrayList<>(indexed.keySet())) {
                            if (i.getFullName().startsWith(prefix) && Jenkins.get().getItemByFullName(i.getFullName()) != i) {
                                unindex(i);
                            }
                        }
                    }
                }
            }
        }
    }
}
