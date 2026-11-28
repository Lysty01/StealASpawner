package com.stealaspawner.database.repository;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Optional;

/**
 * Technical key/value repository on {@code sas_metadata} (migration V1). Used to verify persistence
 * and migrations; it holds no gameplay data.
 */
public final class MetadataRepository {

    public static final int MAX_KEY_LENGTH = 64;
    public static final int MAX_VALUE_LENGTH = 255;

    public Optional<String> find(Connection connection, String key) throws SQLException {
        return Jdbc.queryOne(connection, "SELECT meta_value FROM sas_metadata WHERE meta_key = ?",
                StatementBinder.of(checkKey(key)), row -> row.getString(1));
    }

    /** Inserts or replaces a value. */
    public void put(Connection connection, String key, String value) throws SQLException {
        if (value == null || value.length() > MAX_VALUE_LENGTH) {
            throw new IllegalArgumentException("value must be 1 to " + MAX_VALUE_LENGTH + " characters");
        }
        Jdbc.update(connection,
                "INSERT INTO sas_metadata (meta_key, meta_value) VALUES (?, ?) ON DUPLICATE KEY UPDATE meta_value = VALUES(meta_value)",
                StatementBinder.of(checkKey(key), value));
    }

    /** Deletes a value; returns {@code true} if it existed. */
    public boolean delete(Connection connection, String key) throws SQLException {
        return Jdbc.update(connection, "DELETE FROM sas_metadata WHERE meta_key = ?", StatementBinder.of(checkKey(key))) > 0;
    }

    private static String checkKey(String key) {
        if (key == null || key.isEmpty() || key.length() > MAX_KEY_LENGTH) {
            throw new IllegalArgumentException("key must be 1 to " + MAX_KEY_LENGTH + " characters");
        }
        return key;
    }
}
