package com.stealaspawner.config;

import org.bukkit.configuration.file.YamlConfiguration;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Validates {@code database.yml}.
 *
 * <p>Formats and ranges are always checked. Connection values (host, name, account, password) are
 * only required when {@code database.enabled} is {@code true}. The password is never written to a
 * diagnostic.</p>
 *
 * <h2>Password priority</h2>
 * <ol>
 *   <li>If {@code database.password-env} is not empty, the password is read from that environment
 *       variable, which <b>must</b> exist and be non-empty; {@code database.password} is ignored.</li>
 *   <li>Otherwise {@code database.password} is used and must not be empty.</li>
 * </ol>
 */
final class DatabaseConfigValidator {

    static final String PASSWORD_PATH = "database.password";

    private static final ConfigFile FILE = ConfigFile.DATABASE;
    private static final Pattern HOST = Pattern.compile("^(\\[[0-9A-Fa-f:.]+]|[A-Za-z0-9]([A-Za-z0-9._-]{0,252}))$");
    private static final Pattern DATABASE_NAME = Pattern.compile("^[A-Za-z0-9_]{1,64}$");
    private static final Pattern ENV_NAME = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]{0,127}$");
    private static final int MAX_USERNAME_LENGTH = 80;

    private DatabaseConfigValidator() {
    }

    static DatabaseConfiguration validate(ConfigValidator.Context ctx, YamlConfiguration yaml, YamlConfiguration defaults,
                                          Function<String, String> environment, Path dataFolder) {
        for (String section : List.of("database", "pool", "executor", "health-check")) {
            ConfigValidator.checkSection(ctx, FILE, yaml, section);
        }

        Boolean enabled = ConfigValidator.optionalBoolean(ctx, FILE, yaml, defaults, "database.enabled");
        String host = ConfigValidator.optionalString(ctx, FILE, yaml, defaults, "database.host");
        Integer port = intInRange(ctx, yaml, defaults, "database.port", 1, 65_535);
        String name = ConfigValidator.optionalString(ctx, FILE, yaml, defaults, "database.name");
        String username = ConfigValidator.optionalString(ctx, FILE, yaml, defaults, "database.username");
        String filePassword = passwordValue(ctx, yaml);
        String passwordEnv = ConfigValidator.optionalString(ctx, FILE, yaml, defaults, "database.password-env");
        DatabaseConfiguration.SslMode sslMode = sslMode(ctx, yaml, defaults);
        String sslCaFile = ConfigValidator.optionalString(ctx, FILE, yaml, defaults, "database.ssl-ca-file");

        Integer maxPool = intInRange(ctx, yaml, defaults, "pool.maximum-pool-size", 2, 100);
        Integer minIdle = intInRange(ctx, yaml, defaults, "pool.minimum-idle", 0, 100);
        Long connectionTimeout = longInRange(ctx, yaml, defaults, "pool.connection-timeout-ms", 250, 60_000);
        Long validationTimeout = longInRange(ctx, yaml, defaults, "pool.validation-timeout-ms", 250, 60_000);
        Long idleTimeout = longInRange(ctx, yaml, defaults, "pool.idle-timeout-ms", 0, 86_400_000);
        Long maxLifetime = longInRange(ctx, yaml, defaults, "pool.max-lifetime-ms", 30_000, 86_400_000);
        Long socketTimeout = longInRange(ctx, yaml, defaults, "pool.socket-timeout-ms", 1_000, 3_600_000);
        Integer threads = intInRange(ctx, yaml, defaults, "executor.threads", 1, 64);
        Integer queueCapacity = intInRange(ctx, yaml, defaults, "executor.queue-capacity", 1, 100_000);
        Integer shutdownTimeout = intInRange(ctx, yaml, defaults, "executor.shutdown-timeout-seconds", 1, 60);
        Integer healthInterval = intInRange(ctx, yaml, defaults, "health-check.interval-seconds", 5, 3_600);

        // Formats, checked even when the database is disabled.
        if (host != null && !host.isBlank() && !HOST.matcher(host.trim()).matches()) {
            ctx.error(FILE, "database.host", "invalid host name or IP address", "host name, IPv4 or [IPv6] address", host);
            host = null;
        }
        if (name != null && !name.isBlank() && !DATABASE_NAME.matcher(name.trim()).matches()) {
            ctx.error(FILE, "database.name", "invalid database name", "1-64 characters: letters, digits, _", name);
            name = null;
        }
        if (username != null && username.trim().length() > MAX_USERNAME_LENGTH) {
            ctx.error(FILE, "database.username", "user name is too long", "at most " + MAX_USERNAME_LENGTH + " characters",
                    username.length() + " characters");
            username = null;
        } else if (username != null && username.chars().anyMatch(Character::isISOControl)) {
            ctx.error(FILE, "database.username", "user name contains control characters", "printable text", null);
            username = null;
        }
        if (passwordEnv != null && !passwordEnv.isBlank() && !ENV_NAME.matcher(passwordEnv.trim()).matches()) {
            ctx.error(FILE, "database.password-env", "invalid environment variable name",
                    "letters, digits and _, not starting with a digit", passwordEnv);
            passwordEnv = null;
        }

        // Pool and executor coherence.
        if (maxPool != null && minIdle != null && minIdle > maxPool) {
            ctx.error(FILE, "pool.minimum-idle", "must not exceed pool.maximum-pool-size", "0 to " + maxPool, String.valueOf(minIdle));
        }
        if (connectionTimeout != null && validationTimeout != null && validationTimeout >= connectionTimeout) {
            ctx.error(FILE, "pool.validation-timeout-ms", "must be lower than pool.connection-timeout-ms",
                    "less than " + connectionTimeout, String.valueOf(validationTimeout));
        }
        if (idleTimeout != null && idleTimeout != 0 && idleTimeout < 10_000) {
            ctx.error(FILE, "pool.idle-timeout-ms", "out of range", "0 (never) or 10000 to 86400000", String.valueOf(idleTimeout));
            idleTimeout = null;
        }
        if (idleTimeout != null && maxLifetime != null && idleTimeout != 0 && idleTimeout >= maxLifetime) {
            ctx.error(FILE, "pool.idle-timeout-ms", "must be lower than pool.max-lifetime-ms",
                    "less than " + maxLifetime, String.valueOf(idleTimeout));
        }
        if (threads != null && maxPool != null && threads > maxPool) {
            ctx.error(FILE, "executor.threads", "must not exceed pool.maximum-pool-size (a thread without connection would only wait)",
                    "1 to " + maxPool, String.valueOf(threads));
        }

        // Connection settings, required only when the database is enabled.
        Secret password = Secret.EMPTY;
        DatabaseConfiguration.PasswordSource source = DatabaseConfiguration.PasswordSource.NONE;
        if (Boolean.TRUE.equals(enabled)) {
            requireNotBlank(ctx, "database.host", host);
            requireNotBlank(ctx, "database.name", name);
            if (requireNotBlank(ctx, "database.username", username) && username.trim().equalsIgnoreCase("root")) {
                ctx.error(FILE, "database.username", "the MariaDB root account must not be used",
                        "a dedicated account (see the Database Security page)", username);
            }
            if (passwordEnv != null && !passwordEnv.isBlank()) {
                String variable = passwordEnv.trim();
                String value = environment.apply(variable);
                if (value == null || value.isEmpty()) {
                    ctx.error(FILE, "database.password-env", "environment variable " + variable + " is not set or empty",
                            "the variable defined in the server environment", null);
                } else {
                    password = Secret.of(value);
                    source = DatabaseConfiguration.PasswordSource.ENVIRONMENT;
                    if (filePassword != null && !filePassword.isEmpty()) {
                        ctx.warning(FILE, PASSWORD_PATH, "ignored because database.password-env is set", null, null);
                    }
                }
            } else if (filePassword != null) {
                if (filePassword.isEmpty()) {
                    ctx.error(FILE, PASSWORD_PATH, "password is empty",
                            "a password, or the name of an environment variable in database.password-env", null);
                } else {
                    password = Secret.of(filePassword);
                    source = DatabaseConfiguration.PasswordSource.FILE;
                }
            }
            if (sslMode != null && !sslMode.verifiesCertificate() && host != null && !isLoopback(host.trim())) {
                ctx.warning(FILE, "database.ssl-mode", "the server certificate is not verified for a remote host",
                        "verify-ca or verify-full", sslMode.value());
            }
            if (sslCaFile != null && !sslCaFile.isBlank()) {
                Path ca = dataFolder.resolve(sslCaFile.trim());
                if (ca.toAbsolutePath().toString().contains("&")) {
                    // MariaDB Connector/J splits URL options on '&': the path would be silently truncated.
                    ctx.error(FILE, "database.ssl-ca-file", "the path must not contain '&' (not supported by the MariaDB driver)",
                            "a path without '&'", sslCaFile);
                } else if (!Files.isReadable(ca)) {
                    ctx.error(FILE, "database.ssl-ca-file", "certificate file not found or not readable",
                            "path to a PEM file (absolute, or relative to plugins/StealASpawner)", sslCaFile);
                }
            }
        }

        if (enabled == null || host == null || port == null || name == null || username == null || passwordEnv == null
                || sslMode == null || sslCaFile == null || maxPool == null || minIdle == null || connectionTimeout == null
                || validationTimeout == null || idleTimeout == null || maxLifetime == null || socketTimeout == null
                || threads == null || queueCapacity == null || shutdownTimeout == null || healthInterval == null) {
            return null;
        }
        String caPath = sslCaFile.isBlank() ? "" : dataFolder.resolve(sslCaFile.trim()).toAbsolutePath().toString();
        return new DatabaseConfiguration(enabled, host.trim(), port, name.trim(), username.trim(), password, source,
                passwordEnv.trim(), sslMode, caPath,
                new DatabaseConfiguration.Pool(maxPool, minIdle, connectionTimeout, validationTimeout, idleTimeout, maxLifetime, socketTimeout),
                new DatabaseConfiguration.Executor(threads, queueCapacity, shutdownTimeout),
                new DatabaseConfiguration.HealthCheck(healthInterval));
    }

    private static boolean requireNotBlank(ConfigValidator.Context ctx, String path, String value) {
        if (value == null) {
            return false;
        }
        if (value.isBlank()) {
            ctx.error(FILE, path, "required when database.enabled is true", "non-empty text", "\"\"");
            return false;
        }
        return true;
    }

    private static boolean isLoopback(String host) {
        String lower = host.toLowerCase(Locale.ROOT);
        return lower.equals("localhost") || lower.startsWith("127.") || lower.equals("[::1]");
    }

    /** Reads {@code database.password} without ever exposing its value in a diagnostic. */
    private static String passwordValue(ConfigValidator.Context ctx, YamlConfiguration yaml) {
        if (ctx.underInvalidSection(PASSWORD_PATH)) {
            return null;
        }
        Object value = yaml.get(PASSWORD_PATH);
        if (value == null) {
            return "";
        }
        if (!(value instanceof String text)) {
            ctx.error(FILE, PASSWORD_PATH, "wrong value type (use quotes)", "text", Secret.MASK);
            return null;
        }
        return text;
    }

    private static DatabaseConfiguration.SslMode sslMode(ConfigValidator.Context ctx, YamlConfiguration yaml, YamlConfiguration defaults) {
        String text = ConfigValidator.optionalString(ctx, FILE, yaml, defaults, "database.ssl-mode");
        if (text == null) {
            return null;
        }
        return DatabaseConfiguration.SslMode.parse(text).orElseGet(() -> {
            ctx.error(FILE, "database.ssl-mode", "unsupported TLS mode", DatabaseConfiguration.SslMode.acceptedValues(), text);
            return null;
        });
    }

    private static Integer intInRange(ConfigValidator.Context ctx, YamlConfiguration yaml, YamlConfiguration defaults,
                                      String path, int min, int max) {
        Long value = longInRange(ctx, yaml, defaults, path, min, max);
        return value == null ? null : value.intValue();
    }

    private static Long longInRange(ConfigValidator.Context ctx, YamlConfiguration yaml, YamlConfiguration defaults,
                                    String path, long min, long max) {
        if (ctx.underInvalidSection(path)) {
            return null;
        }
        Object value = yaml.get(path);
        if (value == null) {
            ctx.warning(FILE, path, "value is missing, using the default value", null, null);
            value = defaults.get(path);
        }
        if (!(value instanceof Integer || value instanceof Long)) {
            ctx.error(FILE, path, "wrong value type", "whole number from " + min + " to " + max, ConfigValidator.describe(value));
            return null;
        }
        long number = ((Number) value).longValue();
        if (number < min || number > max) {
            ctx.error(FILE, path, "out of range", min + " to " + max, String.valueOf(number));
            return null;
        }
        return number;
    }
}
