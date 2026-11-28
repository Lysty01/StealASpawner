package com.stealaspawner.testutil;

import com.stealaspawner.database.ConnectionProvider;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * In-memory {@link ConnectionProvider} for unit tests. Connections are dynamic proxies that record
 * what the code under test does (borrow, close, commit, rollback, auto-commit) and can be told to fail.
 * It does not execute SQL; real SQL is covered by the MariaDB integration tests.
 */
public final class FakeConnectionProvider implements ConnectionProvider {

    public final AtomicInteger borrowed = new AtomicInteger();
    public final AtomicInteger open = new AtomicInteger();
    public final AtomicInteger commits = new AtomicInteger();
    public final AtomicInteger rollbacks = new AtomicInteger();
    public final AtomicInteger evicted = new AtomicInteger();
    public final AtomicBoolean closed = new AtomicBoolean();

    public volatile boolean failOnGetConnection;
    public volatile boolean failOnCommit;
    public volatile boolean failOnRollback;
    public volatile boolean failOnResetAutoCommit;
    public volatile boolean invalid;
    /** Number of next connections that are lent already broken (stale after an outage). */
    public final AtomicInteger staleNext = new AtomicInteger();

    @Override
    public Connection getConnection() throws SQLException {
        if (closed.get()) {
            throw new SQLException("pool closed");
        }
        if (failOnGetConnection) {
            throw new SQLTransientConnectionException("Connection is not available, request timed out", "08001");
        }
        borrowed.incrementAndGet();
        open.incrementAndGet();
        boolean stale = staleNext.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0;
        boolean[] autoCommit = {true};
        boolean[] isClosed = {false};
        return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "close" -> {
                        if (!isClosed[0]) {
                            isClosed[0] = true;
                            open.decrementAndGet();
                        }
                        yield null;
                    }
                    case "isClosed" -> isClosed[0];
                    case "getAutoCommit" -> autoCommit[0];
                    case "setAutoCommit" -> {
                        boolean value = (Boolean) args[0];
                        if (value && failOnResetAutoCommit) {
                            throw new SQLException("cannot reset auto-commit");
                        }
                        autoCommit[0] = value;
                        yield null;
                    }
                    case "commit" -> {
                        if (failOnCommit) {
                            throw new SQLException("Communications link failure during commit", "08S01");
                        }
                        commits.incrementAndGet();
                        yield null;
                    }
                    case "rollback" -> {
                        if (failOnRollback) {
                            throw new SQLException("rollback failed");
                        }
                        rollbacks.incrementAndGet();
                        yield null;
                    }
                    case "isValid" -> !invalid && !stale;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "FakeConnection";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    @Override
    public DataSource dataSource() {
        throw new UnsupportedOperationException("no DataSource in unit tests");
    }

    @Override
    public void evict(Connection connection) {
        evicted.incrementAndGet();
    }

    @Override
    public PoolStatistics statistics() {
        return new PoolStatistics(open.get(), 0, open.get(), 10, 0);
    }

    @Override
    public void close() {
        closed.set(true);
    }
}
