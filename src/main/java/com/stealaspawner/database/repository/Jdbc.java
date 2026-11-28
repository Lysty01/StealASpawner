package com.stealaspawner.database.repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Minimal helpers for repositories: prepared statements only, resources always closed, results
 * mapped to plain values before the {@link ResultSet} is closed.
 *
 * <p>Every method works on the connection it receives, so a repository method called inside
 * {@code DatabaseService.transactionAsync} automatically takes part in that transaction.</p>
 */
public final class Jdbc {

    private Jdbc() {
    }

    /** Runs a SELECT and maps every row. */
    public static <T> List<T> query(Connection connection, String sql, StatementBinder binder, RowMapper<T> mapper) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            binder.bind(statement);
            try (ResultSet rows = statement.executeQuery()) {
                List<T> values = new ArrayList<>();
                while (rows.next()) {
                    values.add(mapper.map(rows));
                }
                return values;
            }
        }
    }

    /**
     * Runs a SELECT expected to return at most one row.
     *
     * @throws SQLException if more than one row is returned
     */
    public static <T> Optional<T> queryOne(Connection connection, String sql, StatementBinder binder, RowMapper<T> mapper) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            binder.bind(statement);
            statement.setMaxRows(2);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return Optional.empty();
                }
                T value = mapper.map(rows);
                if (rows.next()) {
                    throw new SQLException("Query returned more than one row where at most one was expected");
                }
                return Optional.ofNullable(value);
            }
        }
    }

    /** Runs an INSERT, UPDATE or DELETE and returns the number of affected rows. */
    public static int update(Connection connection, String sql, StatementBinder binder) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            binder.bind(statement);
            return statement.executeUpdate();
        }
    }
}
