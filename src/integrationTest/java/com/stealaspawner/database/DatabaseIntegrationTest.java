package com.stealaspawner.database;

import com.stealaspawner.config.DatabaseConfiguration;
import com.stealaspawner.config.Secret;
import com.stealaspawner.database.it.MariaDbTestServer;
import com.stealaspawner.database.it.TcpProxy;
import com.stealaspawner.database.repository.Jdbc;
import com.stealaspawner.database.repository.MetadataRepository;
import com.stealaspawner.database.repository.StatementBinder;
import com.stealaspawner.testutil.CapturingLog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** End-to-end tests of the database service against a real MariaDB server. */
@Timeout(value = 120, unit = TimeUnit.SECONDS)
class DatabaseIntegrationTest {

    private static MariaDbTestServer server;

    private final MetadataRepository metadata = new MetadataRepository();
    private final List<DatabaseManager> managers = new ArrayList<>();
    private CapturingLog logs;
    private MariaDbTestServer.TestDatabase database;
    private TcpProxy proxy;

    @BeforeAll
    static void startServer() {
        server = MariaDbTestServer.get();
        System.out.println("MariaDB integration tests on " + server.description());
    }

    @BeforeEach
    void setUp() throws Exception {
        logs = new CapturingLog();
        database = server.newDatabase();
        proxy = new TcpProxy(server.host(), server.port());
    }

    @AfterEach
    void tearDown() {
        managers.forEach(DatabaseManager::shutdown);
        proxy.close();
    }

    private DatabaseManager manager(DatabaseConfiguration config) {
        DatabaseManager manager = DatabaseManager.create(config, logs.log(), getClass().getClassLoader(), Runnable::run, () -> false);
        managers.add(manager);
        return manager;
    }

    private DatabaseManager readyManager() throws Exception {
        DatabaseManager manager = manager(database.config("127.0.0.1", proxy.port()));
        assertEquals(DatabaseState.READY, manager.start().get(60, TimeUnit.SECONDS), () -> "last error: " + manager.health().lastError());
        return manager;
    }

    private static DatabaseException.Reason reasonOf(CompletableFuture<?> future) {
        CompletionException error = assertThrows(CompletionException.class, () -> future.orTimeout(30, TimeUnit.SECONDS).join());
        return assertInstanceOf(DatabaseException.class, error.getCause()).reason();
    }

    private Stream<String> allLogs() {
        return Stream.of(Level.INFO, Level.WARNING, Level.SEVERE).flatMap(level -> logs.messages(level).stream());
    }

    @Test
    void startupConnectsMigratesAndReachesReady() throws Exception {
        DatabaseManager manager = readyManager();

        DatabaseHealth health = manager.health();
        assertTrue(health.serverVersion().orElseThrow().contains("MariaDB"), health.serverVersion().toString());
        assertEquals("1", health.schemaVersion().orElseThrow());
        assertEquals(1, health.appliedMigrations());
        assertEquals(10, health.pool().orElseThrow().maximum());
        assertEquals("StealASpawner V1",
                manager.supplyAsync(connection -> metadata.find(connection, "schema.created-by")).get(30, TimeUnit.SECONDS).orElseThrow());
        assertEquals(1, database.count("SELECT COUNT(*) FROM sas_schema_history WHERE success = 1 AND version = '1'"));
    }

    @Test
    void preparedStatementsStoreHostileValuesLiterally() throws Exception {
        DatabaseManager manager = readyManager();
        String hostile = "x'); DROP TABLE sas_metadata; -- \\ \" é 🙂";

        manager.supplyAsync(connection -> {
            metadata.put(connection, "hostile", hostile);
            return null;
        }).get(30, TimeUnit.SECONDS);

        assertEquals(hostile, manager.supplyAsync(connection -> metadata.find(connection, "hostile")).get(30, TimeUnit.SECONDS).orElseThrow());
        assertEquals(2, database.count("SELECT COUNT(*) FROM sas_metadata"));
    }

    @Test
    void transactionIsCommittedAsAWhole() throws Exception {
        DatabaseManager manager = readyManager();

        manager.transactionAsync(connection -> {
            metadata.put(connection, "a", "1");
            metadata.put(connection, "b", "2");
            return null;
        }).get(30, TimeUnit.SECONDS);

        assertEquals(2, database.count("SELECT COUNT(*) FROM sas_metadata WHERE (meta_key = 'a' AND meta_value = '1') OR (meta_key = 'b' AND meta_value = '2')"));
    }

