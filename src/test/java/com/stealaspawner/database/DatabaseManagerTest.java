package com.stealaspawner.database;

import com.stealaspawner.config.DatabaseConfiguration;
import com.stealaspawner.testutil.CapturingLog;
import com.stealaspawner.testutil.FakeConnectionProvider;
import com.stealaspawner.testutil.TestDatabaseConfigs;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseManagerTest {

    private final CapturingLog logs = new CapturingLog();
    private final FakeConnectionProvider provider = new FakeConnectionProvider();
    private DatabaseManager manager;

    @AfterEach
    void tearDown() {
        if (manager != null) {
            manager.shutdown();
        }
    }

    /** A provider whose connections answer SELECT VERSION() through a statement proxy. */
    private DatabaseManager.ConnectionProviderFactory workingFactory() {
        return config -> new VersionAwareProvider(provider);
    }

    private DatabaseManager newManager(DatabaseConfiguration config, DatabaseManager.ConnectionProviderFactory factory,
                                       DatabaseManager.Migrator migrator) {
        manager = new DatabaseManager(config, logs.log(), factory, migrator, Runnable::run, () -> false, Clock.systemUTC());
        return manager;
    }

    private static DatabaseManager.Migrator migrations() {
        return pool -> new MigrationManager.MigrationStatus("1", 1, 1);
    }

    private static DatabaseException.Reason reasonOf(CompletableFuture<?> future) {
        CompletionException error = assertThrows(CompletionException.class, () -> future.orTimeout(5, TimeUnit.SECONDS).join());
        return assertInstanceOf(DatabaseException.class, error.getCause()).reason();
    }

    private Stream<String> allLogs() {
        return Stream.of(Level.INFO, Level.WARNING, Level.SEVERE).flatMap(level -> logs.messages(level).stream());
    }

    @Test
    void disabledDatabaseRefusesEveryOperationAndCreatesNoPool() throws Exception {
        boolean[] factoryCalled = {false};
        newManager(TestDatabaseConfigs.disabled(), config -> {
            factoryCalled[0] = true;
            return provider;
        }, migrations());

        assertEquals(DatabaseState.DISABLED, manager.start().get(5, TimeUnit.SECONDS));

        assertFalse(factoryCalled[0]);
        assertFalse(manager.isReady());
        assertEquals(DatabaseException.Reason.DISABLED, reasonOf(manager.supplyAsync(connection -> 1)));
        assertEquals(DatabaseException.Reason.DISABLED, reasonOf(manager.transactionAsync(connection -> 1)));
        assertTrue(manager.health().pool().isEmpty());
    }

    @Test
    void successfulInitializationReachesReady() throws Exception {
        newManager(TestDatabaseConfigs.enabled(), workingFactory(), migrations());

        assertEquals(DatabaseState.READY, manager.start().get(5, TimeUnit.SECONDS));

        DatabaseHealth health = manager.health();
        assertTrue(health.available());
        assertEquals("11.8.10-MariaDB", health.serverVersion().orElseThrow());
        assertEquals("1", health.schemaVersion().orElseThrow());
        assertEquals(1, health.appliedMigrations());
        assertTrue(health.lastCheckSucceeded());
        assertEquals(42, manager.supplyAsync(connection -> 42).get(5, TimeUnit.SECONDS));
        assertTrue(logs.contains(Level.INFO, "Database ready: MariaDB 11.8.10-MariaDB, schema version 1"));
    }

    @Test
    void operationsAreRefusedBeforeReady() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        newManager(TestDatabaseConfigs.enabled(), config -> {
            release.await(10, TimeUnit.SECONDS);
            return new VersionAwareProvider(provider);
        }, migrations());

        CompletableFuture<DatabaseState> started = manager.start();
        assertEquals(DatabaseState.INITIALIZING, manager.state());
        assertEquals(DatabaseException.Reason.UNAVAILABLE, reasonOf(manager.supplyAsync(connection -> 1)));

        release.countDown();
        assertEquals(DatabaseState.READY, started.get(5, TimeUnit.SECONDS));
    }

    @Test
    void initializationRunsOffTheCallerThread() throws Exception {
        AtomicReference<Thread> initThread = new AtomicReference<>();
        newManager(TestDatabaseConfigs.enabled(), config -> {
            initThread.set(Thread.currentThread());
            return new VersionAwareProvider(provider);
        }, migrations());

        manager.start().get(5, TimeUnit.SECONDS);

        assertNotEquals(Thread.currentThread(), initThread.get());
        assertTrue(initThread.get().getName().startsWith("StealASpawner-DB-"));
    }

    @Test
    void operationsRunOnDatabaseThreads() throws Exception {
        newManager(TestDatabaseConfigs.enabled(), workingFactory(), migrations());
        manager.start().get(5, TimeUnit.SECONDS);

        String threadName = manager.supplyAsync(connection -> Thread.currentThread().getName()).get(5, TimeUnit.SECONDS);

        assertTrue(threadName.startsWith("StealASpawner-DB-"), threadName);
    }

    @Test
    void connectionFailureAtStartupFailsWithoutLeakingThePassword() throws Exception {
        newManager(TestDatabaseConfigs.enabled(), config -> {
            throw new SQLException("Access denied for user 'stealaspawner' (password " + TestDatabaseConfigs.PASSWORD + ")", "28000");
        }, migrations());

        assertEquals(DatabaseState.FAILED, manager.start().get(5, TimeUnit.SECONDS));

        assertEquals(DatabaseException.Reason.UNAVAILABLE, reasonOf(manager.supplyAsync(connection -> 1)));
        String error = manager.health().lastError().orElseThrow();
        assertTrue(error.contains("Access denied"), error);
        assertFalse(error.contains(TestDatabaseConfigs.PASSWORD));
        assertTrue(allLogs().noneMatch(line -> line.contains(TestDatabaseConfigs.PASSWORD)));
        assertTrue(logs.contains(Level.SEVERE, "Database startup failed"));
    }

    @Test
    void migrationFailureClosesThePoolAndFails() throws Exception {
        VersionAwareProvider pool = new VersionAwareProvider(provider);
        newManager(TestDatabaseConfigs.enabled(), config -> pool, p -> {
            throw new DatabaseException(DatabaseException.Reason.MIGRATION_FAILED, "Database migration failed: checksum mismatch for version 1");
        });

        assertEquals(DatabaseState.FAILED, manager.start().get(5, TimeUnit.SECONDS));

        assertTrue(provider.closed.get(), "the pool must be closed after a failed startup");
        assertTrue(manager.health().lastError().orElseThrow().contains("checksum mismatch"));
    }

    @Test
    void lostConnectionDegradesAndASuccessfulCheckRestoresReady() throws Exception {
        newManager(TestDatabaseConfigs.enabled(), workingFactory(), migrations());
        manager.start().get(5, TimeUnit.SECONDS);

        provider.failOnGetConnection = true;
        manager.runHealthCheck();
        assertEquals(DatabaseState.DEGRADED, manager.state());
        assertEquals(DatabaseException.Reason.UNAVAILABLE, reasonOf(manager.supplyAsync(connection -> 1)));
        assertFalse(manager.health().lastCheckSucceeded());

        provider.failOnGetConnection = false;
        manager.runHealthCheck();
        assertEquals(DatabaseState.READY, manager.state());
        assertEquals(7, manager.supplyAsync(connection -> 7).get(5, TimeUnit.SECONDS));
        assertTrue(logs.contains(Level.INFO, "Database connection restored after 1 failed check(s)"));
    }

    @Test
    void invalidConnectionDuringCheckDegrades() throws Exception {
        newManager(TestDatabaseConfigs.enabled(), workingFactory(), migrations());
        manager.start().get(5, TimeUnit.SECONDS);

        provider.invalid = true;
        manager.runHealthCheck();

        assertEquals(DatabaseState.DEGRADED, manager.state());
    }

    @Test
    void staleConnectionAfterAnOutageIsEvictedAndASingleCheckRestoresReady() throws Exception {
        newManager(TestDatabaseConfigs.enabled(), workingFactory(), migrations());
        manager.start().get(5, TimeUnit.SECONDS);
        provider.failOnGetConnection = true;
        manager.runHealthCheck();
        assertEquals(DatabaseState.DEGRADED, manager.state());

        provider.failOnGetConnection = false;
        provider.staleNext.set(1);   // the pool first lends a connection broken during the outage
        manager.runHealthCheck();

        assertEquals(DatabaseState.READY, manager.state());
        assertEquals(1, provider.evicted.get(), "the stale connection must be evicted, not returned to the pool");
        assertEquals(0, provider.open.get());
    }

    @Test
    void invalidConnectionsAreEvictedAndTheCheckFailsWhenMariaDbStillDoesNotAnswer() throws Exception {
        newManager(TestDatabaseConfigs.enabled(), workingFactory(), migrations());
        manager.start().get(5, TimeUnit.SECONDS);

        provider.invalid = true;
        manager.runHealthCheck();

        assertEquals(DatabaseState.DEGRADED, manager.state());
        assertEquals(2, provider.evicted.get(), "one retry with a fresh connection, both evicted");
    }

    @Test
    void outageIsLoggedOnceThenRemindedPeriodically() throws Exception {
        newManager(TestDatabaseConfigs.enabled(), workingFactory(), migrations());
        manager.start().get(5, TimeUnit.SECONDS);
        provider.failOnGetConnection = true;

        for (int i = 0; i < DatabaseManager.OUTAGE_REMINDER_EVERY * 2; i++) {
            manager.runHealthCheck();
        }

        assertEquals(1, logs.messages(Level.WARNING).stream().filter(m -> m.startsWith("Database connection lost")).count());
        assertEquals(2, logs.messages(Level.WARNING).stream().filter(m -> m.startsWith("Database still unavailable")).count());
    }

    @Test
    void connectionErrorDuringAnOperationDegradesTheService() throws Exception {
        newManager(TestDatabaseConfigs.enabled(), workingFactory(), migrations());
        manager.start().get(5, TimeUnit.SECONDS);

        provider.failOnGetConnection = true;
        assertEquals(DatabaseException.Reason.CONNECTION_FAILED, reasonOf(manager.supplyAsync(connection -> 1)));

        assertEquals(DatabaseState.DEGRADED, manager.state());
    }

    @Test
    void transactionsAreCommittedAndConnectionsReturned() throws Exception {
        newManager(TestDatabaseConfigs.enabled(), workingFactory(), migrations());
        manager.start().get(5, TimeUnit.SECONDS);
        int commitsBefore = provider.commits.get();

        manager.transactionAsync(connection -> "ok").get(5, TimeUnit.SECONDS);

        assertEquals(commitsBefore + 1, provider.commits.get());
        assertEquals(0, provider.open.get(), "no connection leak");
    }

    @Test
    void shutdownRefusesNewOperationsClosesThePoolAndIsIdempotent() throws Exception {
        newManager(TestDatabaseConfigs.enabled(), workingFactory(), migrations());
        manager.start().get(5, TimeUnit.SECONDS);

        manager.shutdown();
        manager.shutdown();

        assertEquals(DatabaseState.STOPPED, manager.state());
        assertTrue(provider.closed.get());
        assertEquals(DatabaseException.Reason.SHUTTING_DOWN, reasonOf(manager.supplyAsync(connection -> 1)));
        assertEquals(0, provider.open.get());
    }

    @Test
    void shutdownWaitsForRunningOperationsWithinTheTimeout() throws Exception {
        newManager(TestDatabaseConfigs.enabled(1, 4, 5), workingFactory(), migrations());
        manager.start().get(5, TimeUnit.SECONDS);
        CountDownLatch started = new CountDownLatch(1);
        CompletableFuture<String> running = manager.supplyAsync(connection -> {
            started.countDown();
            sleep(300);
            return "completed";
        });
        assertTrue(started.await(5, TimeUnit.SECONDS));

        manager.shutdown();

        assertEquals("completed", running.get(1, TimeUnit.SECONDS));
        assertEquals(0, provider.open.get());
    }

    @Test
    void shutdownDuringInitializationIsBoundedAndClosesEverything() throws Exception {
        CountDownLatch inFactory = new CountDownLatch(1);
        newManager(TestDatabaseConfigs.enabled(1, 4, 1), config -> {
            inFactory.countDown();
            Thread.sleep(30_000);
            return new VersionAwareProvider(provider);
        }, migrations());
        manager.start();
        assertTrue(inFactory.await(5, TimeUnit.SECONDS));

        long start = System.nanoTime();
        manager.shutdown();
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertEquals(DatabaseState.STOPPED, manager.state());
        assertTrue(elapsed < 5_000, "shutdown took " + elapsed + " ms");
    }

    @Test
    void shutdownStopsTheHealthMonitorAndTheSqlThreads() throws Exception {
        newManager(TestDatabaseConfigs.enabled(), workingFactory(), migrations());
        manager.start().get(5, TimeUnit.SECONDS);
        assertTrue(liveThreads("StealASpawner-DB-Health") > 0, "the health monitor runs while READY");

        manager.shutdown();

        assertEquals(0, liveThreads("StealASpawner-DB-Health"));
        assertEquals(0, liveThreads("StealASpawner-DB-"), "every database thread must be stopped");
    }

    private static long liveThreads(String prefix) {
        return Thread.getAllStackTraces().keySet().stream().filter(Thread::isAlive).filter(t -> t.getName().startsWith(prefix)).count();
    }

    @Test
    void shutdownIsBoundedEvenIfThePoolCannotBeClosed() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        VersionAwareProvider stuckPool = new VersionAwareProvider(provider) {
            @Override
            public void close() {
                try {
                    release.await(30, TimeUnit.SECONDS); // like Connection.abort() waiting for a blocked socket read
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        newManager(TestDatabaseConfigs.enabled(1, 4, 1), config -> stuckPool, migrations());
        manager.start().get(5, TimeUnit.SECONDS);

        long start = System.nanoTime();
        manager.shutdown();
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        release.countDown();

        assertTrue(elapsed < DatabaseManager.POOL_CLOSE_TIMEOUT_MS + 3_000, "shutdown took " + elapsed + " ms");
        assertEquals(DatabaseState.STOPPED, manager.state());
        assertTrue(logs.contains(Level.WARNING, "The connection pool did not close within 5 s"));
        assertFalse(logs.contains(Level.INFO, "Database connections closed."));
    }

    @Test
    void availabilityFollowsTheDatabaseStateWithoutDuplicatingIt() throws Exception {
        newManager(TestDatabaseConfigs.enabled(), workingFactory(), migrations());
        assertEquals(com.stealaspawner.core.lifecycle.Availability.Status.UNAVAILABLE, DatabaseAvailability.of(manager.state()).status());
        manager.start().get(5, TimeUnit.SECONDS);
        assertTrue(DatabaseAvailability.of(manager.state()).isAvailable());

        provider.failOnGetConnection = true;
        manager.runHealthCheck();
        assertEquals(com.stealaspawner.core.lifecycle.Availability.Status.DEGRADED, DatabaseAvailability.of(manager.state()).status());

        provider.failOnGetConnection = false;
        manager.runHealthCheck();
        assertTrue(DatabaseAvailability.of(manager.state()).isAvailable(), "recovers when MariaDB answers again");

        manager.shutdown();
        assertEquals("database stopped", DatabaseAvailability.of(manager.state()).reason());
    }

    @Test
    void everyDatabaseStateHasAnAvailability() {
        assertEquals("database disabled in database.yml", DatabaseAvailability.of(DatabaseState.DISABLED).reason());
        for (DatabaseState state : DatabaseState.values()) {
            assertEquals(state == DatabaseState.READY, DatabaseAvailability.of(state).isAvailable(), state.name());
        }
    }

    @Test
    void shutdownBoundCoversEveryShutdownStep() {
        newManager(TestDatabaseConfigs.enabled(4, 16, 3), workingFactory(), migrations());

        // connection timeout 1000 ms + 1 s, shutdown timeout 3 s + 1 s, pool close 5 s
        assertEquals(java.time.Duration.ofMillis(2_000 + 4_000 + DatabaseManager.POOL_CLOSE_TIMEOUT_MS), manager.shutdownBound());
    }

    @Test
    void startCanOnlyBeCalledOnce() {
        newManager(TestDatabaseConfigs.disabled(), config -> provider, migrations());
        manager.start();
        assertThrows(IllegalStateException.class, manager::start);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Wraps the fake provider so that {@code SELECT VERSION()} returns a MariaDB version. */
    private static class VersionAwareProvider implements ConnectionProvider {
        private final FakeConnectionProvider delegate;

        private VersionAwareProvider(FakeConnectionProvider delegate) {
            this.delegate = delegate;
        }

        @Override
        public Connection getConnection() throws SQLException {
            Connection real = delegate.getConnection();
            return (Connection) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class},
                    (proxy, method, args) -> {
                        if (method.getName().equals("createStatement")) {
                            return versionStatement();
                        }
                        try {
                            return method.invoke(real, args);
                        } catch (java.lang.reflect.InvocationTargetException e) {
                            throw e.getCause();
                        }
                    });
        }

        private static Statement versionStatement() {
            ResultSet rows = (ResultSet) java.lang.reflect.Proxy.newProxyInstance(DatabaseManagerTest.class.getClassLoader(),
                    new Class<?>[]{ResultSet.class}, new java.lang.reflect.InvocationHandler() {
                        private boolean consumed;

                        @Override
                        public Object invoke(Object proxy, java.lang.reflect.Method method, Object[] args) {
                            return switch (method.getName()) {
                                case "next" -> {
                                    boolean has = !consumed;
                                    consumed = true;
                                    yield has;
                                }
                                case "getString" -> "11.8.10-MariaDB";
                                case "close" -> null;
                                default -> throw new UnsupportedOperationException(method.getName());
                            };
                        }
                    });
            return (Statement) java.lang.reflect.Proxy.newProxyInstance(DatabaseManagerTest.class.getClassLoader(),
                    new Class<?>[]{Statement.class}, (proxy, method, args) -> switch (method.getName()) {
                        case "executeQuery" -> rows;
                        case "close" -> null;
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }

        @Override
        public javax.sql.DataSource dataSource() {
            return delegate.dataSource();
        }

        @Override
        public void evict(Connection connection) {
            delegate.evict(connection);
        }

        @Override
        public PoolStatistics statistics() {
            return delegate.statistics();
        }

        @Override
        public void close() {
            delegate.close();
        }
    }
}
