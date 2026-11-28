package com.stealaspawner.database;

import com.stealaspawner.testutil.CapturingLog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseExecutorTest {

    private DatabaseExecutor executor;

    @AfterEach
    void tearDown() {
        if (executor != null) {
            executor.shutdown(Duration.ofSeconds(1));
        }
    }

    private static DatabaseException.Reason reasonOf(CompletableFuture<?> future) {
        CompletionException error = assertThrows(CompletionException.class, future::join);
        return assertInstanceOf(DatabaseException.class, error.getCause()).reason();
    }

    @Test
    void workRunsOnANamedDatabaseThreadNotOnTheCaller() throws Exception {
        executor = new DatabaseExecutor(2, 10, "StealASpawner-DB", new CapturingLog().log());
        Thread caller = Thread.currentThread();

        Thread worker = executor.submit(Thread::currentThread).get(5, TimeUnit.SECONDS);

        assertNotEquals(caller, worker);
        assertTrue(worker.getName().startsWith("StealASpawner-DB-"), worker.getName());
        assertTrue(worker.isDaemon());
    }

    @Test
    void exceptionsAreDeliveredThroughTheFuture() {
        executor = new DatabaseExecutor(1, 10, "test-db", new CapturingLog().log());
        IllegalStateException failure = new IllegalStateException("boom");

        CompletionException error = assertThrows(CompletionException.class, () -> executor.submit(() -> {
            throw failure;
        }).join());

        assertEquals(failure, error.getCause());
        assertEquals("still works", executor.submit(() -> "still works").join());
    }

    @Test
    void fullQueueRefusesWorkImmediatelyWithoutRunningItOnTheCaller() throws Exception {
        executor = new DatabaseExecutor(1, 2, "test-db", new CapturingLog().log());
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        executor.submit(() -> {
            started.countDown();
            return release.await(10, TimeUnit.SECONDS);
        });
        assertTrue(started.await(5, TimeUnit.SECONDS));
        executor.submit(() -> 1);
        executor.submit(() -> 2);
        assertEquals(2, executor.pendingTasks());
        AtomicBoolean ranOnCaller = new AtomicBoolean();
        Thread caller = Thread.currentThread();

        CompletableFuture<Object> refused = executor.submit(() -> {
            ranOnCaller.set(Thread.currentThread() == caller);
            return null;
        });

        assertTrue(refused.isDone(), "refusal must be immediate");
        assertEquals(DatabaseException.Reason.OVERLOADED, reasonOf(refused));
        assertFalse(ranOnCaller.get());
        release.countDown();
    }

    @Test
    void shutdownLetsRunningWorkFinishWithinTheTimeout() throws Exception {
        executor = new DatabaseExecutor(1, 10, "test-db", new CapturingLog().log());
        CountDownLatch started = new CountDownLatch(1);
        CompletableFuture<String> running = executor.submit(() -> {
            started.countDown();
            Thread.sleep(200);
            return "finished";
        });
        assertTrue(started.await(5, TimeUnit.SECONDS));

        DatabaseExecutor.ShutdownReport report = executor.shutdown(Duration.ofSeconds(5));

        assertTrue(report.completedInTime());
        assertEquals("finished", running.join());
    }

    @Test
    void shutdownIsBoundedAndCancelsQueuedWork() throws Exception {
        executor = new DatabaseExecutor(1, 10, "test-db", new CapturingLog().log());
        CountDownLatch started = new CountDownLatch(1);
        CompletableFuture<Object> stuck = executor.submit(() -> {
            started.countDown();
            Thread.sleep(60_000);
            return null;
        });
        assertTrue(started.await(5, TimeUnit.SECONDS));
        CompletableFuture<Integer> queued = executor.submit(() -> 1);

        long start = System.nanoTime();
        DatabaseExecutor.ShutdownReport report = executor.shutdown(Duration.ofMillis(300));
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertFalse(report.completedInTime());
        assertEquals(1, report.cancelledQueued());
        assertTrue(elapsedMillis < 3_000, "shutdown took " + elapsedMillis + " ms");
        assertEquals(DatabaseException.Reason.SHUTTING_DOWN, reasonOf(queued));
        assertThrows(CompletionException.class, stuck::join, "the interrupted work fails");
    }

    @Test
    void workSubmittedAfterShutdownIsRefused() {
        executor = new DatabaseExecutor(1, 10, "test-db", new CapturingLog().log());
        executor.shutdown(Duration.ofSeconds(1));

        assertEquals(DatabaseException.Reason.SHUTTING_DOWN, reasonOf(executor.submit(() -> 1)));
    }
}
