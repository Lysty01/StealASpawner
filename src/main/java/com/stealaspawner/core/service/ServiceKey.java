package com.stealaspawner.core.service;

import java.util.Objects;

/**
 * Typed identifier of a service in a {@link ServiceRegistry}.
 *
 * @param name unique, human-readable name (used in diagnostics)
 * @param type type of the registered instance
 */
public record ServiceKey<T>(String name, Class<T> type) {

    public ServiceKey {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
        if (name.isBlank()) {
            throw new IllegalArgumentException("Service name must not be blank");
        }
    }

    public static <T> ServiceKey<T> of(String name, Class<T> type) {
        return new ServiceKey<>(name, type);
    }

    @Override
    public String toString() {
        return name + " (" + type.getSimpleName() + ")";
    }
}