    @Test
    void failingTransactionIsRolledBackCompletely() throws Exception {
        DatabaseManager manager = readyManager();

        CompletableFuture<Object> failed = manager.transactionAsync(connection -> {
            metadata.put(connection, "rolled-back", "1");
            Jdbc.update(connection, "INSERT INTO sas_metadata (meta_key, meta_value) VALUES (?, ?)", StatementBinder.of("schema.created-by", "duplicate"));
            return null;
        });

        assertEquals(DatabaseException.Reason.QUERY_FAILED, reasonOf(failed));
        assertEquals(0, database.count("SELECT COUNT(*) FROM sas_metadata WHERE meta_key = 'rolled-back'"));
        assertEquals("StealASpawner V1",
                manager.supplyAsync(connection -> metadata.find(connection, "schema.created-by")).get(30, TimeUnit.SECONDS).orElseThrow());
    }

    @Test
    void concurrentTransactionsDoNotLoseUpdates() throws Exception {
        DatabaseManager manager = readyManager();
        manager.supplyAsync(connection -> {
            metadata.put(connection, "counter", "0");
            return null;
        }).get(30, TimeUnit.SECONDS);

        List<CompletableFuture<Object>> writes = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            writes.add(manager.transactionAsync(connection -> {
                int value = Jdbc.queryOne(connection, "SELECT meta_value FROM sas_metadata WHERE meta_key = ? FOR UPDATE",
                        StatementBinder.of("counter"), row -> Integer.parseInt(row.getString(1))).orElseThrow();
                metadata.put(connection, "counter", String.valueOf(value + 1));
                return null;
            }));
        }
        CompletableFuture.allOf(writes.toArray(CompletableFuture[]::new)).get(60, TimeUnit.SECONDS);

