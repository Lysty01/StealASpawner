package com.stealaspawner.database;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;

/**
 * Controlled access to pooled JDBC connections.
 *
 * <p>Callers must close every connection they obtain (try-with-resources), which returns it to the pool.</p>
 */
public interface ConnectionProvider extends AutoCloseable {

    /** Borrows a connection, waiting at most {@code pool.connection-timeout-ms}. */
    Connection getConnection() throws SQLException;

    /** Pooled data source, used by Flyway for migrations. */
    DataSource dataSource();

    /** Removes a connection whose state is unknown (for example after a failed reset) from the pool. */
    void evict(Connection connection);

    /** Current pool usage, without secrets. */
    PoolStatistics statistics();

    /** Closes every connection of the pool. Idempotent. */
    @Override
    void close();

    /** Pool usage counters. */
    record PoolStatistics(int active, int idle, int total, int maximum, int awaitingThreads) {
    }
}
