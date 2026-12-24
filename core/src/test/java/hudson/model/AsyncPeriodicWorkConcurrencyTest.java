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
        CountDownLatch secondCompleted = new CountDownLatch(1);
        CountDownLatch thirdCompleted = new CountDownLatch(1);
        AtomicBoolean failSlowLog = new AtomicBoolean();
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        AtomicInteger executions = new AtomicInteger();
        AtomicReference<Thread> firstWorker = new AtomicReference<>();
        AtomicReference<Thread> secondWorker = new AtomicReference<>();
        AtomicReference<Thread> thirdWorker = new AtomicReference<>();

        TestAsyncPeriodicWork work = new TestAsyncPeriodicWork(true) {
            @Override
            protected Level getSlowLoggingLevel() {
                if (failSlowLog.compareAndSet(true, false)) {
                    throw new IllegalStateException("simulated logging failure");
                }
                return super.getSlowLoggingLevel();
            }

            @Override
            protected void execute(TaskListener listener) throws InterruptedException {
                int current = active.incrementAndGet();
                maxActive.accumulateAndGet(current, Math::max);
                try {
                    int runNumber = executions.incrementAndGet();
                    if (runNumber == 1) {
                        firstWorker.set(Thread.currentThread());
                        firstEntered.countDown();
                        assertTrue(releaseFirst.await(5, TimeUnit.SECONDS));
                    } else if (runNumber == 2) {
                        secondWorker.set(Thread.currentThread());
                        secondCompleted.countDown();
                    } else {
                        thirdWorker.set(Thread.currentThread());
                        thirdCompleted.countDown();
                    }
                } finally {
                    active.decrementAndGet();
                }
            }
        };

        try {
            work.doRun();
            assertTrue(firstEntered.await(5, TimeUnit.SECONDS));

            // Queue a pending run while getSlowLoggingLevel() still succeeds
            work.doRun();

            // Force the pending handoff log call to throw; startWorker() must still run in finally
            failSlowLog.set(true);
            releaseFirst.countDown();
            firstWorker.get().join(5000);
            assertFalse(firstWorker.get().isAlive());

            // The queued invocation must actually execute despite the diagnostic logging failure
            assertTrue(secondCompleted.await(5, TimeUnit.SECONDS));
            secondWorker.get().join(5000);
            assertFalse(secondWorker.get().isAlive());

            // Subsequent independent invocation also executes cleanly
            work.doRun();
            assertTrue(thirdCompleted.await(5, TimeUnit.SECONDS));
            thirdWorker.get().join(5000);
            assertFalse(thirdWorker.get().isAlive());

            assertEquals(3, executions.get());
            assertEquals(1, maxActive.get());
        } finally {
            releaseFirst.countDown();
            for (AtomicReference<Thread> ref : new AtomicReference[]{firstWorker, secondWorker, thirdWorker}) {
                Thread w = ref.get();
                if (w != null) {
                    w.join(5000);
                }
            }
        }
    }

    @Test
    void failedPendingHandoffDoesNotClearReplacementWorkerState() throws Exception {
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch replacementEntered = new CountDownLatch(1);
        CountDownLatch releaseReplacement = new CountDownLatch(1);
        CountDownLatch replacementFinished = new CountDownLatch(1);
        CountDownLatch thirdCompleted = new CountDownLatch(1);
        AtomicInteger workerCreations = new AtomicInteger();
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        AtomicInteger executions = new AtomicInteger();
        AtomicBoolean triggerReplacementInErrorLog = new AtomicBoolean();
        AtomicReference<Thread> firstWorker = new AtomicReference<>();
        AtomicReference<Thread> replacementWorker = new AtomicReference<>();
        AtomicReference<Thread> thirdWorker = new AtomicReference<>();

        TestAsyncPeriodicWork work = new TestAsyncPeriodicWork(true) {
            @Override
            Thread createWorkerThread(Runnable target) {
                if (workerCreations.incrementAndGet() == 2) {
                    // Fail startup of the pending handoff worker
                    return new Thread(target, "failing-worker") {
                        @Override
                        public synchronized void start() {
                            throw new IllegalStateException("simulated worker startup failure");
                        }
                    };
                }
                return super.createWorkerThread(target);
            }

            @Override
            protected Level getErrorLoggingLevel() {
                if (triggerReplacementInErrorLog.compareAndSet(true, false)) {
                    // Start replacement Worker C after startWorker() released the reservation
                    doRun();
                    try {
                        assertTrue(replacementEntered.await(5, TimeUnit.SECONDS));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(e);
                    }
                }
                return super.getErrorLoggingLevel();
            }

            @Override
            protected void execute(TaskListener listener) throws InterruptedException {
                int current = active.incrementAndGet();
                maxActive.accumulateAndGet(current, Math::max);
                try {
                    int runNumber = executions.incrementAndGet();
                    if (runNumber == 1) {
                        firstWorker.set(Thread.currentThread());
                        firstEntered.countDown();
                        assertTrue(releaseFirst.await(5, TimeUnit.SECONDS));
                    } else if (runNumber == 2) {
                        replacementWorker.set(Thread.currentThread());
                        replacementEntered.countDown();
                        assertTrue(releaseReplacement.await(5, TimeUnit.SECONDS));
                        replacementFinished.countDown();
                    } else {
                        thirdWorker.set(Thread.currentThread());
                        thirdCompleted.countDown();
                    }
                } finally {
                    active.decrementAndGet();
                }
            }
        };

        try {
            work.doRun();
            assertTrue(firstEntered.await(5, TimeUnit.SECONDS));

            // Queue pending Run 2
            work.doRun();

            // Release Worker 1: handoff fails in startWorker(), then getErrorLoggingLevel() starts Worker C
            triggerReplacementInErrorLog.set(true);
            releaseFirst.countDown();
            firstWorker.get().join(5000);
            assertFalse(firstWorker.get().isAlive());

            // Worker C is still running; an overlapping doRun() must queue rather than start Worker D
            work.doRun();
            assertEquals(2, executions.get());
            assertEquals(1, maxActive.get());

            // Release Worker C; the newly queued run executes after Worker C finishes
            releaseReplacement.countDown();
            assertTrue(replacementFinished.await(5, TimeUnit.SECONDS));
            replacementWorker.get().join(5000);
            assertFalse(replacementWorker.get().isAlive());

            assertTrue(thirdCompleted.await(5, TimeUnit.SECONDS));
            thirdWorker.get().join(5000);
            assertFalse(thirdWorker.get().isAlive());
            assertEquals(3, executions.get());
            assertEquals(1, maxActive.get());
        } finally {
            releaseFirst.countDown();
            releaseReplacement.countDown();
            for (AtomicReference<Thread> ref : new AtomicReference[]{firstWorker, replacementWorker, thirdWorker}) {
                Thread w = ref.get();
                if (w != null) {
                    w.join(5000);
                }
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
