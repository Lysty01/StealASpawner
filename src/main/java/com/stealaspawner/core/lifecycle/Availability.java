package com.stealaspawner.core.lifecycle;

import java.util.Arrays;
import java.util.Objects;

/**
 * Whether a service can currently serve requests, with a reason when it cannot.
 *
 * <p>Future modules check the availability of their dependencies before accepting an operation, and
 * refuse it (without any fictitious result) when they are not {@link Status#AVAILABLE}:</p>
 * <pre>{@code
 * Availability ready = Availability.requireAll(databaseAvailability.get());
 * if (!ready.isAvailable()) {
 *     return OperationResult.failure(OperationStatus.SERVICE_UNAVAILABLE, ready.reason());
 * }
 * }</pre>
 *
 * @param status availability level
 * @param reason short explanation for diagnostics and logs (never contains secrets)
 */
public record Availability(Status status, String reason) {

    public enum Status {
        /** Requests are accepted. */
        AVAILABLE,
        /** Temporarily unavailable; may recover by itself (for example MariaDB connection lost). */
        DEGRADED,
        /** Unavailable until an administrator acts or the plugin restarts. */
        UNAVAILABLE
    }

    public static final Availability AVAILABLE = new Availability(Status.AVAILABLE, "available");

    public Availability {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(reason, "reason");
    }

    public static Availability degraded(String reason) {
        return new Availability(Status.DEGRADED, reason);
    }

    public static Availability unavailable(String reason) {
        return new Availability(Status.UNAVAILABLE, reason);
    }

    public boolean isAvailable() {
        return status == Status.AVAILABLE;
    }

    /**
     * The first non-available dependency, or {@link #AVAILABLE} when all are available. An
     * {@link Status#UNAVAILABLE} dependency wins over a {@link Status#DEGRADED} one.
     */
    public static Availability requireAll(Availability... dependencies) {
        return Arrays.stream(dependencies)
                .filter(a -> a.status == Status.UNAVAILABLE).findFirst()
                .or(() -> Arrays.stream(dependencies).filter(a -> a.status == Status.DEGRADED).findFirst())
                .orElse(AVAILABLE);
    }

    @Override
    public String toString() {
        return status == Status.AVAILABLE ? "available" : status.name().toLowerCase() + " (" + reason + ")";
    }
}
