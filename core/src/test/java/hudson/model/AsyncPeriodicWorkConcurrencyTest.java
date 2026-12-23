package hudson.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.util.StreamTaskListener;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import org.junit.jupiter.api.Test;

class AsyncPeriodicWorkConcurrencyTest {

    @Test
    void concurrentPeriodicInvocationsCannotOverlap() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        AtomicInteger executions = new AtomicInteger();

        TestAsyncPeriodicWork work = new TestAsyncPeriodicWork(false) {
            @Override
            protected void execute(TaskListener listener) throws InterruptedException {
                int current = active.incrementAndGet();
                maxActive.accumulateAndGet(current, Math::max);
                executions.incrementAndGet();
                entered.countDown();
                try {
                    assertTrue(release.await(5, TimeUnit.SECONDS));
                } finally {
                    active.decrementAndGet();
                    finished.countDown();
                }
            }
        };

        CyclicBarrier barrier = new CyclicBarrier(2);
        Thread t1 = new Thread(() -> {
            awaitBarrier(barrier);
            work.doRun();
        });
        Thread t2 = new Thread(() -> {
            awaitBarrier(barrier);
            work.doRun();
        });
        t1.start();
        t2.start();
        t1.join(5000);
        t2.join(5000);
        assertFalse(t1.isAlive());
        assertFalse(t2.isAlive());

        assertTrue(entered.await(5, TimeUnit.SECONDS));
        release.countDown();
        assertTrue(finished.await(5, TimeUnit.SECONDS));

