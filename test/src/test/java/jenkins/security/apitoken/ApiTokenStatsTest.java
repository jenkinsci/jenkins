/*
 * The MIT License
 *
 * Copyright (c) 2018, CloudBees, Inc.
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

package jenkins.security.apitoken;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.xml.HasXPath.hasXPath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import hudson.ExtensionList;
import hudson.Util;
import hudson.model.User;
import hudson.model.UserProperty;
import hudson.model.UserPropertyDescriptor;
import hudson.util.DaemonThreadFactory;
import java.io.File;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.logging.Logger;
import jenkins.security.ApiTokenProperty;
import net.sf.json.JSONObject;
import org.htmlunit.FailingHttpStatusCodeException;
import org.htmlunit.HttpMethod;
import org.htmlunit.Page;
import org.htmlunit.WebRequest;
import org.htmlunit.html.HtmlPage;
import org.htmlunit.html.HtmlSpan;
import org.htmlunit.util.NameValuePair;
import org.htmlunit.xml.XmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.JenkinsRule.WebClient;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class ApiTokenStatsTest {

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    @Test
    void usesAfterTheFinalWriteAreWrittenAsTheyHappen() throws Exception {
        User u = User.getById("foo", true);
        u.save();
        ApiTokenStats tokenStats = u.getProperty(ApiTokenProperty.class).getTokenStats();
        File statsFile = new File(u.getUserFolder(), "apiTokenStats.xml");

        tokenStats.updateUsageForId("token");
        assertFalse(statsFile.exists(), "uses are not written straight away");

        // as when Jenkins stops
        ApiTokenStats.savePendingUsesOfAll();
        assertEquals(1, ApiTokenStats.internalLoad(u.getUserFolder()).findTokenStatsById("token").getUseCounter());

        tokenStats.updateUsageForId("token");
        assertEquals(2, ApiTokenStats.internalLoad(u.getUserFolder()).findTokenStatsById("token").getUseCounter());
    }

    @Test
    void deletingAUserStopsItsStatisticsWriting() throws Exception {
        User u = User.getById("foo", true);
        u.save();
        File userFolder = u.getUserFolder();
        u.getProperty(ApiTokenProperty.class).getTokenStats().updateUsageForId("token");

        ApiTokenStats tokenStats = u.getProperty(ApiTokenProperty.class).getTokenStats();
        u.delete();
        // as from a request that authenticated before the user was deleted
        tokenStats.updateUsageForId("token");
        ApiTokenStats.savePendingUsesOfAll();
        assertFalse(userFolder.exists());
    }

    @Test
    void roundtrip() throws Exception {
        j.jenkins.setCrumbIssuer(null);
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        User u = User.getById("foo", true);

        ApiTokenProperty t = u.getProperty(ApiTokenProperty.class);
        assertNotNull(t.getTokenStore());
        assertNotNull(t.getTokenStats());

        // test the authentication via Token
        WebClient wc = j.createWebClient()
                .withBasicCredentials(u.getId())
                .withThrowExceptionOnFailingStatusCode(false);

        final String TOKEN_NAME = "New Token Name";

        WebRequest request = new WebRequest(new URI(j.getURL() + "user/" + u.getId() + "/descriptorByName/" + ApiTokenProperty.class.getName() + "/generateNewToken").toURL(), HttpMethod.POST);
        request.setRequestParameters(List.of(new NameValuePair("newTokenName", TOKEN_NAME)));

        Page page = wc.getPage(request);
        assertEquals(200, page.getWebResponse().getStatusCode());
        String responseContent = page.getWebResponse().getContentAsString();
        JSONObject jsonObject = JSONObject.fromObject(responseContent);
        JSONObject jsonData = jsonObject.getJSONObject("data");
        String tokenName = jsonData.getString("tokenName");
        String tokenValue = jsonData.getString("tokenValue");
        String tokenUuid = jsonData.getString("tokenUuid");

        assertEquals(TOKEN_NAME, tokenName);

        WebClient restWc = j.createWebClient().withBasicCredentials(u.getId(), tokenValue);
        checkUserIsConnected(restWc, u.getId());

        HtmlPage config = wc.goTo(u.getUrl() + "/security/");
        assertEquals(200, config.getWebResponse().getStatusCode());
        assertThat(config.getWebResponse().getContentAsString(), containsString(tokenUuid));
        assertThat(config.getWebResponse().getContentAsString(), containsString(tokenName));

        final int NUM_CALL_WITH_TOKEN = 5;
        // one is already done with checkUserIsConnected
        for (int i = 1; i < NUM_CALL_WITH_TOKEN; i++) {
            restWc.goToXml("whoAmI/api/xml");
        }

        HtmlPage configWithStats = wc.goTo(u.getUrl() + "/security/");
        assertEquals(200, configWithStats.getWebResponse().getStatusCode());
        HtmlSpan useCounterSpan = configWithStats.getDocumentElement().getOneHtmlElementByAttribute("span", "class", "token-use-counter");
        assertThat(useCounterSpan.getTextContent(), containsString("" + NUM_CALL_WITH_TOKEN));

        revokeToken(wc, u.getId(), tokenUuid);

        // token is no more valid
        checkUserIsNotConnected(restWc);

        HtmlPage configWithoutToken = wc.goTo(u.getUrl() + "/security/");
        assertEquals(200, configWithoutToken.getWebResponse().getStatusCode());
        assertThat(configWithoutToken.getWebResponse().getContentAsString(), not(containsString(tokenUuid)));
        assertThat(configWithoutToken.getWebResponse().getContentAsString(), not(containsString(tokenName)));
    }

    @Test
    void nonCanonicalUserLoadDoesNotRetireCanonicalStats() throws Exception {
        User canonical = User.getById("foo", true);
        canonical.save();
        File userFolder = canonical.getUserFolder();
        ApiTokenStats canonicalStats = canonical.getProperty(ApiTokenProperty.class).getTokenStats();
        canonicalStats.updateUsageForId("token");
        canonicalStats.save();
        canonicalStats.updateUsageForId("token");

        User nonCanonical = mock(User.class);
        when(nonCanonical.getId()).thenReturn(canonical.getId());
        when(nonCanonical.getUserFolder()).thenReturn(userFolder);

        ApiTokenStats nonCanonicalStats = ApiTokenStats.load(nonCanonical);
        nonCanonicalStats.updateUsageForId("other");
        nonCanonicalStats.save();

        // Verify disk state directly before canonicalStats saves again so neither flush/retirement nor non-canonical writes occurred.
        ApiTokenStats onDiskBeforeCanonicalSave =
                (ApiTokenStats) ApiTokenStats.getConfigFile(userFolder).read();
        assertEquals(1, onDiskBeforeCanonicalSave.findTokenStatsById("token").getUseCounter());
        assertEquals(0, onDiskBeforeCanonicalSave.findTokenStatsById("other").getUseCounter());

        canonicalStats.updateUsageForId("token");
        canonicalStats.save();
        ApiTokenStats onDiskAfterCanonicalSave =
                (ApiTokenStats) ApiTokenStats.getConfigFile(userFolder).read();
        assertEquals(3, onDiskAfterCanonicalSave.findTokenStatsById("token").getUseCounter());
        assertEquals(0, onDiskAfterCanonicalSave.findTokenStatsById("other").getUseCounter());
    }

    @Test
    void scanAllWithAlreadyCachedUserPreservesAndHandsOverApiTokenStats() throws Exception {
        String persistedId = "scan-cached-persisted";
        User initial = User.getById(persistedId, true);
        assertNotNull(initial);
        initial.save();
        ApiTokenProperty initialProperty = initial.getProperty(ApiTokenProperty.class);
        TokenUuidAndPlainValue token = initialProperty.generateNewToken("persisted-token");
        assertTrue(initialProperty.matchesPassword(token.plainValue));
        assertTrue(initialProperty.matchesPassword(token.plainValue));
        ApiTokenStats initialStats = initialProperty.getTokenStats();
        initialStats.save();

        User.AllUsers.scanAll();
        User scanned = User.getById(persistedId, false);
        assertNotNull(scanned);
        ApiTokenProperty scannedProperty = scanned.getProperty(ApiTokenProperty.class);
        assertEquals(2, scannedProperty.getTokenStats().findTokenStatsById(token.tokenUuid).getUseCounter());

        assertTrue(scannedProperty.matchesPassword(token.plainValue));
        scannedProperty.getTokenStats().save();

        // Stale reference must no longer overwrite the scanned canonical user's statistics.
        initialStats.updateUsageForId(token.tokenUuid);
        initialStats.save();
        ApiTokenStats onDisk = (ApiTokenStats) ApiTokenStats.getConfigFile(initial.getUserFolder()).read();
        assertEquals(3, onDisk.findTokenStatsById(token.tokenUuid).getUseCounter());

        String pendingId = "scan-cached-pending";
        User pendingInitial = User.getById(pendingId, true);
        assertNotNull(pendingInitial);
        pendingInitial.save();
        File pendingFolder = pendingInitial.getUserFolder();
        Path pendingStatsPath = ApiTokenStats.getConfigFile(pendingFolder).getFile().toPath();
        ApiTokenProperty pendingProperty = pendingInitial.getProperty(ApiTokenProperty.class);
        TokenUuidAndPlainValue pendingToken = pendingProperty.generateNewToken("pending-token");
        Files.createDirectories(pendingStatsPath.resolve("blocker"));
        try {
            assertTrue(pendingProperty.matchesPassword(pendingToken.plainValue));
            pendingProperty.getTokenStats().save();

            User.AllUsers.scanAll();
            User pendingScanned = User.getById(pendingId, false);
            assertNotNull(pendingScanned);

            Util.deleteRecursive(pendingStatsPath.toFile());
            ApiTokenProperty pendingScannedProperty = pendingScanned.getProperty(ApiTokenProperty.class);
            assertTrue(pendingScannedProperty.matchesPassword(pendingToken.plainValue));
            pendingScannedProperty.getTokenStats().save();

            ApiTokenStats recoveredDisk = (ApiTokenStats) ApiTokenStats.getConfigFile(pendingFolder).read();
            assertEquals(2, recoveredDisk.findTokenStatsById(pendingToken.tokenUuid).getUseCounter());
        } finally {
            Util.deleteRecursive(pendingStatsPath.toFile());
        }
    }

    @Test
    void concurrentReloadAndGetByIdAfterFailedFlushPreservesActiveStats() throws Exception {
        String targetId = "reload-create-failed-flush";
        User initial = User.getById(targetId, true);
        assertNotNull(initial);
        initial.save();
        File userFolder = initial.getUserFolder();
        Path statsPath = ApiTokenStats.getConfigFile(userFolder).getFile().toPath();
        ApiTokenProperty initialProperty = initial.getProperty(ApiTokenProperty.class);
        TokenUuidAndPlainValue token = initialProperty.generateNewToken("reload-token");

        Files.createDirectories(statsPath.resolve("blocker"));
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch reloadPaused = new CountDownLatch(1);
        CountDownLatch allowReloadResume = new CountDownLatch(1);
        UserPropertyDescriptor pauseProperty = new UserPropertyDescriptor(PauseOnSetUserProperty.class) {
            @Override
            public UserProperty newInstance(User user) {
                return targetId.equals(user.getId()) ? new PauseOnSetUserProperty() : null;
            }
        };
        PauseOnSetUserProperty.hook = user -> {
            if (targetId.equals(user.getId()) && calls.getAndIncrement() == 0) {
                pauseAt(reloadPaused, allowReloadResume);
            }
        };

        ExtensionList<UserPropertyDescriptor> descriptors = UserProperty.all();
        descriptors.size();
        descriptors.add(pauseProperty);
        ExecutorService executor = Executors.newSingleThreadExecutor(new DaemonThreadFactory());
        try {
            assertTrue(initialProperty.matchesPassword(token.plainValue));
            initialProperty.getTokenStats().save();

            final Future<Void> reloadFuture = executor.submit(() -> {
                User.reload();
                return null;
            });
            assertTrue(reloadPaused.await(10, TimeUnit.SECONDS));

            User concurrentCreator = User.getById(targetId, true);
            assertNotNull(concurrentCreator);

            allowReloadResume.countDown();
            reloadFuture.get(10, TimeUnit.SECONDS);

            Util.deleteRecursive(statsPath.toFile());
            User canonical = User.getById(targetId, false);
            assertNotNull(canonical);
            ApiTokenProperty canonicalProperty = canonical.getProperty(ApiTokenProperty.class);
            assertTrue(canonicalProperty.matchesPassword(token.plainValue));
            canonicalProperty.getTokenStats().save();

            ApiTokenStats onDisk = (ApiTokenStats) ApiTokenStats.getConfigFile(userFolder).read();
            assertEquals(2, onDisk.findTokenStatsById(token.tokenUuid).getUseCounter());
        } finally {
            PauseOnSetUserProperty.hook = null;
            allowReloadResume.countDown();
            executor.shutdownNow();
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                Logger.getLogger(ApiTokenStatsTest.class.getName())
                        .warning("Timed out waiting for reload worker to terminate");
            }
            descriptors.remove(pauseProperty);
            Util.deleteRecursive(statsPath.toFile());
        }
    }

    @Test
    void discardedCandidateAfterFailedFlushDoesNotScheduleRetryOverWinner() throws Exception {
        String targetId = "loser-retry-after-failed-flush";
        int previousDelay = ApiTokenStats.SAVE_DELAY_SECONDS;
        ApiTokenStats.SAVE_DELAY_SECONDS = 1;

        User initial = User.getById(targetId, true);
        assertNotNull(initial);
        initial.save();
        File userFolder = initial.getUserFolder();
        Path statsPath = ApiTokenStats.getConfigFile(userFolder).getFile().toPath();
        ApiTokenProperty initialProperty = initial.getProperty(ApiTokenProperty.class);
        TokenUuidAndPlainValue tokenA = initialProperty.generateNewToken("token-a");

        Files.createDirectories(statsPath.resolve("blocker"));
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch reloadPaused = new CountDownLatch(1);
        CountDownLatch allowReloadResume = new CountDownLatch(1);
        CountDownLatch loserPaused = new CountDownLatch(1);
        CountDownLatch allowLoserResume = new CountDownLatch(1);

        UserPropertyDescriptor pauseProperty = new UserPropertyDescriptor(PauseOnSetUserProperty.class) {
            @Override
            public UserProperty newInstance(User user) {
                return targetId.equals(user.getId()) ? new PauseOnSetUserProperty() : null;
            }
        };
        PauseOnSetUserProperty.hook = user -> {
            if (!targetId.equals(user.getId())) {
                return;
            }
            int call = calls.getAndIncrement();
            if (call == 0) {
                pauseAt(reloadPaused, allowReloadResume);
            } else if (call == 1) {
                pauseAt(loserPaused, allowLoserResume);
            }
        };

        ExtensionList<UserPropertyDescriptor> descriptors = UserProperty.all();
        descriptors.size();
        descriptors.add(pauseProperty);
        ExecutorService executor = Executors.newFixedThreadPool(2, new DaemonThreadFactory());
        try {
            assertTrue(initialProperty.matchesPassword(tokenA.plainValue));
            initialProperty.getTokenStats().save();

            final Future<Void> reloadFuture = executor.submit(() -> {
                User.reload();
                return null;
            });
            assertTrue(reloadPaused.await(10, TimeUnit.SECONDS));

            Future<User> loserFuture = executor.submit(() -> User.getById(targetId, true));
            assertTrue(loserPaused.await(10, TimeUnit.SECONDS));

            User winner = User.getById(targetId, true);
            assertNotNull(winner);

            Util.deleteRecursive(statsPath.toFile());
            ApiTokenProperty winnerProperty = winner.getProperty(ApiTokenProperty.class);
            TokenUuidAndPlainValue tokenB = winnerProperty.generateNewToken("token-b");
            winner.save();
            assertTrue(winnerProperty.matchesPassword(tokenB.plainValue));
            winnerProperty.getTokenStats().save();

            allowLoserResume.countDown();
            assertSame(winner, loserFuture.get(10, TimeUnit.SECONDS));

            allowReloadResume.countDown();
            reloadFuture.get(10, TimeUnit.SECONDS);

            // Wait past SAVE_DELAY_SECONDS so any stray retry scheduled by the discarded candidate would run.
            Thread.sleep(1500);
            ApiTokenStats onDisk = (ApiTokenStats) ApiTokenStats.getConfigFile(userFolder).read();
            assertEquals(1, onDisk.findTokenStatsById(tokenA.tokenUuid).getUseCounter());
            assertEquals(1, onDisk.findTokenStatsById(tokenB.tokenUuid).getUseCounter());
        } finally {
            PauseOnSetUserProperty.hook = null;
            allowLoserResume.countDown();
            allowReloadResume.countDown();
            executor.shutdownNow();
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                Logger.getLogger(ApiTokenStatsTest.class.getName())
                        .warning("Timed out waiting for concurrent retry test workers to terminate");
            }
            descriptors.remove(pauseProperty);
            ApiTokenStats.SAVE_DELAY_SECONDS = previousDelay;
            Util.deleteRecursive(statsPath.toFile());
        }
    }

    @Test
    void deleteDuringConcurrentLoadRetiresPendingStats() throws Exception {
        String targetId = "delete-during-load";
        User initial = User.getById(targetId, true);
        assertNotNull(initial);
        initial.save();
        Path statsPath = ApiTokenStats.getConfigFile(initial.getUserFolder()).getFile().toPath();
        ApiTokenProperty initialProperty = initial.getProperty(ApiTokenProperty.class);
        TokenUuidAndPlainValue token = initialProperty.generateNewToken("delete-token");
        ApiTokenStats previousStats = initialProperty.getTokenStats();

        Files.createDirectories(statsPath.resolve("blocker"));
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch loadPaused = new CountDownLatch(1);
        CountDownLatch allowLoadResume = new CountDownLatch(1);
        UserPropertyDescriptor pauseProperty = new UserPropertyDescriptor(PauseOnSetUserProperty.class) {
            @Override
            public UserProperty newInstance(User user) {
                return targetId.equals(user.getId()) ? new PauseOnSetUserProperty() : null;
            }
        };
        PauseOnSetUserProperty.hook = user -> {
            if (targetId.equals(user.getId()) && calls.getAndIncrement() == 0) {
                pauseAt(loadPaused, allowLoadResume);
            }
        };

        ExtensionList<UserPropertyDescriptor> descriptors = UserProperty.all();
        descriptors.size();
        descriptors.add(pauseProperty);
        ExecutorService executor = Executors.newSingleThreadExecutor(new DaemonThreadFactory());
        try {
            assertTrue(initialProperty.matchesPassword(token.plainValue));
            previousStats.save();
            assertTrue(previousStats.hasPendingSaves());

            Future<Void> loadFuture = executor.submit(() -> {
                initial.load();
                return null;
            });
            assertTrue(loadPaused.await(10, TimeUnit.SECONDS));

            initial.delete();
            assertFalse(previousStats.hasPendingSaves());

            User recreated = User.getById(targetId, true);
            assertNotNull(recreated);
            recreated.save();

            allowLoadResume.countDown();
            loadFuture.get(10, TimeUnit.SECONDS);

            previousStats.updateUsageForId(token.tokenUuid);
            previousStats.save();
            ApiTokenStats recreatedStats = recreated.getProperty(ApiTokenProperty.class).getTokenStats();
            recreatedStats.save();

            ApiTokenStats onDisk = (ApiTokenStats) ApiTokenStats.getConfigFile(recreated.getUserFolder()).read();
            assertEquals(0, onDisk.findTokenStatsById(token.tokenUuid).getUseCounter());
        } finally {
            PauseOnSetUserProperty.hook = null;
            allowLoadResume.countDown();
            executor.shutdownNow();
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                Logger.getLogger(ApiTokenStatsTest.class.getName())
                        .warning("Timed out waiting for concurrent load/delete worker to terminate");
            }
            descriptors.remove(pauseProperty);
            Util.deleteRecursive(statsPath.toFile());
        }
    }

    private static void pauseAt(CountDownLatch paused, CountDownLatch resume) {
        paused.countDown();
        try {
            assertTrue(resume.await(10, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private static final class PauseOnSetUserProperty extends UserProperty {
        private static volatile Consumer<User> hook;

        @Override
        protected void setUser(User u) {
            super.setUser(u);
            var h = hook;
            if (h != null) {
                h.accept(u);
            }
        }
    }

    private void checkUserIsConnected(WebClient wc, String username) throws Exception {
        XmlPage xmlPage = wc.goToXml("whoAmI/api/xml");
        assertThat(xmlPage, hasXPath("//name", is(username)));
        assertThat(xmlPage, hasXPath("//anonymous", is("false")));
        assertThat(xmlPage, hasXPath("//authenticated", is("true")));
        assertThat(xmlPage, hasXPath("//authority", is("authenticated")));
    }

    private void checkUserIsNotConnected(WebClient wc) {
        FailingHttpStatusCodeException e = assertThrows(FailingHttpStatusCodeException.class, () -> wc.goToXml("whoAmI/api/xml"));
        assertEquals(401, e.getStatusCode());
    }

    private void revokeToken(WebClient wc, String login, String tokenUuid) throws Exception {
        WebRequest request = new WebRequest(
                new URL(j.getURL(), "user/" + login + "/descriptorByName/" + ApiTokenProperty.class.getName() + "/revoke/?tokenUuid=" + tokenUuid),
                HttpMethod.POST
        );
        Page p = wc.getPage(request);
        assertEquals(200, p.getWebResponse().getStatusCode());
    }
}
