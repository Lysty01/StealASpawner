package com.stealaspawner.database;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.output.MigrateResult;

import javax.sql.DataSource;
import java.util.Objects;

/**
 * Applies the versioned SQL migrations of {@code src/main/resources/db/migration} with Flyway.
 *
 * <p>Safety settings, all explicit:</p>
 * <ul>
 *   <li>{@code cleanDisabled(true)}: the destructive {@code clean} command can never run.</li>
 *   <li>{@code baselineOnMigrate(false)}: an unknown, non-empty schema is reported instead of adopted.</li>
 *   <li>{@code validateOnMigrate(true)} and no ignore pattern: a modified migration (checksum
 *       mismatch), a failed migration, a missing migration or a migration newer than this plugin
 *       stops the startup.</li>
 *   <li>{@code outOfOrder(false)}, {@code repair} is never called automatically, no default
 *       configuration file and no {@code FLYWAY_*} environment variable is read.</li>
 * </ul>
 */
public final class MigrationManager {

    /** Flyway history table, prefixed like every table of the plugin. */
    public static final String HISTORY_TABLE = "sas_schema_history";
    static final String LOCATION = "classpath:db/migration";

    /** Schema state after a successful migration. */
    public record MigrationStatus(String schemaVersion, int appliedMigrations, int executedNow) {
    }

    private final DataSource dataSource;
    private final ClassLoader classLoader;
    private final String location;

    /**
     * @param classLoader class loader that sees both the plugin jar ({@code db/migration}) and the
     *                    Flyway libraries (the plugin class loader on Paper)
     */
    public MigrationManager(DataSource dataSource, ClassLoader classLoader) {
        this(dataSource, classLoader, LOCATION);
    }

    MigrationManager(DataSource dataSource, ClassLoader classLoader, String location) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
        this.classLoader = Objects.requireNonNull(classLoader, "classLoader");
        this.location = Objects.requireNonNull(location, "location");
    }

    /**
     * Validates the schema history and applies pending migrations.
     *
     * @throws DatabaseException with {@link DatabaseException.Reason#MIGRATION_FAILED}
     */
    public MigrationStatus migrate() {
        Flyway flyway = flyway();
        try {
            MigrateResult result = flyway.migrate();
            if (!result.success) {
                throw new DatabaseException(DatabaseException.Reason.MIGRATION_FAILED, "Flyway reported an unsuccessful migration");
            }
            MigrationInfo current = flyway.info().current();
            int applied = flyway.info().applied().length;
            return new MigrationStatus(current == null ? "none" : current.getVersion().getVersion(), applied, result.migrationsExecuted);
        } catch (FlywayException e) {
            throw new DatabaseException(DatabaseException.Reason.MIGRATION_FAILED, "Database migration failed: " + firstLine(e.getMessage()), e);
        }
    }

    Flyway flyway() {
        return Flyway.configure(classLoader)
                .dataSource(dataSource)
                .locations(location)
                .table(HISTORY_TABLE)
                .cleanDisabled(true)
                .baselineOnMigrate(false)
                .validateOnMigrate(true)
                .ignoreMigrationPatterns(new String[0])
                .validateMigrationNaming(true)
                .outOfOrder(false)
                .failOnMissingLocations(true)
                .mixed(false)
                .group(false)
                .createSchemas(false)
                .load();
    }

    /** Flyway messages span several lines (summary, then details): keep every useful line on one line. */
    static String firstLine(String message) {
        if (message == null || message.isBlank()) {
            return "unknown error";
        }
        String summary = String.join(" ", message.lines()
                .map(String::strip)
                .filter(line -> !line.isEmpty())
                .filter(line -> !line.startsWith("Need more flexibility") && !line.contains("rd.gt/"))
                .toList());
        return summary.length() > 600 ? summary.substring(0, 600) + "..." : summary;
    }
}
