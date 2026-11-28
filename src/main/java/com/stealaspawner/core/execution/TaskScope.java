package com.stealaspawner.core.execution;

import com.stealaspawner.logging.PluginLog;

import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;

/**
 * Asynchronous work owned by <b>one</b> plugin instance, and the delivery of its results to the server
 * thread.
 *
 * <p>Typical use by a future module (threading contract in the comments):</p>
 * <pre>{@code
 * UUID playerId = player.getUniqueId();                 // server thread: capture plain data only
 * tasks.onServerThread(
 *         database.transactionAsync(c -> repo.load(c, playerId)),   // SQL executor
 *         (result, error) -> {                          // server thread, only if this instance is still active
 *             Player online = Bukkit.getPlayer(playerId);           // re-resolve, never keep Player objects
 *             ...
 *         });
 * }</pre>
 *
 * <ul>
 *   <li>Tracked operations are forgotten as soon as they complete: completed futures are never kept.</li>
 *   <li>Callbacks run on the server thread, and only if the scope is still open <b>when they run</b>.
 *       After {@link #close()} they are dropped, so a callback of a disabled instance can never act
 *       on a new instance.</li>
 *   <li>Callback exceptions are logged, never swallowed silently.</li>
 *   <li>{@link #close()} does <b>not</b> cancel the underlying operations (a JDBC statement cannot be
 *       cancelled through a {@link CompletableFuture}). The futures returned by {@link #track} then
 *       fail with {@link ScopeClosedException}, which means "result not delivered", not "cancelled"
 *       nor "failed". Confirmed failures and uncertain outcomes keep their own exceptions.</li>
 * </ul>
 * Never call {@code join()} or {@code get()} on these futures from the server thread.
 */
public final class TaskScope {

    private final String owner;
    private final Executor serverThread;
    private final PluginLog log;
    private final Set<CompletableFuture<?>> tracked = ConcurrentHashMap.newKeySet();
    private final AtomicLong droppedCallbacks = new AtomicLong();
    private volatile boolean open = true;

    /**
     * @param owner        name of the owning instance, for logs
     * @param serverThread executor running tasks on the server thread
     */
    public TaskScope(String owner, Executor serverThread, PluginLog log) {
        this.owner = Objects.requireNonNull(owner, "owner");
        this.serverThread = Objects.requireNonNull(serverThread, "serverThread");
        this.log = Objects.requireNonNull(log, "log");
    }

    /**
     * Follows an operation started elsewhere (for example by the database service). The returned
     * future completes like {@code operation}, or fails with {@link ScopeClosedException} if the scope
     * closes first. Thread: any.
     */
    public <T> CompletableFuture<T> track(CompletableFuture<T> operation) {
        Objects.requireNonNull(operation, "operation");
        if (!open) {
            return CompletableFuture.failedFuture(new ScopeClosedException("Plugin instance '" + owner + "' is stopping"));
        }
        CompletableFuture<T> result = new CompletableFuture<>();
        tracked.add(result);
        operation.whenComplete((value, error) -> {
            tracked.remove(result);
            if (error != null) {
                result.completeExceptionally(error);
            } else {
                result.complete(value);
            }
        });
        if (!open) { // closed between the check and the registration
            tracked.remove(result);
            result.completeExceptionally(new ScopeClosedException("Plugin instance '" + owner + "' is stopping"));
        }
        return result;
    }

    /**
     * Runs {@code callback} on the server thread when {@code operation} completes, if this scope is
     * still open at that moment. {@code error} is the unwrapped cause when the operation failed.
     * Thread: any; the callback always runs on the server thread.
     */
    public <T> void onServerThread(CompletableFuture<T> operation, BiConsumer<? super T, ? super Throwable> callback) {
        Objects.requireNonNull(callback, "callback");
        track(operation).whenComplete((value, error) -> {
            if (!open) {
                droppedCallbacks.incrementAndGet();
                return;
            }
            serverThread.execute(() -> {
                if (!open) {
                    droppedCallbacks.incrementAndGet();
                    return;
                }
                try {
                    callback.accept(value, unwrap(error));
                } catch (RuntimeException e) {
                    log.severe("Error in an asynchronous callback of '" + owner + "'", e);
                }
            });
        });
    }

    /** Operations followed and not completed yet. */
    public int pendingCount() {
        return tracked.size();
    }

    /** Callbacks dropped because the scope was closed. */
    public long droppedCallbacks() {
        return droppedCallbacks.get();
    }

    public boolean isOpen() {
        return open;
    }

    /**
     * Refuses new work, drops pending callbacks and fails the tracked futures with
     * {@link ScopeClosedException}. Never waits; idempotent.
     */
    public void close() {
        if (!open) {
            return;
        }
        open = false;
        int pending = tracked.size();
        for (CompletableFuture<?> future : Set.copyOf(tracked)) {
            future.completeExceptionally(new ScopeClosedException("Plugin instance '" + owner + "' stopped before the result was delivered"));
        }
        tracked.clear();
        if (pending > 0) {
            log.info(pending + " asynchronous result(s) will not be delivered because the plugin is stopping.");
        }
    }

    private static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while ((current instanceof java.util.concurrent.CompletionException
                || current instanceof java.util.concurrent.ExecutionException) && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }
}
