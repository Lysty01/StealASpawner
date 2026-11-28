package com.stealaspawner.database;

import com.stealaspawner.core.execution.ScopeClosedException;
import com.stealaspawner.core.result.OperationResult;
import com.stealaspawner.core.result.OperationStatus;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletionException;

import static com.stealaspawner.database.OperationFailures.Mode.AUTO_COMMIT_WRITE;
import static com.stealaspawner.database.OperationFailures.Mode.READ;
import static com.stealaspawner.database.OperationFailures.Mode.TRANSACTION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OperationFailuresTest {

    private static OperationStatus status(DatabaseException.Reason reason, OperationFailures.Mode mode) {
        return OperationFailures.from(new CompletionException(new DatabaseException(reason, "x")), mode).status();
    }

    @Test
    void refusalsBeforeExecutionAreUnavailableOrBusyInEveryMode() {
        for (OperationFailures.Mode mode : OperationFailures.Mode.values()) {
            assertEquals(OperationStatus.SERVICE_UNAVAILABLE, status(DatabaseException.Reason.DISABLED, mode));
            assertEquals(OperationStatus.SERVICE_UNAVAILABLE, status(DatabaseException.Reason.UNAVAILABLE, mode));
            assertEquals(OperationStatus.SERVICE_UNAVAILABLE, status(DatabaseException.Reason.SHUTTING_DOWN, mode));
            assertEquals(OperationStatus.BUSY, status(DatabaseException.Reason.OVERLOADED, mode));
        }
    }

    @Test
    void uncertainCommitIsAlwaysOutcomeUnknown() {
        for (OperationFailures.Mode mode : OperationFailures.Mode.values()) {
            assertEquals(OperationStatus.OUTCOME_UNKNOWN, status(DatabaseException.Reason.COMMIT_UNCERTAIN, mode));
        }
        assertTrue(OperationStatus.OUTCOME_UNKNOWN.mayHaveBeenApplied());
    }

    @Test
    void connectionLossIsUncertainOnlyForAutoCommitWrites() {
        assertEquals(OperationStatus.SERVICE_UNAVAILABLE, status(DatabaseException.Reason.CONNECTION_FAILED, READ));
        assertEquals(OperationStatus.SERVICE_UNAVAILABLE, status(DatabaseException.Reason.CONNECTION_FAILED, TRANSACTION),
                "an uncommitted transaction is rolled back by InnoDB when the connection drops");
        assertEquals(OperationStatus.OUTCOME_UNKNOWN, status(DatabaseException.Reason.CONNECTION_FAILED, AUTO_COMMIT_WRITE));
    }

    @Test
    void queryErrorInsideATransactionIsAnInternalErrorNotAPartialWrite() {
        assertEquals(OperationStatus.INTERNAL_ERROR, status(DatabaseException.Reason.QUERY_FAILED, TRANSACTION));
        assertEquals(OperationStatus.OUTCOME_UNKNOWN, status(DatabaseException.Reason.QUERY_FAILED, AUTO_COMMIT_WRITE));
    }

    @Test
    void undeliveredResultOfAWriteIsUncertain() {
        ScopeClosedException closed = new ScopeClosedException("stopping");

        assertEquals(OperationStatus.SERVICE_UNAVAILABLE, OperationFailures.from(closed, READ).status());
        assertEquals(OperationStatus.OUTCOME_UNKNOWN, OperationFailures.from(closed, TRANSACTION).status());
    }

    @Test
    void failureKeepsItsCauseAndNeverLooksLikeASuccess() {
        DatabaseException cause = new DatabaseException(DatabaseException.Reason.OVERLOADED, "queue full");

        OperationResult<Integer> result = OperationFailures.from(cause, READ);

        assertFalse(result.isSuccess());
        assertTrue(result.successValue().isEmpty());
        OperationResult.Failure<Integer> failure = assertInstanceOf(OperationResult.Failure.class, result);
        assertEquals(cause, failure.cause());
        assertEquals(OperationStatus.Kind.EXPECTED, failure.status().kind());
    }

    @Test
    void unexpectedExceptionIsTechnical() {
        OperationResult<Object> result = OperationFailures.from(new IllegalStateException("bug"), READ);

        assertEquals(OperationStatus.INTERNAL_ERROR, result.status());
        assertEquals(OperationStatus.Kind.TECHNICAL, result.status().kind());
    }

    @Test
    void successAndFailureConventions() {
        OperationResult<String> success = OperationResult.success("ok");

        assertTrue(success.isSuccess());
        assertEquals("ok", success.successValue().orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> OperationResult.failure(OperationStatus.SUCCESS, "contradiction"));
    }

    @Test
    void everyDatabaseReasonHasACategory() {
        for (DatabaseException.Reason reason : DatabaseException.Reason.values()) {
            for (OperationFailures.Mode mode : OperationFailures.Mode.values()) {
                assertFalse(OperationFailures.statusOf(reason, mode) == OperationStatus.SUCCESS);
            }
        }
    }
}
