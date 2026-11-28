package com.stealaspawner.core.lifecycle;

import com.stealaspawner.testutil.CapturingLog;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServiceLifecycleManagerTest {

    private final CapturingLog logs = new CapturingLog();
    private final ServiceLifecycleManager manager = new ServiceLifecycleManager(logs.log());
    private final List<String> events = new CopyOnWriteArrayList<>();

    private ServiceDefinition service(String name, String... dependencies) {
        return new ServiceDefinition(name, Set.of(dependencies),
                () -> events.add("start " + name),
                () -> events.add("stop " + name),
                () -> Duration.ofSeconds(2),
                () -> Availability.AVAILABLE);
    }

    private ServiceDefinition failingToStart(String name, String... dependencies) {
        return new ServiceDefinition(name, Set.of(dependencies),
                () -> {
                    events.add("start " + name);
                    throw new IllegalStateException("cannot open resource");
                },
                () -> events.add("stop " + name),
                () -> Duration.ofSeconds(2),
                () -> Availability.AVAILABLE);
    }

    private static long liveStopThreads() {
        return Thread.getAllStackTraces().keySet().stream().filter(Thread::isAlive)
                .filter(t -> t.getName().startsWith("StealASpawner-Stop-")).count();
    }

    @Test
    void servicesStartInDependencyOrder() throws Exception {
        manager.register(service("tasks", "database", "config"));
        manager.register(service("database", "config"));
        manager.register(service("config"));

        manager.startAll();

        assertEquals(List.of("start config", "start database", "start tasks"), events);
        assertEquals(List.of("config", "database", "tasks"), manager.startOrder());
        assertTrue(manager.allRunning());
        assertEquals(ServiceState.RUNNING, manager.state("database").orElseThrow());
    }

    @Test
    void independentServicesKeepTheirRegistrationOrder() throws Exception {
        manager.register(service("b"));
        manager.register(service("a"));
        manager.register(service("c"));

        manager.startAll();

        assertEquals(List.of("b", "a", "c"), manager.startOrder());
    }

    @Test
    void servicesStopInReverseOrder() throws Exception {
        manager.register(service("config"));
        manager.register(service("database", "config"));
        manager.register(service("tasks", "database"));
        manager.startAll();
        events.clear();

        manager.stopAll();

        assertEquals(List.of("stop tasks", "stop database", "stop config"), events);
        assertTrue(manager.snapshot().stream().allMatch(s -> s.state() == ServiceState.STOPPED));
    }

    @Test
    void missingDependencyIsReportedBeforeAnythingStarts() {
        manager.register(service("config"));
        manager.register(service("economy", "database"));

        LifecycleException error = assertThrows(LifecycleException.class, manager::startAll);

        assertEquals("economy", error.service());
        assertTrue(error.getMessage().contains("'database'"), error.getMessage());
        assertEquals(List.of(), events);
    }

    @Test
    void dependencyCycleIsReportedWithItsMembers() {
        manager.register(service("config"));
        manager.register(service("a", "config", "c"));
        manager.register(service("b", "a"));
        manager.register(service("c", "b"));

        LifecycleException error = assertThrows(LifecycleException.class, manager::startAll);

        assertNull(error.service());
        assertTrue(error.getMessage().startsWith("Dependency cycle between services: "), error.getMessage());
        assertTrue(error.getMessage().contains("a") && error.getMessage().contains("b") && error.getMessage().contains("c"));
        assertFalse(error.getMessage().contains("config"), "config is not part of the cycle");
        assertEquals(List.of(), events, "nothing may start with an invalid graph");
    }

    @Test
    void selfDependencyIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> service("a", "a"));
    }

    @Test
    void failedStartStopsTheStartedServicesInReverseOrderIncludingTheFailedOne() {
        manager.register(service("config"));
        manager.register(service("database", "config"));
        manager.register(failingToStart("economy", "database"));
        manager.register(service("tasks", "economy"));

        LifecycleException error = assertThrows(LifecycleException.class, manager::startAll);

        assertEquals("economy", error.service());
        assertEquals(List.of("start config", "start database", "start economy",
                "stop economy", "stop database", "stop config"), events, "tasks never started and is not stopped");
        assertEquals(ServiceState.FAILED, manager.state("economy").orElseThrow());
        assertEquals(ServiceState.NEW, manager.state("tasks").orElseThrow());
        assertEquals(ServiceState.STOPPED, manager.state("config").orElseThrow());
        assertTrue(manager.snapshot().stream().filter(s -> s.name().equals("economy")).findFirst().orElseThrow()
                .lastError().orElseThrow().contains("cannot open resource"));
        assertTrue(logs.contains(Level.SEVERE, "Service 'economy' failed to start"));
    }

    @Test
    void stopAllAfterAFailedStartDoesNothing() {
        manager.register(service("config"));
        manager.register(failingToStart("database", "config"));
        assertThrows(LifecycleException.class, manager::startAll);
        events.clear();

        manager.stopAll();

        assertEquals(List.of(), events);
    }

    @Test
    void secondStartIsRefused() throws Exception {
        manager.register(service("config"));
        manager.startAll();

        assertThrows(IllegalStateException.class, manager::startAll);
        assertEquals(List.of("start config"), events);
    }

    @Test
    void secondStopIsIgnored() throws Exception {
        manager.register(service("config"));
        manager.startAll();

        manager.stopAll();
        manager.stopAll();

        assertEquals(List.of("start config", "stop config"), events);
    }

    @Test
    void stopBeforeStartIsHarmless() {
        manager.register(service("config"));

        manager.stopAll();

        assertEquals(List.of(), events);
        assertThrows(IllegalStateException.class, manager::startAll, "a stopped manager cannot start");
    }

    @Test
    void registrationAfterStartIsRefused() throws Exception {
        manager.register(service("config"));
        manager.startAll();

        assertThrows(IllegalStateException.class, () -> manager.register(service("late")));
    }

    @Test
    void duplicateServiceNameIsRefused() {
        manager.register(service("x"));

        assertThrows(IllegalStateException.class, () -> manager.register(service("x")));
    }

    @Test
    void errorDuringStopIsReportedAndTheOtherServicesStillStop() throws Exception {
        manager.register(service("config"));
        manager.register(new ServiceDefinition("database", Set.of("config"), () -> events.add("start database"),
                () -> {
                    throw new IllegalStateException("close failed");
                }, () -> Duration.ofSeconds(2), () -> Availability.AVAILABLE));
        manager.register(service("tasks", "database"));
        manager.startAll();
        events.clear();

        manager.stopAll();

        assertEquals(List.of("stop tasks", "stop config"), events);
        assertEquals(ServiceState.FAILED, manager.state("database").orElseThrow());
        assertTrue(logs.contains(Level.SEVERE, "Service 'database' failed to stop: IllegalStateException: close failed"));
    }

    @Test
    void stopTimeoutIsRespectedAndTheShutdownContinues() throws Exception {
        CountDownLatch never = new CountDownLatch(1);
        manager.register(service("config"));
        manager.register(new ServiceDefinition("stuck", Set.of("config"), () -> events.add("start stuck"),
                () -> {
                    try {
                        never.await(30, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }, () -> Duration.ofMillis(300), () -> Availability.AVAILABLE));
        manager.register(service("tasks", "stuck"));
        manager.startAll();
        events.clear();

        long begin = System.nanoTime();
        manager.stopAll();
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin);
        never.countDown();

        assertTrue(elapsed < 2_000, "shutdown took " + elapsed + " ms");
        assertEquals(List.of("stop tasks", "stop config"), events);
        assertEquals(ServiceState.FAILED, manager.state("stuck").orElseThrow());
        assertTrue(logs.contains(Level.WARNING, "Service 'stuck' did not stop within 300 ms"));
    }

    @Test
    void shutdownOnlyTakesTheTimeTheServicesActuallyNeed() throws Exception {
        manager.register(new ServiceDefinition("a", Set.of(), () -> { }, () -> { }, () -> Duration.ofSeconds(30), () -> Availability.AVAILABLE));
        manager.register(new ServiceDefinition("b", Set.of("a"), () -> { }, () -> { }, () -> Duration.ofSeconds(30), () -> Availability.AVAILABLE));
        manager.startAll();

        long begin = System.nanoTime();
        manager.stopAll();

        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin) < 1_000, "timeouts must not add delays");
    }

    @Test
    void invalidStopTimeoutFallsBackToTheDefault() throws Exception {
        manager.register(new ServiceDefinition("a", Set.of(), () -> { }, () -> events.add("stop a"), () -> Duration.ZERO, () -> Availability.AVAILABLE));
        manager.startAll();

        manager.stopAll();

        assertEquals(List.of("stop a"), events);
    }

    @Test
    void stopThreadsDoNotLeak() throws Exception {
        manager.register(service("config"));
        manager.register(service("database", "config"));
        manager.startAll();

        manager.stopAll();

        assertEquals(0, liveStopThreads());
    }

    @Test
    void availabilityIsTheServiceReportOnlyWhileRunning() throws Exception {
        Availability[] current = {Availability.degraded("reconnecting")};
        manager.register(new ServiceDefinition("database", Set.of(), () -> { }, () -> { }, () -> Duration.ofSeconds(1), () -> current[0]));

        assertEquals(Availability.Status.UNAVAILABLE, manager.availability("database").status(), "not started yet");
        manager.startAll();
        assertEquals(current[0], manager.availability("database"));
        current[0] = Availability.AVAILABLE;
        assertTrue(manager.availability("database").isAvailable());
        manager.stopAll();
        assertEquals("service stopped", manager.availability("database").reason());
        assertEquals(Availability.Status.UNAVAILABLE, manager.availability("unknown").status());
    }

    @Test
    void failingAvailabilityCheckIsReportedAsUnavailable() throws Exception {
        manager.register(new ServiceDefinition("broken", Set.of(), () -> { }, () -> { }, () -> Duration.ofSeconds(1), () -> {
            throw new IllegalStateException("probe error");
        }));
        manager.startAll();

        Availability availability = manager.availability("broken");

        assertEquals(Availability.Status.UNAVAILABLE, availability.status());
        assertTrue(availability.reason().contains("probe error"));
    }

    @Test
    void snapshotDescribesEveryServiceWithoutSecrets() throws Exception {
        manager.register(service("config"));
        manager.register(service("database", "config"));
        manager.startAll();

        List<ServiceSnapshot> snapshot = manager.snapshot();

        assertEquals(List.of("config", "database"), snapshot.stream().map(ServiceSnapshot::name).toList());
        ServiceSnapshot database = snapshot.get(1);
        assertEquals(Set.of("config"), database.dependencies());
        assertEquals(ServiceState.RUNNING, database.state());
        assertTrue(database.startDuration().isPresent());
        assertTrue(database.stopDuration().isEmpty());
        assertTrue(database.lastError().isEmpty());
    }
}
