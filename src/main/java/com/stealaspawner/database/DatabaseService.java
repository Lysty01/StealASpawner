package com.stealaspawner.database;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * Database access for the other modules of the plugin.
 *
 * <p>Every operation runs asynchronously on a dedicated database thread and returns a
 * {@link CompletableFuture}. Operations are refused (failed future, nothing executed) unless the
 * state is {@link DatabaseState#READY}.</p>
 *
 * <p>Never call {@code join()} or {@code get()} on these futures from the server main thread. To use
 * the Bukkit API with a result, continue on the server thread:</p>
 * <pre>{@code
 * database.supplyAsync(connection -> repository.find(connection, key))
 *         .thenAcceptAsync(value -> player.sendMessage(...), database.serverThread());
 * }</pre>
 */
public interface DatabaseService {

    DatabaseState state();

    /** Whether operations are currently accepted. */
    default boolean isReady() {
        return state().acceptsOperations();
    }

    /** Runs {@code work} on one connection in auto-commit mode. */
    <T> CompletableFuture<T> supplyAsync(SqlWork<T> work);

    /** Runs {@code work} in one transaction: committed if it succeeds, rolled back otherwise. */
    <T> CompletableFuture<T> transactionAsync(SqlWork<T> work);

    /** Executor that runs tasks on the server main thread (dropped if the plugin is disabled). */
    Executor serverThread();

    /** In-memory diagnostics; never runs SQL. */
    DatabaseHealth health();
}
