package com.stealaspawner.database;

import com.stealaspawner.testutil.CapturingLog;
import com.stealaspawner.testutil.FakeConnectionProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TransactionManagerTest {

    private FakeConnectionProvider connections;
    private TransactionManager transactions;

    @BeforeEach
    void setUp() {
        connections = new FakeConnectionProvider();
        transactions = new TransactionManager(connections, () -> false, new CapturingLog().log());
    }

    @Test
    void successfulTransactionIsCommittedOnOneConnectionAndReturned() {
        String result = transactions.inTransaction(connection -> {
            assertFalse(connection.getAutoCommit(), "auto-commit must be disabled inside a transaction");
            return "done";
        });

        assertEquals("done", result);
        assertEquals(1, connections.borrowed.get());
        assertEquals(1, connections.commits.get());
        assertEquals(0, connections.rollbacks.get());
        assertEquals(0, connections.open.get(), "the connection must be returned to the pool");
    }

    @Test
    void sqlErrorRollsBackAndKeepsTheOriginalException() {
        SQLException original = new SQLException("Duplicate entry", "23000");

        DatabaseException error = assertThrows(DatabaseException.class, () -> transactions.inTransaction(connection -> {
            throw original;
        }));

        assertEquals(DatabaseException.Reason.QUERY_FAILED, error.reason());
        assertSame(original, error.getCause());
        assertEquals(0, connections.commits.get());
        assertEquals(1, connections.rollbacks.get());
        assertEquals(0, connections.open.get());
    }

    @Test
    void runtimeErrorIsRethrownUnchangedAfterRollback() {
        IllegalStateException original = new IllegalStateException("business rule violated");

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> transactions.inTransaction(connection -> {
            throw original;
        }));

        assertSame(original, error);
        assertEquals(1, connections.rollbacks.get());
        assertEquals(0, connections.open.get());
    }

    @Test
    void rollbackFailureIsAttachedWithoutHidingTheOriginalError() {
        connections.failOnRollback = true;
        SQLException original = new SQLException("deadlock", "40001");

        DatabaseException error = assertThrows(DatabaseException.class, () -> transactions.inTransaction(connection -> {
            throw original;
        }));

        assertSame(original, error.getCause());
        assertEquals(1, original.getSuppressed().length);
        assertEquals("rollback failed", original.getSuppressed()[0].getMessage());
        assertEquals(0, connections.open.get());
    }

    @Test
    void failedCommitIsReportedAsUncertainAndNeverRetried() {
        connections.failOnCommit = true;
        AtomicInteger executions = new AtomicInteger();

        DatabaseException error = assertThrows(DatabaseException.class,
                () -> transactions.inTransaction(connection -> executions.incrementAndGet()));

        assertEquals(DatabaseException.Reason.COMMIT_UNCERTAIN, error.reason());
        assertEquals(1, executions.get(), "the work must run exactly once");
        assertInstanceOf(SQLException.class, error.getCause());
        assertEquals(0, connections.open.get());
    }

    @Test
    void connectionThatCannotBeResetIsEvicted() {
        connections.failOnResetAutoCommit = true;

        transactions.inTransaction(connection -> 1);

        assertEquals(1, connections.evicted.get());
        assertEquals(0, connections.open.get());
    }

    @Test
    void nestedTransactionsAreRefused() {
        DatabaseException error = assertThrows(DatabaseException.class,
                () -> transactions.inTransaction(outer -> transactions.inTransaction(inner -> 1)));

        assertEquals(DatabaseException.Reason.NESTED_TRANSACTION, error.reason());
        assertEquals(1, connections.rollbacks.get(), "the outer transaction is rolled back");
        assertEquals(0, connections.open.get());
        assertEquals(Integer.valueOf(42), transactions.inTransaction(connection -> 42), "the thread can start a new transaction afterwards");
    }

    @Test
    void blockingCallsAreRefusedOnTheMainThread() {
        TransactionManager onMain = new TransactionManager(connections, () -> true, new CapturingLog().log());

        assertEquals(DatabaseException.Reason.MAIN_THREAD,
                assertThrows(DatabaseException.class, () -> onMain.inTransaction(connection -> 1)).reason());
        assertEquals(DatabaseException.Reason.MAIN_THREAD,
                assertThrows(DatabaseException.class, () -> onMain.withConnection(connection -> 1)).reason());
        assertEquals(0, connections.borrowed.get());
    }

    @Test
    void unavailableConnectionIsAConnectionFailure() {
        connections.failOnGetConnection = true;

        DatabaseException error = assertThrows(DatabaseException.class, () -> transactions.inTransaction(connection -> 1));

        assertEquals(DatabaseException.Reason.CONNECTION_FAILED, error.reason());
        assertTrue(TransactionManager.isConnectionFailure(error));
    }

    @Test
    void withConnectionReturnsTheConnection() {
        assertEquals("ok", transactions.withConnection(connection -> "ok"));
        assertEquals(0, connections.open.get());
        assertEquals(0, connections.commits.get(), "auto-commit mode: no explicit commit");
    }

    @Test
    void concurrentTransactionsEachUseTheirOwnConnectionAndReleaseIt() throws Exception {
        ExecutorService threads = Executors.newFixedThreadPool(8);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 200; i++) {
                int value = i;
                results.add(threads.submit(() -> transactions.inTransaction(connection -> value)));
            }
            int sum = 0;
            for (Future<Integer> result : results) {
                sum += result.get(10, TimeUnit.SECONDS);
            }
            assertEquals(199 * 200 / 2, sum);
        } finally {
            threads.shutdownNow();
        }
        assertEquals(200, connections.commits.get());
        assertEquals(0, connections.open.get());
    }

    @Test
    void connectionFailuresAreClassifiedBySqlState() {
        assertTrue(TransactionManager.isConnectionFailure(new SQLException("link failure", "08S01")));
        assertFalse(TransactionManager.isConnectionFailure(new SQLException("syntax error", "42000")));
        assertEquals(DatabaseException.Reason.CONNECTION_FAILED,
                TransactionManager.translate(new SQLException("lost", "08003"), "ctx").reason());
    }
}