        assertEquals("50", manager.supplyAsync(connection -> metadata.find(connection, "counter")).get(30, TimeUnit.SECONDS).orElseThrow());
    }

    @Test
    void dataSurvivesARestartAndMigrationsAreNotReapplied() throws Exception {
        DatabaseManager first = readyManager();
        first.supplyAsync(connection -> {
            metadata.put(connection, "persisted", "yes");
            return null;
        }).get(30, TimeUnit.SECONDS);
        first.shutdown();
        assertEquals(DatabaseState.STOPPED, first.state());
        logs.clear();

        DatabaseManager second = readyManager();

        assertEquals("yes", second.supplyAsync(connection -> metadata.find(connection, "persisted")).get(30, TimeUnit.SECONDS).orElseThrow());
        assertTrue(logs.contains(Level.INFO, "(0 migration(s) applied now)"));
        assertEquals(1, database.count("SELECT COUNT(*) FROM sas_schema_history WHERE version IS NOT NULL"));
    }

    @Test
    void wrongPasswordFailsWithoutLeakingIt() throws Exception {
        String wrong = "Wrong-Password-" + System.nanoTime();
        DatabaseManager manager = manager(database.config("127.0.0.1", proxy.port(), Secret.of(wrong), DatabaseConfiguration.SslMode.DISABLE));

        assertEquals(DatabaseState.FAILED, manager.start().get(60, TimeUnit.SECONDS));

        String error = manager.health().lastError().orElseThrow();
        assertTrue(error.contains("Access denied"), error);
        assertFalse(error.contains(wrong));
        assertTrue(allLogs().noneMatch(line -> line.contains(wrong)));
        assertEquals(DatabaseException.Reason.UNAVAILABLE, reasonOf(manager.supplyAsync(connection -> 1)));
    }

    @Test
    void unreachableServerFailsWithinTheConnectionTimeout() throws Exception {
        proxy.cut();
        DatabaseManager manager = manager(database.config("127.0.0.1", proxy.port()));

        long start = System.nanoTime();
        assertEquals(DatabaseState.FAILED, manager.start().get(60, TimeUnit.SECONDS));
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertTrue(elapsed < 15_000, "startup failure took " + elapsed + " ms");
        assertTrue(manager.health().pool().isEmpty(), "no pool is kept after a failed startup");
    }

    @Test
    void connectionLossIsDetectedAndRecoveryIsVerified() throws Exception {
        DatabaseManager manager = readyManager();
        manager.supplyAsync(connection -> {
            metadata.put(connection, "before-outage", "1");
            return null;
        }).get(30, TimeUnit.SECONDS);

        proxy.cut();
        manager.runHealthCheck();
        assertEquals(DatabaseState.DEGRADED, manager.state());
        assertEquals(DatabaseException.Reason.UNAVAILABLE, reasonOf(manager.supplyAsync(connection -> 1)));
        manager.runHealthCheck();
        assertEquals(DatabaseState.DEGRADED, manager.state(), "still down: must not go back to READY");
        assertEquals(1, logs.messages(Level.WARNING).stream().filter(m -> m.startsWith("Database connection lost")).count());

        proxy.restore();
        manager.runHealthCheck();
        assertEquals(DatabaseState.READY, manager.state());
        assertEquals("1", manager.supplyAsync(connection -> metadata.find(connection, "before-outage")).get(30, TimeUnit.SECONDS).orElseThrow());
        assertTrue(logs.contains(Level.INFO, "Database connection restored"));
    }

    @Test
    void connectionsAreReturnedToThePool() throws Exception {
        DatabaseManager manager = readyManager();
        List<CompletableFuture<Integer>> reads = new ArrayList<>();
        for (int i = 0; i < 200; i++) { // below the queue capacity (256)
            reads.add(manager.supplyAsync(connection -> Jdbc.queryOne(connection, "SELECT 1", StatementBinder.NONE, row -> row.getInt(1)).orElseThrow()));
        }
        CompletableFuture.allOf(reads.toArray(CompletableFuture[]::new)).get(60, TimeUnit.SECONDS);

        assertEquals(0, manager.health().pool().orElseThrow().active(), "every connection must be back in the pool");
        assertTrue(manager.health().pool().orElseThrow().total() <= 10);
    }

    @Test
    void shutdownLetsRunningQueriesFinishThenClosesThePool() throws Exception {
        DatabaseManager manager = readyManager();
        CompletableFuture<Integer> running = manager.supplyAsync(connection -> {
            try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery("SELECT SLEEP(1), 5")) {
                rows.next();
                return rows.getInt(2);
            }
        });
        Thread.sleep(200);

        manager.shutdown();

        assertEquals(5, running.get(5, TimeUnit.SECONDS));
        assertEquals(DatabaseState.STOPPED, manager.state());
        assertEquals(DatabaseException.Reason.SHUTTING_DOWN, reasonOf(manager.supplyAsync(connection -> 1)));
    }

    @Test
    void shutdownIsBoundedWhenAQueryIsBlocked() throws Exception {
        DatabaseManager manager = manager(database.configWithShutdownTimeout("127.0.0.1", proxy.port(), 1));
        assertEquals(DatabaseState.READY, manager.start().get(60, TimeUnit.SECONDS));
        CompletableFuture<Integer> blocked = manager.supplyAsync(connection -> {
            try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery("SELECT SLEEP(600)")) {
                rows.next();
                return rows.getInt(1);
            }
        });
        Thread.sleep(500);

        long start = System.nanoTime();
        manager.shutdown();
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        // 1 s for running work + 1 s after interruption + HikariCP aborting active connections (at most 10 s).
        assertTrue(elapsed < 15_000, "shutdown took " + elapsed + " ms with a blocked query");
        assertEquals(DatabaseState.STOPPED, manager.state());
        assertThrows(CompletionException.class, () -> blocked.orTimeout(15, TimeUnit.SECONDS).join(),
                "the blocked query must be aborted, not completed");
    }

    @Test
    void shutdownIsBoundedWhenMariaDbStopsAnsweringSilently() throws Exception {
        DatabaseManager manager = manager(database.configWithShutdownTimeout("127.0.0.1", proxy.port(), 1));
        assertEquals(DatabaseState.READY, manager.start().get(60, TimeUnit.SECONDS));

        proxy.blackhole();
        CompletableFuture<Integer> hanging = manager.supplyAsync(connection ->
                Jdbc.queryOne(connection, "SELECT 1", StatementBinder.NONE, row -> row.getInt(1)).orElseThrow());
        Thread check = new Thread(manager::runHealthCheck, "it-health-check");
        check.start();
        Thread.sleep(500);

        long start = System.nanoTime();
        manager.shutdown();
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertTrue(elapsed < 20_000, "shutdown took " + elapsed + " ms while MariaDB was silent");
        assertEquals(DatabaseState.STOPPED, manager.state());
        assertThrows(CompletionException.class, () -> hanging.orTimeout(20, TimeUnit.SECONDS).join());
        check.join(20_000);
        assertFalse(check.isAlive(), "the health check must not hang after shutdown");
    }

    @Test
    void tlsIsNegotiatedWhenTheServerSupportsIt() throws Exception {
        String version = server.serverVersion();
        String[] parts = version.split("[.-]");
        boolean autoTls = Integer.parseInt(parts[0]) > 11 || (Integer.parseInt(parts[0]) == 11 && Integer.parseInt(parts[1]) >= 4);
        DatabaseManager manager = manager(database.config("127.0.0.1", proxy.port(), Secret.of(database.password()),
                autoTls ? DatabaseConfiguration.SslMode.TRUST : DatabaseConfiguration.SslMode.DISABLE));
        assertEquals(DatabaseState.READY, manager.start().get(60, TimeUnit.SECONDS), () -> "last error: " + manager.health().lastError());

        String cipher = manager.supplyAsync(connection -> Jdbc.queryOne(connection, "SHOW SESSION STATUS LIKE 'Ssl_cipher'",
                StatementBinder.NONE, row -> row.getString(2)).orElse("")).get(30, TimeUnit.SECONDS);

        if (autoTls) {
            assertFalse(cipher.isEmpty(), "MariaDB " + version + " enables TLS by default: the connection must be encrypted");
        } else {
            assertTrue(cipher.isEmpty(), "ssl-mode disable must not negotiate TLS");
        }
    }
}
