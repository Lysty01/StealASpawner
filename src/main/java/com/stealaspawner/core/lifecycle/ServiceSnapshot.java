package com.stealaspawner.core.lifecycle;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

/**
 * Diagnostic view of one managed service. Contains no secret.
 *
 * @param name          service name
 * @param state         lifecycle state
 * @param availability  current availability ({@link Availability#unavailable} when not running)
 * @param dependencies  declared dependencies
 * @param lastError     last start or stop error, if any
 * @param startDuration duration of {@code start}, if it ran
 * @param stopDuration  duration of {@code stop}, if it ran
 */
public record ServiceSnapshot(
        String name,
        ServiceState state,
        Availability availability,
        Set<String> dependencies,
        Optional<String> lastError,
        Optional<Duration> startDuration,
        Optional<Duration> stopDuration) {
}
