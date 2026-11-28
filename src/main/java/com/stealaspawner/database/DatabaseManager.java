package com.stealaspawner.database;

import com.stealaspawner.config.DatabaseConfiguration;
import com.stealaspawner.logging.PluginLog;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/**
 * Owns the database resources (pool, SQL executor, health monitor) and their lifecycle.
 *
 * <h2>Startup</h2>
 * {@link #start()} returns immediately. When the database is enabled, the connection, the server
 * version query and the migrations run on a database thread, each bounded by the configured
 * timeouts. The plugin is enabled for Bukkit before the database is {@link DatabaseState#READY}.
 *
 * <h2>Failure policy</h2>
 * If the database is enabled and startup fails, the plugin stays enabled but the state becomes
 * {@link DatabaseState#FAILED}: every operation is refused and the error is visible in the console and
 * in {@code /sas database status}. A server restart is required (no silent retry of migrations).
 *
 * <h2>Connection loss</h2>
 * A periodic check (every {@code health-check.interval-seconds}) moves the state to
 * {@link DatabaseState#DEGRADED} when MariaDB stops answering, and back to {@link DatabaseState#READY}
 * only after a successful round trip. HikariCP replaces broken connections by itself. Nothing is
 * buffered or replayed: operations are refused while degraded. State changes are logged once;
 * an outage is then reminded every {@value #OUTAGE_REMINDER_EVERY} failed checks.
 */
public final class DatabaseManager implements DatabaseService {

    /** Creates the connection pool; fails if MariaDB is unreachable. */
    @FunctionalInterface
    public interface ConnectionProviderFactory {
        ConnectionProvider create(DatabaseConfiguration config) throws Exception;
    }

    /** Applies migrations on a ready pool. */
    @FunctionalInterface
    public interface Migrator {
        MigrationManager.MigrationStatus migrate(ConnectionProvider provider);
    }

    static final int OUTAGE_REMINDER_EVERY = 10;
    static final long POOL_CLOSE_TIMEOUT_MS = 5_000;

    private final DatabaseConfiguration config;
    private final PluginLog log;
    private final ConnectionProviderFactory providerFactory;
    private final Migrator migrator;
    private final Executor serverThread;
    private final BooleanSupplier onMainThread;
    private final Clock clock;

    private final AtomicReference<DatabaseState> state = new AtomicReference<>(DatabaseState.STOPPED);
    private final AtomicInteger consecutiveFailures = new AtomicInteger();
    private final Object lifecycleLock = new Object();

    private volatile ConnectionProvider provider;
    private volatile TransactionManager transactions;
    private volatile DatabaseExecutor executor;
    private volatile ScheduledExecutorService healthMonitor;
    private volatile String serverVersion;
    private volatile MigrationManager.MigrationStatus migration;
    private volatile Instant lastCheck;
    private volatile boolean lastCheckSucceeded;
    private volatile Duration lastSuccessLatency;
    private volatile String lastError;
    private volatile Instant outageStart;

