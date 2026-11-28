package com.stealaspawner.database.repository;

import java.sql.PreparedStatement;
import java.sql.SQLException;

/** Binds the parameters of a prepared statement. Every value must be bound here, never concatenated into SQL. */
@FunctionalInterface
public interface StatementBinder {

    /** Binder for statements without parameters. */
    StatementBinder NONE = statement -> {
    };

    void bind(PreparedStatement statement) throws SQLException;

    /** Binds {@code values} to the parameters 1..n, in order. */
    static StatementBinder of(Object... values) {
        return statement -> {
            for (int i = 0; i < values.length; i++) {
                statement.setObject(i + 1, values[i]);
            }
        };
    }
}
