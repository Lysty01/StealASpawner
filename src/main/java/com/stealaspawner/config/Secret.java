package com.stealaspawner.config;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Objects;

/**
 * A sensitive value (database password). Its {@link #toString()} never reveals the value, so it can
 * safely appear in records, logs and exception messages by accident.
 */
public final class Secret {

    public static final String MASK = "******";
    public static final Secret EMPTY = new Secret("");

    private final String value;

    private Secret(String value) {
        this.value = Objects.requireNonNull(value, "value");
    }

    public static Secret of(String value) {
        return value == null || value.isEmpty() ? EMPTY : new Secret(value);
    }

    /** The real value. Only pass it directly to the JDBC driver; never log it. */
    public String reveal() {
        return value;
    }

    public boolean isEmpty() {
        return value.isEmpty();
    }

    /** Replaces every occurrence of this secret in {@code text} by {@link #MASK}. */
    public String redact(String text) {
        if (text == null || value.length() < 3) {
            return text;
        }
        return text.replace(value, MASK);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Secret secret && MessageDigest.isEqual(
                value.getBytes(StandardCharsets.UTF_8), secret.value.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public int hashCode() {
        return 0; // never derived from the secret
    }

    @Override
    public String toString() {
        return isEmpty() ? "(empty)" : MASK;
    }
}
