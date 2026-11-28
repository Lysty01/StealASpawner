package com.stealaspawner.core.lifecycle;

/**
 * Lifecycle state of a managed service, owned by {@link ServiceLifecycleManager}.
 *
 * <p>This is the lifecycle only (was the service started or stopped?). Whether a running service can
 * currently serve requests is its {@link Availability}: for example the database service is
 * {@link #RUNNING} while MariaDB is temporarily unreachable, and its availability is then degraded.</p>
 */
public enum ServiceState {
    /** Registered, not started. */
    NEW,
    /** {@code start()} is running. */
    STARTING,
    /** Started successfully (it may still be unavailable, see {@link Availability}). */
    RUNNING,
    /** Start failed, or stop failed / timed out. */
    FAILED,
    /** {@code stop()} is running. */
    STOPPING,
    /** Stopped. */
    STOPPED
}