    public DatabaseManager(DatabaseConfiguration config, PluginLog log, ConnectionProviderFactory providerFactory,
                           Migrator migrator, Executor serverThread, BooleanSupplier onMainThread, Clock clock) {
        this.config = Objects.requireNonNull(config, "config");
        this.log = Objects.requireNonNull(log, "log");
        this.providerFactory = Objects.requireNonNull(providerFactory, "providerFactory");
        this.migrator = Objects.requireNonNull(migrator, "migrator");
        this.serverThread = Objects.requireNonNull(serverThread, "serverThread");
        this.onMainThread = Objects.requireNonNull(onMainThread, "onMainThread");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Production wiring: HikariCP pool and Flyway migrations loaded through {@code classLoader}. */
    public static DatabaseManager create(DatabaseConfiguration config, PluginLog log, ClassLoader classLoader,
                                         Executor serverThread, BooleanSupplier onMainThread) {
        return new DatabaseManager(config, log, HikariConnectionProvider::create,
                provider -> new MigrationManager(provider.dataSource(), classLoader).migrate(),
                serverThread, onMainThread, Clock.systemUTC());
    }

    /** Starts the service. Returns immediately; initialization continues on a database thread. */
    public CompletableFuture<DatabaseState> start() {
        synchronized (lifecycleLock) {
            if (state.get() != DatabaseState.STOPPED || executor != null) {
                throw new IllegalStateException("The database service was already started");
            }
            if (!config.enabled()) {
                state.set(DatabaseState.DISABLED);
                log.info("Database disabled (database.enabled: false). Features that need persistence are unavailable.");
                return CompletableFuture.completedFuture(DatabaseState.DISABLED);
            }
            state.set(DatabaseState.INITIALIZING);
            executor = new DatabaseExecutor(config.executor().threads(), config.executor().queueCapacity(), "StealASpawner-DB", log);
            log.info("Connecting to MariaDB at " + config.host() + ":" + config.port() + "/" + config.database()
                    + " (user " + config.username() + ", TLS " + config.sslMode().value() + ")...");
            return executor.submit(this::initialize).exceptionally(error -> state.get());
        }
    }

    private DatabaseState initialize() {
        long start = System.nanoTime();
        ConnectionProvider created = null;
        try {
            created = providerFactory.create(config);
            synchronized (lifecycleLock) {
                if (state.get() != DatabaseState.INITIALIZING) {
                    created.close(); // shutdown started while connecting
                    return state.get();
                }
                provider = created;
                transactions = new TransactionManager(created, onMainThread, log);
            }
            long versionStart = System.nanoTime();
            serverVersion = transactions.withConnection(this::queryServerVersion);
            lastSuccessLatency = Duration.ofNanos(System.nanoTime() - versionStart);
            migration = migrator.migrate(created);
            synchronized (lifecycleLock) {
                if (!state.compareAndSet(DatabaseState.INITIALIZING, DatabaseState.READY)) {
                    return state.get(); // shutdown started meanwhile; resources are closed by shutdown()
                }
                startHealthMonitor();
            }
            markCheck(true, null);
            log.info("Database ready: MariaDB " + serverVersion + ", schema version " + migration.schemaVersion()
                    + " (" + migration.executedNow() + " migration(s) applied now) in "
                    + Duration.ofNanos(System.nanoTime() - start).toMillis() + " ms.");
            return DatabaseState.READY;
        } catch (Throwable error) {
            String message = sanitize(describe(error));
            lastError = message;
            synchronized (lifecycleLock) {
                if (state.compareAndSet(DatabaseState.INITIALIZING, DatabaseState.FAILED)) {
                    log.severe("Database startup failed: " + message);
                    log.severe("Every feature that needs the database is blocked until the problem is fixed and the server is restarted."
                            + " See /sas database status and the Database Troubleshooting page.");
                    log.debug(() -> "Database startup failure details: " + error);
                }
                if (created != null) {
                    created.close();
                }
                provider = null;
                transactions = null;
            }
            return state.get();
        }
    }

    private String queryServerVersion(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT VERSION()")) {
            return result.next() ? result.getString(1) : "unknown";
        }
    }

