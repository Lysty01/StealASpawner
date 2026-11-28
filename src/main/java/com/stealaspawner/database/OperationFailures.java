package com.stealaspawner.database;

import com.stealaspawner.core.execution.ScopeClosedException;
import com.stealaspawner.core.result.OperationResult;
import com.stealaspawner.core.result.OperationStatus;

import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/**
 * Converts the exceptions of asynchronous operations into {@link OperationResult} failures, keeping
 * the distinction between "nothing happened" and "unknown outcome".
 */
public final class OperationFailures {

    /** How the failed operation used the database. */
    public enum Mode {
        /** Reads only. */
        READ,
        /**
         * Writes inside {@code DatabaseService.transactionAsync}: a failure before the commit means the
         * transaction was rolled back (InnoDB also rolls back when the connection drops).
         */
        TRANSACTION,
        /**
         * Writes in auto-commit mode ({@code supplyAsync}): if the connection is lost while a statement
         * runs, it may have been applied. Critical writes must use {@link #TRANSACTION}.
         */
        AUTO_COMMIT_WRITE
    }

    private OperationFailures() {
    }

    public static <T> OperationResult<T> from(Throwable error, Mode mode) {
        Throwable cause = unwrap(error);
        if (cause instanceof DatabaseException db) {
            return OperationResult.failure(statusOf(db.reason(), mode), db.getMessage(), db);
        }
        if (cause instanceof ScopeClosedException closed) {
            // The plugin is stopping: the result was not delivered, the operation itself may have run.
            return OperationResult.failure(mode == Mode.READ ? OperationStatus.SERVICE_UNAVAILABLE : OperationStatus.OUTCOME_UNKNOWN,
                    closed.getMessage(), closed);
        }
        return OperationResult.failure(mode == Mode.AUTO_COMMIT_WRITE ? OperationStatus.OUTCOME_UNKNOWN : OperationStatus.INTERNAL_ERROR,
                cause.getClass().getSimpleName() + (cause.getMessage() == null ? "" : ": " + cause.getMessage()), cause);
    }

    /** Category of a database failure for the given mode. */
    public static OperationStatus statusOf(DatabaseException.Reason reason, Mode mode) {
        return switch (reason) {
            case DISABLED, UNAVAILABLE, SHUTTING_DOWN -> OperationStatus.SERVICE_UNAVAILABLE; // refused before execution
            case OVERLOADED -> OperationStatus.BUSY;                                       // refused before execution
            case COMMIT_UNCERTAIN -> OperationStatus.OUTCOME_UNKNOWN;
            case CONNECTION_FAILED -> mode == Mode.AUTO_COMMIT_WRITE ? OperationStatus.OUTCOME_UNKNOWN : OperationStatus.SERVICE_UNAVAILABLE;
            case QUERY_FAILED -> mode == Mode.AUTO_COMMIT_WRITE ? OperationStatus.OUTCOME_UNKNOWN : OperationStatus.INTERNAL_ERROR;
            case NESTED_TRANSACTION, MAIN_THREAD, MIGRATION_FAILED, INITIALIZATION_FAILED -> OperationStatus.INTERNAL_ERROR;
        };
    }

    private static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while ((current instanceof CompletionException || current instanceof ExecutionException) && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }
}
