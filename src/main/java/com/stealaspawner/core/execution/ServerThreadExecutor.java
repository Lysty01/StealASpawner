package com.stealaspawner.core.execution;

import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Executor that runs tasks on the server main thread through the Bukkit scheduler.
 *
 * <p>{@link #execute(Runnable)} may be called from any thread; it never runs the task on the calling
 * thread. Tasks submitted while the plugin is disabled are dropped (Bukkit would reject them, and
 * there is nothing left to update).</p>
 */
public final class ServerThreadExecutor implements Executor {

    private final BooleanSupplier pluginEnabled;
    private final Consumer<Runnable> scheduler;

    /**
     * @param pluginEnabled whether the owning plugin instance is enabled
     * @param scheduler     schedules a task on the next server tick ({@code task -> scheduler.runTask(plugin, task)})
     */
    public ServerThreadExecutor(BooleanSupplier pluginEnabled, Consumer<Runnable> scheduler) {
        this.pluginEnabled = Objects.requireNonNull(pluginEnabled, "pluginEnabled");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
    }

    @Override
    public void execute(Runnable task) {
        Objects.requireNonNull(task, "task");
        if (pluginEnabled.getAsBoolean()) {
            scheduler.accept(task);
        }
    }
}
