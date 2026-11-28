package com.stealaspawner.database;

import com.stealaspawner.core.lifecycle.Availability;
import com.stealaspawner.core.lifecycle.ServiceDefinition;
import com.stealaspawner.core.lifecycle.ServiceLifecycleManager;
import com.stealaspawner.core.lifecycle.ServiceState;
import com.stealaspawner.database.it.MariaDbTestServer;
import com.stealaspawner.database.it.TcpProxy;
import com.stealaspawner.database.repository.Jdbc;
import com.stealaspawner.database.repository.StatementBinder;
import com.stealaspawner.testutil.CapturingLog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The service lifecycle manager driving the real database service, as in the plugin. */
@Timeout(value = 120, unit = TimeUnit.SECONDS)
class ServiceLifecycleIntegrationTest {

    private final CapturingLog logs = new CapturingLog();
    private MariaDbTestServer.TestDatabase database;
    private TcpProxy proxy;
    private DatabaseManager manager;
    private ServiceLifecycleManager lifecycle;

    @BeforeEach
    void setUp() throws Exception {
        MariaDbTestServer server = MariaDbTestServer.get();
        database = server.newDatabase();
        proxy = new TcpProxy(server.host(), server.port());
        manager = DatabaseManager.create(database.configWithShutdownTimeout("127.0.0.1", proxy.port(), 1), logs.log(),
                getClass().getClassLoader(), Runnable::run, () -> false);
        lifecycle = new ServiceLifecycleManager(logs.log());
        // Same declaration as in StealASpawnerPlugin.
        lifecycle.register(new ServiceDefinition("database", Set.of(), manager::start, manager::shutdown,
                () -> manager.shutdownBound().plusSeconds(2), () -> DatabaseAvailability.of(manager.state())));
    }

    @AfterEach
    void tearDown() {
        lifecycle.stopAll();
        proxy.close();
    }

    private void awaitReady() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (manager.state() == DatabaseState.INITIALIZING && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertEquals(DatabaseState.READY, manager.state(), () -> "last error: " + manager.health().lastError());
    }

    @Test
    void availabilityFollowsTheRealDatabaseThroughAnOutage() throws Exception {
        lifecycle.startAll();
        assertEquals(ServiceState.RUNNING, lifecycle.state("database").orElseThrow(), "start returns before MariaDB is ready");
        awaitReady();
        assertTrue(lifecycle.availability("database").isAvailable());

        proxy.cut();
        manager.runHealthCheck();
        Availability lost = lifecycle.availability("database");
        assertEquals(Availability.Status.DEGRADED, lost.status());
        assertEquals(ServiceState.RUNNING, lifecycle.state("database").orElseThrow(), "the lifecycle is not affected by an outage");

        proxy.restore();
        manager.runHealthCheck();
        assertTrue(lifecycle.availability("database").isAvailable());
        assertEquals(1, manager.supplyAsync(c -> Jdbc.queryOne(c, "SELECT 1", StatementBinder.NONE, r -> r.getInt(1)).orElseThrow())
                .get(30, TimeUnit.SECONDS));
    }

    @Test
    void lifecycleShutdownAddsNoDelayWhenMariaDbIsSilent() throws Exception {
        lifecycle.startAll();
        awaitReady();
        proxy.blackhole();
        CompletableFuture<Integer> blocked = manager.supplyAsync(c ->
                Jdbc.queryOne(c, "SELECT 1", StatementBinder.NONE, r -> r.getInt(1)).orElseThrow());
        Thread.sleep(500);

        long begin = System.nanoTime();
        lifecycle.stopAll();
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin);

        // Database bound with these settings: 3 s + 2 s + 5 s = 10 s; the lifecycle must not add more.
        assertTrue(elapsed < manager.shutdownBound().toMillis() + 1_000,
                "lifecycle shutdown took " + elapsed + " ms (database bound " + manager.shutdownBound().toMillis() + " ms)");
        assertEquals(ServiceState.STOPPED, lifecycle.state("database").orElseThrow());
        assertEquals(DatabaseState.STOPPED, manager.state());
        assertEquals(Availability.Status.UNAVAILABLE, lifecycle.availability("database").status());
        assertTrue(!blocked.isDone() || blocked.isCompletedExceptionally(),
                "the blocked operation is never reported as successful (it is released in the background)");
    }
}
