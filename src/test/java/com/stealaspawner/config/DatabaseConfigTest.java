package com.stealaspawner.config;

import com.stealaspawner.logging.LogLevel;
import com.stealaspawner.testutil.CapturingLog;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseConfigTest {

    private static final String PASSWORD = "Sup3r-Secret-Value";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-28T12:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path dataFolder;

    private CapturingLog logs;
    private final Map<String, String> environment = new HashMap<>();

    @BeforeEach
    void setUp() {
        logs = new CapturingLog();
    }

    private ConfigManager newManager() {
        return new ConfigManager(dataFolder, name -> DatabaseConfigTest.class.getClassLoader().getResourceAsStream(name),
                logs.log(), CLOCK, environment::get);
    }

    private Path databaseFile() {
        return dataFolder.resolve("database.yml");
    }

    private void edit(String from, String to) throws IOException {
        String content = Files.readString(databaseFile(), StandardCharsets.UTF_8);
        assertTrue(content.contains(from), () -> "database.yml should contain " + from);
        Files.writeString(databaseFile(), content.replace(from, to), StandardCharsets.UTF_8);
    }

    /** Creates the default files, then enables the database with the password in an environment variable. */
    private void enableWithEnvironmentPassword() throws Exception {
        newManager().load();
        edit("enabled: false", "enabled: true");
        environment.put("SAS_DB_PASSWORD", PASSWORD);
    }

    private ConfigIssue onlyError(ConfigValidationException e) {
        assertEquals(1, e.errors().size(), () -> "errors: " + e.errors());
        return e.errors().get(0);
    }

    private Stream<String> allLogText() {
        return Stream.of(Level.INFO, Level.WARNING, Level.SEVERE).flatMap(level -> logs.messages(level).stream());
    }

    @Test
    void databaseYmlIsCreatedIdenticalToTheBundledDefault() throws Exception {
        newManager().load();

        try (InputStream in = getClass().getClassLoader().getResourceAsStream("database.yml")) {
            assertArrayEquals(in.readAllBytes(), Files.readAllBytes(databaseFile()));
        }
        assertTrue(logs.contains(Level.INFO, "Created default database.yml"));
    }

    @Test
    void databaseIsDisabledByDefaultAndNeedsNoPassword() throws Exception {
        DatabaseConfiguration db = newManager().load().database();

        assertFalse(db.enabled());
        assertEquals(DatabaseConfiguration.PasswordSource.NONE, db.passwordSource());
        assertTrue(db.password().isEmpty());
        assertEquals(DatabaseConfiguration.SslMode.VERIFY_FULL, db.sslMode());
        assertEquals(10, db.pool().maximumPoolSize());
        assertEquals(4, db.executor().threads());
        assertEquals(30, db.healthCheck().intervalSeconds());
    }

    @Test
    void validEnabledConfigurationReadsThePasswordFromTheEnvironment() throws Exception {
        enableWithEnvironmentPassword();

        DatabaseConfiguration db = newManager().load().database();

        assertTrue(db.enabled());
        assertEquals(PASSWORD, db.password().reveal());
        assertEquals(DatabaseConfiguration.PasswordSource.ENVIRONMENT, db.passwordSource());
        assertEquals("jdbc:mariadb://127.0.0.1:3306/stealaspawner?sslMode=verify-full&connectTimeout=5000&socketTimeout=60000&tcpKeepAlive=true",
                db.jdbcUrl());
    }

    @Test
    void filePasswordIsUsedWhenNoEnvironmentVariableIsConfigured() throws Exception {
        newManager().load();
        edit("enabled: false", "enabled: true");
        edit("password: \"\"", "password: \"" + PASSWORD + "\"");
        edit("password-env: \"SAS_DB_PASSWORD\"", "password-env: \"\"");

        DatabaseConfiguration db = newManager().load().database();

        assertEquals(DatabaseConfiguration.PasswordSource.FILE, db.passwordSource());
        assertEquals(PASSWORD, db.password().reveal());
    }

    @Test
    void environmentVariableHasPriorityOverTheFilePassword() throws Exception {
        enableWithEnvironmentPassword();
        edit("password: \"\"", "password: \"file-password-value\"");

        DatabaseConfiguration db = newManager().load().database();

        assertEquals(PASSWORD, db.password().reveal());
        assertTrue(logs.contains(Level.WARNING, "Path: database.password\nReason: ignored because database.password-env is set"));
    }

    @Test
    void missingEnvironmentVariableIsAnErrorEvenIfTheFileHasAPassword() throws Exception {
        newManager().load();
        edit("enabled: false", "enabled: true");
        edit("password: \"\"", "password: \"file-password-value\"");

        ConfigIssue issue = onlyError(assertThrows(ConfigValidationException.class, () -> newManager().load()));

        assertEquals("database.password-env", issue.path());
        assertEquals("environment variable SAS_DB_PASSWORD is not set or empty", issue.reason());
    }

    @Test
    void invalidPortIsRejected() throws Exception {
        newManager().load();
        edit("port: 3306", "port: 70000");

        ConfigIssue issue = onlyError(assertThrows(ConfigValidationException.class, () -> newManager().load()));

        assertEquals("database.port", issue.path());
        assertEquals("1 to 65535", issue.expected());
        assertEquals("70000", issue.actual());
    }

    @Test
    void invalidPoolSizeIsRejected() throws Exception {
        newManager().load();
        edit("maximum-pool-size: 10", "maximum-pool-size: 1");

        ConfigValidationException e = assertThrows(ConfigValidationException.class, () -> newManager().load());

        assertEquals("pool.maximum-pool-size", e.errors().get(0).path());
        assertEquals("2 to 100", e.errors().get(0).expected());
    }

    @Test
    void executorThreadsMustNotExceedThePoolSize() throws Exception {
        newManager().load();
        edit("threads: 4", "threads: 12");

        ConfigIssue issue = onlyError(assertThrows(ConfigValidationException.class, () -> newManager().load()));

        assertEquals("executor.threads", issue.path());
    }

    @Test
    void validationTimeoutMustBeLowerThanConnectionTimeout() throws Exception {
        newManager().load();
        edit("validation-timeout-ms: 3000", "validation-timeout-ms: 5000");

        ConfigIssue issue = onlyError(assertThrows(ConfigValidationException.class, () -> newManager().load()));

        assertEquals("pool.validation-timeout-ms", issue.path());
    }

    @Test
    void minimumIdleMustNotExceedMaximumPoolSize() throws Exception {
        newManager().load();
        edit("minimum-idle: 2", "minimum-idle: 20");

        assertEquals("pool.minimum-idle", onlyError(assertThrows(ConfigValidationException.class, () -> newManager().load())).path());
    }

    @Test
    void invalidTlsModeIsRejected() throws Exception {
        newManager().load();
        edit("ssl-mode: \"verify-full\"", "ssl-mode: \"allow\"");

        ConfigIssue issue = onlyError(assertThrows(ConfigValidationException.class, () -> newManager().load()));

        assertEquals("database.ssl-mode", issue.path());
        assertEquals("disable, trust, verify-ca, verify-full", issue.expected());
    }

    @Test
    void unverifiedTlsForARemoteHostIsAWarning() throws Exception {
        enableWithEnvironmentPassword();
        edit("host: \"127.0.0.1\"", "host: \"db.example.org\"");
        edit("ssl-mode: \"verify-full\"", "ssl-mode: \"trust\"");

        newManager().load();

        assertTrue(logs.contains(Level.WARNING, "Path: database.ssl-mode"));
    }

    @Test
    void missingCaFileIsAnError() throws Exception {
        enableWithEnvironmentPassword();
        edit("ssl-ca-file: \"\"", "ssl-ca-file: \"certs/missing-ca.pem\"");

        assertEquals("database.ssl-ca-file", onlyError(assertThrows(ConfigValidationException.class, () -> newManager().load())).path());
    }

    @Test
    void caFilePathWithAnAmpersandIsRejected() throws Exception {
        enableWithEnvironmentPassword();
        Path dir = Files.createDirectories(dataFolder.resolve("a&b"));
        Files.writeString(dir.resolve("ca.pem"), "dummy");
        edit("ssl-ca-file: \"\"", "ssl-ca-file: \"a&b/ca.pem\"");

        ConfigIssue issue = onlyError(assertThrows(ConfigValidationException.class, () -> newManager().load()));

        assertEquals("database.ssl-ca-file", issue.path());
        assertTrue(issue.reason().contains("'&'"));
    }

    @Test
    void caFilePathWithSpacesIsPassedIntactToTheDriver() throws Exception {
        enableWithEnvironmentPassword();
        Path dir = Files.createDirectories(dataFolder.resolve("my certs"));
        Files.writeString(dir.resolve("ca.pem"), "dummy");
        edit("ssl-ca-file: \"\"", "ssl-ca-file: \"my certs/ca.pem\"");

        DatabaseConfiguration db = newManager().load().database();

        org.mariadb.jdbc.Configuration parsed = org.mariadb.jdbc.Configuration.parse(db.jdbcUrl());
        assertEquals(dir.resolve("ca.pem").toAbsolutePath().toString(), parsed.serverSslCert());
        assertEquals("verify-full", db.sslMode().value());
        assertEquals(60_000, parsed.socketTimeout());
        assertEquals(5_000, parsed.connectTimeout());
        assertEquals(null, parsed.user(), "credentials must never be part of the URL");
        assertEquals(null, parsed.password());
    }

    @Test
    void missingCredentialsAreErrorsWhenEnabled() throws Exception {
        newManager().load();
        edit("enabled: false", "enabled: true");
        edit("username: \"stealaspawner\"", "username: \"\"");
        edit("password-env: \"SAS_DB_PASSWORD\"", "password-env: \"\"");

        ConfigValidationException e = assertThrows(ConfigValidationException.class, () -> newManager().load());

        assertEquals(List.of("database.username", "database.password"), e.errors().stream().map(ConfigIssue::path).toList());
    }

    @Test
    void rootAccountIsRefused() throws Exception {
        enableWithEnvironmentPassword();
        edit("username: \"stealaspawner\"", "username: \"root\"");

        ConfigIssue issue = onlyError(assertThrows(ConfigValidationException.class, () -> newManager().load()));

        assertEquals("the MariaDB root account must not be used", issue.reason());
    }

    @Test
    void invalidHostAndDatabaseNameAreRejected() throws Exception {
        newManager().load();
        edit("host: \"127.0.0.1\"", "host: \"db host/?user=x\"");
        edit("name: \"stealaspawner\"", "name: \"bad-name;\"");

        ConfigValidationException e = assertThrows(ConfigValidationException.class, () -> newManager().load());

        assertEquals(List.of("database.host", "database.name"), e.errors().stream().map(ConfigIssue::path).toList());
    }

    @Test
    void secretsNeverAppearInDiagnosticsSnapshotsOrLogs() throws Exception {
        enableWithEnvironmentPassword();
        edit("password: \"\"", "password: \"" + PASSWORD + "-file\"");
        ConfigurationSnapshot snapshot = newManager().load();

        assertFalse(snapshot.toString().contains(PASSWORD), snapshot.toString());
        assertFalse(snapshot.database().toString().contains(PASSWORD));
        assertFalse(snapshot.database().jdbcUrl().contains(PASSWORD));
        assertTrue(snapshot.database().toString().contains("password=******"));
        assertTrue(allLogText().noneMatch(line -> line.contains(PASSWORD)));

        // A password with a wrong type is reported without its value.
        edit("password: \"" + PASSWORD + "-file\"", "password: [" + PASSWORD + "]");
        ConfigIssue issue = onlyError(assertThrows(ConfigValidationException.class, () -> newManager().load()));
        assertEquals("******", issue.actual());
        assertFalse(issue.format().contains(PASSWORD));
        assertTrue(allLogText().noneMatch(line -> line.contains(PASSWORD)));
    }

    @Test
    void secretToStringEqualsAndRedaction() {
        Secret secret = Secret.of(PASSWORD);

        assertEquals("******", secret.toString());
        assertEquals(Secret.of(PASSWORD), secret);
        assertFalse(Secret.of("other").equals(secret));
        assertEquals("Access denied (password ******)", secret.redact("Access denied (password " + PASSWORD + ")"));
    }

    @Test
    void changingADatabaseSettingRejectsTheWholeReload() throws Exception {
        ConfigManager manager = newManager();
        ConfigurationSnapshot active = manager.load();
        edit("host: \"127.0.0.1\"", "host: \"10.0.0.5\"");
        edit("maximum-pool-size: 10", "maximum-pool-size: 20");
        // A valid change in another file must not be applied either.
        Path config = dataFolder.resolve("config.yml");
        Files.writeString(config, Files.readString(config).replace("level: INFO", "level: DEBUG"));

        ReloadResult result = manager.reload();

        assertFalse(result.success());
        assertEquals(List.of("database.host", "pool.maximum-pool-size"), result.errors().stream().map(ConfigIssue::path).toList());
        assertEquals("127.0.0.1 (active value, kept)", result.errors().get(0).expected());
        assertEquals("10.0.0.5", result.errors().get(0).actual());
        assertTrue(result.errors().get(0).reason().contains("restart the server"));
        assertSame(active, manager.snapshot());
        assertEquals(LogLevel.INFO, manager.snapshot().logging().level());
    }

    @Test
    void enablingTheDatabaseRequiresARestart() throws Exception {
        ConfigManager manager = newManager();
        manager.load();
        edit("enabled: false", "enabled: true");
        environment.put("SAS_DB_PASSWORD", PASSWORD);

        ReloadResult result = manager.reload();

        assertFalse(result.success());
        assertTrue(result.errors().stream().anyMatch(issue -> "database.enabled".equals(issue.path())));
        assertTrue(result.errors().stream().map(ConfigIssue::format).noneMatch(text -> text.contains(PASSWORD)));
    }

    @Test
    void reloadWithUnchangedDatabaseSettingsSucceeds() throws Exception {
        enableWithEnvironmentPassword();
        ConfigManager manager = newManager();
        manager.load();
        Path config = dataFolder.resolve("config.yml");
        Files.writeString(config, Files.readString(config).replace("level: INFO", "level: DEBUG"));

        assertTrue(manager.reload().success());
        assertEquals(LogLevel.DEBUG, manager.snapshot().logging().level());
    }
}
