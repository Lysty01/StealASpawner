package com.stealaspawner.testutil;

import com.stealaspawner.config.DatabaseConfiguration;
import com.stealaspawner.config.Secret;

/** Ready-made {@link DatabaseConfiguration} values for tests. */
public final class TestDatabaseConfigs {

    public static final String PASSWORD = "S3cret-Test-Password!";

    private TestDatabaseConfigs() {
    }

    public static DatabaseConfiguration enabled() {
        return enabled(4, 16, 1);
    }

    public static DatabaseConfiguration enabled(int threads, int queueCapacity, int shutdownSeconds) {
        return new DatabaseConfiguration(true, "127.0.0.1", 3306, "stealaspawner", "stealaspawner",
                Secret.of(PASSWORD), DatabaseConfiguration.PasswordSource.FILE, "", DatabaseConfiguration.SslMode.DISABLE, "",
                new DatabaseConfiguration.Pool(10, 2, 1000, 500, 600_000, 1_800_000, 10_000),
                new DatabaseConfiguration.Executor(threads, queueCapacity, shutdownSeconds),
                new DatabaseConfiguration.HealthCheck(3600));
    }

    public static DatabaseConfiguration disabled() {
        return new DatabaseConfiguration(false, "127.0.0.1", 3306, "stealaspawner", "stealaspawner",
                Secret.EMPTY, DatabaseConfiguration.PasswordSource.NONE, "SAS_DB_PASSWORD", DatabaseConfiguration.SslMode.VERIFY_FULL, "",
                new DatabaseConfiguration.Pool(10, 2, 5000, 3000, 600_000, 1_800_000, 60_000),
                new DatabaseConfiguration.Executor(4, 1024, 15),
                new DatabaseConfiguration.HealthCheck(30));
    }
}
