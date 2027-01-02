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

import static org.awaitility.Awaitility.await;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.BulkChange;
import hudson.XmlFile;
import hudson.model.AbstractItem;
import hudson.model.FreeStyleProject;
import hudson.model.Item;
import hudson.model.ItemGroup;
import hudson.model.Items;
import hudson.model.JobProperty;
import hudson.model.JobPropertyDescriptor;
import hudson.model.Saveable;
import hudson.model.TopLevelItem;
import hudson.model.TopLevelItemDescriptor;
import hudson.model.User;
import hudson.model.listeners.ItemListener;
import hudson.model.listeners.SaveableListener;
import hudson.security.ACL;
import hudson.security.ACLContext;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.lang.management.LockInfo;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import jenkins.util.xml.XMLUtils;
import org.apache.commons.io.FileUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.MockFolder;
import org.jvnet.hudson.test.TestExtension;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/** An item's identity: derived from its name until pinned, then kept through renames, updates and restarts. */
@WithJenkins
class ItemUuidTest {

    private static final String POSTED = "<?xml version='1.1' encoding='UTF-8'?>\n<project>\n  <description/>\n  <!-- kept -->\n</project>";

    private JenkinsRule r;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        r = rule;
        Saves.items.clear();
    }

    @AfterEach
    void tearDown() {
        ItemUuids.PIN_NEW_ITEMS = false;
    }

    private static String config(Item item) throws Exception {
        return Items.getConfigFile(item).asString();
    }

    private static String derived(String fullName) {
        return UUID.nameUUIDFromBytes(("jenkins-item:" + fullName).getBytes(StandardCharsets.UTF_8)).toString();
    }

    @Test
    void unpinnedItemsSaveNothingNewAndDeriveTheirIdentityFromTheirName() throws Exception {
        assertFalse(ItemUuids.pinsNewItems());
        MockFolder f = r.createFolder("f");
        FreeStyleProject p = f.createProject(FreeStyleProject.class, "p");
        assertEquals(derived("f/p"), p.getItemUuid());
        assertEquals(derived("f"), f.getItemUuid());
        assertSame(p, ItemUuids.get(p.getItemUuid()));
        p.setDescription("saved");
        p.updateByXml(new StreamSource(new ByteArrayInputStream("<project><description>posted</description></project>".getBytes(StandardCharsets.UTF_8))));
        assertThat(config(p), not(containsString("itemUuid")));
        assertThat(config(f), not(containsString("itemUuid")));

        String before = p.getItemUuid();
        p.renameTo("q");
        assertEquals(derived("f/q"), p.getItemUuid(), "not kept through a rename until pinned");
        assertNull(ItemUuids.get(before));
        assertSame(p, ItemUuids.get(p.getItemUuid()));
        MockFolder g = r.createFolder("g");
        Items.move(f, g); // and the items in a folder moved
        assertEquals(derived("g/f/q"), p.getItemUuid());
        assertNull(ItemUuids.get(derived("f/q")));
        assertSame(p, ItemUuids.get(derived("g/f/q")));
        assertThat(config(p), not(containsString("itemUuid")));
        assertThat(config(f), not(containsString("itemUuid")));
    }

    @Test
    void unpinnedCreationFromXmlAndCopiesWriteWhatTheyDidBefore() throws Exception {
        TopLevelItem created = r.jenkins.createProjectFromXML("saved-posted", new ByteArrayInputStream(POSTED.getBytes(StandardCharsets.UTF_8)));
        ByteArrayOutputStream expected = new ByteArrayOutputStream();
        XMLUtils.safeTransform(new StreamSource(new ByteArrayInputStream(POSTED.getBytes(StandardCharsets.UTF_8))), new StreamResult(expected));
        assertArrayEquals(expected.toByteArray(), Files.readAllBytes(Items.getConfigFile(created).getFile().toPath()));

        FreeStyleProject src = r.createFreeStyleProject("src");
        src.setDescription("source");
        Saves.items.clear();
        TopLevelItem copy = r.jenkins.copy((TopLevelItem) src, "saved-copy");
        // saved when made (before the configuration is copied), then by DisplayNameListener: as without identities
        assertEquals(List.of("saved-copy", "saved-copy"), Saves.items);
        assertThat(config(copy), not(containsString("itemUuid")));
        assertThat(config(copy), containsString("<description>source</description>"));
        assertEquals(derived("saved-copy"), copy.getItemUuid());
    }

    @Test
    void pinningGivesAnIdentityOfItsOwnKeptThroughRenamesMovesAndRestarts() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("a");
        Saves.items.clear();
        String id = ItemUuids.pin(p);
        assertNotEquals(derived("a"), id, "not the one derived from its name, which a later item of that name would have");
        assertEquals(id, p.getItemUuid());
        assertEquals(id, ItemUuids.pin(p));
        assertEquals(List.of("a"), Saves.items, "saved once");
        assertThat(config(p), containsString("<itemUuid>" + id + "</itemUuid>"));

        p.renameTo("b");
        MockFolder dest = r.createFolder("dest");
        Items.move(p, dest);
        assertEquals(id, p.getItemUuid());
        assertSame(p, ItemUuids.get(id));
        p.updateByXml(new StreamSource(new ByteArrayInputStream("<project><description>posted</description></project>".getBytes(StandardCharsets.UTF_8))));
        assertEquals(id, p.getItemUuid(), "kept through configuration posted without it");
        r.jenkins.reload();
        Item reloaded = r.jenkins.getItemByFullName("dest/b");
        assertEquals(id, reloaded.getItemUuid(), "kept in its configuration");
        assertSame(reloaded, ItemUuids.get(id));
    }

    @Test
    void anotherItemMadeWithThePinnedItemsOldNameGetsAnIdentityOfItsOwn() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("a");
        String id = ItemUuids.pin(p);
        p.renameTo("b");
        FreeStyleProject again = r.createFreeStyleProject("a");
        assertNotEquals(id, again.getItemUuid());
        assertSame(p, ItemUuids.get(id));
        assertSame(again, ItemUuids.get(again.getItemUuid()));
        r.jenkins.reload();
        assertNotEquals(r.jenkins.getItemByFullName("a").getItemUuid(), r.jenkins.getItemByFullName("b").getItemUuid());
    }

    @Test
    void copiesOfAPinnedItemDoNotTakeItsIdentity() throws Exception {
        FreeStyleProject src = r.createFreeStyleProject("src");
        String id = ItemUuids.pin(src);
        TopLevelItem copy = r.jenkins.copy((TopLevelItem) src, "copy");
        assertEquals(derived("copy"), copy.getItemUuid());
        assertThat(config(copy), not(containsString("itemUuid")));
        assertSame(src, ItemUuids.get(id));
    }

    @Test
    void newItemsArePinnedWhenAsked() throws Exception {
        ItemUuids.PIN_NEW_ITEMS = true;
        FreeStyleProject p = r.createFreeStyleProject("before");
        String id = p.getItemUuid();
        assertNotNull(UUID.fromString(id));
        assertNotEquals(derived("before"), id);
        assertTrue(p.isItemUuidPinned());
        assertThat(config(p), containsString("<itemUuid>" + id + "</itemUuid>"));
        p.renameTo("after");
        assertEquals(id, p.getItemUuid());
        assertSame(p, ItemUuids.get(id));
        p.updateByXml(new StreamSource(new ByteArrayInputStream("<project><description>posted</description></project>".getBytes(StandardCharsets.UTF_8))));
        assertEquals("posted", p.getDescription());
        assertEquals(id, p.getItemUuid());
        r.jenkins.reload();
        assertEquals(id, r.jenkins.getItemByFullName("after").getItemUuid(), "kept in its configuration");
    }

    @Test
    void pinnedCopiesAndImportsGetTheirOwn() throws Exception {
        ItemUuids.PIN_NEW_ITEMS = true;
        FreeStyleProject src = r.createFreeStyleProject("src");
        TopLevelItem copy = r.jenkins.copy((TopLevelItem) src, "copy");
        assertNotEquals(src.getItemUuid(), copy.getItemUuid());
        assertThat(config(copy), containsString("<itemUuid>" + copy.getItemUuid() + "</itemUuid>"));
        assertThat(config(copy), not(containsString(src.getItemUuid())));
        // the source's configuration posted as a new job
        TopLevelItem imported = r.jenkins.createProjectFromXML("imported", new ByteArrayInputStream(config(src).getBytes(StandardCharsets.UTF_8)));
        assertNotEquals(src.getItemUuid(), imported.getItemUuid());
        assertSame(src, ItemUuids.get(src.getItemUuid()));
        assertSame(imported, ItemUuids.get(imported.getItemUuid()));
        // nor keeps an identity not known here: another instance may have been given the same configuration
        String unknown = UUID.randomUUID().toString();
        TopLevelItem posted = r.jenkins.createProjectFromXML("posted",
                new ByteArrayInputStream(("<project><itemUuid>" + unknown + "</itemUuid></project>").getBytes(StandardCharsets.UTF_8)));
        assertNotEquals(unknown, posted.getItemUuid());
        assertThat(config(posted), not(containsString(unknown)));
        assertSame(posted, ItemUuids.get(posted.getItemUuid()));
    }

    @Test
    void aPinnedItemCreatedFromXmlOrCopiedIsSavedWithAnIdentityOfItsOwn() throws Exception {
        ItemUuids.PIN_NEW_ITEMS = true;
        FreeStyleProject src = r.createFreeStyleProject("src");
        String posted = POSTED.replace("<project>\n", "<project>\n  <itemUuid>" + src.getItemUuid() + "</itemUuid>\n");
        Saves.items.clear();
        TopLevelItem created = r.jenkins.createProjectFromXML("saved-posted", new ByteArrayInputStream(posted.getBytes(StandardCharsets.UTF_8)));
        TopLevelItem copy = r.jenkins.copy((TopLevelItem) src, "saved-copy");
        // once more than unpinned items, with the new identity: the posted one then; a copy when made, then, and by
        // DisplayNameListener
        assertEquals(List.of("saved-posted", "saved-copy", "saved-copy", "saved-copy"), Saves.items);
        String stored = config(created);
        assertThat(stored, containsString("<itemUuid>" + created.getItemUuid() + "</itemUuid>"));
        assertThat(stored, not(containsString(src.getItemUuid())));
        assertThat(config(copy), containsString("<itemUuid>" + copy.getItemUuid() + "</itemUuid>"));
        assertThat(config(copy), not(containsString(src.getItemUuid())));
        r.jenkins.reload();
        assertEquals(created.getItemUuid(), r.jenkins.getItemByFullName("saved-posted").getItemUuid());
        assertEquals(copy.getItemUuid(), r.jenkins.getItemByFullName("saved-copy").getItemUuid());
    }

    @TestExtension
    public static final class Saves extends SaveableListener {
        static final List<String> items = new CopyOnWriteArrayList<>();

        @Override
        public void onChange(Saveable o, XmlFile file) {
            if (o instanceof Item i && !i.getName().equals("src")) {
                items.add(i.getName());
            }
        }
    }

    @Test
    void theIdentityOfAnItemItsCreatorCannotSeeIsNotTaken() throws Exception {
        FreeStyleProject secret = r.createFreeStyleProject("secret");
        String id = ItemUuids.pin(secret);
        r.jenkins.setSecurityRealm(r.createDummySecurityRealm());
        r.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.CREATE).everywhere().to("alice")
                .grant(Item.READ, Item.CONFIGURE).onPaths("mine").to("alice"));
        byte[] xml = ("<project><itemUuid>" + id + "</itemUuid></project>").getBytes(StandardCharsets.UTF_8);
        FreeStyleProject mine;
        try (ACLContext ctx = ACL.as2(User.getById("alice", true).impersonate2())) {
            mine = (FreeStyleProject) r.jenkins.createProjectFromXML("mine", new ByteArrayInputStream(xml));
            assertNull(ItemUuids.get(id), "not visible to alice");
        }
        assertNotEquals(id, mine.getItemUuid(), "one of its own");
        assertSame(secret, ItemUuids.get(id));
        // nor by posting it as the configuration of a job of theirs
        try (ACLContext ctx = ACL.as2(User.getById("alice", true).impersonate2())) {
            mine.updateByXml(new StreamSource(new ByteArrayInputStream(xml)));
        }
        assertNotEquals(id, mine.getItemUuid());
        assertSame(secret, ItemUuids.get(id));
        assertSame(mine, ItemUuids.get(mine.getItemUuid()));
    }

    @Test
    void aDeletedItemIsNotFound() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("p");
        String id = ItemUuids.pin(p);
        p.delete();
        assertNull(ItemUuids.get(id));
    }

    @Test
    void anItemThatMayBeDiscoveredButNotReadIsNotFound() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("p");
        String id = ItemUuids.pin(p);
        r.jenkins.setSecurityRealm(r.createDummySecurityRealm());
        r.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.DISCOVER).everywhere().to("bob"));
        try (ACLContext ctx = ACL.as2(User.getById("bob", true).impersonate2())) {
            assertNull(ItemUuids.get(id));
        }
        assertSame(p, ItemUuids.get(id));
    }

    @Test
    void anItemPinnedWhenMadeWithThePinnedItemsOldNameGetsAnIdentityOfItsOwn() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("a");
        String id = ItemUuids.pin(p);
        p.renameTo("b");
        PinsWhenCreated.enabled = true;
        FreeStyleProject again;
        try {
            again = r.createFreeStyleProject("a"); // pinned by another listener, before or after the index sees it
        } finally {
            PinsWhenCreated.enabled = false;
        }
        assertTrue(again.isItemUuidPinned());
        assertNotEquals(id, again.getItemUuid());
        assertSame(p, ItemUuids.get(id));
        assertSame(again, ItemUuids.get(again.getItemUuid()));
    }

    @TestExtension("anItemPinnedWhenMadeWithThePinnedItemsOldNameGetsAnIdentityOfItsOwn")
    public static final class PinsWhenCreated extends ItemListener {
        static volatile boolean enabled;

        @Override
        public void onCreated(Item item) {
            if (enabled) {
                try {
                    ItemUuids.pin(item);
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            }
        }
    }

    @Test
    void anItemMadeWithTheOldNameWhileARenameIsAnnouncedDoesNotTakeTheIdentity() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("a");
        String id = ItemUuids.pin(p);
        CreatesOnRename.enabled = true;
        try {
            p.renameTo("b"); // "a" made again after the rename, before or after the index is told of it
        } finally {
            CreatesOnRename.enabled = false;
        }
        Item again = r.jenkins.getItem("a");
        assertNotNull(again);
        assertEquals(id, p.getItemUuid(), "the pinned item keeps its identity");
        assertNotEquals(id, again.getItemUuid());
        assertSame(p, ItemUuids.get(id));
        assertSame(again, ItemUuids.get(again.getItemUuid()));
    }

    @TestExtension("anItemMadeWithTheOldNameWhileARenameIsAnnouncedDoesNotTakeTheIdentity")
    public static final class CreatesOnRename extends ItemListener {
        static volatile boolean enabled;

        @Override
        public void onLocationChanged(Item item, String oldFullName, String newFullName) {
            if (enabled) {
                enabled = false;
                try {
                    Jenkins.get().createProject(FreeStyleProject.class, oldFullName);
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            }
        }
    }

    @Test
    void aRenameChangingOnlyTheCaseKeepsTheIdentity() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("a");
        String id = ItemUuids.pin(p);
        p.renameTo("A");
        assertEquals(id, p.getItemUuid());
        assertSame(p, ItemUuids.get(id));
    }

    @Test
    void reloadsIndexWhatChangedOnDisk() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("p");
        String id = ItemUuids.pin(p);
        String changed = UUID.randomUUID().toString();
        Path config = Items.getConfigFile(p).getFile().toPath();
        Files.writeString(config, Files.readString(config).replace(id, changed));
        p.doReload();
        assertEquals(changed, p.getItemUuid());
        assertSame(p, ItemUuids.get(changed));
        assertNull(ItemUuids.get(id));

        // a job added on disk, and a whole reload
        String added = UUID.randomUUID().toString();
        Path dir = r.jenkins.getRootDir().toPath().resolve("jobs/added");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("config.xml"), "<project><itemUuid>" + added + "</itemUuid></project>");
        r.jenkins.reload();
        Item loaded = ItemUuids.get(added);
        assertNotNull(loaded);
        assertSame(r.jenkins.getItem("added"), loaded);
        assertSame(r.jenkins.getItem("p"), ItemUuids.get(changed));
    }

    @Test
    void ofTwoItemsLoadedWithTheSameIdentityOneGetsItsOwn() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("a");
        String id = ItemUuids.pin(p);
        // its directory copied while Jenkins is down, then loaded
        FileUtils.copyDirectory(p.getRootDir(), r.jenkins.getRootDir().toPath().resolve("jobs/c").toFile());
        r.jenkins.reload();
        Item a = r.jenkins.getItem("a");
        Item c = r.jenkins.getItem("c");
        assertEquals(id, a.getItemUuid(), "the first keeps it");
        assertNotEquals(id, c.getItemUuid());
        assertSame(a, ItemUuids.get(id));
        assertSame(c, ItemUuids.get(c.getItemUuid()));
        assertThat(config(c), containsString("<itemUuid>" + c.getItemUuid() + "</itemUuid>"));
    }

    @Test
    void twoItemsPostedTheSameNewIdentityAtOnceDoNotBothKeepIt() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("p");
        FreeStyleProject q = r.createFreeStyleProject("q");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 20; i++) {
                byte[] xml = ("<project><itemUuid>" + UUID.randomUUID() + "</itemUuid></project>").getBytes(StandardCharsets.UTF_8);
                CyclicBarrier together = new CyclicBarrier(2);
                List<Future<?>> posts = new ArrayList<>();
                for (FreeStyleProject j : List.of(p, q)) {
                    posts.add(pool.submit(() -> {
                        together.await();
                        j.updateByXml(new StreamSource(new ByteArrayInputStream(xml)));
                        return null;
                    }));
                }
                for (Future<?> f : posts) {
                    f.get();
                }
                assertNotEquals(p.getItemUuid(), q.getItemUuid());
                assertSame(p, ItemUuids.get(p.getItemUuid()));
                assertSame(q, ItemUuids.get(q.getItemUuid()));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void pinningAnItemWithTheIdentityOfAnItemItsPinnerCannotSeeGivesItItsOwn() throws Exception {
        FreeStyleProject hidden = r.createFreeStyleProject("hidden");
        String id = ItemUuids.pin(hidden);
        FreeStyleProject mine = r.createFreeStyleProject("mine");
        mine.setItemUuid(id); // as configuration posted with it, before the index has checked it
        r.jenkins.setSecurityRealm(r.createDummySecurityRealm());
        r.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ, Item.DISCOVER).everywhere().to("alice")
                .grant(Item.READ, Item.CONFIGURE).onPaths("mine").to("alice"));
        String pinned;
        try (ACLContext ctx = ACL.as2(User.getById("alice", true).impersonate2())) {
            pinned = ItemUuids.pin(mine); // alice may discover "hidden", not read it
        }
        assertNotEquals(id, pinned);
        assertEquals(pinned, mine.getItemUuid());
        assertThat(config(mine), containsString("<itemUuid>" + pinned + "</itemUuid>"));
        assertSame(hidden, ItemUuids.get(id));
        assertSame(mine, ItemUuids.get(pinned));
    }

    @Test
    void anIdentityThatIsNotAUuidIsNotKept() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("p");
        String id = ItemUuids.pin(p);
        String other = ItemUuids.pin(r.createFreeStyleProject("other"));
        FreeStyleProject unpinned = r.createFreeStyleProject("unpinned");
        for (String posted : List.of(other + "/builds", "../" + other, "not-a-uuid", "")) {
            byte[] xml = ("<project><itemUuid>" + posted + "</itemUuid></project>").getBytes(StandardCharsets.UTF_8);
            p.updateByXml(new StreamSource(new ByteArrayInputStream(xml)));
            assertEquals(id, p.getItemUuid(), posted);
            assertThat(config(p), containsString("<itemUuid>" + id + "</itemUuid>"));
            unpinned.updateByXml(new StreamSource(new ByteArrayInputStream(xml)));
            assertFalse(unpinned.isItemUuidPinned(), posted);
            assertEquals(derived("unpinned"), unpinned.getItemUuid());
        }
        assertSame(p, ItemUuids.get(id));

        // one in another form is kept in the usual one
        String upper = UUID.randomUUID().toString().toUpperCase(Locale.ROOT);
        p.updateByXml(new StreamSource(new ByteArrayInputStream(("<project><itemUuid>" + upper + "</itemUuid></project>").getBytes(StandardCharsets.UTF_8))));
        assertEquals(upper.toLowerCase(Locale.ROOT), p.getItemUuid());
        assertSame(p, ItemUuids.get(upper.toLowerCase(Locale.ROOT)));

        // nor is one on disk
        Path dir = r.jenkins.getRootDir().toPath().resolve("jobs/added");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("config.xml"), "<project><itemUuid>" + other + "/builds</itemUuid></project>");
        r.jenkins.reload();
        FreeStyleProject added = (FreeStyleProject) r.jenkins.getItem("added");
        assertNotNull(added, "loaded all the same");
        assertFalse(added.isItemUuidPinned());
        assertEquals(derived("added"), added.getItemUuid());
        assertThrows(IllegalArgumentException.class, () -> added.setItemUuid(other + "/builds"));
    }

    @Test
    void anItemDeletedAndMadeAgainIsPinnedWithANewIdentity() throws Exception {
        String first = ItemUuids.pin(r.createFreeStyleProject("a"));
        r.jenkins.getItem("a").delete();
        String second = ItemUuids.pin(r.createFreeStyleProject("a"));
        assertNotEquals(first, second);
        assertNull(ItemUuids.get(first));
    }

    @Test
    void aPinMadeWhileConfigurationIsPostedIsKept() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 30; i++) {
                FreeStyleProject p = r.createFreeStyleProject("p" + i);
                CyclicBarrier together = new CyclicBarrier(2);
                Future<String> pin = pool.submit(() -> {
                    together.await();
                    return ItemUuids.pin(p);
                });
                Future<?> post = pool.submit(() -> {
                    together.await();
                    p.updateByXml(new StreamSource(new ByteArrayInputStream("<project><description>posted</description></project>".getBytes(StandardCharsets.UTF_8))));
                    return null;
                });
                post.get();
                String id = pin.get();
                assertTrue(p.isItemUuidPinned());
                assertEquals(id, p.getItemUuid());
                assertThat(config(p), containsString("<itemUuid>" + id + "</itemUuid>"));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aPinMadeWhileUpdatedConfigurationIsWrittenIsKept() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("p");
        p.addProperty(new WritesSlowly());
        String posted = config(p);
        FutureTask<Void> update = new FutureTask<>(() -> {
            p.updateByXml(new StreamSource(new StringReader(posted)));
            return null;
        });
        Thread updater = new Thread(update, "updater");
        WritesSlowly.writer = updater;
        updater.start();
        assertTrue(WritesSlowly.writing.await(30, TimeUnit.SECONDS), "its configuration is being written, without an identity");
        FutureTask<String> pin = new FutureTask<>(() -> ItemUuids.pin(p));
        Thread pinner = new Thread(pin, "pinner");
        pinner.start();
        await().until(() -> pin.isDone() || waitsFor(pinner, p)); // pinned and saved meanwhile, or waiting to be
        WritesSlowly.written.countDown();
        update.get(30, TimeUnit.SECONDS);
        String id = pin.get(30, TimeUnit.SECONDS);
        assertEquals(id, p.getItemUuid());
        assertThat(config(p), containsString("<itemUuid>" + id + "</itemUuid>"));
    }

    private static boolean waitsFor(Thread thread, Object monitor) {
        LockInfo lock = ManagementFactory.getThreadMXBean().getThreadInfo(thread.threadId()).getLockInfo();
        return thread.getState() == Thread.State.BLOCKED && lock != null && lock.getIdentityHashCode() == System.identityHashCode(monitor);
    }

    /** Holds up writing the configuration of the job it is in, by one thread. */
    public static final class WritesSlowly extends JobProperty<FreeStyleProject> {
        static volatile Thread writer;
        static final CountDownLatch writing = new CountDownLatch(1);
        static final CountDownLatch written = new CountDownLatch(1);

        private Object writeReplace() throws InterruptedException {
            if (Thread.currentThread() == writer) {
                writing.countDown();
                if (!written.await(30, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("not let go");
                }
            }
            return this;
        }

        @TestExtension("aPinMadeWhileUpdatedConfigurationIsWrittenIsKept")
        public static final class DescriptorImpl extends JobPropertyDescriptor {}
    }

    @Test
    void anItemUpdatedFromTwoPlacesAtOnceDoesNotTakeAnotherItemsIdentity() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("p");
        FreeStyleProject q = r.createFreeStyleProject("q");
        String taken = ItemUuids.pin(q);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 30; i++) {
                CyclicBarrier together = new CyclicBarrier(2);
                List<Future<?>> posts = new ArrayList<>();
                for (String id : List.of(taken, UUID.randomUUID().toString())) {
                    byte[] xml = ("<project><itemUuid>" + id + "</itemUuid></project>").getBytes(StandardCharsets.UTF_8);
                    posts.add(pool.submit(() -> {
                        together.await();
                        p.updateByXml(new StreamSource(new ByteArrayInputStream(xml)));
                        return null;
                    }));
                }
                for (Future<?> f : posts) {
                    f.get();
                }
                assertNotEquals(taken, p.getItemUuid());
                assertEquals(taken, q.getItemUuid());
                assertSame(q, ItemUuids.get(taken));
                assertSame(p, ItemUuids.get(p.getItemUuid()));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void theItemsInADeletedFolderAreNotFound() throws Exception {
        MockFolder f = r.createFolder("f");
        String folder = ItemUuids.pin(f);
        String job = ItemUuids.pin(f.createProject(FreeStyleProject.class, "p"));
        String other = ItemUuids.pin(r.createFreeStyleProject("p"));
        f.delete();
        assertNull(ItemUuids.get(folder));
        assertNull(ItemUuids.get(job));
        assertSame(r.jenkins.getItem("p"), ItemUuids.get(other));
    }

    @Test
    void aPinnedIdentityStaysItsItemsWhileConfigurationIsReadIntoIt() throws Exception {
        FreeStyleProject a = r.createFreeStyleProject("a");
        String id = ItemUuids.pin(a);
        FreeStyleProject b = r.createFreeStyleProject("b");
        byte[] xml = ("<project><itemUuid>" + id + "</itemUuid></project>").getBytes(StandardCharsets.UTF_8);
        synchronized (a) { // as updateByXml, which clears it for a moment when the configuration posted has none
            a.setItemUuid(null);
            try {
                assertSame(a, ItemUuids.get(id));
                b.updateByXml(new StreamSource(new ByteArrayInputStream(xml)));
            } finally {
                a.setItemUuid(id);
            }
        }
        assertNotEquals(id, b.getItemUuid());
        assertSame(a, ItemUuids.get(id));
        assertSame(b, ItemUuids.get(b.getItemUuid()));
    }

    @Test
    void anIdentityGivenButNotSavedIsSavedWhenPinned() throws Exception {
        String taken = ItemUuids.pin(r.createFreeStyleProject("q"));
        FreeStyleProject p = r.createFreeStyleProject("p");
        p.addProperty(new FailsToWrite());
        Path config = Items.getConfigFile(p).getFile().toPath();
        Files.writeString(config, Files.readString(config).replaceFirst("<project>", "<project>\n  <itemUuid>" + taken + "</itemUuid>"));
        FailsToWrite.writes = 0; // nor the identity it is given when reloaded
        try {
            p.doReload();
        } finally {
            FailsToWrite.writes = -1;
        }
        String given = p.getItemUuid();
        assertNotEquals(taken, given);
        assertThat(config(p), not(containsString(given)));
        assertEquals(given, ItemUuids.pin(p));
        assertThat(config(p), containsString("<itemUuid>" + given + "</itemUuid>"));
    }

    @Test
    void anotherItemsIdentityPostedIsNeitherSavedNorAnnounced() throws Exception {
        String taken = ItemUuids.pin(r.createFreeStyleProject("q"));
        FreeStyleProject p = r.createFreeStyleProject("p");
        String had = ItemUuids.pin(p);
        SeesIdentities.seen.clear();
        p.updateByXml(new StreamSource(new ByteArrayInputStream(("<project><itemUuid>" + taken + "</itemUuid></project>").getBytes(StandardCharsets.UTF_8))));
        assertEquals(had, p.getItemUuid(), "keeps its own");
        assertEquals(List.of(had), SeesIdentities.seen, "told of it with its own");
        assertThat(config(p), containsString("<itemUuid>" + had + "</itemUuid>"));
        assertSame(q(), ItemUuids.get(taken));
        assertSame(p, ItemUuids.get(had));
    }

    private Item q() {
        return r.jenkins.getItem("q");
    }

    @TestExtension({"anotherItemsIdentityPostedIsNeitherSavedNorAnnounced", "theIdentityAPinnedCopyIsSavedWithIsTheOneItAnswersWith"})
    public static final class SeesIdentities extends SaveableListener {
        static final List<String> seen = new CopyOnWriteArrayList<>();

        @Override
        public void onChange(Saveable o, XmlFile file) {
            if (o instanceof Item i && i.getName().equals("p")) {
                seen.add(i.getItemUuid());
            }
        }
    }

    /** Fails to write the configuration of the job it is in, once it may not be written again. */
    public static final class FailsToWrite extends JobProperty<FreeStyleProject> {
        /** How many more writes may be made; any number if negative. */
        static volatile int writes = -1;

        private Object writeReplace() {
            int left = writes;
            if (left == 0) {
                throw new IllegalStateException("cannot be written");
            }
            if (left > 0) {
                writes = left - 1;
            }
            return this;
        }

        @TestExtension
        public static final class DescriptorImpl extends JobPropertyDescriptor {}
    }

    @Test
    void aPinnedIdentityStaysItsItemsWhileItIsRenamed() throws Exception {
        FreeStyleProject a = r.createFreeStyleProject("a");
        String id = ItemUuids.pin(a);
        FreeStyleProject b = r.createFreeStyleProject("b");
        Field name = AbstractItem.class.getDeclaredField("name");
        name.setAccessible(true);
        name.set(a, "renamed"); // as renameTo does, before its parent knows it by its new name
        try {
            assertSame(a, ItemUuids.get(id));
            b.updateByXml(new StreamSource(new ByteArrayInputStream(("<project><itemUuid>" + id + "</itemUuid></project>").getBytes(StandardCharsets.UTF_8))));
        } finally {
            name.set(a, "a");
        }
        assertNotEquals(id, b.getItemUuid());
        assertSame(a, ItemUuids.get(id));
        assertSame(b, ItemUuids.get(b.getItemUuid()));
    }

    @Test
    void anIdentityPostedButNotWrittenIsSavedWhenPinned() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("p");
        p.addProperty(new FailsToWrite());
        String fresh = UUID.randomUUID().toString();
        String posted = config(p).replaceFirst("<project>", "<project>\n  <itemUuid>" + fresh + "</itemUuid>");
        FailsToWrite.writes = 0;
        try {
            assertThrows(IOException.class, () -> p.updateByXml(new StreamSource(new StringReader(posted))));
        } finally {
            FailsToWrite.writes = -1;
        }
        assertEquals(fresh, p.getItemUuid(), "in memory, as the rest of what was posted");
        assertThat(config(p), not(containsString(fresh)));
        assertEquals(fresh, ItemUuids.pin(p));
        assertThat(config(p), containsString("<itemUuid>" + fresh + "</itemUuid>"));
    }

    @Test
    void aPinnedIdentityStaysItsItemsWhileItIsMoved() throws Exception {
        MockFolder f = r.createFolder("f");
        FreeStyleProject a = f.createProject(FreeStyleProject.class, "a");
        String id = ItemUuids.pin(a);
        FreeStyleProject b = r.createFreeStyleProject("b");
        f.remove(a); // as Items.move does, before it adds it to its new folder
        try {
            b.updateByXml(new StreamSource(new ByteArrayInputStream(("<project><itemUuid>" + id + "</itemUuid></project>").getBytes(StandardCharsets.UTF_8))));
        } finally {
            f.add(a, "a");
        }
        assertNotEquals(id, b.getItemUuid());
        assertSame(a, ItemUuids.get(id));
        assertSame(b, ItemUuids.get(b.getItemUuid()));
    }

    @Test
    void anIdentityPinnedInAnAbandonedBulkChangeIsSavedWhenPinnedAgain() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("p");
        String id;
        try (BulkChange bc = new BulkChange(p)) {
            id = ItemUuids.pin(p);
        } // not committed
        assertThat(config(p), not(containsString(id)));
        assertEquals(id, ItemUuids.pin(p));
        assertThat(config(p), containsString("<itemUuid>" + id + "</itemUuid>"));
    }

    @Test
    void anIdentityGivenOnReloadIsSavedBeforePinningAnswersWithIt() throws Exception {
        FreeStyleProject a = r.createFreeStyleProject("a");
        ItemUuids.pin(a);
        for (String copy : List.of("c1", "c2")) { // its directory copied twice, then loaded: both are given their own
            FileUtils.copyDirectory(a.getRootDir(), r.jenkins.getRootDir().toPath().resolve("jobs/" + copy).toFile());
        }
        PinsOnReload.enabled = true;
        try {
            r.jenkins.reload(); // c2 pinned when c1's new identity is saved, before c2's is
        } finally {
            PinsOnReload.enabled = false;
        }
        assertNotNull(PinsOnReload.pinned);
        assertTrue(PinsOnReload.onDisk, "saved when pinning answered with it");
        assertEquals(PinsOnReload.pinned, r.jenkins.getItem("c2").getItemUuid());
    }

    @TestExtension("anIdentityGivenOnReloadIsSavedBeforePinningAnswersWithIt")
    public static final class PinsOnReload extends SaveableListener {
        static volatile boolean enabled;
        static volatile String pinned;
        static volatile boolean onDisk;

        @Override
        public void onChange(Saveable o, XmlFile file) {
            if (enabled && o instanceof Item i && i.getName().equals("c1")) {
                enabled = false;
                try {
                    Item c2 = Jenkins.get().getItem("c2");
                    pinned = ItemUuids.pin(c2);
                    onDisk = config(c2).contains("<itemUuid>" + pinned + "</itemUuid>");
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            }
        }
    }

    @Test
    void aFailedUpdateDoesNotLeaveAnItemWithTheIdentityPosted() throws Exception {
        String taken = ItemUuids.pin(r.createFreeStyleProject("q"));
        FreeStyleProject p = r.createFreeStyleProject("p");
        String had = ItemUuids.pin(p);
        String posted = "<project><itemUuid>" + taken + "</itemUuid><properties><jenkins.model.ItemUuidTest_-RefersToAJob><job/>"
                + "</jenkins.model.ItemUuidTest_-RefersToAJob></properties></project>"; // read no further than its identity
        assertThrows(Exception.class, () -> p.updateByXml(new StreamSource(new StringReader(posted))));
        assertEquals(had, p.getItemUuid());
        assertSame(p, ItemUuids.get(had));
        assertSame(r.jenkins.getItem("q"), ItemUuids.get(taken));
    }

    public static final class RefersToAJob extends JobProperty<FreeStyleProject> {
        FreeStyleProject job;

        @TestExtension({"aFailedUpdateDoesNotLeaveAnItemWithTheIdentityPosted", "anItemThatFailsToReloadDoesNotKeepAnotherItemsIdentity",
                "theIdentityAnItemAnswersWithIsNotPosted"})
        public static final class DescriptorImpl extends JobPropertyDescriptor {}
    }

    @Test
    void anItemMadeWhereAnItemWasMovedFromDoesNotTakeItsIdentity() throws Exception {
        MockFolder f = r.createFolder("f");
        FreeStyleProject a = f.createProject(FreeStyleProject.class, "a");
        String id = ItemUuids.pin(a);
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        byte[] xml = ("<project><itemUuid>" + id + "</itemUuid></project>").getBytes(StandardCharsets.UTF_8);
        g.beforeAdd = () -> f.createProjectFromXML("a", new ByteArrayInputStream(xml)); // where it was, before it is in g
        Items.move(a, g);
        Item made = f.getItem("a");
        assertNotNull(made);
        assertEquals(id, a.getItemUuid(), "the moved item keeps its identity");
        assertNotEquals(id, made.getItemUuid());
        assertSame(a, ItemUuids.get(id));
        assertSame(made, ItemUuids.get(made.getItemUuid()));
    }

    @Test
    void anItemMovedToAFolderThatLoadsItAgainKeepsItsIdentity() throws Exception {
        FreeStyleProject a = r.createFreeStyleProject("a");
        String id = ItemUuids.pin(a);
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        g.reloads = true;
        FreeStyleProject moved = Items.move(a, g);
        assertNotSame(a, moved);
        assertEquals(id, moved.getItemUuid());
        assertSame(moved, ItemUuids.get(id));
        assertThat(config(moved), containsString("<itemUuid>" + id + "</itemUuid>"));
    }

    @Test
    void anItemThatFailsToReloadDoesNotKeepAnotherItemsIdentity() throws Exception {
        String taken = ItemUuids.pin(r.createFreeStyleProject("q"));
        FreeStyleProject p = r.createFreeStyleProject("p");
        String had = p.getItemUuid();
        Path config = Items.getConfigFile(p).getFile().toPath();
        String onDisk = "<project><itemUuid>" + taken + "</itemUuid><properties>"
                + "<jenkins.model.ItemUuidTest_-RefersToAJob><job/></jenkins.model.ItemUuidTest_-RefersToAJob></properties></project>";
        Files.writeString(config, onDisk);
        assertThrows(Exception.class, p::doReload); // read no further than its identity
        assertEquals(had, p.getItemUuid(), "as it was");
        assertEquals(onDisk, Files.readString(config), "what failed to load is not overwritten");
        assertSame(r.jenkins.getItem("q"), ItemUuids.get(taken));
        assertSame(p, ItemUuids.get(had));
    }

    @Test
    void anItemMadeWhereAnItemInAMovedFolderWasDoesNotTakeItsIdentity() throws Exception {
        MockFolder f = r.createFolder("f");
        FreeStyleProject c = f.createProject(FreeStyleProject.class, "c");
        String id = ItemUuids.pin(c);
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        byte[] xml = ("<project><itemUuid>" + id + "</itemUuid></project>").getBytes(StandardCharsets.UTF_8);
        g.beforeAdd = () -> r.createFolder("f").createProjectFromXML("c", new ByteArrayInputStream(xml)); // where it was
        Items.move(f, g);
        Item made = r.jenkins.getItemByFullName("f/c");
        assertNotNull(made);
        assertEquals(id, c.getItemUuid(), "the item in the moved folder keeps its identity");
        assertNotEquals(id, made.getItemUuid());
        assertSame(c, ItemUuids.get(id));
        assertSame(made, ItemUuids.get(made.getItemUuid()));
    }

    @Test
    void theItemsInAFolderMovedToAFolderThatLoadsItAgainKeepTheirIdentities() throws Exception {
        MockFolder f = r.createFolder("f");
        String id = ItemUuids.pin(f.createProject(FreeStyleProject.class, "c"));
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        g.reloads = true;
        MockFolder moved = Items.move(f, g);
        assertNotSame(f, moved);
        Item c = moved.getItem("c");
        assertEquals(id, c.getItemUuid());
        assertSame(c, ItemUuids.get(id));
        assertThat(config(c), containsString("<itemUuid>" + id + "</itemUuid>"));
    }

    @Test
    void anIdentityPinnedButNotSavedIsKeptWhenMovedToAFolderThatLoadsItAgain() throws Exception {
        FreeStyleProject a = r.createFreeStyleProject("a");
        String id;
        try (BulkChange bc = new BulkChange(a)) {
            id = ItemUuids.pin(a);
        } // not committed, so not saved
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        g.reloads = true;
        FreeStyleProject moved = Items.move(a, g);
        assertNotSame(a, moved);
        assertEquals(id, moved.getItemUuid());
        assertSame(moved, ItemUuids.get(id));
        assertEquals(id, ItemUuids.pin(moved));
        assertThat(config(moved), containsString("<itemUuid>" + id + "</itemUuid>"));
    }

    @Test
    void aFolderReloadedIndexesItsItemsAgain() throws Exception {
        MockFolder f = r.createFolder("f");
        FreeStyleProject c = f.createProject(FreeStyleProject.class, "c");
        String id = ItemUuids.pin(c);
        FileUtils.copyDirectory(c.getRootDir(), f.getRootDir().toPath().resolve("jobs/d").toFile()); // the same identity
        f.doReload(); // loads d, a new object, without telling anyone
        Item reloaded = f.getItem("c");
        Item d = f.getItem("d");
        assertNotNull(d);
        assertEquals(id, reloaded.getItemUuid());
        assertSame(reloaded, ItemUuids.get(id));
        assertNotEquals(id, d.getItemUuid(), "one of its own");
        assertSame(d, ItemUuids.get(d.getItemUuid()));
    }

    @Test
    void anIdentityNotSavedIsSavedOnceWhenPinnedBySaveListeners() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("p");
        String id;
        try (BulkChange bc = new BulkChange(p)) {
            id = ItemUuids.pin(p);
        } // not committed, so not saved
        PinsWhenSaved.saves.set(0);
        PinsWhenSaved.enabled = true;
        try {
            assertEquals(id, ItemUuids.pin(p));
        } finally {
            PinsWhenSaved.enabled = false;
        }
        assertEquals(1, PinsWhenSaved.saves.get(), "saved once");
        assertThat(config(p), containsString("<itemUuid>" + id + "</itemUuid>"));
    }

    @TestExtension("anIdentityNotSavedIsSavedOnceWhenPinnedBySaveListeners")
    public static final class PinsWhenSaved extends SaveableListener {
        static volatile boolean enabled;
        static final AtomicInteger saves = new AtomicInteger();

        @Override
        public void onChange(Saveable o, XmlFile file) {
            if (enabled && o instanceof Item i && saves.incrementAndGet() < 10) { // more would be a loop
                try {
                    ItemUuids.pin(i); // as one making sure what it keeps about the item is kept under a durable identity
                } catch (IOException e) {
                    throw new AssertionError(e);
                }
            }
        }
    }

    @Test
    void theIdentityAnItemAnswersWithIsNotPosted() throws Exception {
        String taken = ItemUuids.pin(r.createFreeStyleProject("q"));
        FreeStyleProject p = r.createFreeStyleProject("p");
        String id = ItemUuids.pin(p);
        String posted = "<project><publishedItemUuid>" + taken + "</publishedItemUuid><properties><jenkins.model.ItemUuidTest_-RefersToAJob><job/>"
                + "</jenkins.model.ItemUuidTest_-RefersToAJob></properties></project>"; // and fails to be read, so is not checked
        assertThrows(Exception.class, () -> p.updateByXml(new StreamSource(new StringReader(posted))));
        assertEquals(id, p.getItemUuid());
        assertSame(p, ItemUuids.get(id));
    }

    @Test
    void theIdentityAPinnedCopyIsSavedWithIsTheOneItAnswersWith() throws Exception {
        ItemUuids.PIN_NEW_ITEMS = true;
        FreeStyleProject src = r.createFreeStyleProject("src");
        SeesIdentities.seen.clear();
        TopLevelItem p = r.jenkins.copy((TopLevelItem) src, "p");
        String id = p.getItemUuid();
        assertThat(config(p), containsString("<itemUuid>" + id + "</itemUuid>"));
        told(id, "p");
        SeesIdentities.seen.clear();
        TopLevelItem made = r.createFolder("d").createProjectFromXML("p", new ByteArrayInputStream("<project/>".getBytes(StandardCharsets.UTF_8)));
        id = made.getItemUuid();
        assertThat(config(made), containsString("<itemUuid>" + id + "</itemUuid>"));
        told(id, "d/p");
    }

    /** Asserts that save listeners were told the identity an item was saved with, not the one derived from its name. */
    private static void told(String id, String fullName) {
        List<String> seen = SeesIdentities.seen;
        assertThat("as its save listeners were told", seen, not(hasItem(AbstractItem.derivedItemUuid(fullName))));
        assertEquals(id, seen.get(seen.size() - 1), "as its save listeners were told last: " + seen); // an object made first, and replaced, is saved with one of its own
    }

    @Test
    void anItemMadeInAFolderMadeWhereAMovedFolderWasDoesNotGiveItsIdentityToTheMovedFoldersItem() throws Exception {
        MockFolder f = r.createFolder("f");
        String id = ItemUuids.pin(f.createProject(FreeStyleProject.class, "c"));
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        g.reloads = true;
        AtomicReference<String> other = new AtomicReference<>();
        AtomicReference<Item> made = new AtomicReference<>();
        g.beforeAdd = () -> { // another folder and item where they were
            FreeStyleProject c = r.createFolder("f").createProject(FreeStyleProject.class, "c");
            other.set(ItemUuids.pin(c));
            made.set(c);
            return null;
        };
        MockFolder moved = Items.move(f, g);
        Item c = moved.getItem("c");
        assertEquals(id, c.getItemUuid());
        assertSame(c, ItemUuids.get(id));
        assertEquals(other.get(), made.get().getItemUuid());
        assertSame(made.get(), ItemUuids.get(other.get()));
    }

    @Test
    void anIdentityNotOnDiskWhenReloadedIsSavedWhenPinned() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("p");
        String id = ItemUuids.pin(p);
        XmlFile file = p.getConfigFile();
        file.write(p); // as written before it was pinned, or replaced there by one without it
        Files.writeString(file.getFile().toPath(), file.asString().replace("<itemUuid>" + id + "</itemUuid>", ""), StandardCharsets.UTF_8);
        p.load();
        assertEquals(id, p.getItemUuid(), "kept");
        assertEquals(id, ItemUuids.pin(p));
        assertThat(config(p), containsString("<itemUuid>" + id + "</itemUuid>"));
    }

    @Test
    void anItemPinnedAsAFolderThatLoadsItAgainHasItKeepsItsIdentity() throws Exception {
        FreeStyleProject a = r.createFreeStyleProject("a");
        String id = ItemUuids.pin(a);
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        g.reloads = true;
        AtomicReference<String> pinned = new AtomicReference<>();
        g.afterAdd = added -> pinned.set(ItemUuids.pin(added)); // the new object, before the move ends
        FreeStyleProject moved = Items.move(a, g);
        assertNotSame(a, moved);
        assertEquals(id, pinned.get());
        assertEquals(id, moved.getItemUuid());
        assertSame(moved, ItemUuids.get(id));
        assertThat(config(moved), containsString("<itemUuid>" + id + "</itemUuid>"));
    }

    @Test
    void anIdentityNotSavedIsSavedWhenAMoveGivesItBack() throws Exception {
        FreeStyleProject a = r.createFreeStyleProject("a");
        String id;
        try (BulkChange bc = new BulkChange(a)) {
            id = ItemUuids.pin(a);
        } // not committed, so not saved: the new object is loaded without it
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        g.reloads = true;
        AtomicReference<String> pinned = new AtomicReference<>();
        g.afterAdd = added -> pinned.set(ItemUuids.pin(added)); // the new object, loaded without it, before the move ends
        FreeStyleProject moved = Items.move(a, g);
        assertEquals(id, pinned.get(), "what pinning answered with");
        assertEquals(id, moved.getItemUuid());
        assertSame(moved, ItemUuids.get(id));
        assertThat(config(moved), containsString("<itemUuid>" + id + "</itemUuid>"));
    }

    @Test
    void anItemThatFailsToReloadAfterItIsReadIsNotSaved() throws Exception {
        String taken = ItemUuids.pin(r.createFreeStyleProject("q"));
        FreeStyleProject p = r.createFreeStyleProject("p");
        String had = ItemUuids.pin(p);
        Path config = Items.getConfigFile(p).getFile().toPath();
        String onDisk = Files.readString(config).replace(had, taken);
        Files.writeString(config, onDisk);
        Files.createDirectories(p.getBuildDir().toPath().resolve("legacyIds").resolve("x")); // which Job.onLoad fails to delete
        assertThrows(IOException.class, p::doReload);
        assertEquals(had, p.getItemUuid(), "as it was");
        assertEquals(onDisk, Files.readString(config), "what failed to load is not overwritten");
        assertSame(r.jenkins.getItem("q"), ItemUuids.get(taken));
        assertSame(p, ItemUuids.get(had));
    }

    @Test
    void anItemWithTheIdentityOfAMovingItemElsewhereDoesNotTakeIt() throws Exception {
        MockFolder f = r.createFolder("f");
        FreeStyleProject a = f.createProject(FreeStyleProject.class, "a");
        String id = ItemUuids.pin(a);
        MockFolder h = r.createFolder("h");
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        AtomicReference<String> pinned = new AtomicReference<>();
        String xml = config(a);
        g.beforeAdd = () -> { // an item of the same name, with its identity, loaded and pinned elsewhere while it moves
            File dir = new File(h.getRootDir(), "jobs/a");
            Files.createDirectories(dir.toPath());
            Files.writeString(dir.toPath().resolve("config.xml"), xml);
            pinned.set(ItemUuids.pin(Items.load(h, dir)));
            return null;
        };
        FreeStyleProject moved = Items.move(a, g);
        assertNotEquals(id, pinned.get());
        assertEquals(id, moved.getItemUuid());
        assertSame(moved, ItemUuids.get(id));
    }

    @Test
    void anItemMovedWhileConfigurationIsReadIntoItAnswersWithTheIdentityChecked() throws Exception {
        String taken = ItemUuids.pin(r.createFreeStyleProject("q"));
        FreeStyleProject a = r.createFreeStyleProject("a");
        String id = ItemUuids.pin(a);
        a.setItemUuid(taken); // as configuration posted to it is read, not checked yet
        try {
            a.onLoad(a.getParent(), a.getName()); // as Items.move does, through movedTo
            assertEquals(id, a.getItemUuid());
        } finally {
            a.setItemUuid(id);
        }
    }

    @Test
    void aPinMadeWhileAnItemIsReloadedIsKeptIfTheReloadFails() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("p");
        p.addProperty(new FailsToLoad());
        AtomicReference<String> pinned = new AtomicReference<>();
        FailsToLoad.hook = () -> {
            pinned.set(ItemUuids.pin(p));
            return null;
        }; // while it is loaded, as another thread may
        assertThrows(RuntimeException.class, p::doReload);
        assertNotNull(pinned.get());
        assertEquals(pinned.get(), p.getItemUuid());
        assertSame(p, ItemUuids.get(pinned.get()));
        assertThat(config(p), containsString("<itemUuid>" + pinned.get() + "</itemUuid>"));
    }

    @Test
    void anIdentityReadAndPinnedWhileAnItemIsReloadedIsKeptIfTheReloadFails() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("p");
        String had = ItemUuids.pin(p);
        p.addProperty(new FailsToLoad());
        String read = UUID.randomUUID().toString(); // a new one, which no other item has
        Path config = Items.getConfigFile(p).getFile().toPath();
        Files.writeString(config, Files.readString(config).replace(had, read));
        AtomicReference<String> pinned = new AtomicReference<>();
        FailsToLoad.hook = () -> {
            pinned.set(ItemUuids.pin(p));
            return null;
        }; // while it is loaded, as another thread may
        assertThrows(RuntimeException.class, p::doReload);
        assertEquals(read, pinned.get());
        assertEquals(read, p.getItemUuid());
        assertSame(p, ItemUuids.get(read));
        assertNull(ItemUuids.get(had));
        assertThat(config(p), containsString("<itemUuid>" + read + "</itemUuid>"));
    }

    @Test
    void anItemPinnedWhileItIsMovedIsSavedWhereItIsMoved() throws Exception {
        FreeStyleProject a = r.createFreeStyleProject("a");
        File from = a.getRootDir();
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        AtomicReference<String> pinned = new AtomicReference<>();
        g.beforeAdd = () -> {
            pinned.set(ItemUuids.pin(a));
            return null;
        }; // its directory moved, and it not yet in its new folder
        FreeStyleProject moved = Items.move(a, g);
        assertSame(a, moved);
        assertNotNull(pinned.get());
        assertEquals(pinned.get(), a.getItemUuid());
        assertFalse(from.exists(), "not saved where it was moved from");
        assertThat(config(a), containsString("<itemUuid>" + pinned.get() + "</itemUuid>"));
        assertSame(a, ItemUuids.get(pinned.get()));
        assertEquals(pinned.get(), ItemUuids.pin(a));
    }

    @Test
    void pinningAnObjectOfAJobLoadedAgainDoesNotSaveItOverTheJob() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("p");
        String id = ItemUuids.pin(p);
        FreeStyleProject q = r.createFreeStyleProject("q");
        r.jenkins.reload(); // a running build keeps the old objects
        FreeStyleProject liveP = r.jenkins.getItemByFullName("p", FreeStyleProject.class);
        FreeStyleProject liveQ = r.jenkins.getItemByFullName("q", FreeStyleProject.class);
        assertNotSame(p, liveP);
        assertNotSame(q, liveQ);
        String pConfig = config(liveP);
        String qConfig = config(liveQ);
        assertEquals(id, ItemUuids.pin(p), "the identity it was loaded again with");
        assertThrows(IllegalArgumentException.class, () -> ItemUuids.pin(q));
        assertEquals(pConfig, config(liveP));
        assertEquals(qConfig, config(liveQ));
        assertSame(liveP, ItemUuids.get(id));
        assertEquals(derived("q"), liveQ.getItemUuid());
    }

    @Test
    void aFolderMovedWhileAnItemInItIsPinnedWaitsForItsSave() throws Exception {
        MockFolder f = r.createFolder("f");
        FreeStyleProject c = f.createProject(FreeStyleProject.class, "c");
        c.addProperty(new HeldUpWriting());
        MockFolder g = r.createFolder("g");
        final File from = f.getRootDir();
        FutureTask<String> pin = new FutureTask<>(() -> ItemUuids.pin(c));
        Thread pinner = new Thread(pin, "pinner");
        HeldUpWriting.writing = new CountDownLatch(1);
        HeldUpWriting.written = new CountDownLatch(1);
        HeldUpWriting.writer = pinner;
        pinner.start();
        assertTrue(HeldUpWriting.writing.await(30, TimeUnit.SECONDS), "its configuration is being written, where it is");
        FutureTask<MockFolder> move = new FutureTask<>(() -> Items.move(f, g));
        Thread mover = new Thread(move, "mover");
        mover.start();
        await().until(() -> move.isDone() || mover.getState() != Thread.State.RUNNABLE); // moved meanwhile (then waiting for its lock), or waiting to be
        HeldUpWriting.written.countDown();
        String id = pin.get(30, TimeUnit.SECONDS);
        assertSame(f, move.get(30, TimeUnit.SECONDS));
        assertEquals(id, c.getItemUuid());
        assertFalse(from.exists(), "not saved where it was moved from");
        assertThat(config(c), containsString("<itemUuid>" + id + "</itemUuid>"));
    }

    /** Holds up writing the configuration of the job it is in, by one thread. */
    public static final class HeldUpWriting extends JobProperty<FreeStyleProject> {
        static volatile Thread writer;
        static volatile CountDownLatch writing = new CountDownLatch(1);
        static volatile CountDownLatch written = new CountDownLatch(1);

        private Object writeReplace() throws InterruptedException {
            if (Thread.currentThread() == writer) {
                writing.countDown();
                if (!written.await(30, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("not let go");
                }
            }
            return this;
        }

        @TestExtension({"aFolderMovedWhileAnItemInItIsPinnedWaitsForItsSave", "aFolderRenamedWhileAnItemInItIsPinnedWaitsForItsSave",
                "aFolderRenamedWhileASaveListenerPinsItDoesNotDeadlock", "anItemPinnedWhileTheConfigurationIsReloadedKeepsItsIdentity"})
        public static final class DescriptorImpl extends JobPropertyDescriptor {}
    }

    @Test
    void anUnpinnedItemPinnedAsAFolderThatLoadsItAgainHasItKeepsTheIdentityPinned() throws Exception {
        FreeStyleProject a = r.createFreeStyleProject("a");
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        g.reloads = true;
        AtomicReference<String> pinned = new AtomicReference<>();
        g.afterAdd = added -> pinned.set(ItemUuids.pin(added)); // the new object, before the move ends
        SeesMoves.seen.clear();
        FreeStyleProject moved = Items.move(a, g);
        assertNotSame(a, moved);
        assertNotNull(pinned.get());
        assertEquals(List.of(pinned.get()), SeesMoves.seen, "as soon as the move ends");
        assertEquals(pinned.get(), moved.getItemUuid());
        assertSame(moved, ItemUuids.get(pinned.get()));
    }

    /** Sees the identity a moved item answers with, before ItemUuids.Listener (sorted after it, by name). */
    @TestExtension("anUnpinnedItemPinnedAsAFolderThatLoadsItAgainHasItKeepsTheIdentityPinned")
    public static final class SeesMoves extends ItemListener {
        static final List<String> seen = new CopyOnWriteArrayList<>();

        @Override
        public void onLocationChanged(Item item, String oldFullName, String newFullName) {
            seen.add(item.getItemUuid());
        }
    }

    @Test
    void anItemsIdentityIsNotTakenWhileItsFolderLoadsIt() throws Exception {
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        FreeStyleProject c = g.createProject(FreeStyleProject.class, "c");
        String id = ItemUuids.pin(c);
        FreeStyleProject x = r.createFreeStyleProject("x");
        String had = ItemUuids.pin(x);
        g.reloadsItems = true;
        g.afterLoad = () -> { // its items are new objects, not indexed yet
            x.updateByXml(new StreamSource(new ByteArrayInputStream(("<project><itemUuid>" + id + "</itemUuid></project>").getBytes(StandardCharsets.UTF_8))));
            return null;
        };
        g.doReload();
        FreeStyleProject now = g.getItem("c") instanceof FreeStyleProject p ? p : null;
        assertNotNull(now);
        assertNotSame(c, now);
        assertEquals(id, now.getItemUuid());
        assertSame(now, ItemUuids.get(id));
        assertThat(config(now), containsString("<itemUuid>" + id + "</itemUuid>"));
        assertEquals(had, x.getItemUuid());
    }

    @Test
    void pinningADeletedOrMovedAwayObjectDoesNotBringItBack() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("p");
        File dir = p.getRootDir();
        p.delete(); // a running build may keep it
        assertThrows(IllegalArgumentException.class, () -> ItemUuids.pin(p));
        assertFalse(dir.exists());
        FreeStyleProject a = r.createFreeStyleProject("a");
        String id = ItemUuids.pin(a);
        File from = a.getRootDir();
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        g.reloads = true;
        FreeStyleProject moved = Items.move(a, g);
        assertNotSame(a, moved);
        assertEquals(id, ItemUuids.pin(a), "the identity it was moved with");
        assertFalse(from.exists());
        assertSame(moved, ItemUuids.get(id));
    }

    @Test
    void aCopyPinnedWhenSavedIsFoundWhereItIs() throws Exception {
        FreeStyleProject src = r.createFreeStyleProject("src");
        src.setDescription("copied"); // which the object made first does not have
        ItemUuids.pin(src);
        PinsCopies.pinned.clear();
        FreeStyleProject copy = (FreeStyleProject) r.jenkins.copy((TopLevelItem) src, "copy");
        assertFalse(PinsCopies.pinned.isEmpty());
        assertEquals(copy.getItemUuid(), PinsCopies.pinned.get(0), "as it is first saved");
        assertSame(copy, ItemUuids.get(copy.getItemUuid()));
        assertThat(config(copy), containsString("<itemUuid>" + copy.getItemUuid() + "</itemUuid>"));
    }

    /** Pins the copy as it is saved, once it is the copy (not the object made first, which it replaces). */
    @TestExtension("aCopyPinnedWhenSavedIsFoundWhereItIs")
    public static final class PinsCopies extends SaveableListener {
        static final List<Object> pinned = new CopyOnWriteArrayList<>();

        @Override
        public void onChange(Saveable o, XmlFile file) {
            if (o instanceof FreeStyleProject p && p.getName().equals("copy") && p.getDescription() != null && pinned.size() < 5) {
                try {
                    pinned.add(ItemUuids.pin(p));
                } catch (Exception e) {
                    pinned.add(e);
                }
            }
        }
    }

    @Test
    void aFolderRenamedWhileAnItemInItIsPinnedWaitsForItsSave() throws Exception {
        HookedFolder f = r.jenkins.createProject(HookedFolder.class, "f");
        FreeStyleProject c = f.createProject(FreeStyleProject.class, "c");
        c.addProperty(new HeldUpWriting());
        final File from = f.getRootDir();
        HeldUpWriting.writing = new CountDownLatch(1);
        HeldUpWriting.written = new CountDownLatch(1);
        FutureTask<String> pin = new FutureTask<>(() -> ItemUuids.pin(c));
        Thread pinner = new Thread(pin, "pinner");
        HeldUpWriting.writer = pinner;
        pinner.start();
        assertTrue(HeldUpWriting.writing.await(30, TimeUnit.SECONDS), "its configuration is being written, where it is");
        FutureTask<Void> rename = new FutureTask<>(() -> {
            f.rename("f2");
            return null;
        });
        Thread renamer = new Thread(rename, "renamer");
        renamer.start();
        await().until(() -> rename.isDone() || renamer.getState() != Thread.State.RUNNABLE); // renamed meanwhile, or waiting to be
        HeldUpWriting.written.countDown();
        String id = pin.get(30, TimeUnit.SECONDS);
        rename.get(30, TimeUnit.SECONDS);
        assertEquals("f2/c", c.getFullName());
        assertEquals(id, c.getItemUuid());
        assertFalse(from.exists(), "not saved where it was renamed from");
        assertThat(config(c), containsString("<itemUuid>" + id + "</itemUuid>"));
    }

    @Test
    void pinningAnItemAsItIsDeletedDoesNotBringItBack() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("p");
        File dir = p.getRootDir();
        PinsWhenDeleted.pinned.clear();
        p.delete();
        assertEquals(1, PinsWhenDeleted.pinned.size());
        assertTrue(PinsWhenDeleted.pinned.get(0) instanceof IllegalArgumentException, String.valueOf(PinsWhenDeleted.pinned.get(0)));
        assertFalse(dir.exists());
    }

    /** Pins a job as listeners are told it is deleted, its files removed. */
    @TestExtension("pinningAnItemAsItIsDeletedDoesNotBringItBack")
    public static final class PinsWhenDeleted extends SaveableListener {
        static final List<Object> pinned = new CopyOnWriteArrayList<>();

        @Override
        public void onDeleted(Saveable o, XmlFile file) {
            if (o instanceof FreeStyleProject p) {
                try {
                    pinned.add(ItemUuids.pin(p));
                } catch (Exception e) {
                    pinned.add(e);
                }
            }
        }
    }

    @Test
    void aSaveListenerMovingTheItemPinnedDoesNotWaitForItself() throws Exception {
        FreeStyleProject a = r.createFreeStyleProject("a");
        MovesWhenSaved.into = r.createFolder("g");
        FutureTask<String> pin = new FutureTask<>(() -> ItemUuids.pin(a));
        Thread pinner = new Thread(pin, "pinner");
        pinner.setDaemon(true);
        pinner.start();
        String id = pin.get(30, TimeUnit.SECONDS);
        assertEquals("g/a", a.getFullName());
        assertEquals(id, a.getItemUuid());
        assertSame(a, ItemUuids.get(id));
        assertThat(config(a), containsString("<itemUuid>" + id + "</itemUuid>"));
    }

    /** Moves the job saved, once, as it is told of the save. */
    @TestExtension("aSaveListenerMovingTheItemPinnedDoesNotWaitForItself")
    public static final class MovesWhenSaved extends SaveableListener {
        static volatile MockFolder into;

        @Override
        public void onChange(Saveable o, XmlFile file) {
            MockFolder g = into;
            if (o instanceof FreeStyleProject p && g != null) {
                into = null;
                try {
                    Items.move(p, g);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }
    }

    @Test
    void anIdentityNotSavedIsKeptWhenItsFolderLoadsItAgain() throws Exception {
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        FreeStyleProject c = g.createProject(FreeStyleProject.class, "c");
        String id;
        try (BulkChange bc = new BulkChange(c)) {
            id = ItemUuids.pin(c);
        } // not committed, so not saved: the new object is loaded without it
        g.reloadsItems = true;
        g.doReload();
        FreeStyleProject now = (FreeStyleProject) g.getItem("c");
        assertNotSame(c, now);
        assertEquals(id, now.getItemUuid());
        assertSame(now, ItemUuids.get(id));
        assertThat(config(now), containsString("<itemUuid>" + id + "</itemUuid>"));
    }

    @Test
    void aFolderRenamedWhileASaveListenerPinsItDoesNotDeadlock() throws Exception {
        HookedFolder f = r.jenkins.createProject(HookedFolder.class, "f");
        FreeStyleProject c = f.createProject(FreeStyleProject.class, "c");
        c.addProperty(new HeldUpWriting());
        HeldUpWriting.writing = new CountDownLatch(1);
        HeldUpWriting.written = new CountDownLatch(1);
        PinsFolderWhenSaved.pinned.set(null);
        PinsFolderWhenSaved.folder = f;
        FutureTask<String> pin = new FutureTask<>(() -> ItemUuids.pin(c));
        Thread pinner = new Thread(pin, "pinner");
        pinner.setDaemon(true);
        HeldUpWriting.writer = pinner;
        pinner.start();
        assertTrue(HeldUpWriting.writing.await(30, TimeUnit.SECONDS), "its configuration is being written");
        FutureTask<Void> rename = new FutureTask<>(() -> {
            f.rename("f2");
            return null;
        });
        Thread renamer = new Thread(rename, "renamer");
        renamer.setDaemon(true);
        renamer.start();
        await().until(() -> rename.isDone() || renamer.getState() != Thread.State.RUNNABLE); // waiting for the save
        HeldUpWriting.written.countDown();
        String id = pin.get(30, TimeUnit.SECONDS);
        rename.get(30, TimeUnit.SECONDS);
        Object folderId = PinsFolderWhenSaved.pinned.get();
        assertTrue(folderId instanceof String, "the folder pinned, not waited for: " + folderId);
        assertEquals("f2/c", c.getFullName());
        assertEquals(folderId, f.getItemUuid());
        assertEquals(id, c.getItemUuid());
        assertThat(config(f), containsString("<itemUuid>" + folderId + "</itemUuid>"));
        assertThat(config(c), containsString("<itemUuid>" + id + "</itemUuid>"));
    }

    /**
     * Pins the folder of the job saved, once, as it is told of the save: on another thread, given a while to, so that
     * the test fails rather than hangs if it cannot take the folder's lock.
     */
    @TestExtension("aFolderRenamedWhileASaveListenerPinsItDoesNotDeadlock")
    public static final class PinsFolderWhenSaved extends SaveableListener {
        static volatile HookedFolder folder;
        static final AtomicReference<Object> pinned = new AtomicReference<>();

        @Override
        public void onChange(Saveable o, XmlFile file) {
            HookedFolder f = folder;
            if (o instanceof FreeStyleProject p && f != null && p.getParent() == f) {
                folder = null;
                FutureTask<String> pin = new FutureTask<>(() -> ItemUuids.pin(f));
                Thread pinner = new Thread(pin, "folder pinner");
                pinner.setDaemon(true);
                pinner.start();
                try {
                    pinned.set(pin.get(10, TimeUnit.SECONDS));
                } catch (Exception e) {
                    pinned.set(e);
                }
            }
        }
    }

    @Test
    void anItemPinnedAsItsFolderLoadsItAgainKeepsItsIdentity() throws Exception {
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        FreeStyleProject c = g.createProject(FreeStyleProject.class, "c");
        String id = ItemUuids.pin(c);
        FreeStyleProject d = g.createProject(FreeStyleProject.class, "d");
        String notSaved;
        try (BulkChange bc = new BulkChange(d)) {
            notSaved = ItemUuids.pin(d);
        } // not committed: the new object is loaded without it
        g.reloadsItems = true;
        List<String> pinned = new ArrayList<>();
        g.afterLoad = () -> { // the new objects, before they are indexed
            pinned.add(ItemUuids.pin(g.getItem("c")));
            pinned.add(ItemUuids.pin(g.getItem("d")));
            return null;
        };
        g.doReload();
        FreeStyleProject nowC = (FreeStyleProject) g.getItem("c");
        FreeStyleProject nowD = (FreeStyleProject) g.getItem("d");
        assertNotSame(c, nowC);
        assertNotSame(d, nowD);
        assertEquals(List.of(id, notSaved), pinned);
        assertEquals(id, nowC.getItemUuid());
        assertSame(nowC, ItemUuids.get(id));
        assertEquals(notSaved, nowD.getItemUuid());
        assertSame(nowD, ItemUuids.get(notSaved));
        assertThat(config(nowD), containsString("<itemUuid>" + notSaved + "</itemUuid>"));
    }

    @Test
    void anIdentityNotSavedIsKeptWhenAFolderMovedLoadsItAgain() throws Exception {
        HookedFolder f = r.jenkins.createProject(HookedFolder.class, "f");
        FreeStyleProject c = f.createProject(FreeStyleProject.class, "c");
        String id;
        try (BulkChange bc = new BulkChange(c)) {
            id = ItemUuids.pin(c);
        } // not committed: the new object is loaded without it
        MockFolder g = r.createFolder("g");
        f.reloadsItems = true; // as it is loaded where it is moved to, keeping its own object
        assertSame(f, Items.move(f, g));
        FreeStyleProject now = (FreeStyleProject) f.getItem("c");
        assertNotSame(c, now);
        assertEquals("g/f/c", now.getFullName());
        assertEquals(id, now.getItemUuid());
        assertSame(now, ItemUuids.get(id));
        assertThat(config(now), containsString("<itemUuid>" + id + "</itemUuid>"));
    }

    @Test
    void anItemDeletedBeforeItsDeferredSaveIsNotBroughtBack() throws Exception {
        HookedFolder f = r.jenkins.createProject(HookedFolder.class, "f");
        FreeStyleProject a = f.createProject(FreeStyleProject.class, "a");
        FreeStyleProject b = f.createProject(FreeStyleProject.class, "b");
        List<String> pinned = new ArrayList<>();
        f.whileRenamed = () -> { // saved once it is renamed
            pinned.add(ItemUuids.pin(a));
            pinned.add(ItemUuids.pin(b));
            return null;
        };
        DeletesWhenSaved.saved = a;
        DeletesWhenSaved.deleted = b;
        f.rename("f2");
        assertEquals(2, pinned.size());
        assertNull(DeletesWhenSaved.saved, "a saved");
        assertNull(f.getItem("b"));
        assertFalse(b.getRootDir().exists(), "b not saved again once deleted");
        assertThat(config(a), containsString("<itemUuid>" + pinned.get(0) + "</itemUuid>"));
    }

    /** Deletes one job as another is saved, once. */
    @TestExtension("anItemDeletedBeforeItsDeferredSaveIsNotBroughtBack")
    public static final class DeletesWhenSaved extends SaveableListener {
        static volatile FreeStyleProject saved;
        static volatile FreeStyleProject deleted;

        @Override
        public void onChange(Saveable o, XmlFile file) {
            FreeStyleProject d = deleted;
            if (o == saved && d != null) {
                saved = null;
                deleted = null;
                try {
                    d.delete();
                } catch (IOException | InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
    }

    @Test
    void aPinnedCopyThatFailsToBeSavedIsUndone() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("p");
        p.addProperty(new FailsToWrite());
        String id = ItemUuids.pin(p);
        ItemUuids.PIN_NEW_ITEMS = true;
        FailsToWrite.writes = 0; // the copy's, as it is given its own identity
        try {
            assertThrows(Exception.class, () -> r.jenkins.copy((TopLevelItem) p, "c"));
        } finally {
            FailsToWrite.writes = -1;
        }
        assertNull(r.jenkins.getItem("c"));
        assertFalse(new File(r.jenkins.getRootDir(), "jobs/c").exists());
        assertSame(p, ItemUuids.get(id));
    }

    @Test
    void aCopyOfAPinnedItemThatFailsToBeSavedDoesNotTakeItsIdentityOnAReload() throws Exception {
        FreeStyleProject src = r.createFreeStyleProject("src");
        src.addProperty(new FailsToWrite());
        String id = ItemUuids.pin(src);
        FailsToWrite.writes = 0; // the copy's, as its source's identity is taken from it
        try {
            assertThrows(Exception.class, () -> r.jenkins.copy((TopLevelItem) src, "copy")); // indexed before src
        } finally {
            FailsToWrite.writes = -1;
        }
        assertNull(r.jenkins.getItem("copy"));
        r.jenkins.reload();
        assertNull(r.jenkins.getItem("copy"));
        Item now = r.jenkins.getItem("src");
        assertEquals(id, now.getItemUuid());
        assertSame(now, ItemUuids.get(id));
    }

    @Test
    void anImportWithAnotherItemsIdentityThatCannotBeGivenItsOwnIsNotMade() throws Exception {
        FreeStyleProject src = r.createFreeStyleProject("src");
        src.addProperty(new FailsToWrite());
        String id = ItemUuids.pin(src);
        byte[] xml = config(src).getBytes(StandardCharsets.UTF_8);
        FailsToWrite.writes = 0; // the import's, as it is given its own identity
        try {
            assertThrows(Exception.class, () -> r.jenkins.createProjectFromXML("a-import", new ByteArrayInputStream(xml))); // indexed before src
        } finally {
            FailsToWrite.writes = -1;
        }
        assertNull(r.jenkins.getItem("a-import"));
        r.jenkins.reload();
        assertNull(r.jenkins.getItem("a-import"));
        Item now = r.jenkins.getItem("src");
        assertEquals(id, now.getItemUuid());
        assertSame(now, ItemUuids.get(id));
    }

    @Test
    void anImportWhoseSaveThrowsAnErrorIsNotMade() throws Exception {
        HookedFolder src = r.jenkins.createProject(HookedFolder.class, "src");
        String id = ItemUuids.pin(src);
        byte[] xml = config(src).getBytes(StandardCharsets.UTF_8);
        HookedFolder.savesBeforeError = 0; // the import's, as it is given its own identity
        try {
            assertThrows(LinkageError.class, () -> r.jenkins.createProjectFromXML("a-import", new ByteArrayInputStream(xml)));
        } finally {
            HookedFolder.savesBeforeError = -1;
        }
        assertNull(r.jenkins.getItem("a-import"));
        assertFalse(new File(r.jenkins.getRootDir(), "jobs/a-import").exists());
        assertSame(src, ItemUuids.get(id));
    }

    @Test
    void aCopyWhoseSaveThrowsAnErrorIsUndone() throws Exception {
        HookedFolder src = r.jenkins.createProject(HookedFolder.class, "src");
        String id = ItemUuids.pin(src);
        HookedFolder.savesBeforeError = 1; // the object first made, then the copy's, as its source's identity is taken from it
        try {
            assertThrows(LinkageError.class, () -> r.jenkins.copy((TopLevelItem) src, "copy"));
        } finally {
            HookedFolder.savesBeforeError = -1;
        }
        assertNull(r.jenkins.getItem("copy"));
        assertFalse(new File(r.jenkins.getRootDir(), "jobs/copy").exists());
        assertSame(src, ItemUuids.get(id));
    }

    @Test
    void anItemWhosePinThrowsAnErrorCanStillBeMoved() throws Exception {
        HookedFolder p = r.jenkins.createProject(HookedFolder.class, "p");
        MockFolder g = r.createFolder("g");
        ExecutorService pinning = Executors.newSingleThreadExecutor();
        ExecutorService moving = Executors.newSingleThreadExecutor();
        try {
            p.saveFails = new LinkageError("cannot be saved"); // as a plugin's may, not wrapped as serialization is
            ExecutionException x = assertThrows(ExecutionException.class, () -> pinning.submit(() -> ItemUuids.pin(p)).get());
            assertSame(LinkageError.class, x.getCause().getClass());
            Future<HookedFolder> move = moving.submit(() -> Items.move(p, g)); // not waiting for the pin's save
            try {
                assertEquals("g/p", move.get(30, TimeUnit.SECONDS).getFullName());
            } finally {
                move.cancel(true);
            }
        } finally {
            pinning.shutdownNow();
            moving.shutdownNow();
        }
    }

    @Test
    void pinningAMovedItemAfterItsNewObjectGivesTheNewObjectsIdentity() throws Exception {
        FreeStyleProject a = r.createFreeStyleProject("a");
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        g.reloads = true;
        List<String> pinned = new ArrayList<>();
        g.afterAdd = added -> { // the new object, then the one moved, before the move ends
            pinned.add(ItemUuids.pin(added));
            pinned.add(ItemUuids.pin(a));
        };
        FreeStyleProject moved = Items.move(a, g);
        assertNotSame(a, moved);
        assertEquals(2, pinned.size());
        assertEquals(pinned.get(0), pinned.get(1));
        assertEquals(pinned.get(0), moved.getItemUuid());
        assertSame(moved, ItemUuids.get(pinned.get(0)));
        assertThat(config(moved), containsString("<itemUuid>" + pinned.get(0) + "</itemUuid>"));
    }

    @Test
    void pinningAMovedItemsNewObjectGivesItTheIdentityTheMoveDoes() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("p");
        String saved = ItemUuids.pin(p);
        p.addProperty(new FailsToWrite());
        String posted = UUID.randomUUID().toString();
        String xml = config(p).replace("<itemUuid>" + saved + "</itemUuid>", "<itemUuid>" + posted + "</itemUuid>");
        FailsToWrite.writes = 0;
        try {
            assertThrows(IOException.class, () -> p.updateByXml(new StreamSource(new StringReader(xml))));
        } finally {
            FailsToWrite.writes = -1;
        }
        assertEquals(posted, p.getItemUuid()); // not saved: its configuration still has the one it had
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        g.reloads = true;
        AtomicReference<String> pinned = new AtomicReference<>();
        g.afterAdd = added -> pinned.set(ItemUuids.pin(added)); // the new object, loaded with the saved one
        FreeStyleProject moved = Items.move(p, g);
        assertNotSame(p, moved);
        assertEquals(posted, pinned.get());
        assertEquals(posted, moved.getItemUuid());
        assertSame(moved, ItemUuids.get(posted));
        assertThat(config(moved), containsString("<itemUuid>" + posted + "</itemUuid>"));
    }

    @Test
    void aDeferredSaveOfAnObjectLoadedAgainDoesNotOverwriteTheNewOne() throws Exception {
        HookedFolder f = r.jenkins.createProject(HookedFolder.class, "f");
        FreeStyleProject a = f.createProject(FreeStyleProject.class, "a");
        FreeStyleProject b = f.createProject(FreeStyleProject.class, "b");
        List<String> pinned = new ArrayList<>();
        f.whileRenamed = () -> { // saved once it is renamed
            pinned.add(ItemUuids.pin(a));
            pinned.add(ItemUuids.pin(b));
            return null;
        };
        ReloadsWhenSaved.saved = a;
        ReloadsWhenSaved.folder = f;
        f.rename("f2");
        assertNull(ReloadsWhenSaved.saved, "a saved");
        FreeStyleProject now = (FreeStyleProject) f.getItem("b");
        assertNotSame(b, now);
        assertEquals("edited", now.getDescription());
        assertThat(config(now), containsString("edited"));
        assertEquals(pinned.get(1), now.getItemUuid());
        assertSame(now, ItemUuids.get(pinned.get(1)));
        assertThat(config(now), containsString("<itemUuid>" + pinned.get(1) + "</itemUuid>"));
    }

    /** Loads a folder again as a job in it is saved, once, then edits the new object of its job b. */
    @TestExtension("aDeferredSaveOfAnObjectLoadedAgainDoesNotOverwriteTheNewOne")
    public static final class ReloadsWhenSaved extends SaveableListener {
        static volatile FreeStyleProject saved;
        static volatile HookedFolder folder;

        @Override
        public void onChange(Saveable o, XmlFile file) {
            HookedFolder f = folder;
            if (o == saved && f != null) {
                saved = null;
                folder = null;
                try {
                    f.reloadsItems = true;
                    f.doReload();
                    ((FreeStyleProject) f.getItem("b")).setDescription("edited");
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
        }
    }

    @Test
    void overlappingRenamesOfAFolderSaveWhatWasPinnedDuringThem() throws Exception {
        HookedFolder f = r.jenkins.createProject(HookedFolder.class, "f");
        FreeStyleProject c = f.createProject(FreeStyleProject.class, "c");
        AtomicReference<String> pinned = new AtomicReference<>();
        FutureTask<Void> second = new FutureTask<>(() -> {
            f.rename("f3");
            return null;
        });
        Thread renamer = new Thread(second, "second renamer");
        renamer.setDaemon(true);
        f.whileRenamed = () -> { // in the first rename, with its locks held
            pinned.set(ItemUuids.pin(c)); // saved once it is renamed
            renamer.start(); // noted, then waiting for the locks
            await().until(() -> renamer.getState() == Thread.State.BLOCKED);
            return null;
        };
        synchronized (r.jenkins) { // so the second, noted meanwhile, renames it once the first has ended (and been announced)
            f.rename("f2");
        }
        second.get(30, TimeUnit.SECONDS);
        assertEquals("f3/c", c.getFullName());
        assertEquals(pinned.get(), c.getItemUuid());
        assertThat(config(c), containsString("<itemUuid>" + pinned.get() + "</itemUuid>"));
    }

    @Test
    void pinningAnObjectWhoseDirectoryWasRemovedBeforeAReloadDoesNotBringItBack() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("p"); // as a running build keeps it
        File dir = p.getRootDir();
        FileUtils.deleteDirectory(dir);
        r.jenkins.reload();
        assertNull(r.jenkins.getItem("p"));
        assertThrows(IllegalArgumentException.class, () -> ItemUuids.pin(p));
        assertFalse(dir.exists());
    }

    @Test
    void aSaveListenerPinningAnItemWhoseIdentityIsHandedOnGetsThatIdentity() throws Exception {
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        FreeStyleProject c1 = g.createProject(FreeStyleProject.class, "c1");
        FreeStyleProject c2 = g.createProject(FreeStyleProject.class, "c2");
        Map<String, String> ids = new HashMap<>();
        try (BulkChange bc = new BulkChange(c1)) {
            ids.put("c1", ItemUuids.pin(c1));
        } // not committed: the new objects are loaded without them
        try (BulkChange bc = new BulkChange(c2)) {
            ids.put("c2", ItemUuids.pin(c2));
        }
        PinsSiblingWhenSaved.pinned.clear();
        PinsSiblingWhenSaved.folder = g;
        g.reloadsItems = true;
        g.doReload(); // hands each its identity, then saves them, one by one
        assertEquals(1, PinsSiblingWhenSaved.pinned.size());
        Map.Entry<String, String> sibling = PinsSiblingWhenSaved.pinned.entrySet().iterator().next();
        assertEquals(ids.get(sibling.getKey()), sibling.getValue(), "the identity handed on to it");
        for (String name : List.of("c1", "c2")) {
            FreeStyleProject now = (FreeStyleProject) g.getItem(name);
            assertEquals(ids.get(name), now.getItemUuid());
            assertSame(now, ItemUuids.get(ids.get(name)));
            assertThat(config(now), containsString("<itemUuid>" + ids.get(name) + "</itemUuid>"));
        }
    }

    /** Pins the other job in the folder as one is saved, once. */
    @TestExtension("aSaveListenerPinningAnItemWhoseIdentityIsHandedOnGetsThatIdentity")
    public static final class PinsSiblingWhenSaved extends SaveableListener {
        static volatile HookedFolder folder;
        static final Map<String, String> pinned = new ConcurrentHashMap<>();

        @Override
        public void onChange(Saveable o, XmlFile file) {
            HookedFolder f = folder;
            if (o instanceof FreeStyleProject p && f != null && p.getParent() == f) {
                folder = null;
                String other = p.getName().equals("c1") ? "c2" : "c1";
                try {
                    pinned.put(other, ItemUuids.pin(f.getItem(other)));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }
    }

    @Test
    void anItemCreatedWhileItemsAreIndexedAgainIsFound() throws Exception {
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        AtomicReference<FreeStyleProject> late = new AtomicReference<>();
        g.whileListed = () -> { // once the items at the top are listed
            late.set(r.createFreeStyleProject("late"));
            return null;
        };
        ItemUuids.reindex();
        assertNotNull(late.get());
        assertSame(late.get(), ItemUuids.get(late.get().getItemUuid()));
    }

    @Test
    void pinningAnObjectWhoseReplacementFailedToSaveTheIdentitySavesItThere() throws Exception {
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        FreeStyleProject c = g.createProject(FreeStyleProject.class, "c");
        c.addProperty(new FailsToWrite());
        String id;
        try (BulkChange bc = new BulkChange(c)) {
            id = ItemUuids.pin(c);
        } // not committed: the new object is loaded without it
        g.reloadsItems = true;
        FailsToWrite.writes = 0; // and giving it back is not saved
        try {
            g.doReload();
        } finally {
            FailsToWrite.writes = -1;
        }
        FreeStyleProject now = (FreeStyleProject) g.getItem("c");
        assertNotSame(c, now);
        assertEquals(id, now.getItemUuid());
        assertThat(config(now), not(containsString(id)));
        assertEquals(id, ItemUuids.pin(c), "pinning the old object");
        assertThat(config(now), containsString("<itemUuid>" + id + "</itemUuid>"));
    }

    @Test
    void anItemImportedAfterAReindexDuringAMoveDoesNotTakeTheMovedItemsIdentity() throws Exception {
        FreeStyleProject a = r.createFreeStyleProject("a");
        String id = ItemUuids.pin(a);
        String xml = config(a);
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        AtomicReference<TopLevelItem> imported = new AtomicReference<>();
        g.beforeAdd = () -> { // out of its old folder, not yet in its new one
            ItemUuids.reindex();
            imported.set(r.jenkins.createProjectFromXML("b", new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))));
            return null;
        };
        FreeStyleProject moved = Items.move(a, g);
        assertNotEquals(id, imported.get().getItemUuid());
        assertEquals(id, moved.getItemUuid());
        assertSame(moved, ItemUuids.get(id));
    }

    @Test
    void aSaveListenerPinningAMovedItemLoadedWithAnOlderIdentityGetsTheOneHandedOn() throws Exception {
        MockFolder f = r.createFolder("f");
        Map<String, String> ids = new HashMap<>();
        for (String name : List.of("c1", "c2")) {
            FreeStyleProject c = f.createProject(FreeStyleProject.class, name);
            String saved = ItemUuids.pin(c);
            c.addProperty(new FailsToWrite());
            String posted = UUID.randomUUID().toString();
            String xml = config(c).replace("<itemUuid>" + saved + "</itemUuid>", "<itemUuid>" + posted + "</itemUuid>");
            FailsToWrite.writes = 0;
            try {
                assertThrows(IOException.class, () -> c.updateByXml(new StreamSource(new StringReader(xml))));
            } finally {
                FailsToWrite.writes = -1;
            }
            assertEquals(posted, c.getItemUuid()); // not saved: its configuration still has the one it had
            ids.put(name, posted);
        }
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        g.reloads = true;
        PinsMovedSiblingWhenSaved.pinned.clear();
        PinsMovedSiblingWhenSaved.folder = "g/f";
        // its items are new objects, loaded with the identities saved before: handed on the others, then saved one by one
        MockFolder moved = Items.move(f, g);
        assertEquals(1, PinsMovedSiblingWhenSaved.pinned.size());
        Map.Entry<String, String> sibling = PinsMovedSiblingWhenSaved.pinned.entrySet().iterator().next();
        assertEquals(ids.get(sibling.getKey()), sibling.getValue(), "the identity handed on to it");
        for (String name : List.of("c1", "c2")) {
            Item now = moved.getItem(name);
            assertEquals(ids.get(name), now.getItemUuid());
            assertSame(now, ItemUuids.get(ids.get(name)));
            assertThat(config(now), containsString("<itemUuid>" + ids.get(name) + "</itemUuid>"));
        }
    }

    /** Pins the other job in a folder as one is saved, once. */
    @TestExtension("aSaveListenerPinningAMovedItemLoadedWithAnOlderIdentityGetsTheOneHandedOn")
    public static final class PinsMovedSiblingWhenSaved extends SaveableListener {
        static volatile String folder;
        static final Map<String, String> pinned = new ConcurrentHashMap<>();

        @Override
        public void onChange(Saveable o, XmlFile file) {
            String f = folder;
            if (o instanceof FreeStyleProject p && f != null && p.getParent() instanceof MockFolder g && g.getFullName().equals(f)) {
                folder = null;
                String other = p.getName().equals("c1") ? "c2" : "c1";
                try {
                    pinned.put(other, ItemUuids.pin(g.getItem(other)));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }
    }

    @Test
    void anItemMovedByAListenerToItsFoldersRenameKeepsItsIdentity() throws Exception {
        HookedFolder f = r.jenkins.createProject(HookedFolder.class, "f");
        FreeStyleProject c = f.createProject(FreeStyleProject.class, "c");
        String id = ItemUuids.pin(c);
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        g.reloads = true;
        AtomicReference<String> pinned = new AtomicReference<>();
        g.afterAdd = added -> pinned.set(ItemUuids.pin(added)); // the new object, before the move ends
        MovesItemWhenFolderRenamed.to = g;
        f.rename("f2"); // its listeners move f2/c before c is told of the rename
        FreeStyleProject moved = (FreeStyleProject) g.getItem("c");
        assertNotNull(moved);
        assertNotSame(c, moved);
        assertEquals(id, pinned.get(), "what pinning answered with");
        assertEquals(id, moved.getItemUuid());
        assertSame(moved, ItemUuids.get(id));
    }

    /** Moves job c out of folder f2 once it is renamed so, before c is told. */
    @TestExtension("anItemMovedByAListenerToItsFoldersRenameKeepsItsIdentity")
    public static final class MovesItemWhenFolderRenamed extends ItemListener {
        static volatile HookedFolder to;

        @Override
        public void onLocationChanged(Item item, String oldFullName, String newFullName) {
            HookedFolder g = to;
            if (g != null && item instanceof HookedFolder f && newFullName.equals("f2")) {
                to = null;
                try {
                    Items.move((FreeStyleProject) f.getItem("c"), g);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }
    }

    @Test
    void aFolderUpdatedFromXmlThatLoadsItsItemsAgainKeepsTheirIdentities() throws Exception {
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        FreeStyleProject c = g.createProject(FreeStyleProject.class, "c");
        String id = ItemUuids.pin(c);
        g.createProject(FreeStyleProject.class, "d"); // not pinned
        g.reloadsItems = true;
        g.updateByXml(new StreamSource(new StringReader(config(g))));
        FreeStyleProject now = (FreeStyleProject) g.getItem("c");
        assertNotSame(c, now);
        assertEquals(id, now.getItemUuid());
        assertSame(now, ItemUuids.get(id));
        Item d = g.getItem("d");
        assertSame(d, ItemUuids.get(d.getItemUuid()));
    }

    @Test
    void aSiblingUpdatedBeforeTheIdentityHandedOnToItIsRestoredKeepsIt() throws Exception {
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        FreeStyleProject c1 = g.createProject(FreeStyleProject.class, "c1");
        FreeStyleProject c2 = g.createProject(FreeStyleProject.class, "c2");
        Map<String, String> ids = new HashMap<>();
        for (FreeStyleProject c : List.of(c1, c2)) {
            try (BulkChange bc = new BulkChange(c)) {
                ids.put(c.getName(), ItemUuids.pin(c));
            } // not committed: the new objects are loaded without them, and restored
        }
        g.reloadsItems = true;
        UpdatesSiblingWhenSaved.folder = "g"; // as the first is restored, the other is updated before it is
        g.updateByXml(new StreamSource(new StringReader(config(g))));
        assertNull(UpdatesSiblingWhenSaved.folder, "a sibling updated");
        for (Map.Entry<String, String> e : ids.entrySet()) {
            FreeStyleProject now = (FreeStyleProject) g.getItem(e.getKey());
            assertEquals(e.getValue(), now.getItemUuid(), e.getKey());
            assertSame(now, ItemUuids.get(e.getValue()));
            assertThat(config(now), containsString("<itemUuid>" + e.getValue() + "</itemUuid>"));
        }
    }

    /** Updates the other job in a folder as one is saved, once. */
    @TestExtension("aSiblingUpdatedBeforeTheIdentityHandedOnToItIsRestoredKeepsIt")
    public static final class UpdatesSiblingWhenSaved extends SaveableListener {
        static volatile String folder;

        @Override
        public void onChange(Saveable o, XmlFile file) {
            String f = folder;
            if (o instanceof FreeStyleProject p && f != null && p.getParent() instanceof MockFolder g && g.getFullName().equals(f)) {
                folder = null;
                String other = p.getName().equals("c1") ? "c2" : "c1";
                try {
                    ((FreeStyleProject) g.getItem(other)).setDescription("updated");
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }
    }

    @Test
    void anIdentityLoadedWithAMarkThatItWasCheckedIsStillChecked() throws Exception {
        String id = UUID.randomUUID().toString();
        File dir = new File(r.jenkins.getRootDir(), "jobs/q");
        Files.createDirectories(dir.toPath());
        Files.writeString(dir.toPath().resolve("config.xml"),
                "<project><itemUuidPublished>true</itemUuidPublished><itemUuid>" + id + "</itemUuid></project>");
        Item q = Items.load(r.jenkins, dir);
        assertEquals(id, q.getItemUuid());
    }

    @Test
    void anItemDeletedAndImportedAgainWhileItemsAreIndexedAgainKeepsItsIdentity() throws Exception {
        FreeStyleProject a = r.createFreeStyleProject("a");
        String id = ItemUuids.pin(a);
        String xml = config(a);
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        AtomicReference<TopLevelItem> imported = new AtomicReference<>();
        g.whileListed = () -> { // once the items at the top are listed, a among them
            a.delete();
            imported.set(r.jenkins.createProjectFromXML("b", new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))));
            return null;
        };
        ItemUuids.reindex();
        assertNotNull(imported.get());
        assertEquals(id, imported.get().getItemUuid());
        assertSame(imported.get(), ItemUuids.get(id));
    }

    @Test
    void aFolderMovedByAListenerToItsRenameKeepsTheIdentitiesOfItsItems() throws Exception {
        HookedFolder f = r.jenkins.createProject(HookedFolder.class, "f");
        String id = ItemUuids.pin(f.createProject(FreeStyleProject.class, "c"));
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        g.reloads = true;
        MovesFolderWhenRenamed.to = g;
        f.rename("f2"); // its listeners move it, once it is indexed at its new name, before c is told of the rename
        MockFolder moved = (MockFolder) g.getItem("f2");
        assertNotNull(moved);
        assertNotSame(f, moved);
        Item c = moved.getItem("c");
        assertEquals(id, c.getItemUuid());
        assertSame(c, ItemUuids.get(id));
    }

    /** Moves folder f2 once it is renamed so, after it is indexed at its new name. */
    @TestExtension("aFolderMovedByAListenerToItsRenameKeepsTheIdentitiesOfItsItems")
    public static final class MovesFolderWhenRenamed extends ItemListener {
        static volatile HookedFolder to;

        @Override
        public void onLocationChanged(Item item, String oldFullName, String newFullName) {
            HookedFolder g = to;
            if (g != null && item instanceof HookedFolder f && newFullName.equals("f2")) {
                to = null;
                for (ItemListener l : ItemListener.all()) { // the index's listener first, as it may be run
                    if (l.getClass().getName().equals(ItemUuids.class.getName() + "$Listener")) {
                        l.onLocationChanged(item, oldFullName, newFullName);
                    }
                }
                try {
                    Items.move(f, g);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }
    }

    @Test
    void theItemsOfAFolderThatFailsToReloadKeepTheirIdentities() throws Exception {
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        FreeStyleProject c = g.createProject(FreeStyleProject.class, "c");
        String id = ItemUuids.pin(c);
        g.reloadsItems = true;
        g.afterLoad = () -> { // once its items are new objects
            throw new IllegalStateException("fails");
        };
        assertThrows(IOException.class, g::doReload);
        Item now = g.getItem("c");
        assertNotSame(c, now);
        assertEquals(id, now.getItemUuid());
        assertSame(now, ItemUuids.get(id));
    }

    @Test
    void anIdentityNotSavedIsKeptWhenItemsAreIndexedAgainAsItsFolderLoadsIt() throws Exception {
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        FreeStyleProject c = g.createProject(FreeStyleProject.class, "c");
        String id;
        try (BulkChange bc = new BulkChange(c)) {
            id = ItemUuids.pin(c);
        } // not committed, so not saved: the new object is loaded without it
        g.reloadsItems = true;
        g.afterLoad = () -> { // indexing the new object under the identity derived from its name
            ItemUuids.reindex();
            return null;
        };
        g.doReload();
        FreeStyleProject now = (FreeStyleProject) g.getItem("c");
        assertNotSame(c, now);
        assertEquals(id, now.getItemUuid());
        assertSame(now, ItemUuids.get(id));
        assertThat(config(now), containsString("<itemUuid>" + id + "</itemUuid>"));
    }

    @Test
    void anIdentityPinnedInACommittedBulkChangeIsNotSavedAgain() throws Exception {
        FreeStyleProject c = r.createFreeStyleProject("c");
        String id;
        try (BulkChange bc = new BulkChange(c)) {
            id = ItemUuids.pin(c);
            bc.commit();
        }
        assertThat(config(c), containsString("<itemUuid>" + id + "</itemUuid>"));
        CountsSaves.saves.set(0);
        assertEquals(id, ItemUuids.pin(c));
        assertEquals(0, CountsSaves.saves.get());
    }

    /** Counts the saves of jobs. */
    @TestExtension("anIdentityPinnedInACommittedBulkChangeIsNotSavedAgain")
    public static final class CountsSaves extends SaveableListener {
        static final AtomicInteger saves = new AtomicInteger();

        @Override
        public void onChange(Saveable o, XmlFile file) {
            if (o instanceof FreeStyleProject) {
                saves.incrementAndGet();
            }
        }
    }

    @Test
    void overlappingReloadsOfAFolderKeepTheIdentitiesOfItsItemsUntilTheLastEnds() throws Exception {
        HookedFolder g = r.jenkins.createProject(HookedFolder.class, "g");
        FreeStyleProject c = g.createProject(FreeStyleProject.class, "c");
        String id = ItemUuids.pin(c);
        String xml = config(c);
        g.reloadsItems = true;
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        AtomicReference<TopLevelItem> imported = new AtomicReference<>();
        FutureTask<Void> second = new FutureTask<>(() -> {
            g.doReload();
            return null;
        });
        g.afterLoad = () -> { // the first reload, its items new objects: a second starts, and waits before it makes others
            g.beforeLoad = () -> {
                started.countDown();
                if (!go.await(30, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("not let go");
                }
                return null;
            };
            g.afterLoad = () -> { // the second, once the first ended: another item imported with the identity
                imported.set(r.jenkins.createProjectFromXML("b", new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))));
                return null;
            };
            new Thread(second, "second reload").start();
            if (!started.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("not started");
            }
            return null;
        };
        g.doReload();
        go.countDown();
        second.get(30, TimeUnit.SECONDS);
        assertNotNull(imported.get());
        assertNotEquals(id, imported.get().getItemUuid());
        Item now = g.getItem("c");
        assertNotSame(c, now);
        assertEquals(id, now.getItemUuid());
        assertSame(now, ItemUuids.get(id));
    }

    @Test
    void anItemPinnedWhileTheConfigurationIsReloadedKeepsItsIdentity() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("p");
        p.addProperty(new HeldUpWriting());
        FutureTask<String> pin = new FutureTask<>(() -> ItemUuids.pin(p));
        Thread pinner = new Thread(pin, "pinner");
        HeldUpWriting.writing = new CountDownLatch(1);
        HeldUpWriting.written = new CountDownLatch(1);
        HeldUpWriting.writer = pinner;
        pinner.start();
        assertTrue(HeldUpWriting.writing.await(30, TimeUnit.SECONDS), "its new identity is being written");
        r.jenkins.reload(); // a new object, loaded from the configuration written before
        HeldUpWriting.written.countDown();
        String id = pin.get(30, TimeUnit.SECONDS);
        Item now = r.jenkins.getItem("p");
        assertNotSame(p, now);
        assertEquals(id, now.getItemUuid());
        assertSame(now, ItemUuids.get(id));
        assertThat(config(now), containsString("<itemUuid>" + id + "</itemUuid>"));
    }

    /** Runs a hook, then fails, as the job it is in is loaded. */
    public static final class FailsToLoad extends JobProperty<FreeStyleProject> {
        static volatile HookedFolder.Callable hook;

        @Override
        protected void setOwner(FreeStyleProject owner) {
            super.setOwner(owner);
            HookedFolder.Callable h = hook;
            hook = null;
            if (h != null) {
                try {
                    h.call();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                throw new IllegalStateException("fails to load");
            }
        }

        @TestExtension({"aPinMadeWhileAnItemIsReloadedIsKeptIfTheReloadFails", "anIdentityReadAndPinnedWhileAnItemIsReloadedIsKeptIfTheReloadFails"})
        public static final class DescriptorImpl extends JobPropertyDescriptor {}
    }

    @Test
    void aReindexWhileConfigurationIsReadIntoAnItemKeepsTheIdentitiesChecked() throws Exception {
        FreeStyleProject a = r.createFreeStyleProject("a");
        String id = ItemUuids.pin(a);
        FreeStyleProject z = r.createFreeStyleProject("z");
        String taken = ItemUuids.pin(z);
        a.setItemUuid(null); // as configuration without it is read into it
        try {
            ItemUuids.reindex();
            assertEquals(id, a.getItemUuid());
            assertSame(a, ItemUuids.get(id));
        } finally {
            a.setItemUuid(id);
        }
        a.setItemUuid(taken); // as configuration with another's is read into it, not checked yet
        try {
            ItemUuids.reindex(); // a found first
            assertEquals(id, a.getItemUuid());
            assertEquals(taken, z.getItemUuid());
            assertSame(z, ItemUuids.get(taken));
        } finally {
            a.setItemUuid(id);
        }
    }

    @Test
    void theIdentityAnItemAnswersWithIsTheOneChecked() throws Exception {
        String taken = ItemUuids.pin(r.createFreeStyleProject("q"));
        FreeStyleProject a = r.createFreeStyleProject("a");
        String id = ItemUuids.pin(a);
        synchronized (a) { // as updateByXml reads configuration into it: its identity cleared, then another's, not checked yet
            try {
                a.setItemUuid(null);
                assertEquals(id, a.getItemUuid());
                a.setItemUuid(taken);
                assertEquals(id, a.getItemUuid());
            } finally {
                a.setItemUuid(id);
            }
        }
    }

    @Test
    void theIdentityAnItemAnswersWithStaysWhileConfigurationIsPosted() throws Exception {
        FreeStyleProject p = r.createFreeStyleProject("p");
        String id = ItemUuids.pin(p);
        List<String> seen = new CopyOnWriteArrayList<>();
        AtomicBoolean posting = new AtomicBoolean(true);
        Thread reader = new Thread(() -> { // as a build keying what it keeps by its job's identity
            while (posting.get()) {
                String read = p.getItemUuid();
                if (!id.equals(read)) {
                    seen.add(read);
                }
            }
        });
        reader.start();
        try {
            for (int i = 0; i < 200; i++) { // without an identity, as the configuration form posts it
                p.updateByXml(new StreamSource(new ByteArrayInputStream(("<project><description>" + i + "</description></project>").getBytes(StandardCharsets.UTF_8))));
            }
        } finally {
            posting.set(false);
            reader.join();
        }
        assertEquals(Set.of(), Set.copyOf(seen), "read " + seen.size() + " times");
        assertEquals(id, p.getItemUuid());
    }

    /** A folder that can do something as an item is moved into it, or have a new object of the item moved. */
    public static final class HookedFolder extends MockFolder {
        transient Callable beforeAdd;
        transient AfterAdd afterAdd;
        transient boolean reloads;
        transient Callable afterLoad;
        transient boolean reloadsItems;
        transient Callable whileRenamed;
        transient Callable whileListed;
        transient Callable beforeLoad;
        transient volatile Error saveFails;
        /** How many more saves of any of these may be made before one throws a {@link LinkageError}; any if negative. */
        static volatile int savesBeforeError = -1;

        HookedFolder(ItemGroup<?> parent, String name) {
            super(parent, name);
        }

        void rename(String newName) throws IOException {
            renameTo(newName);
        }

        @Override
        public synchronized void save() throws IOException {
            Error fails = saveFails;
            if (fails != null) {
                saveFails = null;
                throw fails;
            }
            int left = savesBeforeError;
            if (left == 0) {
                savesBeforeError = -1;
                throw new LinkageError("cannot be saved");
            }
            if (left > 0) {
                savesBeforeError = left - 1;
            }
            super.save();
        }

        @Override
        public Collection<TopLevelItem> getItems(Predicate<TopLevelItem> pred) {
            Callable hook = whileListed;
            whileListed = null;
            if (hook != null) {
                try {
                    hook.call();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
            return super.getItems(pred);
        }

        @Override
        protected void doSetName(String name) {
            Callable hook = whileRenamed; // with the rename noted, before its directory is moved
            whileRenamed = null;
            if (hook != null) {
                try {
                    hook.call();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
            super.doSetName(name);
        }

        @Override
        public void onLoad(ItemGroup<? extends Item> parent, String name) throws IOException {
            Callable before = beforeLoad;
            beforeLoad = null;
            if (before != null) {
                try {
                    before.call();
                } catch (Exception e) {
                    throw new IOException(e);
                }
            }
            super.onLoad(parent, name);
            if (reloadsItems) { // new objects of its items, as a folder may make (core's keeps them)
                for (TopLevelItem item : new ArrayList<>(getItems())) {
                    TopLevelItem loaded = (TopLevelItem) Items.load(this, item.getRootDir());
                    remove(item);
                    super.add(loaded, item.getName());
                }
            }
            Callable hook = afterLoad;
            afterLoad = null;
            if (hook != null) {
                try {
                    hook.call();
                } catch (Exception e) {
                    throw new IOException(e);
                }
            }
        }

        @Override
        @SuppressWarnings("unchecked")
        public synchronized <I extends TopLevelItem> I add(I item, String name) throws IOException {
            Callable hook = beforeAdd;
            beforeAdd = null;
            if (hook != null) {
                try {
                    hook.call();
                } catch (Exception e) {
                    throw new IOException(e);
                }
            }
            if (reloads) {
                item = (I) Items.load(this, getRootDirFor(item));
            }
            I added = super.add(item, name);
            AfterAdd after = afterAdd;
            afterAdd = null;
            if (after != null) { // found here, before the move ends
                try {
                    after.call(added);
                } catch (Exception e) {
                    throw new IOException(e);
                }
            }
            return added;
        }

        @Override
        public TopLevelItemDescriptor getDescriptor() {
            return Jenkins.get().getDescriptorByType(DescriptorImpl.class);
        }

        interface Callable {
            Object call() throws Exception;
        }

        interface AfterAdd {
            void call(TopLevelItem added) throws Exception;
        }

        @TestExtension({"anItemMadeWhereAnItemWasMovedFromDoesNotTakeItsIdentity", "anItemMovedToAFolderThatLoadsItAgainKeepsItsIdentity",
                "anIdentityPinnedButNotSavedIsKeptWhenMovedToAFolderThatLoadsItAgain",
                "anItemMadeWhereAnItemInAMovedFolderWasDoesNotTakeItsIdentity", "theItemsInAFolderMovedToAFolderThatLoadsItAgainKeepTheirIdentities",
                "anItemMadeInAFolderMadeWhereAMovedFolderWasDoesNotGiveItsIdentityToTheMovedFoldersItem",
                "anItemPinnedAsAFolderThatLoadsItAgainHasItKeepsItsIdentity", "anIdentityNotSavedIsSavedWhenAMoveGivesItBack",
                "anItemWithTheIdentityOfAMovingItemElsewhereDoesNotTakeIt", "anItemPinnedWhileItIsMovedIsSavedWhereItIsMoved",
                "anUnpinnedItemPinnedAsAFolderThatLoadsItAgainHasItKeepsTheIdentityPinned", "anItemsIdentityIsNotTakenWhileItsFolderLoadsIt",
                "pinningADeletedOrMovedAwayObjectDoesNotBringItBack",
                "aFolderRenamedWhileAnItemInItIsPinnedWaitsForItsSave", "anIdentityNotSavedIsKeptWhenItsFolderLoadsItAgain",
                "aFolderRenamedWhileASaveListenerPinsItDoesNotDeadlock", "anItemPinnedAsItsFolderLoadsItAgainKeepsItsIdentity",
                "anIdentityNotSavedIsKeptWhenAFolderMovedLoadsItAgain", "anItemDeletedBeforeItsDeferredSaveIsNotBroughtBack",
                "pinningAMovedItemsNewObjectGivesItTheIdentityTheMoveDoes", "aDeferredSaveOfAnObjectLoadedAgainDoesNotOverwriteTheNewOne",
                "overlappingRenamesOfAFolderSaveWhatWasPinnedDuringThem", "aSaveListenerPinningAnItemWhoseIdentityIsHandedOnGetsThatIdentity",
                "anItemCreatedWhileItemsAreIndexedAgainIsFound", "pinningAnObjectWhoseReplacementFailedToSaveTheIdentitySavesItThere",
                "anItemImportedAfterAReindexDuringAMoveDoesNotTakeTheMovedItemsIdentity",
                "aSaveListenerPinningAMovedItemLoadedWithAnOlderIdentityGetsTheOneHandedOn",
                "anItemMovedByAListenerToItsFoldersRenameKeepsItsIdentity", "aFolderUpdatedFromXmlThatLoadsItsItemsAgainKeepsTheirIdentities",
                "anItemDeletedAndImportedAgainWhileItemsAreIndexedAgainKeepsItsIdentity",
                "aFolderMovedByAListenerToItsRenameKeepsTheIdentitiesOfItsItems", "theItemsOfAFolderThatFailsToReloadKeepTheirIdentities",
                "anIdentityNotSavedIsKeptWhenItemsAreIndexedAgainAsItsFolderLoadsIt",
                "overlappingReloadsOfAFolderKeepTheIdentitiesOfItsItemsUntilTheLastEnds",
                "aSiblingUpdatedBeforeTheIdentityHandedOnToItIsRestoredKeepsIt",
                "pinningAMovedItemAfterItsNewObjectGivesTheNewObjectsIdentity", "anItemWhosePinThrowsAnErrorCanStillBeMoved",
                "anImportWhoseSaveThrowsAnErrorIsNotMade", "aCopyWhoseSaveThrowsAnErrorIsUndone"})
        public static final class DescriptorImpl extends TopLevelItemDescriptor {
            @Override
            public TopLevelItem newInstance(ItemGroup parent, String name) {
                return new HookedFolder(parent, name);
            }
        }
    }
}
