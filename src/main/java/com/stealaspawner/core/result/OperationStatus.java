package com.stealaspawner.core.result;

/**
 * Common categories of the outcome of a business operation.
 *
 * <p>Future modules may return their own, more specific result types; when they report a failure
 * category, they use these values so that commands and logs treat them consistently.</p>
 */
public enum OperationStatus {
    /** The operation was applied (for a write: committed). */
    SUCCESS(Kind.SUCCESS),
    /** Rejected by validation; nothing was executed. */
    INVALID_INPUT(Kind.EXPECTED),
    /** The target does not exist; nothing was changed. */
    NOT_FOUND(Kind.EXPECTED),
    /** The actor is not allowed; nothing was executed. */
    PERMISSION_DENIED(Kind.EXPECTED),
    /** A business rule or a concurrent change prevented the operation; nothing was changed. */
    CONFLICT(Kind.EXPECTED),
    /** A required service (for example the database) is not available; nothing was executed. */
    SERVICE_UNAVAILABLE(Kind.EXPECTED),
    /** Resources are saturated (for example the SQL queue is full); nothing was executed. */
    BUSY(Kind.EXPECTED),
    /** Unexpected technical error; nothing was applied (the operation was rolled back or never ran). */
    INTERNAL_ERROR(Kind.TECHNICAL),
    /**
     * The operation may or may not have been applied (for example the commit result is unknown). It
     * must never be retried automatically; it requires a reconciliation using its operation id.
     */
    OUTCOME_UNKNOWN(Kind.TECHNICAL);

    /** How a status is reported. */
    public enum Kind {
        SUCCESS,
        /** Expected outcome: shown to the user, logged without stack trace. */
        EXPECTED,
        /** Technical problem: logged with details (without secrets). */
        TECHNICAL
    }

    private final Kind kind;

    OperationStatus(Kind kind) {
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }

    /** Whether the data may have been changed although the operation did not report a success. */
    public boolean mayHaveBeenApplied() {
        return this == OUTCOME_UNKNOWN;
    }
}