        assertEquals(1, maxActive.get());
        assertEquals(1, executions.get());
    }

    @Test
    void queuedPeriodicInvocationIsNeverLost() throws Exception {
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch twoCompleted = new CountDownLatch(2);
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        AtomicInteger executions = new AtomicInteger();

        TestAsyncPeriodicWork work = new TestAsyncPeriodicWork(true) {
            @Override
            protected void execute(TaskListener listener) throws InterruptedException {
                int current = active.incrementAndGet();
                maxActive.accumulateAndGet(current, Math::max);
                int runNumber = executions.incrementAndGet();
                if (runNumber == 1) {
                    firstEntered.countDown();
                    try {
                        assertTrue(releaseFirst.await(5, TimeUnit.SECONDS));
                    } finally {
                        active.decrementAndGet();
                        twoCompleted.countDown();
                    }
                } else {
                    active.decrementAndGet();
                    twoCompleted.countDown();
                }
            }
        };

        work.doRun();
        assertTrue(firstEntered.await(5, TimeUnit.SECONDS));

        // Request a queued run while the first worker is still executing
        work.doRun();

        releaseFirst.countDown();
        assertTrue(twoCompleted.await(5, TimeUnit.SECONDS));

        assertEquals(1, maxActive.get());
        assertEquals(2, executions.get());
    }

    @Test
    void multipleQueuedPeriodicInvocationsCoalesceToSinglePendingRun() throws Exception {
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch twoCompleted = new CountDownLatch(2);
        CountDownLatch thirdCompleted = new CountDownLatch(1);
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        AtomicInteger executions = new AtomicInteger();

        TestAsyncPeriodicWork work = new TestAsyncPeriodicWork(true) {
            @Override
            protected void execute(TaskListener listener) throws InterruptedException {
                int current = active.incrementAndGet();
                maxActive.accumulateAndGet(current, Math::max);
                int runNumber = executions.incrementAndGet();
                if (runNumber == 1) {
                    firstEntered.countDown();
                    try {
                        assertTrue(releaseFirst.await(5, TimeUnit.SECONDS));
                    } finally {
                        active.decrementAndGet();
                        twoCompleted.countDown();
                    }
                } else if (runNumber == 2) {
                    active.decrementAndGet();
                    twoCompleted.countDown();
                } else {
                    active.decrementAndGet();
                    thirdCompleted.countDown();
                }
            }
        };

        work.doRun();
        assertTrue(firstEntered.await(5, TimeUnit.SECONDS));

        // Multiple triggers while running should coalesce into a single pending run
        work.doRun();
        work.doRun();
        work.doRun();

        releaseFirst.countDown();
        assertTrue(twoCompleted.await(5, TimeUnit.SECONDS));
        assertEquals(2, executions.get());
        assertEquals(1, maxActive.get());

        // Triggering again after completion should start a fresh third run
        work.doRun();
        assertTrue(thirdCompleted.await(5, TimeUnit.SECONDS));
        assertEquals(3, executions.get());
        assertEquals(1, maxActive.get());
    }

    @Test
    void aperiodicConcurrentInvocationsCannotOverlap() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        AtomicInteger executions = new AtomicInteger();

        TestAsyncAperiodicWork work = new TestAsyncAperiodicWork() {
            @Override
            protected void execute(TaskListener listener) throws InterruptedException {
                int current = active.incrementAndGet();
                maxActive.accumulateAndGet(current, Math::max);
                executions.incrementAndGet();
                entered.countDown();
                try {
                    assertTrue(release.await(5, TimeUnit.SECONDS));
                } finally {
                    active.decrementAndGet();
                    finished.countDown();
                }
            }
        };

        CyclicBarrier barrier = new CyclicBarrier(2);
        Thread t1 = new Thread(() -> {
            awaitBarrier(barrier);
            work.doAperiodicRun();
        });
        Thread t2 = new Thread(() -> {
            awaitBarrier(barrier);
            work.doAperiodicRun();
        });
        t1.start();
        t2.start();
        t1.join(5000);
        t2.join(5000);
        assertFalse(t1.isAlive());
        assertFalse(t2.isAlive());

        assertTrue(entered.await(5, TimeUnit.SECONDS));
        release.countDown();
        assertTrue(finished.await(5, TimeUnit.SECONDS));

        assertEquals(1, maxActive.get());
        assertEquals(1, executions.get());
    }

    @Test
    void exceptionalWorkerTerminationCleansUpRunningState() throws Exception {
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch secondCompleted = new CountDownLatch(1);
        AtomicInteger executions = new AtomicInteger();
        AtomicReference<Thread> firstWorker = new AtomicReference<>();

        TestAsyncPeriodicWork periodicWork = new TestAsyncPeriodicWork(false) {
            @Override
            protected void execute(TaskListener listener) {
                if (executions.incrementAndGet() == 1) {
                    firstWorker.set(Thread.currentThread());
                    firstEntered.countDown();
                    throw new AssertionError("simulated periodic error");
                }
                secondCompleted.countDown();
            }
        };

        periodicWork.doRun();
        assertTrue(firstEntered.await(5, TimeUnit.SECONDS));
        firstWorker.get().join(5000);
        assertFalse(firstWorker.get().isAlive());

        periodicWork.doRun();
        assertTrue(secondCompleted.await(5, TimeUnit.SECONDS));
        assertEquals(2, executions.get());

        CountDownLatch aperiodicFirstEntered = new CountDownLatch(1);
        CountDownLatch aperiodicSecondCompleted = new CountDownLatch(1);
        AtomicInteger aperiodicExecutions = new AtomicInteger();
        AtomicReference<Thread> aperiodicFirstWorker = new AtomicReference<>();

        TestAsyncAperiodicWork aperiodicWork = new TestAsyncAperiodicWork() {
            @Override
            protected void execute(TaskListener listener) {
                if (aperiodicExecutions.incrementAndGet() == 1) {
                    aperiodicFirstWorker.set(Thread.currentThread());
                    aperiodicFirstEntered.countDown();
                    throw new AssertionError("simulated aperiodic error");
                }
                aperiodicSecondCompleted.countDown();
            }
        };

        aperiodicWork.doAperiodicRun();
        assertTrue(aperiodicFirstEntered.await(5, TimeUnit.SECONDS));
        aperiodicFirstWorker.get().join(5000);
        assertFalse(aperiodicFirstWorker.get().isAlive());

        aperiodicWork.doAperiodicRun();
        assertTrue(aperiodicSecondCompleted.await(5, TimeUnit.SECONDS));
        assertEquals(2, aperiodicExecutions.get());
    }

    @Test
    void pendingHandoffLoggingFailureResetsRunningState() throws Exception {
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch handoffEntered = new CountDownLatch(1);
        CountDownLatch allowHandoffThrow = new CountDownLatch(1);
        CountDownLatch recoveredCompleted = new CountDownLatch(1);
        AtomicBoolean failNextSlowLog = new AtomicBoolean();
        AtomicInteger executions = new AtomicInteger();
        AtomicReference<Thread> firstWorker = new AtomicReference<>();
        AtomicReference<Thread> recoveredWorker = new AtomicReference<>();

        TestAsyncPeriodicWork work = new TestAsyncPeriodicWork(true) {
            @Override
            protected Level getSlowLoggingLevel() {
                if (failNextSlowLog.compareAndSet(true, false)) {
                    handoffEntered.countDown();
                    try {
                        assertTrue(allowHandoffThrow.await(5, TimeUnit.SECONDS));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(e);
                    }
                    throw new IllegalStateException("simulated logging failure");
                }
                return super.getSlowLoggingLevel();
            }

            @Override
            protected void execute(TaskListener listener) throws InterruptedException {
                if (executions.incrementAndGet() == 1) {
                    firstWorker.set(Thread.currentThread());
                    firstEntered.countDown();
                    assertTrue(releaseFirst.await(5, TimeUnit.SECONDS));
                } else {
                    recoveredWorker.set(Thread.currentThread());
                    recoveredCompleted.countDown();
                }
            }
        };

        try {
            work.doRun();
            assertTrue(firstEntered.await(5, TimeUnit.SECONDS));

            // Queue a pending run while getSlowLoggingLevel() still succeeds
            work.doRun();

            // Force the pending handoff log call to pause and then throw before startWorker()
            failNextSlowLog.set(true);
            releaseFirst.countDown();
            assertTrue(handoffEntered.await(5, TimeUnit.SECONDS));

            // Concurrent doRun() during the handoff window sets pending = true while running == true
            work.doRun();

            allowHandoffThrow.countDown();
            firstWorker.get().join(5000);
            assertFalse(firstWorker.get().isAlive());

            // Subsequent independent invocation must execute once, with no stale pending follow-up
            work.doRun();
            assertTrue(recoveredCompleted.await(5, TimeUnit.SECONDS));
            recoveredWorker.get().join(5000);
            assertFalse(recoveredWorker.get().isAlive());
            assertEquals(2, executions.get());
        } finally {
            releaseFirst.countDown();
            allowHandoffThrow.countDown();
            Thread w1 = firstWorker.get();
            if (w1 != null) {
                w1.join(5000);
            }
            Thread w2 = recoveredWorker.get();
            if (w2 != null) {
                w2.join(5000);
            }
        }
    }

    @Test
    void queuedInvocationStartsNewWorkerWhenFirstCompletesDuringQueueCheck() throws Exception {
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch secondCompleted = new CountDownLatch(1);
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        AtomicInteger executions = new AtomicInteger();
        AtomicReference<Thread> firstWorker = new AtomicReference<>();

        TestAsyncPeriodicWork work = new TestAsyncPeriodicWork(true) {
            @Override
            protected boolean queueIfAlreadyRunning() {
                releaseFirst.countDown();
                Thread worker = firstWorker.get();
                if (worker != null) {
                    try {
                        worker.join(5000);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(e);
                    }
                    assertFalse(worker.isAlive());
                }
                return true;
            }

            @Override
            protected void execute(TaskListener listener) throws InterruptedException {
                int current = active.incrementAndGet();
                maxActive.accumulateAndGet(current, Math::max);
                try {
                    if (executions.incrementAndGet() == 1) {
                        firstWorker.set(Thread.currentThread());
                        firstEntered.countDown();
                        assertTrue(releaseFirst.await(5, TimeUnit.SECONDS));
                    } else {
                        secondCompleted.countDown();
                    }
                } finally {
                    active.decrementAndGet();
                }
            }
        };

        Thread caller2 = new Thread(work::doRun);
        try {
            work.doRun();
            assertTrue(firstEntered.await(5, TimeUnit.SECONDS));

            caller2.start();
            caller2.join(5000);
            assertFalse(caller2.isAlive());

            assertTrue(secondCompleted.await(5, TimeUnit.SECONDS));
            assertEquals(2, executions.get());
            assertEquals(1, maxActive.get());
        } finally {
            releaseFirst.countDown();
            caller2.join(5000);
            Thread worker = firstWorker.get();
            if (worker != null) {
                worker.join(5000);
            }
        }
    }

    private static void awaitBarrier(CyclicBarrier barrier) {
        try {
            barrier.await(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private abstract static class TestAsyncPeriodicWork extends AsyncPeriodicWork {
        private final boolean queue;

        TestAsyncPeriodicWork(boolean queue) {
            super("TestAsyncPeriodicWork");
            this.queue = queue;
        }

        @Override
        public long getRecurrencePeriod() {
            return TimeUnit.DAYS.toMillis(1);
        }

        @Override
        protected boolean queueIfAlreadyRunning() {
            return queue;
        }

        @Override
        protected StreamTaskListener createListener() {
            return new StreamTaskListener(OutputStream.nullOutputStream(), StandardCharsets.UTF_8);
        }
    }

    private abstract static class TestAsyncAperiodicWork extends AsyncAperiodicWork {
        TestAsyncAperiodicWork() {
            super("TestAsyncAperiodicWork");
        }

        @Override
        public long getRecurrencePeriod() {
            return TimeUnit.DAYS.toMillis(1);
        }

        @Override
        public AperiodicWork getNewInstance() {
            return this;
        }

        @Override
        protected StreamTaskListener createListener() {
            return new StreamTaskListener(OutputStream.nullOutputStream(), StandardCharsets.UTF_8);
        }
    }
}