    private void startHealthMonitor() {
        ScheduledExecutorService monitor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "StealASpawner-DB-Health");
            thread.setDaemon(true);
            return thread;
        });
        long interval = config.healthCheck().intervalSeconds();
        monitor.scheduleWithFixedDelay(this::runHealthCheck, interval, interval, TimeUnit.SECONDS);
        healthMonitor = monitor;
    }

    /** One availability check. Runs on the health thread, never on the main thread. */
    void runHealthCheck() {
        DatabaseState current = state.get();
        ConnectionProvider pool = provider;
        if ((current != DatabaseState.READY && current != DatabaseState.DEGRADED) || pool == null) {
            return;
        }
        long start = System.nanoTime();
        int timeoutSeconds = (int) Math.max(1, (config.pool().validationTimeoutMs() + 999) / 1000);
        try {
            // A connection that went stale during an outage can be lent without revalidation: evict it and
            // retry once with a fresh one, so that a recovered MariaDB is recognised by a single check.
            if (!validate(pool, timeoutSeconds) && !validate(pool, timeoutSeconds)) {
                throw new SQLException("MariaDB did not answer the validation request in time", "08S01");
            }
            onCheckSucceeded(Duration.ofNanos(System.nanoTime() - start));
        } catch (SQLException | RuntimeException error) {
            onConnectionFailure(error);
        }
    }

    /** Validates one pooled connection; an invalid connection is evicted from the pool. */
    private static boolean validate(ConnectionProvider pool, int timeoutSeconds) throws SQLException {
        try (Connection connection = pool.getConnection()) {
            if (connection.isValid(timeoutSeconds)) {
                return true;
            }
            pool.evict(connection);
            return false;
        }
    }

    private void onCheckSucceeded(Duration latency) {
        lastSuccessLatency = latency;
        markCheck(true, null);
        int failures = consecutiveFailures.getAndSet(0);
        if (state.compareAndSet(DatabaseState.DEGRADED, DatabaseState.READY)) {
            Duration outage = outageStart == null ? Duration.ZERO : Duration.between(outageStart, clock.instant());
            log.info("Database connection restored after " + failures + " failed check(s) (" + outage.toSeconds()
                    + " s of unavailability). Operations are accepted again.");
            outageStart = null;
        }
    }

    /** Records a connection problem detected by a check or by an operation. */
    void onConnectionFailure(Throwable error) {
        String message = sanitize(describe(error));
        markCheck(false, message);
        int failures = consecutiveFailures.incrementAndGet();
        if (state.compareAndSet(DatabaseState.READY, DatabaseState.DEGRADED)) {
            outageStart = clock.instant();
            log.warning("Database connection lost: " + message + ". Operations are refused until MariaDB answers again"
                    + " (checked every " + config.healthCheck().intervalSeconds() + " s).");
        } else if (state.get() == DatabaseState.DEGRADED && failures % OUTAGE_REMINDER_EVERY == 0) {
            log.warning("Database still unavailable after " + failures + " failed checks: " + message);
        }
    }

    private void markCheck(boolean success, String error) {
        lastCheck = clock.instant();
        lastCheckSucceeded = success;
        if (error != null) {
            lastError = error;
        }
    }

    @Override
    public DatabaseState state() {
        return state.get();
    }

    @Override
    public <T> CompletableFuture<T> supplyAsync(SqlWork<T> work) {
        return submit(work, false);
    }

    @Override
    public <T> CompletableFuture<T> transactionAsync(SqlWork<T> work) {
        return submit(work, true);
    }

    private <T> CompletableFuture<T> submit(SqlWork<T> work, boolean transactional) {
        Objects.requireNonNull(work, "work");
        DatabaseException refusal = refusal(state.get());
        if (refusal != null) {
            return CompletableFuture.failedFuture(refusal);
        }
        DatabaseExecutor pool = executor;
        return pool.submit(() -> {
            DatabaseException late = refusal(state.get());
            if (late != null) {
                throw late;
            }
            TransactionManager tx = transactions;
            try {
                return transactional ? tx.inTransaction(work) : tx.withConnection(work);
            } catch (DatabaseException e) {
                if (TransactionManager.isConnectionFailure(e)) {
                    onConnectionFailure(e);
                }
                throw sanitized(e);
            }
        });
    }

    private static DatabaseException refusal(DatabaseState current) {
        return switch (current) {
            case READY -> null;
            case DISABLED -> new DatabaseException(DatabaseException.Reason.DISABLED,
                    "The database is disabled (database.enabled: false)");
            case SHUTTING_DOWN, STOPPED -> new DatabaseException(DatabaseException.Reason.SHUTTING_DOWN,
                    "The database service is stopped");
            default -> new DatabaseException(DatabaseException.Reason.UNAVAILABLE,
                    "The database is not available (state " + current + ")");
        };
    }

    @Override
    public Executor serverThread() {
        return serverThread;
    }

    @Override
    public DatabaseHealth health() {
        ConnectionProvider pool = provider;
        DatabaseExecutor sql = executor;
        MigrationManager.MigrationStatus status = migration;
        return new DatabaseHealth(
                state.get(),
                Optional.ofNullable(serverVersion),
                Optional.ofNullable(status).map(MigrationManager.MigrationStatus::schemaVersion),
                status == null ? -1 : status.appliedMigrations(),
                Optional.ofNullable(pool).map(ConnectionProvider::statistics),
                sql == null ? 0 : sql.pendingTasks(),
                sql == null ? 0 : sql.queueCapacity(),
                Optional.ofNullable(lastCheck),
                lastCheckSucceeded,
                Optional.ofNullable(lastSuccessLatency),
                consecutiveFailures.get(),
                Optional.ofNullable(lastError));
    }

    /**
     * Upper bound of {@link #shutdown()}: health check ({@code connection-timeout-ms} + 1 s), running
     * operations ({@code shutdown-timeout-seconds} + 1 s) and pool closing ({@value #POOL_CLOSE_TIMEOUT_MS} ms).
     * Blocked connections may be released later, in the background (at {@code socket-timeout-ms}).
     */
    public Duration shutdownBound() {
        return Duration.ofMillis(config.pool().connectionTimeoutMs() + 1_000)
                .plusSeconds(config.executor().shutdownTimeoutSeconds() + 1L)
                .plusMillis(POOL_CLOSE_TIMEOUT_MS);
    }

    /**
     * Stops the service within a bounded time: refuses new operations, stops the health monitor,
     * lets running operations finish for {@code executor.shutdown-timeout-seconds}, cancels the rest,
     * then closes the pool. Safe to call several times. SQL work must never wait for the main thread,
     * so calling this from the main thread cannot deadlock.
     */
    public void shutdown() {
        DatabaseState previous;
        synchronized (lifecycleLock) {
            previous = state.get();
            if (previous == DatabaseState.STOPPED || previous == DatabaseState.SHUTTING_DOWN) {
                return;
            }
            state.set(DatabaseState.SHUTTING_DOWN);
        }
        ScheduledExecutorService monitor = healthMonitor;
        if (monitor != null) {
            monitor.shutdownNow();
            try {
                // A running check is bounded by the connection timeout; never wait longer than that.
                if (!monitor.awaitTermination(config.pool().connectionTimeoutMs() + 1_000, TimeUnit.MILLISECONDS)) {
                    log.warning("The database health check did not stop in time; the pool is closed anyway.");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        DatabaseExecutor sql = executor;
        if (sql != null) {
            int running = sql.activeTasks();
            int queued = sql.pendingTasks();
            if (running + queued > 0) {
                log.info("Waiting up to " + config.executor().shutdownTimeoutSeconds() + " s for " + running
                        + " running and " + queued + " queued database operation(s)...");
            }
            DatabaseExecutor.ShutdownReport report = sql.shutdown(Duration.ofSeconds(config.executor().shutdownTimeoutSeconds()));
            if (!report.completedInTime()) {
                log.warning("Database shutdown timeout reached: running operations were interrupted and "
                        + report.cancelledQueued() + " queued operation(s) were cancelled without being executed.");
            }
        }
        ConnectionProvider pool;
        synchronized (lifecycleLock) {
            pool = provider;
            provider = null;
            transactions = null;
        }
        boolean closed = pool == null || closeBounded(pool);
        state.set(DatabaseState.STOPPED);
        if (previous != DatabaseState.DISABLED && closed) {
            log.info("Database connections closed.");
        }
    }

    /**
     * Closes the pool on a dedicated thread and waits at most {@value #POOL_CLOSE_TIMEOUT_MS} ms.
     *
     * <p>MariaDB Connector/J {@code Connection.abort()} waits for the lock held by a thread blocked in a
     * socket read, so closing a pool whose server stopped answering could otherwise last until
     * {@code pool.socket-timeout-ms}. The blocked connection is then released in the background, at
     * the latest when its socket timeout expires, on a daemon thread that never delays the server.</p>
     *
     * @return whether the pool was closed in time
     */
    private boolean closeBounded(ConnectionProvider pool) {
        Thread closer = new Thread(pool::close, "StealASpawner-DB-Close");
        closer.setDaemon(true);
        closer.start();
        try {
            closer.join(POOL_CLOSE_TIMEOUT_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (closer.isAlive()) {
            log.warning("The connection pool did not close within " + POOL_CLOSE_TIMEOUT_MS / 1000 + " s: a connection is blocked on an"
                    + " unresponsive MariaDB server. It is released in the background when pool.socket-timeout-ms expires.");
            return false;
        }
        return true;
    }

    private DatabaseException sanitized(DatabaseException error) {
        String message = sanitize(error.getMessage());
        if (Objects.equals(message, error.getMessage())) {
            return error;
        }
        return new DatabaseException(error.reason(), message, error.getCause());
    }

    private String sanitize(String text) {
        return config.password().redact(text);
    }

    private static String describe(Throwable error) {
        Throwable root = error;
        while (root.getCause() != null && root.getCause() != root && !(root instanceof SQLException)) {
            root = root.getCause();
        }
        String message = root.getMessage();
        if (error instanceof DatabaseException db && db.reason() == DatabaseException.Reason.MIGRATION_FAILED) {
            message = error.getMessage();
        }
        if (message == null || message.isBlank()) {
            message = root.getClass().getSimpleName();
        }
        String oneLine = message.strip().lines().findFirst().orElse("").strip();
        return oneLine.length() > 600 ? oneLine.substring(0, 600) + "..." : oneLine;
    }
}
