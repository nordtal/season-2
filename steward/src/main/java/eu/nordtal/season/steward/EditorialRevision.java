package eu.nordtal.season.steward;

import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import io.javalin.http.HttpResponseException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import org.jspecify.annotations.Nullable;

/** Reads the observed revision required for an editorial write. */
public final class EditorialRevision {

    private EditorialRevision() {}

    public static String require(final Context context) {
        return require(context.header("If-Match"));
    }

    public static String require(final @Nullable String value) {
        if (value == null || value.isBlank()) {
            throw new HttpResponseException(428, "Reload this item before making changes.");
        }
        return value.strip().replaceAll("^\"|\"$", "");
    }

    public static Instant time(final Context context) {
        try {
            return Instant.parse(require(context));
        } catch (final DateTimeParseException malformed) {
            throw new BadRequestResponse("Invalid editorial revision.");
        }
    }

    public static long number(final Context context) {
        try {
            return Long.parseLong(require(context));
        } catch (final NumberFormatException malformed) {
            throw new BadRequestResponse("Invalid editorial revision.");
        }
    }

    public static HttpResponseException changed() {
        return new HttpResponseException(409, "This item changed. Reload it before making changes.");
    }
}
