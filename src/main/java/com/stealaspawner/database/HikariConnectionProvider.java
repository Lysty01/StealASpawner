package com.stealaspawner.database;

import com.stealaspawner.config.DatabaseConfiguration;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import org.mariadb.jdbc.MariaDbDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;

/**
 * {@link ConnectionProvider} backed by one HikariCP pool for the whole plugin.
 *
 * <p>The MariaDB data source is created directly (no {@code DriverManager}, no ServiceLoader lookup).
 * The JDBC URL never contains credentials: user and password are passed to the driver separately.</p>
 */
public final class HikariConnectionProvider implements ConnectionProvider {

    static final String POOL_NAME = "StealASpawner-Pool";

    private final HikariDataSource dataSource;

    private HikariConnectionProvider(HikariDataSource dataSource) {
        this.dataSource = dataSource;
    }

    /**
     * Creates the pool and opens the first connection. Fails within {@code pool.connection-timeout-ms}
     * if MariaDB is unreachable or rejects the credentials.
     *
     * @throws SQLException if the pool cannot be initialized
     */
    public static HikariConnectionProvider create(DatabaseConfiguration config) throws SQLException {
        Objects.requireNonNull(config, "config");
        MariaDbDataSource mariadb = new MariaDbDataSource();
        mariadb.setUrl(config.jdbcUrl());
        mariadb.setUser(config.username());
        mariadb.setPassword(config.password().reveal());

        DatabaseConfiguration.Pool pool = config.pool();
        HikariConfig hikari = new HikariConfig();
        hikari.setPoolName(POOL_NAME);
        hikari.setDataSource(mariadb);
        hikari.setMaximumPoolSize(pool.maximumPoolSize());
        hikari.setMinimumIdle(pool.minimumIdle());
        hikari.setConnectionTimeout(pool.connectionTimeoutMs());
        hikari.setValidationTimeout(pool.validationTimeoutMs());
        hikari.setIdleTimeout(pool.idleTimeoutMs());
        hikari.setMaxLifetime(pool.maxLifetimeMs());
        hikari.setInitializationFailTimeout(pool.connectionTimeoutMs());
        hikari.setAutoCommit(true);
        hikari.setRegisterMbeans(false);
        try {
            return new HikariConnectionProvider(new HikariDataSource(hikari));
        } catch (RuntimeException e) {
            // HikariCP wraps the driver error in PoolInitializationException (unchecked).
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw cause instanceof SQLException sql ? sql : new SQLException(cause.getMessage(), "08001", cause);
        }
    }

    @Override
    public Connection getConnection() throws SQLException {
        return dataSource.getConnection();
    }

    @Override
    public DataSource dataSource() {
        return dataSource;
    }

    @Override
    public void evict(Connection connection) {
        dataSource.evictConnection(connection);
    }

    @Override
    public PoolStatistics statistics() {
        HikariPoolMXBean bean = dataSource.getHikariPoolMXBean();
        int max = dataSource.getMaximumPoolSize();
        if (bean == null) {
            return new PoolStatistics(0, 0, 0, max, 0);
        }
        return new PoolStatistics(bean.getActiveConnections(), bean.getIdleConnections(),
                bean.getTotalConnections(), max, bean.getThreadsAwaitingConnection());
    }

    @Override
    public void close() {
        dataSource.close();
    }
}
