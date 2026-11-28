package com.stealaspawner.database.it;

import com.stealaspawner.config.DatabaseConfiguration;
import com.stealaspawner.config.Secret;
import org.testcontainers.mariadb.MariaDBContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A real MariaDB server for integration tests. Never H2, never a production database.
 *
 * <ul>
 *   <li>Default: a Testcontainers container (requires Docker). Image from {@code SAS_IT_MARIADB_IMAGE}
 *       (default {@value #DEFAULT_IMAGE}).</li>
 *   <li>External server when {@code SAS_IT_MARIADB_HOST} is set, with {@code SAS_IT_MARIADB_PORT},
 *       {@code SAS_IT_MARIADB_ADMIN_USER} and {@code SAS_IT_MARIADB_ADMIN_PASSWORD} (an account allowed
 *       to create databases and users, on a disposable test server).</li>
 * </ul>
 * If neither is available, the tests fail: they are never silently skipped.
 *
 * <p>Each test gets its own database and its own dedicated account ({@link #newDatabase()}).</p>
 */
public final class MariaDbTestServer {

    public static final String DEFAULT_IMAGE = "mariadb:11.8.10";
    private static final String ROOT_PASSWORD = "it-root-" + UUID.randomUUID();
    private static final AtomicInteger COUNTER = new AtomicInteger();
    private static MariaDbTestServer instance;

    private final String host;
    private final int port;
    private final String adminUser;
    private final String adminPassword;
    private final String description;

    private MariaDbTestServer(String host, int port, String adminUser, String adminPassword, String description) {
        this.host = host;
        this.port = port;
        this.adminUser = adminUser;
        this.adminPassword = adminPassword;
        this.description = description;
    }

    public static synchronized MariaDbTestServer get() {
        if (instance == null) {
            instance = start();
        }
        return instance;
    }

    private static MariaDbTestServer start() {
        String externalHost = System.getenv("SAS_IT_MARIADB_HOST");
        if (externalHost != null && !externalHost.isBlank()) {
            int port = Integer.parseInt(System.getenv().getOrDefault("SAS_IT_MARIADB_PORT", "3306"));
            return new MariaDbTestServer(externalHost, port, required("SAS_IT_MARIADB_ADMIN_USER"),
                    required("SAS_IT_MARIADB_ADMIN_PASSWORD"), "external MariaDB " + externalHost + ":" + port);
        }
        String image = System.getenv().getOrDefault("SAS_IT_MARIADB_IMAGE", DEFAULT_IMAGE);
        // MariaDB Connector/J 4 requires TLS by default, but MariaDB < 11.4 has no TLS out of the box:
        // the Testcontainers readiness check must connect without TLS (the tests choose their own mode).
        MariaDBContainer container = new MariaDBContainer(image)
                .withEnv("MARIADB_ROOT_PASSWORD", ROOT_PASSWORD)
                .withUrlParam("sslMode", "disable");
        container.start();
        Runtime.getRuntime().addShutdownHook(new Thread(container::stop));
        return new MariaDbTestServer(container.getHost(), container.getMappedPort(3306), "root", ROOT_PASSWORD,
                "Testcontainers " + image);
    }

    private static String required(String variable) {
        String value = System.getenv(variable);
        if (value == null || value.isEmpty()) {
            throw new IllegalStateException(variable + " must be set when SAS_IT_MARIADB_HOST is set");
        }
        return value;
    }

    public String host() {
        return host;
    }

    public int port() {
        return port;
    }

    public String description() {
        return description;
    }

    /** Administrative connection (test infrastructure only). */
    public Connection admin() throws SQLException {
        Properties properties = new Properties();
        properties.setProperty("user", adminUser);
        properties.setProperty("password", adminPassword);
        return DriverManager.getConnection("jdbc:mariadb://" + host + ":" + port + "/?sslMode=disable", properties);
    }

    public String serverVersion() throws SQLException {
        try (Connection connection = admin(); Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT VERSION()")) {
            rows.next();
            return rows.getString(1);
        }
    }

    /** Creates an empty database and a dedicated account limited to it. */
    public TestDatabase newDatabase() throws SQLException {
        int id = COUNTER.incrementAndGet();
        String suffix = Long.toString(System.nanoTime() % 1_000_000_000L, 36) + id;
        String name = "sas_it_" + suffix;
        String user = "sas_it_" + suffix;
        String password = "It-" + UUID.randomUUID();
        try (Connection connection = admin(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE " + name + " CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
            statement.execute("CREATE USER '" + user + "'@'%' IDENTIFIED BY '" + password + "'");
            // Privileges documented on the Database Security page (runtime + migrations).
            statement.execute("GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, DROP, REFERENCES ON "
                    + name + ".* TO '" + user + "'@'%'");
        }
        return new TestDatabase(this, name, user, password);
    }

    /** One isolated database and its account. */
    public record TestDatabase(MariaDbTestServer server, String name, String user, String password) {

        /** Configuration for the plugin, connecting through {@code host:port} (for example a {@link TcpProxy}). */
        public DatabaseConfiguration config(String host, int port) {
            return config(host, port, Secret.of(password), DatabaseConfiguration.SslMode.DISABLE);
        }

        public DatabaseConfiguration config(String host, int port, Secret password, DatabaseConfiguration.SslMode sslMode) {
            return new DatabaseConfiguration(true, host, port, name, user, password, DatabaseConfiguration.PasswordSource.FILE,
                    "", sslMode, "",
                    new DatabaseConfiguration.Pool(10, 1, 2_000, 1_000, 600_000, 1_800_000, 30_000),
                    new DatabaseConfiguration.Executor(4, 256, 10),
                    new DatabaseConfiguration.HealthCheck(3_600));
        }

        /** Configuration with a short shutdown timeout, for the bounded-shutdown tests. */
        public DatabaseConfiguration configWithShutdownTimeout(String host, int port, int shutdownSeconds) {
            return new DatabaseConfiguration(true, host, port, name, user, Secret.of(password), DatabaseConfiguration.PasswordSource.FILE,
                    "", DatabaseConfiguration.SslMode.DISABLE, "",
                    new DatabaseConfiguration.Pool(10, 1, 2_000, 1_000, 600_000, 1_800_000, 30_000),
                    new DatabaseConfiguration.Executor(4, 256, shutdownSeconds),
                    new DatabaseConfiguration.HealthCheck(3_600));
        }

        /** Direct configuration, without proxy. */
        public DatabaseConfiguration config() {
            return config(server.host(), server.port());
        }

        /** Runs a statement as administrator in this database (test setup and assertions only). */
        public long count(String sql) throws SQLException {
            try (Connection connection = server.admin(); Statement statement = connection.createStatement()) {
                statement.execute("USE " + name);
                try (ResultSet rows = statement.executeQuery(sql)) {
                    rows.next();
                    return rows.getLong(1);
                }
            }
        }

        public void execute(String sql) throws SQLException {
            try (Connection connection = server.admin(); Statement statement = connection.createStatement()) {
                statement.execute("USE " + name);
                statement.execute(sql);
            }
        }
    }
}
