package eu.nordtal.season.stewardagent.backup;

import java.io.IOException;
import java.util.Objects;

/** Thrown when backup storage cannot be scanned completely and honestly. */
public final class BackupStorageUnavailableException extends IOException {

    private static final long serialVersionUID = 1L;

    private final String reason;

    public BackupStorageUnavailableException(final String message) {
        super(Objects.requireNonNull(message, "message"));
        this.reason = message;
    }

    public BackupStorageUnavailableException(final String message, final Throwable cause) {
        super(Objects.requireNonNull(message, "message"), cause);
        this.reason = message;
    }

    /** Returns the non-null refusal message for API responses. */
    public String reason() {
        return reason;
    }
}
