package com.stealaspawner.core.execution;

/**
 * The {@link TaskScope} of the plugin instance was closed: the result of the operation is not
 * delivered. This says nothing about the operation itself — a database operation may still complete
 * (or have completed) on the server.
 */
public final class ScopeClosedException extends IllegalStateException {

    public ScopeClosedException(String message) {
        super(message);
    }
}
