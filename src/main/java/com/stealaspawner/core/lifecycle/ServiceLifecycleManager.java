package com.stealaspawner.core.lifecycle;

import com.stealaspawner.logging.PluginLog;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Starts and stops the services of one plugin instance in dependency order.
 *
 * <ul>
 *   <li><b>Order</b>: topological order of the declared dependencies; services without a dependency
 *       relation keep their registration order (deterministic).</li>
 *   <li><b>Validation</b>: missing dependencies and dependency cycles are reported before anything
 *       is started.</li>
 *   <li><b>Failure</b>: if a service fails to start, the services already started, and the failed
 *       one, are stopped in reverse order, then {@link LifecycleException} is thrown.</li>
 *   <li><b>Shutdown</b>: reverse start order. Each {@code stop} runs on a daemon thread and is
 *       awaited at most its {@code stopTimeout}; a slow or failing service never prevents the others
 *       from stopping. The total shutdown time is therefore bounded by the sum of the stop timeouts,
 *       and is usually much shorter because each service returns as soon as it is done.</li>
 *   <li>{@link #startAll()} can run once; {@link #stopAll()} is idempotent.</li>
 * </ul>
 * One manager belongs to one plugin instance; it holds no static state.
 */
public final class ServiceLifecycleManager {

    private enum Phase { CREATED, STARTING, STARTED, STOPPING, STOPPED }

    private static final class Entry {
        private final ServiceDefinition definition;
        private volatile ServiceState state = ServiceState.NEW;
        private volatile String lastError;
        private volatile Duration startDuration;
        private volatile Duration stopDuration;

        private Entry(ServiceDefinition definition) {
            this.definition = definition;
        }
    }

    /** Used when a service reports no valid stop timeout. */
    static final Duration DEFAULT_STOP_TIMEOUT = Duration.ofSeconds(5);

    private final PluginLog log;
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final List<Entry> startOrder = new ArrayList<>();
    private Phase phase = Phase.CREATED;

    public ServiceLifecycleManager(PluginLog log) {
        this.log = Objects.requireNonNull(log, "log");
    }

    /**
     * Declares a service. Only allowed before {@link #startAll()}.
     *
     * @throws IllegalStateException if the name is already used or the services are already started
     */
    public synchronized void register(ServiceDefinition definition) {
        Objects.requireNonNull(definition, "definition");
        if (phase != Phase.CREATED) {
            throw new IllegalStateException("Cannot register '" + definition.name() + "': services are already " + phase.name().toLowerCase());
        }
        if (entries.containsKey(definition.name())) {
            throw new IllegalStateException("Service '" + definition.name() + "' is already registered");
        }
        entries.put(definition.name(), new Entry(definition));
    }

    /**
     * Starts every service in dependency order.
     *
     * @throws LifecycleException   if the dependency graph is invalid or a service fails to start
     *                              (already started services are stopped before it is thrown)
     * @throws IllegalStateException if called more than once
     */
    public void startAll() throws LifecycleException {
        List<Entry> order;
        synchronized (this) {
            if (phase != Phase.CREATED) {
                throw new IllegalStateException("Services were already started (" + phase.name().toLowerCase() + ")");
            }
            phase = Phase.STARTING;
            order = resolveOrder();
            startOrder.addAll(order);
        }
        for (Entry entry : order) {
            long begin = System.nanoTime();
            entry.state = ServiceState.STARTING;
            try {
                entry.definition.start().start();
                entry.state = ServiceState.RUNNING;
                entry.startDuration = Duration.ofNanos(System.nanoTime() - begin);
            } catch (Exception | LinkageError e) {
                entry.startDuration = Duration.ofNanos(System.nanoTime() - begin);
                entry.state = ServiceState.FAILED;
                entry.lastError = describe(e);
                log.severe("Service '" + entry.definition.name() + "' failed to start: " + entry.lastError);
                stopReverse(order.subList(0, order.indexOf(entry) + 1));
                synchronized (this) {
                    phase = Phase.STOPPED;
                }
                throw new LifecycleException(entry.definition.name(),
                        "Service '" + entry.definition.name() + "' failed to start: " + entry.lastError, e);
            }
        }
        synchronized (this) {
            phase = Phase.STARTED;
        }
    }

    /** Stops the started services in reverse order. Idempotent; never throws. */
    public void stopAll() {
        List<Entry> order;
        synchronized (this) {
            if (phase == Phase.STOPPING || phase == Phase.STOPPED || phase == Phase.CREATED) {
                phase = phase == Phase.CREATED ? Phase.STOPPED : phase;
                return;
            }
            phase = Phase.STOPPING;
            order = List.copyOf(startOrder);
        }
        stopReverse(order);
        synchronized (this) {
            phase = Phase.STOPPED;
        }
    }

    private void stopReverse(List<Entry> started) {
        List<Entry> reverse = new ArrayList<>(started);
        java.util.Collections.reverse(reverse);
        for (Entry entry : reverse) {
            if (entry.state == ServiceState.RUNNING || entry.state == ServiceState.FAILED && entry.stopDuration == null) {
                stop(entry);
            }
        }
    }

    private void stop(Entry entry) {
        ServiceDefinition definition = entry.definition;
        Duration timeout = stopTimeoutOf(definition);
        boolean failedStart = entry.state == ServiceState.FAILED;
        entry.state = ServiceState.STOPPING;
        AtomicReference<Throwable> error = new AtomicReference<>();
        Thread stopper = new Thread(() -> {
            try {
                definition.stop().run();
            } catch (Throwable t) {
                error.set(t);
            }
        }, "StealASpawner-Stop-" + definition.name());
        stopper.setDaemon(true);
        long begin = System.nanoTime();
        stopper.start();
        try {
            stopper.join(timeout.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        entry.stopDuration = Duration.ofNanos(System.nanoTime() - begin);
        if (stopper.isAlive()) {
            entry.state = ServiceState.FAILED;
            entry.lastError = "stop did not finish within " + timeout.toMillis() + " ms";
            log.warning("Service '" + definition.name() + "' did not stop within " + timeout.toMillis()
                    + " ms; continuing the shutdown (it keeps stopping in the background).");
        } else if (error.get() != null) {
            entry.state = ServiceState.FAILED;
            entry.lastError = "stop failed: " + describe(error.get());
            log.severe("Service '" + definition.name() + "' failed to stop: " + describe(error.get()));
        } else {
            entry.state = failedStart ? ServiceState.FAILED : ServiceState.STOPPED;
        }
    }

    private Duration stopTimeoutOf(ServiceDefinition definition) {
        try {
            Duration timeout = definition.stopTimeout().get();
            if (timeout != null && !timeout.isNegative() && !timeout.isZero()) {
                return timeout;
            }
        } catch (RuntimeException e) {
            log.warning("Invalid stop timeout for service '" + definition.name() + "': " + describe(e));
        }
        return DEFAULT_STOP_TIMEOUT;
    }

    /** Topological order (Kahn), registration order as tie-break; validates the graph. */
    private List<Entry> resolveOrder() throws LifecycleException {
        for (Entry entry : entries.values()) {
            for (String dependency : entry.definition.dependencies()) {
                if (!entries.containsKey(dependency)) {
                    phase = Phase.STOPPED;
                    throw new LifecycleException(entry.definition.name(), "Service '" + entry.definition.name()
                            + "' depends on '" + dependency + "', which is not registered", null);
                }
            }
        }
        Map<String, Integer> remaining = new LinkedHashMap<>();
        entries.forEach((name, entry) -> remaining.put(name, entry.definition.dependencies().size()));
        List<Entry> order = new ArrayList<>();
        Set<String> done = new LinkedHashSet<>();
        boolean progress = true;
        while (progress && order.size() < entries.size()) {
            progress = false;
            for (Entry entry : entries.values()) {
                String name = entry.definition.name();
                if (!done.contains(name) && done.containsAll(entry.definition.dependencies())) {
                    order.add(entry);
                    done.add(name);
                    progress = true;
                    break; // restart from the first registered service to keep the registration order
                }
            }
        }
        if (order.size() < entries.size()) {
            phase = Phase.STOPPED;
            List<String> cycle = findCycle(done);
            throw new LifecycleException(null, "Dependency cycle between services: " + String.join(" -> ", cycle), null);
        }
        return order;
    }

    private List<String> findCycle(Set<String> resolved) {
        String start = entries.keySet().stream().filter(name -> !resolved.contains(name)).findFirst().orElseThrow();
        Deque<String> path = new ArrayDeque<>();
        String current = start;
        while (!path.contains(current)) {
            path.addLast(current);
            current = entries.get(current).definition.dependencies().stream()
                    .filter(dep -> !resolved.contains(dep)).sorted().findFirst().orElseThrow();
        }
        List<String> cycle = new ArrayList<>();
        boolean inCycle = false;
        for (String name : path) {
            inCycle |= name.equals(current);
            if (inCycle) {
                cycle.add(name);
            }
        }
        cycle.add(current);
        return cycle;
    }

    /** Lifecycle state of a service, or empty if it is not registered. */
    public synchronized Optional<ServiceState> state(String name) {
        return Optional.ofNullable(entries.get(name)).map(entry -> entry.state);
    }

    /** Availability of a service: its own report while running, unavailable otherwise. */
    public Availability availability(String name) {
        Entry entry;
        synchronized (this) {
            entry = entries.get(name);
        }
        return entry == null ? Availability.unavailable("service '" + name + "' is not registered") : availabilityOf(entry);
    }

    private Availability availabilityOf(Entry entry) {
        if (entry.state != ServiceState.RUNNING) {
            return Availability.unavailable("service " + entry.state.name().toLowerCase());
        }
        try {
            return Objects.requireNonNull(entry.definition.availability().get(), "availability");
        } catch (RuntimeException e) {
            return Availability.unavailable("availability check failed: " + describe(e));
        }
    }

    /** {@code true} when every registered service is {@link ServiceState#RUNNING}. */
    public synchronized boolean allRunning() {
        return phase == Phase.STARTED && entries.values().stream().allMatch(entry -> entry.state == ServiceState.RUNNING);
    }

    /** Start order (empty before {@link #startAll()}). */
    public synchronized List<String> startOrder() {
        return startOrder.stream().map(entry -> entry.definition.name()).toList();
    }

    /** Diagnostics of every service, in start order (registration order before startup). */
    public List<ServiceSnapshot> snapshot() {
        List<Entry> list;
        synchronized (this) {
            list = startOrder.isEmpty() ? List.copyOf(entries.values()) : List.copyOf(startOrder);
        }
        return list.stream().map(entry -> new ServiceSnapshot(entry.definition.name(), entry.state, availabilityOf(entry),
                entry.definition.dependencies(), Optional.ofNullable(entry.lastError),
                Optional.ofNullable(entry.startDuration), Optional.ofNullable(entry.stopDuration))).toList();
    }

    private static String describe(Throwable error) {
        String message = error.getMessage();
        String text = error.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message.strip().lines().findFirst().orElse(""));
        return text.length() > 300 ? text.substring(0, 300) + "..." : text;
    }
}
