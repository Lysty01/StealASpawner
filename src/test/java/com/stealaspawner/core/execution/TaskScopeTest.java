package com.stealaspawner.core.execution;

import com.stealaspawner.database.DatabaseException;
import com.stealaspawner.testutil.CapturingLog;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TaskScopeTest {

    /** Simulated server thread: tasks wait in a queue until {@link #tick()}, like the Bukkit scheduler. */
    private static final class FakeServerThread implements java.util.concurrent.Executor {
        private final List<Runnable> queue = new ArrayList<>();
        private Thread ranOn;

        @Override
        public synchronized void execute(Runnable task) {
            queue.add(task);
        }

        synchronized void tick() {
            List<Runnable> tasks = new ArrayList<>(queue);
            queue.clear();
            ranOn = Thread.currentThread();
            tasks.forEach(Runnable::run);
        }

        synchronized int queued() {
            return queue.size();
        }
    }

    private final CapturingLog logs = new CapturingLog();
    private final FakeServerThread serverThread = new FakeServerThread();
    private final TaskScope scope = new TaskScope("StealASpawner", serverThread, logs.log());

    @Test
    void resultIsDeliveredOnTheServerThreadNeverOnTheCompletingThread() throws Exception {
        CompletableFuture<Integer> operation = new CompletableFuture<>();
        AtomicReference<Thread> callbackThread = new AtomicReference<>();
        AtomicReference<Integer> received = new AtomicReference<>();
        scope.onServerThread(operation, (value, error) -> {
            callbackThread.set(Thread.currentThread());
            received.set(value);
        });

        Thread sqlThread = new Thread(() -> operation.complete(42), "StealASpawner-DB-1");
        sqlThread.start();
        sqlThread.join();

        assertNull(received.get(), "nothing runs before the server tick");
        serverThread.tick();
        assertEquals(42, received.get());
        assertEquals(serverThread.ranOn, callbackThread.get());
    }

    @Test
    void failuresAreDeliveredUnwrappedWithTheirOwnException() {
        CompletableFuture<Integer> operation = new CompletableFuture<>();
        AtomicReference<Throwable> received = new AtomicReference<>();
        scope.onServerThread(operation, (value, error) -> received.set(error));
        DatabaseException uncertain = new DatabaseException(DatabaseException.Reason.COMMIT_UNCERTAIN, "commit result unknown");

        operation.completeExceptionally(new CompletionException(uncertain));
        serverThread.tick();

        assertSame(uncertain, received.get(), "an uncertain outcome must stay identified as such");
    }

    @Test
    void callbackExceptionsAreLogged() {
        CompletableFuture<Integer> operation = CompletableFuture.completedFuture(1);
        scope.onServerThread(operation, (value, error) -> {
            throw new IllegalStateException("bug in callback");
        });

        serverThread.tick();

        assertTrue(logs.contains(Level.SEVERE, "Error in an asynchronous callback of 'StealASpawner'"));
    }

    @Test
    void trackedFutureCompletesLikeTheOperationAndIsForgotten() {
        CompletableFuture<String> operation = new CompletableFuture<>();
        CompletableFuture<String> tracked = scope.track(operation);
        assertEquals(1, scope.pendingCount());

        operation.complete("done");

        assertEquals("done", tracked.join());
        assertEquals(0, scope.pendingCount(), "completed futures must not be kept");
    }

    @Test
    void newWorkIsRefusedAfterClose() {
        scope.close();

        CompletionException error = assertThrows(CompletionException.class, () -> scope.track(new CompletableFuture<>()).join());

        assertInstanceOf(ScopeClosedException.class, error.getCause());
        assertFalse(scope.isOpen());
    }

    @Test
    void closeDropsPendingCallbacksEvenIfAlreadyScheduled() {
        CompletableFuture<Integer> beforeTick = new CompletableFuture<>();
        CompletableFuture<Integer> afterClose = new CompletableFuture<>();
        List<Integer> received = new ArrayList<>();
        scope.onServerThread(beforeTick, (value, error) -> received.add(value));
        scope.onServerThread(afterClose, (value, error) -> received.add(value));
        beforeTick.complete(1);                 // callback scheduled on the server thread...
        assertEquals(1, serverThread.queued());

        scope.close();                          // ...but the instance stops before the tick
        afterClose.complete(2);
        serverThread.tick();

        assertEquals(List.of(), received, "no callback may run after the instance stopped");
        assertEquals(2, scope.droppedCallbacks());
    }

    @Test
    void closeFailsTrackedFuturesWithoutCancellingTheOperation() {
        CompletableFuture<String> operation = new CompletableFuture<>();
        CompletableFuture<String> tracked = scope.track(operation);

        scope.close();

        CompletionException error = assertThrows(CompletionException.class, tracked::join);
        assertInstanceOf(ScopeClosedException.class, error.getCause());
        assertFalse(operation.isDone(), "closing the scope must not pretend the operation was cancelled");
        assertTrue(operation.complete("still completes"));
        assertEquals(0, scope.pendingCount());
        assertTrue(logs.contains(Level.INFO, "1 asynchronous result(s) will not be delivered"));
    }

    @Test
    void closeIsIdempotent() {
        scope.track(new CompletableFuture<>());
        scope.close();
        scope.close();

        assertEquals(1, logs.messages(Level.INFO).stream().filter(m -> m.contains("will not be delivered")).count());
    }

    @Test
    void twoInstancesAreIsolated() {
        FakeServerThread newServerThread = new FakeServerThread();
        TaskScope newInstance = new TaskScope("StealASpawner", newServerThread, logs.log());
        CompletableFuture<Integer> oldOperation = new CompletableFuture<>();
        List<String> received = new ArrayList<>();
        scope.onServerThread(oldOperation, (value, error) -> received.add("old"));
        scope.close();                                   // old instance disabled

        newInstance.onServerThread(CompletableFuture.completedFuture(1), (value, error) -> received.add("new"));
        oldOperation.complete(1);                        // late result of the old instance
        serverThread.tick();
        newServerThread.tick();

        assertEquals(List.of("new"), received);
        assertTrue(newInstance.isOpen());
        assertEquals(0, newInstance.droppedCallbacks());
    }
}
