package com.stealaspawner.config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Validated content of {@code database.yml}. Immutable; {@link #toString()} never contains the password.
 *
 * @param enabled        whether the plugin connects to MariaDB
 * @param host           MariaDB host name or IP address
 * @param port           MariaDB TCP port
 * @param database       schema (database) name
 * @param username       MariaDB account
 * @param password       resolved password ({@link Secret#EMPTY} when the database is disabled)
 * @param passwordSource where the password comes from
 * @param passwordEnv    name of the environment variable holding the password, or empty
 * @param sslMode        TLS mode passed to MariaDB Connector/J
 * @param sslCaFile      CA certificate file for {@code verify-ca}/{@code verify-full}, or empty
 */
public record DatabaseConfiguration(
        boolean enabled,
        String host,
        int port,
        String database,
        String username,
        Secret password,
        PasswordSource passwordSource,
        String passwordEnv,
        SslMode sslMode,
        String sslCaFile,
        Pool pool,
        Executor executor,
        HealthCheck healthCheck) {

    /** HikariCP pool settings and driver timeouts, all in milliseconds. */
    public record Pool(int maximumPoolSize, int minimumIdle, long connectionTimeoutMs, long validationTimeoutMs,
                       long idleTimeoutMs, long maxLifetimeMs, long socketTimeoutMs) {
    }

    /** Dedicated SQL executor settings. */
    public record Executor(int threads, int queueCapacity, int shutdownTimeoutSeconds) {
    }

    /** Periodic availability check. */
    public record HealthCheck(int intervalSeconds) {
    }

    /** Where the password was read from. */
    public enum PasswordSource {
        /** Database disabled: no password resolved. */
        NONE,
        /** Environment variable named by {@code database.password-env}. */
        ENVIRONMENT,
        /** {@code database.password} in database.yml. */
        FILE
    }

    /** TLS modes accepted by {@code database.ssl-mode} (values of MariaDB Connector/J {@code sslMode}). */
    public enum SslMode {
        DISABLE("disable"),
        TRUST("trust"),
        VERIFY_CA("verify-ca"),
        VERIFY_FULL("verify-full");

        private final String value;

        SslMode(String value) {
            this.value = value;
        }

        /** Value used in database.yml and passed to the driver. */
        public String value() {
            return value;
        }

        public boolean verifiesCertificate() {
            return this == VERIFY_CA || this == VERIFY_FULL;
        }

        public static Optional<SslMode> parse(String text) {
            return Arrays.stream(values()).filter(mode -> mode.value.equalsIgnoreCase(text == null ? "" : text.trim())).findFirst();
        }

        public static String acceptedValues() {
            return String.join(", ", Arrays.stream(values()).map(SslMode::value).toList());
        }
    }

    /** A setting that differs between two configurations. Values are display-safe (secrets masked). */
    public record Change(String path, String activeValue, String newValue) {
    }

    public DatabaseConfiguration {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(database, "database");
        Objects.requireNonNull(username, "username");
        Objects.requireNonNull(password, "password");
        Objects.requireNonNull(passwordSource, "passwordSource");
        Objects.requireNonNull(passwordEnv, "passwordEnv");
        Objects.requireNonNull(sslMode, "sslMode");
        Objects.requireNonNull(sslCaFile, "sslCaFile");
        Objects.requireNonNull(pool, "pool");
        Objects.requireNonNull(executor, "executor");
        Objects.requireNonNull(healthCheck, "healthCheck");
    }

    /** JDBC URL without any credential, safe to log. Credentials are passed to the driver separately. */
    public String jdbcUrl() {
        StringBuilder url = new StringBuilder("jdbc:mariadb://").append(host).append(':').append(port).append('/').append(database)
                .append("?sslMode=").append(sslMode.value())
                .append("&connectTimeout=").append(pool.connectionTimeoutMs())
                .append("&socketTimeout=").append(pool.socketTimeoutMs())
                .append("&tcpKeepAlive=true");
        if (!sslCaFile.isEmpty()) {
            url.append("&serverSslCert=").append(sslCaFile);
        }
        return url.toString();
    }

    /**
     * Settings that differ from {@code next}. Every setting of database.yml is structural: it is only
     * applied at startup, so any difference requires a server restart.
     */
    public List<Change> restartRequiredChanges(DatabaseConfiguration next) {
        List<Change> changes = new ArrayList<>();
        compare(changes, "database.enabled", next, DatabaseConfiguration::enabled);
        compare(changes, "database.host", next, DatabaseConfiguration::host);
        compare(changes, "database.port", next, DatabaseConfiguration::port);
        compare(changes, "database.name", next, DatabaseConfiguration::database);
        compare(changes, "database.username", next, DatabaseConfiguration::username);
        if (!password.equals(next.password) || passwordSource != next.passwordSource) {
            changes.add(new Change("database.password", Secret.MASK, Secret.MASK + " (changed)"));
        }
        compare(changes, "database.password-env", next, DatabaseConfiguration::passwordEnv);
        compare(changes, "database.ssl-mode", next, config -> config.sslMode().value());
        compare(changes, "database.ssl-ca-file", next, DatabaseConfiguration::sslCaFile);
        compare(changes, "pool.maximum-pool-size", next, config -> config.pool().maximumPoolSize());
        compare(changes, "pool.minimum-idle", next, config -> config.pool().minimumIdle());
        compare(changes, "pool.connection-timeout-ms", next, config -> config.pool().connectionTimeoutMs());
        compare(changes, "pool.validation-timeout-ms", next, config -> config.pool().validationTimeoutMs());
        compare(changes, "pool.idle-timeout-ms", next, config -> config.pool().idleTimeoutMs());
        compare(changes, "pool.max-lifetime-ms", next, config -> config.pool().maxLifetimeMs());
        compare(changes, "pool.socket-timeout-ms", next, config -> config.pool().socketTimeoutMs());
        compare(changes, "executor.threads", next, config -> config.executor().threads());
        compare(changes, "executor.queue-capacity", next, config -> config.executor().queueCapacity());
        compare(changes, "executor.shutdown-timeout-seconds", next, config -> config.executor().shutdownTimeoutSeconds());
        compare(changes, "health-check.interval-seconds", next, config -> config.healthCheck().intervalSeconds());
        return changes;
    }

    private void compare(List<Change> changes, String path, DatabaseConfiguration next, Function<DatabaseConfiguration, Object> getter) {
        Object active = getter.apply(this);
        Object candidate = getter.apply(next);
        if (!Objects.equals(active, candidate)) {
            changes.add(new Change(path, String.valueOf(active), String.valueOf(candidate)));
        }
    }
}
