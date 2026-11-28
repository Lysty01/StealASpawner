package com.stealaspawner;

import com.stealaspawner.core.execution.TaskScope;
import com.stealaspawner.core.lifecycle.Availability;
import com.stealaspawner.core.lifecycle.PluginReadiness;
import com.stealaspawner.core.lifecycle.ServiceSnapshot;
import com.stealaspawner.core.lifecycle.ServiceState;
import com.stealaspawner.database.DatabaseState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Lifecycle, readiness and instance isolation of the assembled plugin. */
class PluginLifecycleTest {

    private ServerMock server;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
    }

    @AfterEach
    void tearDown() {
        if (MockBukkit.isMocked()) {
            MockBukkit.unmock();
        }
    }

    private static ServiceSnapshot service(StealASpawnerPlugin plugin, String name) {
        return plugin.services().stream().filter(s -> s.name().equals(name)).findFirst().orElseThrow();
    }

    private static long liveThreads(String prefix) {
        return Thread.getAllStackTraces().keySet().stream().filter(Thread::isAlive).filter(t -> t.getName().startsWith(prefix)).count();
    }

    @Test
    void servicesStartInDependencyOrder() {
        StealASpawnerPlugin plugin = MockBukkit.load(StealASpawnerPlugin.class);

        List<ServiceSnapshot> services = plugin.services();

        assertEquals(List.of("configuration", "database", "tasks"), services.stream().map(ServiceSnapshot::name).toList());
        assertTrue(services.stream().allMatch(s -> s.state() == ServiceState.RUNNING));
        assertEquals(Set.of("configuration"), service(plugin, "database").dependencies());
        assertEquals(Set.of("configuration", "database"), service(plugin, "tasks").dependencies());
    }

    @Test
    void readinessDistinguishesEnabledInfrastructureDatabaseAndGameplay() {
        StealASpawnerPlugin plugin = MockBukkit.load(StealASpawnerPlugin.class);

        PluginReadiness.Report report = plugin.readiness().report();

        assertTrue(report.enabled());
        assertTrue(report.infrastructure().isAvailable());
        assertEquals(Availability.Status.UNAVAILABLE, report.database().status());
        assertEquals("database disabled in database.yml", report.database().reason());
        assertEquals("no gameplay module is installed yet", report.gameplayServices().reason());
        assertFalse(report.gameplay().isAvailable(), "enabled does not mean ready");
        assertEquals(DatabaseState.DISABLED, plugin.database().state());
    }

    @Test
    void shutdownStopsEveryServiceAndLeavesNoThread() {
        StealASpawnerPlugin plugin = MockBukkit.load(StealASpawnerPlugin.class);

        server.getPluginManager().disablePlugin(plugin);

        assertTrue(plugin.services().stream().allMatch(s -> s.state() == ServiceState.STOPPED), plugin.services()::toString);
        assertFalse(plugin.tasks().isOpen());
        assertEquals(DatabaseState.STOPPED, plugin.database().state());
        assertFalse(plugin.readiness().report().gameplay().isAvailable());
        assertEquals(0, liveThreads("StealASpawner-Stop-"));
        assertEquals(0, liveThreads("StealASpawner-DB"));
    }

    @Test
    void failedConfigurationStopsTheStartupBeforeTheDatabase() throws Exception {
        File dataFolder = server.getPluginManager().createTemporaryDirectory("StealASpawner-0.1.0-SNAPSHOT");
        Files.writeString(dataFolder.toPath().resolve("config.yml"), "config-version: 1\ngeneral:\n  language: xx\n", StandardCharsets.UTF_8);

        StealASpawnerPlugin plugin = MockBukkit.load(StealASpawnerPlugin.class);

        assertFalse(plugin.isEnabled());
        assertEquals(ServiceState.FAILED, service(plugin, "configuration").state());
        assertEquals(ServiceState.NEW, service(plugin, "database").state(), "the database must not start without a valid configuration");
        assertEquals(ServiceState.NEW, service(plugin, "tasks").state());
    }

    @Test
    void noCallbackRunsAfterTheInstanceIsDisabled() {
        StealASpawnerPlugin plugin = MockBukkit.load(StealASpawnerPlugin.class);
        CompletableFuture<Integer> operation = new CompletableFuture<>();
        List<Integer> received = new ArrayList<>();
        plugin.tasks().onServerThread(operation, (value, error) -> received.add(value));

        server.getPluginManager().disablePlugin(plugin);
        operation.complete(1);
        server.getScheduler().performOneTick();

        assertEquals(List.of(), received);
    }

    @Test
    void callbackRunsOnTheServerThreadWhileTheInstanceIsActive() throws Exception {
        StealASpawnerPlugin plugin = MockBukkit.load(StealASpawnerPlugin.class);
        CompletableFuture<Integer> operation = new CompletableFuture<>();
        List<Thread> ranOn = new ArrayList<>();
        plugin.tasks().onServerThread(operation, (value, error) -> ranOn.add(Thread.currentThread()));

        Thread sqlThread = new Thread(() -> operation.complete(7), "StealASpawner-DB-test");
        sqlThread.start();
        sqlThread.join();
        assertEquals(List.of(), ranOn);
        server.getScheduler().performOneTick();

        assertEquals(List.of(Thread.currentThread()), ranOn);
    }

    @Test
    void lateCallbackOfAnOldInstanceNeverReachesTheNewInstance() {
        StealASpawnerPlugin oldPlugin = MockBukkit.load(StealASpawnerPlugin.class);
        TaskScope oldTasks = oldPlugin.tasks();
        CompletableFuture<Integer> oldOperation = new CompletableFuture<>();
        List<String> received = new ArrayList<>();
        oldTasks.onServerThread(oldOperation, (value, error) -> received.add("old"));
        MockBukkit.unmock();                       // old server and instance gone

        server = MockBukkit.mock();
        StealASpawnerPlugin newPlugin = MockBukkit.load(StealASpawnerPlugin.class);
        newPlugin.tasks().onServerThread(CompletableFuture.completedFuture(2), (value, error) -> received.add("new"));
        oldOperation.complete(1);                  // late result of the old instance
        server.getScheduler().performOneTick();

        assertEquals(List.of("new"), received);
        assertFalse(oldTasks.isOpen());
        assertTrue(newPlugin.tasks().isOpen());
        assertTrue(newPlugin.services().stream().allMatch(s -> s.state() == ServiceState.RUNNING));
    }
}
