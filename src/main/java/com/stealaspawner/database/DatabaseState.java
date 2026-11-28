package com.stealaspawner.database;

/** Lifecycle of the database service. SQL operations are only accepted in {@link #READY}. */
public enum DatabaseState {
    /** {@code database.enabled: false}: no pool, every operation is refused. */
    DISABLED,
    /** Connecting and running migrations (off the main thread). */
    INITIALIZING,
    /** MariaDB reachable and schema up to date: operations are accepted. */
    READY,
    /** Connection lost after startup: operations are refused until a health check succeeds again. */
    DEGRADED,
    /** Startup failed (connection, credentials, migration): operations are refused until the server restarts. */
    FAILED,
    /** The plugin is stopping: new operations are refused, running ones may finish. */
    SHUTTING_DOWN,
    /** Resources are closed. */
    STOPPED;

    /** Whether SQL operations are accepted. */
    public boolean acceptsOperations() {
        return this == READY;
    }
}
