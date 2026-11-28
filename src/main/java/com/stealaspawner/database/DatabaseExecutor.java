package com.stealaspawner.database;

import com.stealaspawner.logging.PluginLog;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Dedicated thread pool for SQL work.
 *
 * <ul>
 *   <li>Fixed number of threads named {@code StealASpawner-DB-<n>}; never the common ForkJoin pool.</li>
 *   <li>Bounded queue. When it is full the operation fails immediately with
 *       {@link DatabaseException.Reason#OVERLOADED}: work is never run on the caller's thread.</li>
 *   <li>Every failure is delivered through the returned future; nothing is thrown to the pool.</li>
 *   <li>{@link #shutdown(Duration)} lets running work finish within a bounded time, then interrupts it
 *       and fails the queued work with {@link DatabaseException.Reason#SHUTTING_DOWN}.</li>
 * </ul>
 */
public final class DatabaseExecutor {

    /** Outcome of {@link #shutdown(Duration)}. */
    public record ShutdownReport(boolean completedInTime, int cancelledQueued) {
    }

    private final ThreadPoolExecutor pool;
    private final int queueCapacity;
    private final PluginLog log;

    public DatabaseExecutor(int threads, int queueCapacity, String threadPrefix, PluginLog log) {
        if (threads < 1 || queueCapacity < 1) {
            throw new IllegalArgumentException("threads and queueCapacity must be positive");
        }
        this.queueCapacity = queueCapacity;
        this.log = Objects.requireNonNull(log, "log");
        this.pool = new ThreadPoolExecutor(threads, threads, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queueCapacity), threadFactory(threadPrefix), new ThreadPoolExecutor.AbortPolicy());
    }

    private ThreadFactory threadFactory(String prefix) {
        AtomicInteger counter = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + "-" + counter.incrementAndGet());
            thread.setDaemon(true);
            thread.setUncaughtExceptionHandler((t, e) -> log.severe("Uncaught error in " + t.getName(), e));
            return thread;
        };
    }

    /**
     * Schedules work on a database thread. The future completes on that thread; use
     * {@code thenAcceptAsync(..., serverThread)} to come back to the server thread.
     */
    public <T> CompletableFuture<T> submit(Callable<T> work) {
        Objects.requireNonNull(work, "work");
        Task<T> task = new Task<>(work);
        try {
            pool.execute(task);
        } catch (RejectedExecutionException e) {
            task.future.completeExceptionally(pool.isShutdown()
                    ? new DatabaseException(DatabaseException.Reason.SHUTTING_DOWN, "The database service is stopping")
                    : new DatabaseException(DatabaseException.Reason.OVERLOADED,
                    "The SQL queue is full (" + queueCapacity + " pending operations); the operation was not executed"));
        }
        return task.future;
    }

    /** Operations waiting for a thread. */
    public int pendingTasks() {
        return pool.getQueue().size();
    }

    /** Operations currently running. */
    public int activeTasks() {
        return pool.getActiveCount();
    }

    public int queueCapacity() {
        return queueCapacity;
    }

    public boolean isShutdown() {
        return pool.isShutdown();
    }

    /**
     * Stops accepting work, waits up to {@code timeout} for running and queued work, then interrupts
     * the threads and fails what is still queued. Never waits longer than {@code timeout} plus one second.
     */
    public ShutdownReport shutdown(Duration timeout) {
        pool.shutdown();
        try {
            if (pool.awaitTermination(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                return new ShutdownReport(true, 0);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        List<Runnable> queued = pool.shutdownNow();
        for (Runnable runnable : queued) {
            if (runnable instanceof Task<?> task) {
                task.future.completeExceptionally(new DatabaseException(DatabaseException.Reason.SHUTTING_DOWN,
                        "Cancelled: the database service stopped before this operation started"));
            }
        }
        try {
            pool.awaitTermination(1, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return new ShutdownReport(false, queued.size());
    }

    private static final class Task<T> implements Runnable {
        private final Callable<T> work;
        private final CompletableFuture<T> future = new CompletableFuture<>();

        private Task(Callable<T> work) {
            this.work = work;
        }

        @Override
        public void run() {
            if (future.isDone()) {
                return;
            }
            try {
                future.complete(work.call());
            } catch (Throwable error) {
                future.completeExceptionally(error);
            }
        }
    }
}
