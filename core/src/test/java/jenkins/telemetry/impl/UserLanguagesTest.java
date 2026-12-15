package jenkins.telemetry.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import jenkins.telemetry.Telemetry;
import net.sf.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

class UserLanguagesTest {

    private UserLanguages userLanguages;
    private UserLanguages.AcceptLanguageFilter filter;

    @BeforeEach
    void setUp() {
        userLanguages = new UserLanguages();
        filter = new UserLanguages.AcceptLanguageFilter();
        userLanguages.createContent();
    }

    @AfterEach
    void tearDown() {
        userLanguages.createContent();
    }

    @Test
    void emptyWhenNoRequests() {
        assertNull(userLanguages.createContent());
    }

    @Test
    void ignoresDisabledTelemetryAndMissingHeader() throws Exception {
        HttpServletRequest reqWithLang = mock(HttpServletRequest.class);
        when(reqWithLang.getHeader("Accept-Language")).thenReturn("en-US");
        HttpServletRequest reqWithoutLang = mock(HttpServletRequest.class);
        when(reqWithoutLang.getHeader("Accept-Language")).thenReturn(null);
        HttpServletResponse rsp = mock(HttpServletResponse.class);

        try (MockedStatic<Telemetry> telemetry = mockStatic(Telemetry.class)) {
            telemetry.when(Telemetry::isDisabled).thenReturn(true);
            filter.handle(reqWithLang, rsp);
            assertNull(userLanguages.createContent());

            telemetry.when(Telemetry::isDisabled).thenReturn(false);
            filter.handle(reqWithoutLang, rsp);
            assertNull(userLanguages.createContent());
        }
    }

    @Test
    void recordsAndDrainsLanguageCounts() throws Exception {
        HttpServletRequest req = mock(HttpServletRequest.class);
        when(req.getHeader("Accept-Language")).thenReturn("en-US");
        HttpServletResponse rsp = mock(HttpServletResponse.class);

        try (MockedStatic<Telemetry> telemetry = mockStatic(Telemetry.class)) {
            telemetry.when(Telemetry::isDisabled).thenReturn(false);
            filter.handle(req, rsp);
            filter.handle(req, rsp);
        }

        JSONObject content = userLanguages.createContent();
        assertEquals(2L, content.getLong("en-US"));
        assertNull(userLanguages.createContent());
    }

    @Test
    void concurrentRequestsAndCreateContentDoNotLoseCountsOrThrow() throws Exception {
        List<String> languages = List.of("en-US", "fr-FR", "de-DE", "ja-JP");
        int writerThreads = 8;
        int iterationsPerThread = 500;

        CountDownLatch startLatch = new CountDownLatch(1);
        AtomicBoolean writersDone = new AtomicBoolean(false);
        Map<String, AtomicLong> drainedTotals = new ConcurrentHashMap<>();

        try (ExecutorService executor = Executors.newFixedThreadPool(writerThreads + 1)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < writerThreads; t++) {
                futures.add(executor.submit(() -> {
                    startLatch.await();
                    for (int i = 0; i < iterationsPerThread; i++) {
                        for (String lang : languages) {
                            UserLanguages.recordRequest(lang);
                        }
                    }
                    return null;
                }));
            }

            Future<?> drainer = executor.submit(() -> {
                startLatch.await();
                while (!writersDone.get()) {
                    accumulateContent(userLanguages.createContent(), drainedTotals);
                }
                return null;
            });

            startLatch.countDown();
            try {
                for (Future<?> future : futures) {
                    future.get(30, TimeUnit.SECONDS);
                }
            } finally {
                writersDone.set(true);
            }
            drainer.get(30, TimeUnit.SECONDS);
        }

        accumulateContent(userLanguages.createContent(), drainedTotals);
        assertNull(userLanguages.createContent());

        long expectedPerLanguage = (long) writerThreads * iterationsPerThread;
        for (String lang : languages) {
            AtomicLong total = drainedTotals.get(lang);
            assertEquals(expectedPerLanguage, total != null ? total.get() : 0L, "Count mismatch for " + lang);
        }
    }

    private static void accumulateContent(JSONObject content, Map<String, AtomicLong> totals) {
        if (content == null) {
            return;
        }
        for (Object keyObj : content.keySet()) {
            String key = (String) keyObj;
            long count = content.getLong(key);
            totals.computeIfAbsent(key, k -> new AtomicLong()).addAndGet(count);
        }
    }
}
