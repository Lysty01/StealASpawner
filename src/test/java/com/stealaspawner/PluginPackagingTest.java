package com.stealaspawner;

import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.net.URL;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The runtime libraries are not shaded: Paper downloads the coordinates listed in plugin.yml. This
 * test checks that plugin.yml lists exactly the libraries, at exactly the versions, that the tests use.
 */
class PluginPackagingTest {

    private static PluginDescriptionFile descriptor() throws Exception {
        try (InputStream in = PluginPackagingTest.class.getClassLoader().getResourceAsStream("plugin.yml")) {
            assertNotNull(in);
            return new PluginDescriptionFile(in);
        }
    }

    /** Version of the jar that provides {@code classFile} on the test classpath. */
    private static String versionOf(String classFile, String artifact) {
        URL url = PluginPackagingTest.class.getClassLoader().getResource(classFile);
        assertNotNull(url, classFile);
        Matcher matcher = Pattern.compile(Pattern.quote(artifact) + "-([0-9][^/!]*)\\.jar").matcher(url.toString());
        assertTrue(matcher.find(), url::toString);
        return matcher.group(1);
    }

    @Test
    void pluginYmlListsTheTestedLibraryVersions() throws Exception {
        List<String> libraries = descriptor().getLibraries();

        assertEquals(List.of(
                "com.zaxxer:HikariCP:" + versionOf("com/zaxxer/hikari/HikariDataSource.class", "HikariCP"),
                "org.mariadb.jdbc:mariadb-java-client:" + versionOf("org/mariadb/jdbc/MariaDbDataSource.class", "mariadb-java-client"),
                "org.flywaydb:flyway-core:" + versionOf("org/flywaydb/core/Flyway.class", "flyway-core"),
                "org.flywaydb:flyway-mysql:" + versionOf("org/flywaydb/database/mysql/mariadb/MariaDBDatabaseType.class", "flyway-mysql")),
                libraries);
    }

    @Test
    void flywayMariaDbSupportIsDiscoverableThroughServiceLoader() throws Exception {
        boolean found = false;
        var resources = getClass().getClassLoader().getResources("META-INF/services/org.flywaydb.core.extensibility.Plugin");
        while (resources.hasMoreElements()) {
            try (InputStream in = resources.nextElement().openStream()) {
                if (new String(in.readAllBytes()).contains("org.flywaydb.database.mysql.mariadb.MariaDBDatabaseType")) {
                    found = true;
                }
            }
        }
        assertTrue(found, "flyway-mysql must register MariaDBDatabaseType");
    }

    @Test
    void migrationsAreBundledInThePluginResources() {
        assertNotNull(getClass().getClassLoader().getResource("db/migration/V1__initial_schema.sql"));
        assertNotNull(getClass().getClassLoader().getResource("database.yml"));
    }
}
