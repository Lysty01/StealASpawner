package com.stealaspawner.core.result;

import java.util.Objects;
import java.util.Optional;

/**
 * Result of a business operation: a value, or a failure with an {@link OperationStatus}. Never
 * {@code null}, and a failure is never hidden behind a default value.
 *
 * <p>This is a convention, not an obligation: a module may define a more specific sealed result type
 * when its callers need more detail.</p>
 */
public sealed interface OperationResult<T> {

    OperationStatus status();

    /**
     * @param value result value (may be a {@code Void} placeholder for operations without value)
     */
    record Success<T>(T value) implements OperationResult<T> {
        @Override
        public OperationStatus status() {
            return OperationStatus.SUCCESS;
        }
    }

    /**
     * @param status failure category (never {@link OperationStatus#SUCCESS})
     * @param reason short explanation for logs; never contains secrets
     * @param cause  technical cause, if any (logged, never shown to players)
     */
    record Failure<T>(OperationStatus status, String reason, Throwable cause) implements OperationResult<T> {
        public Failure {
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(reason, "reason");
            if (status == OperationStatus.SUCCESS) {
                throw new IllegalArgumentException("A failure cannot have the SUCCESS status");
            }
        }
    }

    static <T> OperationResult<T> success(T value) {
        return new Success<>(value);
    }

    static <T> OperationResult<T> failure(OperationStatus status, String reason) {
        return new Failure<>(status, reason, null);
    }

    static <T> OperationResult<T> failure(OperationStatus status, String reason, Throwable cause) {
        return new Failure<>(status, reason, cause);
    }

    default boolean isSuccess() {
        return this instanceof Success<T>;
    }

    /** The value of a success, empty for a failure. */
    default Optional<T> successValue() {
        return this instanceof Success<T> success ? Optional.ofNullable(success.value()) : Optional.empty();
    }
}
