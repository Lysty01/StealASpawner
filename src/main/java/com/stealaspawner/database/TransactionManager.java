package com.stealaspawner.database;

import com.stealaspawner.logging.PluginLog;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLTransientConnectionException;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * Runs SQL work on one pooled connection, optionally inside a transaction.
 *
 * <p>These methods block: they are meant to run on a database thread (see {@link DatabaseService}).
 * Calling them on the server main thread fails with {@link DatabaseException.Reason#MAIN_THREAD}.</p>
 *
 * <h2>Transactions</h2>
 * <ol>
 *   <li>Borrow a connection and disable auto-commit.</li>
 *   <li>Run the work on that same connection.</li>
 *   <li>Commit if it succeeds; roll back if it throws. The original exception is rethrown, rollback
 *       failures are attached to it as suppressed exceptions.</li>
 *   <li>If the commit itself fails, the outcome is unknown: {@link DatabaseException.Reason#COMMIT_UNCERTAIN}
 *       is thrown and the work is <b>never retried automatically</b>.</li>
 *   <li>Restore auto-commit and return the connection to the pool (it is evicted if it cannot be restored).</li>
 * </ol>
 * Nested transactions are not supported: starting one inside another on the same thread fails with
 * {@link DatabaseException.Reason#NESTED_TRANSACTION}. Pass the {@link Connection} to the code that
 * must take part in the current transaction instead.
 */
public final class TransactionManager {

    private static final ThreadLocal<Boolean> IN_TRANSACTION = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private final ConnectionProvider connections;
    private final BooleanSupplier onMainThread;
    private final PluginLog log;

    /**
     * @param onMainThread returns {@code true} when called on the server main thread
     */
    public TransactionManager(ConnectionProvider connections, BooleanSupplier onMainThread, PluginLog log) {
        this.connections = Objects.requireNonNull(connections, "connections");
        this.onMainThread = Objects.requireNonNull(onMainThread, "onMainThread");
        this.log = Objects.requireNonNull(log, "log");
    }

    /** Runs {@code work} on one connection in auto-commit mode (each statement is committed on its own). */
    public <T> T withConnection(SqlWork<T> work) {
        requireDatabaseThread();
        try (Connection connection = borrow()) {
            return work.execute(connection);
        } catch (SQLException e) {
            throw translate(e, "SQL operation failed");
        }
    }

    /** Runs {@code work} in a single transaction. */
    public <T> T inTransaction(SqlWork<T> work) {
        requireDatabaseThread();
        if (IN_TRANSACTION.get()) {
            throw new DatabaseException(DatabaseException.Reason.NESTED_TRANSACTION,
                    "A transaction is already running on this thread; nested transactions are not supported");
        }
        IN_TRANSACTION.set(Boolean.TRUE);
        Connection connection = null;
        try {
            connection = borrow();
            connection.setAutoCommit(false);
            T result;
            try {
                result = work.execute(connection);
            } catch (Throwable error) {
                rollback(connection, error);
                if (error instanceof SQLException sql) {
                    throw translate(sql, "Transaction rolled back after an SQL error");
                }
                throw error;
            }
            try {
                connection.commit();
            } catch (SQLException commitError) {
                DatabaseException uncertain = new DatabaseException(DatabaseException.Reason.COMMIT_UNCERTAIN,
                        "Commit failed: the transaction may or may not have been applied. It is not retried automatically.",
                        commitError);
                rollback(connection, uncertain);
                throw uncertain;
            }
            return result;
        } catch (SQLException e) {
            throw translate(e, "Transaction could not be started");
        } finally {
            IN_TRANSACTION.remove();
            release(connection);
        }
    }

    private Connection borrow() throws SQLException {
        try {
            return connections.getConnection();
        } catch (SQLException e) {
            throw new DatabaseException(DatabaseException.Reason.CONNECTION_FAILED,
                    "No database connection available: " + e.getMessage(), e);
        }
    }

    private void requireDatabaseThread() {
        if (onMainThread.getAsBoolean()) {
            throw new DatabaseException(DatabaseException.Reason.MAIN_THREAD,
                    "Blocking database access on the server main thread is forbidden; use DatabaseService async methods");
        }
    }

    private static void rollback(Connection connection, Throwable original) {
        try {
            connection.rollback();
        } catch (SQLException rollbackError) {
            original.addSuppressed(rollbackError);
        }
    }

    private void release(Connection connection) {
        if (connection == null) {
            return;
        }
        try {
            if (!connection.getAutoCommit()) {
                connection.setAutoCommit(true);
            }
        } catch (SQLException e) {
            log.debug(() -> "Connection could not be reset and is evicted from the pool: " + e.getMessage());
            connections.evict(connection);
        }
        try {
            connection.close();
        } catch (SQLException e) {
            log.debug(() -> "Error while returning a connection to the pool: " + e.getMessage());
        }
    }

    /** Converts an SQL error into a {@link DatabaseException}, classifying connection problems. */
    static DatabaseException translate(SQLException e, String context) {
        if (isConnectionFailure(e)) {
            return new DatabaseException(DatabaseException.Reason.CONNECTION_FAILED, context + ": connection lost (" + e.getMessage() + ")", e);
        }
        return new DatabaseException(DatabaseException.Reason.QUERY_FAILED, context + ": " + e.getMessage(), e);
    }

    /** Connection-level failure (SQLState class 08, or the JDBC connection exception types). */
    static boolean isConnectionFailure(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof SQLTransientConnectionException || t instanceof SQLNonTransientConnectionException) {
                return true;
            }
            if (t instanceof SQLException sql && sql.getSQLState() != null && sql.getSQLState().startsWith("08")) {
                return true;
            }
            if (t instanceof DatabaseException db && db.reason() == DatabaseException.Reason.CONNECTION_FAILED) {
                return true;
            }
        }
        return false;
    }
}
