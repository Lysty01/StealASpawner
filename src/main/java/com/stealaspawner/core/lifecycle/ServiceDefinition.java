package com.stealaspawner.core.lifecycle;

import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * A service whose startup and shutdown are managed by {@link ServiceLifecycleManager}.
 *
 * <p>Only components with a real lifecycle (resources to open and close) are declared; simple
 * objects such as the message renderer are not.</p>
 *
 * <h2>Contract</h2>
 * <ul>
 *   <li>{@code start} runs on the thread that calls {@link ServiceLifecycleManager#startAll()} (the
 *       server thread during {@code onEnable}). It must return quickly: long work (network,
 *       migrations) continues asynchronously and is reported through {@code availability}.</li>
 *   <li>{@code stop} runs on a dedicated daemon thread and must not use the Bukkit API. It must be
 *       idempotent and safe after a failed or partial start. The manager waits at most
 *       {@code stopTimeout} and then continues.</li>
 *   <li>{@code availability} must be cheap and non-blocking (it is read for diagnostics).</li>
 * </ul>
 *
 * @param name         unique name
 * @param dependencies names of the services that must be started before this one
 * @param start        startup action
 * @param stop         shutdown action
 * @param stopTimeout  maximum time the manager waits for {@code stop}, evaluated when the service stops
 * @param availability current availability while running
 */
public record ServiceDefinition(
        String name,
        Set<String> dependencies,
        StartAction start,
        Runnable stop,
        Supplier<Duration> stopTimeout,
        Supplier<Availability> availability) {

    /** Startup action; may throw to report a failed start. */
    @FunctionalInterface
    public interface StartAction {
        void start() throws Exception;
    }

    public ServiceDefinition {
        Objects.requireNonNull(name, "name");
        dependencies = Set.copyOf(Objects.requireNonNull(dependencies, "dependencies"));
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(stop, "stop");
        Objects.requireNonNull(stopTimeout, "stopTimeout");
        Objects.requireNonNull(availability, "availability");
        if (name.isBlank()) {
            throw new IllegalArgumentException("Service name must not be blank");
        }
        if (dependencies.contains(name)) {
            throw new IllegalArgumentException("Service '" + name + "' cannot depend on itself");
        }
    }
}
