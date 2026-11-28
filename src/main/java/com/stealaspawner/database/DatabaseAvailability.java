package com.stealaspawner.database;

import com.stealaspawner.core.lifecycle.Availability;

/**
 * Availability of the database for the services that need persistence, derived from
 * {@link DatabaseState} — the database service remains the only source of truth.
 */
public final class DatabaseAvailability {

    private DatabaseAvailability() {
    }

    public static Availability of(DatabaseState state) {
        return switch (state) {
            case READY -> Availability.AVAILABLE;
            case INITIALIZING -> Availability.degraded("database is starting");
            case DEGRADED -> Availability.degraded("database connection lost; waiting for MariaDB to answer again");
            case DISABLED -> Availability.unavailable("database disabled in database.yml");
            case FAILED -> Availability.unavailable("database startup failed; restart required (see /sas database status)");
            case SHUTTING_DOWN, STOPPED -> Availability.unavailable("database stopped");
        };
    }
}
