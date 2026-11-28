package com.stealaspawner.database;

import org.flywaydb.core.api.configuration.Configuration;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks the Flyway safety settings without a database (real migrations: integration tests). */
class MigrationManagerTest {

    private static final DataSource NO_DATABASE = (DataSource) Proxy.newProxyInstance(
            MigrationManagerTest.class.getClassLoader(), new Class<?>[]{DataSource.class}, (proxy, method, args) -> {
                throw new UnsupportedOperationException("no database in unit tests");
            });

    private Configuration configuration() {
        return new MigrationManager(NO_DATABASE, getClass().getClassLoader()).flyway().getConfiguration();
    }

    @Test
    void destructiveAndMaskingOperationsAreDisabled() {
        Configuration config = configuration();

        assertTrue(config.isCleanDisabled(), "clean must be disabled");
        assertFalse(config.isBaselineOnMigrate(), "baselineOnMigrate must not hide an unknown schema");
        assertTrue(config.isValidateOnMigrate(), "checksums must be validated");
        assertEquals(0, config.getIgnoreMigrationPatterns().length, "no validation error may be ignored");
        assertFalse(config.isOutOfOrder());
        assertTrue(config.isValidateMigrationNaming());
        assertTrue(config.isFailOnMissingLocations());
        assertFalse(config.isCreateSchemas(), "the schema is created by the administrator, not by the plugin");
    }

    @Test
    void historyTableAndLocationAreThePluginOnes() {
        Configuration config = configuration();

        assertEquals("sas_schema_history", config.getTable());
        assertEquals("classpath:db/migration", config.getLocations()[0].getDescriptor());
    }

    @Test
    void initialMigrationOnlyCreatesTheTechnicalTable() throws Exception {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("db/migration/V1__initial_schema.sql")) {
            assertNotNull(in, "V1 migration must be bundled");
            String sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            long tables = sql.lines().filter(line -> line.trim().toUpperCase().startsWith("CREATE TABLE")).count();
            assertEquals(1, tables);
            assertTrue(sql.contains("CREATE TABLE sas_metadata"));
            assertTrue(sql.contains("ENGINE = InnoDB"));
            assertFalse(sql.toUpperCase().contains("DROP "), "no destructive statement");
        }
    }
}
