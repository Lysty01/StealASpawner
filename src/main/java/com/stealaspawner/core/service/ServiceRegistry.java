package com.stealaspawner.core.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Typed registry of the services of <b>one</b> plugin instance.
 *
 * <p>It is used by the assembly code (the composition root, {@code StealASpawnerPlugin}) to keep
 * track of what was built, to expose required and optional services, and for diagnostics. It is
 * <b>not</b> a global service locator: it is never static, never passed to business classes, and
 * business classes receive their dependencies through their constructor.</p>
 *
 * <ul>
 *   <li>Registration is explicit; a second registration of the same name fails.</li>
 *   <li>After {@link #lock()} (end of the plugin startup) no service can be added.</li>
 *   <li>{@link #clear()} empties the registry when the plugin stops; the registry is then closed.</li>
 * </ul>
 * Thread-safe: every method is synchronized (registration and lookups are rare).
 */
public final class ServiceRegistry {

    private final Map<String, Entry<?>> services = new LinkedHashMap<>();
    private boolean locked;
    private boolean closed;

    private record Entry<T>(ServiceKey<T> key, T instance) {
    }

    /**
     * @throws IllegalStateException if the registry is locked or closed, or the name is already used
     */
    public synchronized <T> void register(ServiceKey<T> key, T instance) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(instance, "instance");
        if (closed) {
            throw new IllegalStateException("Service registry is closed; cannot register " + key);
        }
        if (locked) {
            throw new IllegalStateException("Service registry is locked; cannot register " + key + " after startup");
        }
        if (!key.type().isInstance(instance)) {
            throw new IllegalArgumentException(key + " does not match instance type " + instance.getClass().getName());
        }
        Entry<?> existing = services.get(key.name());
        if (existing != null) {
            throw new IllegalStateException("Service '" + key.name() + "' is already registered as " + existing.key());
        }
        services.put(key.name(), new Entry<>(key, instance));
    }

    /**
     * Required service.
     *
     * @throws IllegalStateException if it is not registered, or registered with another type
     */
    public synchronized <T> T require(ServiceKey<T> key) {
        return find(key).orElseThrow(() -> new IllegalStateException("Required service " + key + " is not registered"));
    }

    /** Optional service (for example an integration with another plugin). */
    public synchronized <T> Optional<T> find(ServiceKey<T> key) {
        Objects.requireNonNull(key, "key");
        Entry<?> entry = services.get(key.name());
        if (entry == null) {
            return Optional.empty();
        }
        if (!entry.key().type().equals(key.type())) {
            throw new IllegalStateException("Service '" + key.name() + "' is registered as " + entry.key() + ", not as " + key);
        }
        return Optional.of(key.type().cast(entry.instance()));
    }

    public synchronized boolean contains(ServiceKey<?> key) {
        return services.containsKey(key.name());
    }

    /** Registered keys, in registration order (immutable copy). */
    public synchronized List<ServiceKey<?>> keys() {
        return services.values().stream().<ServiceKey<?>>map(Entry::key).toList();
    }

    /** Forbids new registrations. Called once the plugin startup is complete. */
    public synchronized void lock() {
        locked = true;
    }

    public synchronized boolean isLocked() {
        return locked;
    }

    /** Removes every service and closes the registry. Idempotent. */
    public synchronized void clear() {
        services.clear();
        locked = true;
        closed = true;
    }
}
