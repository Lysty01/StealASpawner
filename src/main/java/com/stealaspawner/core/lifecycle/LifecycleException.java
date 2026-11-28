package com.stealaspawner.core.lifecycle;

/** Startup of the managed services failed: invalid dependency graph or a service failed to start. */
public final class LifecycleException extends Exception {

    private final String service;

    public LifecycleException(String service, String message, Throwable cause) {
        super(message, cause);
        this.service = service;
    }

    /** Service at fault, or {@code null} for a dependency graph error. */
    public String service() {
        return service;
    }
}
