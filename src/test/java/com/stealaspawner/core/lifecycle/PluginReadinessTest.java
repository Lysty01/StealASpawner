package com.stealaspawner.core.lifecycle;

import com.stealaspawner.testutil.CapturingLog;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PluginReadinessTest {

    private final ServiceLifecycleManager lifecycle = new ServiceLifecycleManager(new CapturingLog().log());
    private final AtomicReference<Availability> database = new AtomicReference<>(Availability.AVAILABLE);
    private final boolean[] enabled = {true};

    private PluginReadiness readiness(List<String> gameplayServices) {
        lifecycle.register(new ServiceDefinition("database", Set.of(), () -> { }, () -> { }, () -> Duration.ofSeconds(1), database::get));
        return new PluginReadiness(() -> enabled[0], lifecycle, "database", gameplayServices);
    }

    @Test
    void nothingIsReadyBeforeTheServicesStart() {
        PluginReadiness.Report report = readiness(List.of()).report();

        assertTrue(report.enabled());
        assertFalse(report.infrastructure().isAvailable());
        assertEquals(Availability.Status.UNAVAILABLE, report.database().status());
        assertFalse(report.gameplay().isAvailable());
    }

    @Test
    void gameplayIsNotReadyWithoutGameplayModulesEvenIfEverythingElseIs() throws Exception {
        PluginReadiness readiness = readiness(List.of());
        lifecycle.startAll();

        PluginReadiness.Report report = readiness.report();

        assertTrue(report.infrastructure().isAvailable());
        assertTrue(report.database().isAvailable());
        assertEquals("no gameplay module is installed yet", report.gameplayServices().reason());
        assertFalse(report.gameplay().isAvailable());
    }

    @Test
    void gameplayIsReadyOnlyWhenEveryLevelIsAvailable() throws Exception {
        lifecycle.register(new ServiceDefinition("economy", Set.of("database"), () -> { }, () -> { }, () -> Duration.ofSeconds(1),
                () -> Availability.requireAll(database.get())));
        PluginReadiness readiness = readiness(List.of("economy"));
        lifecycle.startAll();

        assertTrue(readiness.report().gameplay().isAvailable());

        database.set(Availability.degraded("database connection lost"));
        PluginReadiness.Report degraded = readiness.report();
        assertEquals(Availability.Status.DEGRADED, degraded.database().status());
        assertFalse(degraded.gameplay().isAvailable());
        assertEquals("database connection lost", degraded.gameplay().reason());

        database.set(Availability.AVAILABLE);
        assertTrue(readiness.report().gameplay().isAvailable(), "recovers when the database recovers");
    }

    @Test
    void disabledDatabaseMakesPersistentServicesUnavailable() throws Exception {
        database.set(Availability.unavailable("database disabled in database.yml"));
        PluginReadiness readiness = readiness(List.of());
        lifecycle.startAll();

        PluginReadiness.Report report = readiness.report();

        assertTrue(report.infrastructure().isAvailable(), "the service is running, the database is just disabled");
        assertEquals("database disabled in database.yml", report.database().reason());
        assertFalse(report.gameplay().isAvailable());
    }

    @Test
    void disabledPluginIsNeverReady() throws Exception {
        PluginReadiness readiness = readiness(List.of());
        lifecycle.startAll();
        enabled[0] = false;

        assertEquals("plugin disabled", readiness.report().gameplay().reason());
    }

    @Test
    void requireAllReturnsTheMostSevereDependency() {
        Availability degraded = Availability.degraded("reconnecting");
        Availability unavailable = Availability.unavailable("disabled");

        assertEquals(Availability.AVAILABLE, Availability.requireAll());
        assertEquals(Availability.AVAILABLE, Availability.requireAll(Availability.AVAILABLE, Availability.AVAILABLE));
        assertEquals(degraded, Availability.requireAll(Availability.AVAILABLE, degraded));
        assertEquals(unavailable, Availability.requireAll(degraded, unavailable));
        assertEquals("degraded (reconnecting)", degraded.toString());
    }
}
