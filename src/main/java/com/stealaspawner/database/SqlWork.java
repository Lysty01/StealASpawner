package com.stealaspawner.database;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * Work executed with a JDBC connection provided by the database service.
 *
 * <p>The connection belongs to the service: do not close it, do not keep it after the method
 * returns, and do not return a {@link java.sql.ResultSet} or any object bound to it. Map results to
 * plain values inside the method. Never call the Bukkit API from here: this runs on a database thread.</p>
 */
@FunctionalInterface
public interface SqlWork<T> {
    T execute(Connection connection) throws SQLException;
}
