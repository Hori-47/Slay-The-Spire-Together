package io.spirecoop.core;

/** A rejected protocol operation. Callers must not silently skip rejected actions. */
public final class ProtocolException extends IllegalStateException {
    private static final long serialVersionUID = 1L;

    public ProtocolException(String message) {
        super(message);
    }

    public ProtocolException(String message, Throwable cause) {
        super(message, cause);
    }
}
