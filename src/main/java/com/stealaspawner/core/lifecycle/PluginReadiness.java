package com.stealaspawner.core.lifecycle;

import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * Distinguishes the readiness levels of the plugin. Computed on demand from the existing sources of
 * truth (Bukkit, the lifecycle manager, the database service): no state is duplicated.
 *
 * <ol>
 *   <li><b>Enabled</b> — Bukkit enabled the plugin.</li>
 *   <li><b>Infrastructure</b> — every managed service started.</li>
 *   <li><b>Database</b> — availability reported by the database service ({@code READY} only).</li>
 *   <li><b>Gameplay services</b> — the gameplay modules are operational. There is none yet.</li>
 *   <li><b>Gameplay</b> — the plugin accepts gameplay operations: all the above are available.</li>
 * </ol>
 */
public final class PluginReadiness {

    /** Snapshot of every level. */
    public record Report(boolean enabled, Availability infrastructure, Availability database,
                         Availability gameplayServices, Availability gameplay) {

        @Override
        public String toString() {
            return "enabled=" + enabled + ", infrastructure=" + infrastructure + ", database=" + database
                    + ", gameplay services=" + gameplayServices + ", gameplay=" + gameplay;
        }
    }

    private final BooleanSupplier enabled;
    private final ServiceLifecycleManager lifecycle;
    private final String databaseService;
    private final List<String> gameplayServices;

    /**
     * @param gameplayServices names of the managed gameplay services (empty until gameplay modules exist)
     */
    public PluginReadiness(BooleanSupplier enabled, ServiceLifecycleManager lifecycle, String databaseService,
                           List<String> gameplayServices) {
        this.enabled = Objects.requireNonNull(enabled, "enabled");
        this.lifecycle = Objects.requireNonNull(lifecycle, "lifecycle");
        this.databaseService = Objects.requireNonNull(databaseService, "databaseService");
        this.gameplayServices = List.copyOf(gameplayServices);
    }

    public Report report() {
        boolean isEnabled = enabled.getAsBoolean();
        Availability infrastructure = lifecycle.allRunning() ? Availability.AVAILABLE
                : Availability.unavailable("services are not all running");
        Availability database = lifecycle.availability(databaseService);
        Availability gameplayModules = gameplayServices.isEmpty()
                ? Availability.unavailable("no gameplay module is installed yet")
                : Availability.requireAll(gameplayServices.stream().map(lifecycle::availability).toArray(Availability[]::new));
        Availability gameplay = isEnabled
                ? Availability.requireAll(infrastructure, database, gameplayModules)
                : Availability.unavailable("plugin disabled");
        return new Report(isEnabled, infrastructure, database, gameplayModules, gameplay);
    }
}
