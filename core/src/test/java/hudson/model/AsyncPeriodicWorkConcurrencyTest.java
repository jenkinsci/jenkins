package hudson.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.util.StreamTaskListener;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import jenkins.util.Timer;
import org.junit.jupiter.api.Test;

class AsyncPeriodicWorkConcurrencyTest {

    @Test
    void concurrentPeriodicInvocationsCannotOverlap() throws Exception {
        CountDownLatch creatingFirstWorker = new CountDownLatch(1);
        CountDownLatch allowFirstCreation = new CountDownLatch(1);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        AtomicInteger executions = new AtomicInteger();

        TestAsyncPeriodicWork work = new TestAsyncPeriodicWork(false) {
            @Override
            Thread createWorkerThread(Runnable target) {
                if (nextWorkerCreationNumber() == 1) {
                    creatingFirstWorker.countDown();
                    try {
                        if (!allowFirstCreation.await(5, TimeUnit.SECONDS)) {
                            AssertionError err = new AssertionError("Timed out waiting to allow first worker creation");
                            recordUnexpectedFailure(err);
                            throw err;
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        recordUnexpectedFailure(e);
                        throw new AssertionError(e);
                    }
                }
                return recordWorkerThread(new Thread(guardTarget(target), name + " thread"));
            }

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

        List<Throwable> callerFailures = new CopyOnWriteArrayList<>();
        Thread t1 = startCallerThread(callerFailures, work::doRun);
        Thread t2 = null;
        try {
            assertTrue(creatingFirstWorker.await(5, TimeUnit.SECONDS));

            // Second caller must observe running == true while first caller is paused in worker creation
            t2 = startCallerThread(callerFailures, work::doRun);
            t2.join(5000);
            assertFalse(t2.isAlive());

            allowFirstCreation.countDown();
            t1.join(5000);
            assertFalse(t1.isAlive());
            assertNoUnexpectedFailures(callerFailures);

            assertTrue(entered.await(5, TimeUnit.SECONDS));
            release.countDown();
            assertTrue(finished.await(5, TimeUnit.SECONDS));
            work.joinAllWorkers();

            assertEquals(1, work.workerCreationCount());
            assertEquals(1, maxActive.get());
            assertEquals(1, executions.get());
        } finally {
            allowFirstCreation.countDown();
            release.countDown();
            t1.join(5000);
            if (t2 != null) {
                t2.join(5000);
            }
            work.cleanupWorkers();
        }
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
        work.joinAllWorkers();

        assertEquals(2, work.workerCreationCount());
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
        work.joinAllWorkers();
        assertEquals(2, work.workerCreationCount());
        assertEquals(2, executions.get());
        assertEquals(1, maxActive.get());

        // Triggering again after completion should start a fresh third run
        work.doRun();
        assertTrue(thirdCompleted.await(5, TimeUnit.SECONDS));
        work.joinAllWorkers();
        assertEquals(3, work.workerCreationCount());
        assertEquals(3, executions.get());
        assertEquals(1, maxActive.get());
    }

    @Test
    void aperiodicConcurrentInvocationsCannotOverlap() throws Exception {
        CountDownLatch creatingFirstWorker = new CountDownLatch(1);
        CountDownLatch allowFirstCreation = new CountDownLatch(1);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        AtomicInteger executions = new AtomicInteger();

        TestAsyncAperiodicWork work = new TestAsyncAperiodicWork() {
            @Override
            Thread createWorkerThread(Runnable target) {
                if (nextWorkerCreationNumber() == 1) {
                    creatingFirstWorker.countDown();
                    try {
                        if (!allowFirstCreation.await(5, TimeUnit.SECONDS)) {
                            AssertionError err = new AssertionError("Timed out waiting to allow first aperiodic worker creation");
                            recordUnexpectedFailure(err);
                            throw err;
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        recordUnexpectedFailure(e);
                        throw new AssertionError(e);
                    }
                }
                return recordWorkerThread(new Thread(guardTarget(target), name + " thread"));
            }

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

        List<Throwable> callerFailures = new CopyOnWriteArrayList<>();
        Thread t1 = startCallerThread(callerFailures, work::doAperiodicRun);
        Thread t2 = null;
        try {
            assertTrue(creatingFirstWorker.await(5, TimeUnit.SECONDS));

            // Second caller must observe running == true while first caller is paused in worker creation
            t2 = startCallerThread(callerFailures, work::doAperiodicRun);
            t2.join(5000);
            assertFalse(t2.isAlive());

            allowFirstCreation.countDown();
            t1.join(5000);
            assertFalse(t1.isAlive());
            assertNoUnexpectedFailures(callerFailures);

            assertTrue(entered.await(5, TimeUnit.SECONDS));
            release.countDown();
            assertTrue(finished.await(5, TimeUnit.SECONDS));
            work.joinAllWorkers();

            assertEquals(1, work.workerCreationCount());
            assertEquals(1, maxActive.get());
            assertEquals(1, executions.get());
        } finally {
            allowFirstCreation.countDown();
            release.countDown();
            t1.join(5000);
            if (t2 != null) {
                t2.join(5000);
            }
            work.cleanupWorkers();
        }
    }

    @Test
    void exceptionalWorkerTerminationCleansUpRunningState() throws Exception {
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch secondCompleted = new CountDownLatch(1);
        AtomicInteger executions = new AtomicInteger();
        AtomicReference<Thread> firstWorker = new AtomicReference<>();

        AssertionError simulatedPeriodicError = new AssertionError("simulated periodic error");
        TestAsyncPeriodicWork periodicWork = new TestAsyncPeriodicWork(false) {
            @Override
            protected boolean isExpectedWorkerFailure(Throwable t) {
                return t == simulatedPeriodicError;
            }

            @Override
            protected void execute(TaskListener listener) {
                if (executions.incrementAndGet() == 1) {
                    firstWorker.set(Thread.currentThread());
                    firstEntered.countDown();
                    throw simulatedPeriodicError;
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
        periodicWork.joinAllWorkers();
        assertEquals(2, periodicWork.workerCreationCount());
        assertEquals(2, executions.get());

        CountDownLatch aperiodicFirstEntered = new CountDownLatch(1);
        CountDownLatch aperiodicSecondCompleted = new CountDownLatch(1);
        AtomicInteger aperiodicExecutions = new AtomicInteger();
        AtomicReference<Thread> aperiodicFirstWorker = new AtomicReference<>();

        AssertionError simulatedAperiodicError = new AssertionError("simulated aperiodic error");
        TestAsyncAperiodicWork aperiodicWork = new TestAsyncAperiodicWork() {
            @Override
            protected boolean isExpectedWorkerFailure(Throwable t) {
                return t == simulatedAperiodicError;
            }

            @Override
            protected void execute(TaskListener listener) {
                if (aperiodicExecutions.incrementAndGet() == 1) {
                    aperiodicFirstWorker.set(Thread.currentThread());
                    aperiodicFirstEntered.countDown();
                    throw simulatedAperiodicError;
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
        aperiodicWork.joinAllWorkers();
        assertEquals(2, aperiodicWork.workerCreationCount());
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
            work.joinAllWorkers();

            assertEquals(3, work.workerCreationCount());
            assertEquals(3, executions.get());
            assertEquals(1, maxActive.get());
        } finally {
            releaseFirst.countDown();
            work.cleanupWorkers();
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
                if (nextWorkerCreationNumber() == 2) {
                    // Fail startup of the pending handoff worker
                    return recordWorkerThread(new Thread(guardTarget(target), "failing-worker") {
                        @Override
                        public synchronized void start() {
                            throw new IllegalStateException("simulated worker startup failure");
                        }
                    });
                }
                return recordWorkerThread(new Thread(guardTarget(target), name + " thread"));
            }

            @Override
            protected Level getErrorLoggingLevel() {
                if (triggerReplacementInErrorLog.compareAndSet(true, false)) {
                    // Start replacement Worker C after startWorker() released the reservation
                    doRun();
                    try {
                        if (!replacementEntered.await(5, TimeUnit.SECONDS)) {
                            AssertionError err = new AssertionError("Timed out waiting for replacement worker");
                            recordUnexpectedFailure(err);
                            throw err;
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        recordUnexpectedFailure(e);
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
            assertEquals(3, work.workerCreationCount());
            assertEquals(2, executions.get());
            assertEquals(1, maxActive.get());

            // Release Worker C; the newly queued run executes after Worker C finishes
            releaseReplacement.countDown();
            assertTrue(replacementFinished.await(5, TimeUnit.SECONDS));
            replacementWorker.get().join(5000);
            assertFalse(replacementWorker.get().isAlive());

            assertTrue(thirdCompleted.await(5, TimeUnit.SECONDS));
            work.joinAllWorkers();
            assertEquals(4, work.workerCreationCount());
            assertEquals(3, executions.get());
            assertEquals(1, maxActive.get());
        } finally {
            releaseFirst.countDown();
            releaseReplacement.countDown();
            work.cleanupWorkers();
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
        AtomicBoolean queueCheckSawFirstWorkerExit = new AtomicBoolean();
        AtomicReference<Thread> firstWorker = new AtomicReference<>();
        AtomicReference<Thread> secondWorkerCreator = new AtomicReference<>();

        TestAsyncPeriodicWork work = new TestAsyncPeriodicWork(true) {
            @Override
            Thread createWorkerThread(Runnable target) {
                if (nextWorkerCreationNumber() == 2) {
                    secondWorkerCreator.set(Thread.currentThread());
                }
                return recordWorkerThread(new Thread(guardTarget(target), name + " thread"));
            }

            @Override
            protected boolean queueIfAlreadyRunning() {
                Thread worker = firstWorker.get();
                if (worker == null) {
                    AssertionError err = new AssertionError("Expected firstWorker to be published before queueIfAlreadyRunning");
                    recordUnexpectedFailure(err);
                    throw err;
                }
                releaseFirst.countDown();
                try {
                    worker.join(5000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    recordUnexpectedFailure(e);
                    throw new AssertionError(e);
                }
                if (worker.isAlive()) {
                    AssertionError err = new AssertionError("First worker did not terminate within timeout");
                    recordUnexpectedFailure(err);
                    throw err;
                }
                queueCheckSawFirstWorkerExit.set(true);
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

        List<Throwable> callerFailures = new CopyOnWriteArrayList<>();
        Thread caller2 = null;
        try {
            work.doRun();
            assertTrue(firstEntered.await(5, TimeUnit.SECONDS));

            // Gate caller2 behind firstEntered so it deterministically enters queueIfAlreadyRunning()
            // while firstWorker is active, releases it, waits for exit, and hits running == false recheck.
            caller2 = startCallerThread(callerFailures, work::doRun);
            caller2.join(5000);
            assertFalse(caller2.isAlive());
            assertNoUnexpectedFailures(callerFailures);

            assertTrue(secondCompleted.await(5, TimeUnit.SECONDS));
            work.joinAllWorkers();
            assertTrue(queueCheckSawFirstWorkerExit.get());
            assertEquals(caller2, secondWorkerCreator.get());
            assertEquals(2, work.workerCreationCount());
            assertEquals(2, executions.get());
            assertEquals(1, maxActive.get());
        } finally {
            releaseFirst.countDown();
            if (caller2 != null) {
                caller2.join(5000);
            }
            work.cleanupWorkers();
        }
    }

    @Test
    void startupFailurePreservesConcurrentQueuedRequest() throws Exception {
        CountDownLatch creatingFirstWorker = new CountDownLatch(1);
        CountDownLatch allowFirstCreationToFail = new CountDownLatch(1);
        CountDownLatch retryCompleted = new CountDownLatch(1);
        CountDownLatch followUpCompleted = new CountDownLatch(1);
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        AtomicInteger executions = new AtomicInteger();

        TestAsyncPeriodicWork work = new TestAsyncPeriodicWork(true) {
            @Override
            Thread createWorkerThread(Runnable target) {
                int creation = nextWorkerCreationNumber();
                if (creation == 1) {
                    creatingFirstWorker.countDown();
                    try {
                        if (!allowFirstCreationToFail.await(5, TimeUnit.SECONDS)) {
                            AssertionError err = new AssertionError("Timed out waiting to fail first worker creation");
                            recordUnexpectedFailure(err);
                            throw err;
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        recordUnexpectedFailure(e);
                        throw new AssertionError(e);
                    }
                    throw new IllegalStateException("simulated initial worker creation failure");
                }
                return recordWorkerThread(new Thread(guardTarget(target), name + " thread"));
            }

            @Override
            protected void execute(TaskListener listener) {
                int current = active.incrementAndGet();
                maxActive.accumulateAndGet(current, Math::max);
                try {
                    if (executions.incrementAndGet() == 1) {
                        retryCompleted.countDown();
                    } else {
                        followUpCompleted.countDown();
                    }
                } finally {
                    active.decrementAndGet();
                }
            }
        };

        List<Throwable> callerFailures = new CopyOnWriteArrayList<>();
        Thread caller1 = startCallerThread(callerFailures, work::doRun);
        try {
            assertTrue(creatingFirstWorker.await(5, TimeUnit.SECONDS));

            // Queue a concurrent request while the first worker is failing startup
            work.doRun();
            allowFirstCreationToFail.countDown();

            caller1.join(5000);
            assertFalse(caller1.isAlive());
            assertNoUnexpectedFailures(callerFailures);
            assertTrue(retryCompleted.await(5, TimeUnit.SECONDS));
            work.joinAllWorkers();

            assertEquals(2, work.workerCreationCount());
            assertEquals(1, executions.get());
            assertEquals(1, maxActive.get());

            // Subsequent independent invocation also runs cleanly
            work.doRun();
            assertTrue(followUpCompleted.await(5, TimeUnit.SECONDS));
            work.joinAllWorkers();
            assertEquals(3, work.workerCreationCount());
            assertEquals(2, executions.get());
            assertEquals(1, maxActive.get());
        } finally {
            allowFirstCreationToFail.countDown();
            caller1.join(5000);
            work.cleanupWorkers();
        }
    }

    @Test
    void startupFailureLoggingSameThrowableDoesNotInterruptRetry() throws Exception {
        CountDownLatch creatingFirstWorker = new CountDownLatch(1);
        CountDownLatch allowFirstCreationToFail = new CountDownLatch(1);
        CountDownLatch retryCompleted = new CountDownLatch(1);
        CountDownLatch followUpCompleted = new CountDownLatch(1);
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        AtomicInteger executions = new AtomicInteger();
        IllegalStateException sharedFailure = new IllegalStateException("simulated startup and logging failure");
        AtomicBoolean failErrorLogWithSameThrowable = new AtomicBoolean(true);

        TestAsyncPeriodicWork work = new TestAsyncPeriodicWork(true) {
            @Override
            Thread createWorkerThread(Runnable target) {
                int creation = nextWorkerCreationNumber();
                if (creation == 1) {
                    creatingFirstWorker.countDown();
                    try {
                        if (!allowFirstCreationToFail.await(5, TimeUnit.SECONDS)) {
                            AssertionError err = new AssertionError("Timed out waiting to fail first worker creation");
                            recordUnexpectedFailure(err);
                            throw err;
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        recordUnexpectedFailure(e);
                        throw new AssertionError(e);
                    }
                    throw sharedFailure;
                }
                return recordWorkerThread(new Thread(guardTarget(target), name + " thread"));
            }

            @Override
            protected Level getErrorLoggingLevel() {
                if (failErrorLogWithSameThrowable.compareAndSet(true, false)) {
                    throw sharedFailure;
                }
                return super.getErrorLoggingLevel();
            }

            @Override
            protected void execute(TaskListener listener) {
                int current = active.incrementAndGet();
                maxActive.accumulateAndGet(current, Math::max);
                try {
                    if (executions.incrementAndGet() == 1) {
                        retryCompleted.countDown();
                    } else {
                        followUpCompleted.countDown();
                    }
                } finally {
                    active.decrementAndGet();
                }
            }
        };

        List<Throwable> callerFailures = new CopyOnWriteArrayList<>();
        Thread caller1 = startCallerThread(callerFailures, work::doRun);
        try {
            assertTrue(creatingFirstWorker.await(5, TimeUnit.SECONDS));

            // Queue a concurrent request while the first worker is failing startup
            work.doRun();
            allowFirstCreationToFail.countDown();

            caller1.join(5000);
            assertFalse(caller1.isAlive());
            assertNoUnexpectedFailures(callerFailures);
            assertTrue(retryCompleted.await(5, TimeUnit.SECONDS));
            work.joinAllWorkers();

            assertEquals(2, work.workerCreationCount());
            assertEquals(1, executions.get());
            assertEquals(1, maxActive.get());

            // Subsequent independent invocation also runs cleanly
            work.doRun();
            assertTrue(followUpCompleted.await(5, TimeUnit.SECONDS));
            work.joinAllWorkers();
            assertEquals(3, work.workerCreationCount());
            assertEquals(2, executions.get());
            assertEquals(1, maxActive.get());
        } finally {
            allowFirstCreationToFail.countDown();
            caller1.join(5000);
            work.cleanupWorkers();
        }
    }

    @Test
    void pendingHandoffFailurePreservesConcurrentQueuedRequest() throws Exception {
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch creatingSecondWorker = new CountDownLatch(1);
        CountDownLatch allowSecondCreationToFail = new CountDownLatch(1);
        CountDownLatch retryCompleted = new CountDownLatch(1);
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        AtomicInteger executions = new AtomicInteger();

        TestAsyncPeriodicWork work = new TestAsyncPeriodicWork(true) {
            @Override
            Thread createWorkerThread(Runnable target) {
                int creation = nextWorkerCreationNumber();
                if (creation == 2) {
                    creatingSecondWorker.countDown();
                    try {
                        if (!allowSecondCreationToFail.await(5, TimeUnit.SECONDS)) {
                            AssertionError err = new AssertionError("Timed out waiting to fail second worker creation");
                            recordUnexpectedFailure(err);
                            throw err;
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        recordUnexpectedFailure(e);
                        throw new AssertionError(e);
                    }
                    throw new IllegalStateException("simulated handoff worker creation failure");
                }
                return recordWorkerThread(new Thread(guardTarget(target), name + " thread"));
            }

            @Override
            protected void execute(TaskListener listener) throws InterruptedException {
                int current = active.incrementAndGet();
                maxActive.accumulateAndGet(current, Math::max);
                try {
                    if (executions.incrementAndGet() == 1) {
                        firstEntered.countDown();
                        assertTrue(releaseFirst.await(5, TimeUnit.SECONDS));
                    } else {
                        retryCompleted.countDown();
                    }
                } finally {
                    active.decrementAndGet();
                }
            }
        };

        try {
            work.doRun();
            assertTrue(firstEntered.await(5, TimeUnit.SECONDS));

            // Queue pending Run 2, then release Worker 1 so it enters pending handoff
            work.doRun();
            releaseFirst.countDown();
            assertTrue(creatingSecondWorker.await(5, TimeUnit.SECONDS));

            // Queue another request while the pending handoff worker is failing startup
            work.doRun();
            allowSecondCreationToFail.countDown();

            assertTrue(retryCompleted.await(5, TimeUnit.SECONDS));
            work.joinAllWorkers();

            assertEquals(3, work.workerCreationCount());
            assertEquals(2, executions.get());
            assertEquals(1, maxActive.get());
        } finally {
            releaseFirst.countDown();
            allowSecondCreationToFail.countDown();
            work.cleanupWorkers();
        }
    }

    @Test
    void aperiodicStartupFailureCleansUpRunningState() throws Exception {
        CountDownLatch secondCompleted = new CountDownLatch(1);
        AtomicInteger executions = new AtomicInteger();

        TestAsyncAperiodicWork work = new TestAsyncAperiodicWork() {
            @Override
            Thread createWorkerThread(Runnable target) {
                if (nextWorkerCreationNumber() == 1) {
                    return recordWorkerThread(new Thread(guardTarget(target), "failing-aperiodic-worker") {
                        @Override
                        public synchronized void start() {
                            throw new IllegalStateException("simulated aperiodic startup failure");
                        }
                    });
                }
                return recordWorkerThread(new Thread(guardTarget(target), name + " thread"));
            }

            @Override
            protected void execute(TaskListener listener) {
                executions.incrementAndGet();
                secondCompleted.countDown();
            }
        };

        try {
            work.doAperiodicRun();
            assertEquals(1, work.workerCreationCount());
            assertEquals(0, executions.get());

            work.doAperiodicRun();
            assertTrue(secondCompleted.await(5, TimeUnit.SECONDS));
            work.joinAllWorkers();

            assertEquals(2, work.workerCreationCount());
            assertEquals(1, executions.get());
        } finally {
            work.cleanupWorkers();
        }
    }

    @Test
    void aperiodicSuccessorInstancesCannotOverlap() throws Exception {
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch successorAttempted = new CountDownLatch(1);
        CountDownLatch secondCompleted = new CountDownLatch(1);
        AtomicInteger workerCreations = new AtomicInteger();
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        AtomicInteger executions = new AtomicInteger();
        List<Thread> createdWorkers = new CopyOnWriteArrayList<>();
        List<Throwable> unexpectedFailures = new CopyOnWriteArrayList<>();

        class ChainedAsyncAperiodicWork extends AsyncAperiodicWork {
            private final long recurrencePeriodMs;
            private final CountDownLatch onPeriodCheck;
            private AperiodicWork nextInstance;

            ChainedAsyncAperiodicWork(long recurrencePeriodMs, CountDownLatch onPeriodCheck) {
                super("ChainedAsyncAperiodicWork");
                this.recurrencePeriodMs = recurrencePeriodMs;
                this.onPeriodCheck = onPeriodCheck;
            }

            void setNextInstance(AperiodicWork nextInstance) {
                this.nextInstance = nextInstance;
            }

            @Override
            public long getRecurrencePeriod() {
                if (onPeriodCheck != null) {
                    onPeriodCheck.countDown();
                }
                return recurrencePeriodMs;
            }

            @Override
            public AperiodicWork getNewInstance() {
                return nextInstance;
            }

            @Override
            Thread createWorkerThread(Runnable target) {
                workerCreations.incrementAndGet();
                Thread worker = new Thread(() -> {
                    try {
                        target.run();
                    } catch (Throwable t) {
                        unexpectedFailures.add(t);
                        throw t;
                    }
                }, name + " thread");
                createdWorkers.add(worker);
                return worker;
            }

            @Override
            protected void execute(TaskListener listener) throws InterruptedException {
                int current = active.incrementAndGet();
                maxActive.accumulateAndGet(current, Math::max);
                try {
                    int run = executions.incrementAndGet();
                    if (run == 1) {
                        firstEntered.countDown();
                        assertTrue(releaseFirst.await(5, TimeUnit.SECONDS));
                    } else {
                        secondCompleted.countDown();
                    }
                } finally {
                    active.decrementAndGet();
                }
            }

            @Override
            protected StreamTaskListener createListener() {
                return new StreamTaskListener(OutputStream.nullOutputStream(), StandardCharsets.UTF_8);
            }
        }

        ChainedAsyncAperiodicWork root = new ChainedAsyncAperiodicWork(1L, null);
        ChainedAsyncAperiodicWork successor1 = new ChainedAsyncAperiodicWork(Long.MAX_VALUE, successorAttempted);
        ChainedAsyncAperiodicWork successor2 = new ChainedAsyncAperiodicWork(Long.MAX_VALUE, null);
        ChainedAsyncAperiodicWork successor3 = new ChainedAsyncAperiodicWork(Long.MAX_VALUE, null);
        root.setNextInstance(successor1);
        successor1.setNextInstance(successor2);
        successor2.setNextInstance(successor3);
        successor3.setNextInstance(successor3);

        assertNotSame(root, successor1);
        assertNotSame(successor1, successor2);
        assertNotSame(successor2, successor3);

        try {
            root.doRun();
            assertTrue(firstEntered.await(5, TimeUnit.SECONDS));

            // successor1 is scheduled by root.doRun() after 1 ms; onPeriodCheck fires in AperiodicWork#doRun()
            // immediately after successor1.doAperiodicRun() completes while root's worker is still active.
            assertTrue(successorAttempted.await(5, TimeUnit.SECONDS));
            assertEquals(1, workerCreations.get());
            assertEquals(1, executions.get());
            assertEquals(1, maxActive.get());

            releaseFirst.countDown();
            for (Thread worker : createdWorkers) {
                worker.join(5000);
                assertFalse(worker.isAlive());
            }
            assertNoUnexpectedFailures(unexpectedFailures);

            // Once root's worker completes, a subsequent distinct successor executes cleanly
            successor2.doRun();
            assertTrue(secondCompleted.await(5, TimeUnit.SECONDS));
            for (Thread worker : createdWorkers) {
                worker.join(5000);
                assertFalse(worker.isAlive());
            }
            assertNoUnexpectedFailures(unexpectedFailures);

            assertEquals(2, workerCreations.get());
            assertEquals(2, executions.get());
            assertEquals(1, maxActive.get());
        } finally {
            releaseFirst.countDown();
            Timer.shutdown();
            for (Thread worker : createdWorkers) {
                worker.join(5000);
            }
        }
    }

    @Test
    void aperiodicSuccessorRecoversAfterStartupFailure() throws Exception {
        CountDownLatch successorCompleted = new CountDownLatch(1);
        AtomicInteger workerCreations = new AtomicInteger();
        AtomicInteger executions = new AtomicInteger();
        List<Thread> createdWorkers = new CopyOnWriteArrayList<>();
        List<Throwable> unexpectedFailures = new CopyOnWriteArrayList<>();

        class RecoveryChainedWork extends AsyncAperiodicWork {
            private final long recurrencePeriodMs;
            private AperiodicWork nextInstance;

            RecoveryChainedWork(long recurrencePeriodMs) {
                super("RecoveryChainedWork");
                this.recurrencePeriodMs = recurrencePeriodMs;
            }

            void setNextInstance(AperiodicWork nextInstance) {
                this.nextInstance = nextInstance;
            }

            @Override
            public long getRecurrencePeriod() {
                return recurrencePeriodMs;
            }

            @Override
            public AperiodicWork getNewInstance() {
                return nextInstance;
            }

            @Override
            Thread createWorkerThread(Runnable target) {
                Runnable guarded = () -> {
                    try {
                        target.run();
                    } catch (Throwable t) {
                        unexpectedFailures.add(t);
                        throw t;
                    }
                };
                if (workerCreations.incrementAndGet() == 1) {
                    Thread failing = new Thread(guarded, "failing-chained-aperiodic-worker") {
                        @Override
                        public synchronized void start() {
                            throw new IllegalStateException("simulated chained startup failure");
                        }
                    };
                    createdWorkers.add(failing);
                    return failing;
                }
                Thread worker = new Thread(guarded, name + " thread");
                createdWorkers.add(worker);
                return worker;
            }

            @Override
            protected void execute(TaskListener listener) {
                executions.incrementAndGet();
                successorCompleted.countDown();
            }

            @Override
            protected StreamTaskListener createListener() {
                return new StreamTaskListener(OutputStream.nullOutputStream(), StandardCharsets.UTF_8);
            }
        }

        RecoveryChainedWork root = new RecoveryChainedWork(1L);
        RecoveryChainedWork successor1 = new RecoveryChainedWork(Long.MAX_VALUE);
        RecoveryChainedWork successor2 = new RecoveryChainedWork(Long.MAX_VALUE);
        root.setNextInstance(successor1);
        successor1.setNextInstance(successor2);
        successor2.setNextInstance(successor2);

        try {
            root.doRun();
            assertTrue(successorCompleted.await(5, TimeUnit.SECONDS));
            for (Thread worker : createdWorkers) {
                worker.join(5000);
                assertFalse(worker.isAlive());
            }
            assertNoUnexpectedFailures(unexpectedFailures);

            assertEquals(2, workerCreations.get());
            assertEquals(1, executions.get());
        } finally {
            Timer.shutdown();
            for (Thread worker : createdWorkers) {
                worker.join(5000);
            }
        }
    }

    private static Thread startCallerThread(List<Throwable> failures, Runnable action) {
        Thread caller = new Thread(() -> {
            try {
                action.run();
            } catch (Throwable t) {
                failures.add(t);
            }
        });
        caller.start();
        return caller;
    }

    private static void assertNoUnexpectedFailures(List<Throwable> failures) {
        if (!failures.isEmpty()) {
            AssertionError error = new AssertionError("Unexpected background failure(s): " + failures.get(0), failures.get(0));
            for (int i = 1; i < failures.size(); i++) {
                Throwable extra = failures.get(i);
                if (extra != failures.get(0)) {
                    error.addSuppressed(extra);
                }
            }
            throw error;
        }
    }

    private abstract static class TestAsyncPeriodicWork extends AsyncPeriodicWork {
        private final boolean queue;
        private final AtomicInteger workerCreations = new AtomicInteger();
        private final List<Thread> createdWorkers = new CopyOnWriteArrayList<>();
        private final List<Throwable> unexpectedFailures = new CopyOnWriteArrayList<>();

        TestAsyncPeriodicWork(boolean queue) {
            super("TestAsyncPeriodicWork");
            this.queue = queue;
        }

        @Override
        Thread createWorkerThread(Runnable target) {
            workerCreations.incrementAndGet();
            return recordWorkerThread(new Thread(guardTarget(target), name + " thread"));
        }

        protected final int nextWorkerCreationNumber() {
            return workerCreations.incrementAndGet();
        }

        protected final Runnable guardTarget(Runnable target) {
            return () -> {
                try {
                    target.run();
                } catch (Throwable t) {
                    if (!isExpectedWorkerFailure(t)) {
                        unexpectedFailures.add(t);
                    }
                    throw t;
                }
            };
        }

        protected final Thread recordWorkerThread(Thread worker) {
            createdWorkers.add(worker);
            return worker;
        }

        protected boolean isExpectedWorkerFailure(Throwable t) {
            return false;
        }

        protected final void recordUnexpectedFailure(Throwable t) {
            unexpectedFailures.add(t);
        }

        final int workerCreationCount() {
            return workerCreations.get();
        }

        final void joinAllWorkers() throws InterruptedException {
            for (Thread worker : createdWorkers) {
                worker.join(5000);
                assertFalse(worker.isAlive());
            }
            assertNoUnexpectedFailures(unexpectedFailures);
        }

        final void cleanupWorkers() throws InterruptedException {
            for (Thread worker : createdWorkers) {
                worker.join(5000);
            }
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
        private final AtomicInteger workerCreations = new AtomicInteger();
        private final List<Thread> createdWorkers = new CopyOnWriteArrayList<>();
        private final List<Throwable> unexpectedFailures = new CopyOnWriteArrayList<>();

        TestAsyncAperiodicWork() {
            super("TestAsyncAperiodicWork");
        }

        @Override
        Thread createWorkerThread(Runnable target) {
            workerCreations.incrementAndGet();
            return recordWorkerThread(new Thread(guardTarget(target), name + " thread"));
        }

        protected final int nextWorkerCreationNumber() {
            return workerCreations.incrementAndGet();
        }

        protected final Runnable guardTarget(Runnable target) {
            return () -> {
                try {
                    target.run();
                } catch (Throwable t) {
                    if (!isExpectedWorkerFailure(t)) {
                        unexpectedFailures.add(t);
                    }
                    throw t;
                }
            };
        }

        protected final Thread recordWorkerThread(Thread worker) {
            createdWorkers.add(worker);
            return worker;
        }

        protected boolean isExpectedWorkerFailure(Throwable t) {
            return false;
        }

        protected final void recordUnexpectedFailure(Throwable t) {
            unexpectedFailures.add(t);
        }

        final int workerCreationCount() {
            return workerCreations.get();
        }

        final void joinAllWorkers() throws InterruptedException {
            for (Thread worker : createdWorkers) {
                worker.join(5000);
                assertFalse(worker.isAlive());
            }
            assertNoUnexpectedFailures(unexpectedFailures);
        }

        final void cleanupWorkers() throws InterruptedException {
            for (Thread worker : createdWorkers) {
                worker.join(5000);
            }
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
