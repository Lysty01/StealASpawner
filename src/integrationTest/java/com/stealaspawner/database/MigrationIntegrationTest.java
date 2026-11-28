package com.stealaspawner.database;

import com.stealaspawner.database.it.MariaDbTestServer;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Flyway behaviour against a real MariaDB server. */
@Timeout(value = 120, unit = TimeUnit.SECONDS)
class MigrationIntegrationTest {

    private static MariaDbTestServer server;

    private MariaDbTestServer.TestDatabase database;
    private HikariConnectionProvider provider;

    @BeforeAll
    static void startServer() {
        server = MariaDbTestServer.get();
    }

    @BeforeEach
    void setUp() throws Exception {
        database = server.newDatabase();
        provider = HikariConnectionProvider.create(database.config());
    }

    @AfterEach
    void tearDown() {
        provider.close();
    }

    private MigrationManager migrations(String location) {
        return new MigrationManager(provider.dataSource(), getClass().getClassLoader(), location);
    }

    private MigrationManager officialMigrations() {
        return new MigrationManager(provider.dataSource(), getClass().getClassLoader());
    }

    @Test
    void firstInstallAppliesV1AndSecondStartAppliesNothing() {
        MigrationManager.MigrationStatus first = officialMigrations().migrate();
        assertEquals("1", first.schemaVersion());
        assertEquals(1, first.executedNow());

        MigrationManager.MigrationStatus second = officialMigrations().migrate();
        assertEquals("1", second.schemaVersion());
        assertEquals(0, second.executedNow());
        assertEquals(1, second.appliedMigrations());
    }

    @Test
    void modifiedMigrationIsDetectedAndNothingIsChanged() throws Exception {
        officialMigrations().migrate();

        DatabaseException error = assertThrows(DatabaseException.class, () -> migrations("classpath:db/it-modified").migrate());

        assertEquals(DatabaseException.Reason.MIGRATION_FAILED, error.reason());
        assertTrue(error.getMessage().toLowerCase().contains("checksum"), error.getMessage());
        assertEquals(0, database.count("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'sas_it_modified'"));
    }

    @Test
    void failedMigrationIsDetectedAndNeverRepairedAutomatically() throws Exception {
        DatabaseException first = assertThrows(DatabaseException.class, () -> migrations("classpath:db/it-failing").migrate());
        assertEquals(DatabaseException.Reason.MIGRATION_FAILED, first.reason());
        // MariaDB committed the CREATE TABLE implicitly before the failing statement.
        assertEquals(1, database.count("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'sas_it_partial'"));
        assertEquals(1, database.count("SELECT COUNT(*) FROM sas_schema_history WHERE version = '2' AND success = 0"));

        DatabaseException second = assertThrows(DatabaseException.class, () -> migrations("classpath:db/it-failing").migrate());

        assertEquals(DatabaseException.Reason.MIGRATION_FAILED, second.reason());
        assertTrue(second.getMessage().toLowerCase().contains("failed"), second.getMessage());
        assertEquals(1, database.count("SELECT COUNT(*) FROM sas_schema_history WHERE version = '2' AND success = 0"),
                "the failed entry must stay until an administrator repairs it");
    }

    @Test
    void migrationNewerThanThePluginIsRefused() {
        migrations("classpath:db/it-future").migrate();

        DatabaseException error = assertThrows(DatabaseException.class, () -> officialMigrations().migrate());

        assertEquals(DatabaseException.Reason.MIGRATION_FAILED, error.reason());
    }

    @Test
    void unknownNonEmptySchemaIsNotBaselined() throws Exception {
        database.execute("CREATE TABLE foreign_table (id INT PRIMARY KEY)");

        DatabaseException error = assertThrows(DatabaseException.class, () -> officialMigrations().migrate());

        assertEquals(DatabaseException.Reason.MIGRATION_FAILED, error.reason());
        assertEquals(0, database.count("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'sas_metadata'"));
    }

    @Test
    void cleanIsImpossible() throws Exception {
        officialMigrations().migrate();

        assertThrows(FlywayException.class, () -> officialMigrations().flyway().clean());

        assertEquals(1, database.count("SELECT COUNT(*) FROM sas_metadata"));
    }

    @Test
    void poolIsTheRealHikariPool() {
        assertTrue(provider.dataSource() instanceof HikariDataSource);
    }
}
