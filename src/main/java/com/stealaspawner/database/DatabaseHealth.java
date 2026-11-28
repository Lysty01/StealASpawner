package com.stealaspawner.database;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Diagnostic snapshot of the database service, without any secret. Built from values already in
 * memory: obtaining it never runs SQL and never blocks.
 *
 * @param state               current lifecycle state
 * @param serverVersion       MariaDB version reported at startup, if known
 * @param schemaVersion       current schema version, if migrations ran
 * @param appliedMigrations   number of applied migrations, or -1 if unknown
 * @param pool                pool counters, if a pool exists
 * @param pendingTasks        operations waiting in the SQL queue
 * @param queueCapacity       capacity of the SQL queue, or 0 without executor
 * @param lastCheck           time of the last availability check, if any
 * @param lastCheckSucceeded  result of the last check
 * @param lastSuccessLatency  latency of the last successful check, if any
 * @param consecutiveFailures failed checks since the last success
 * @param lastError           last error message (sanitized), if any
 */
public record DatabaseHealth(
        DatabaseState state,
        Optional<String> serverVersion,
        Optional<String> schemaVersion,
        int appliedMigrations,
        Optional<ConnectionProvider.PoolStatistics> pool,
        int pendingTasks,
        int queueCapacity,
        Optional<Instant> lastCheck,
        boolean lastCheckSucceeded,
        Optional<Duration> lastSuccessLatency,
        int consecutiveFailures,
        Optional<String> lastError) {

    public boolean available() {
        return state.acceptsOperations();
    }
}
