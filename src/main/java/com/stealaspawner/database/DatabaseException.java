package com.stealaspawner.database;

import java.util.Objects;

/**
 * Controlled database error. Messages never contain passwords or JDBC credentials; the original
 * {@link java.sql.SQLException} is kept as the cause for the server log.
 */
public class DatabaseException extends RuntimeException {

    /** Why an operation failed. */
    public enum Reason {
        /** {@code database.enabled} is false. */
        DISABLED,
        /** The service is not {@link DatabaseState#READY} (initializing, degraded or failed). */
        UNAVAILABLE,
        /** The plugin is stopping. */
        SHUTTING_DOWN,
        /** The SQL queue is full; the operation was refused without being executed. */
        OVERLOADED,
        /** No connection could be obtained or the connection was lost. */
        CONNECTION_FAILED,
        /** A statement failed; the transaction (if any) was rolled back. */
        QUERY_FAILED,
        /** The commit failed: the transaction may or may not have been applied. Never retried automatically. */
        COMMIT_UNCERTAIN,
        /** A transaction was started inside another one on the same thread. */
        NESTED_TRANSACTION,
        /** A blocking database call was made on the server main thread. */
        MAIN_THREAD,
        /** Schema migration failed or the schema is incompatible. */
        MIGRATION_FAILED,
        /** Startup of the database service failed. */
        INITIALIZATION_FAILED
    }

    private final Reason reason;

    public DatabaseException(Reason reason, String message) {
        this(reason, message, null);
    }

    public DatabaseException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = Objects.requireNonNull(reason, "reason");
    }

    public Reason reason() {
        return reason;
    }
}
