package eu.nordtal.season.steward.update;

import eu.nordtal.season.database.update.RunQuery;
import eu.nordtal.season.database.update.UpdateKind;
import eu.nordtal.season.database.update.UpdateStatus;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Parses query parameters for {@link Updates#list(Context)}. */
final class RunParams {

    private RunParams() {}

    static @Nullable String blankToNull(final @Nullable String value) {
        if (value == null) {
            return null;
        }
        final String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    static @Nullable UpdateKind parseSingleKind(final List<String> raw) {
        final @Nullable String value = singleValue(raw, "kind");
        if (value == null) {
            return null;
        }
        try {
            return UpdateKind.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (final IllegalArgumentException unknown) {
            throw new BadRequestResponse(value + " is not a kind of run.");
        }
    }

    static @Nullable UpdateStatus parseSingleStatus(final List<String> raw) {
        final @Nullable String value = singleValue(raw, "status");
        if (value == null) {
            return null;
        }
        try {
            return UpdateStatus.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (final IllegalArgumentException unknown) {
            throw new BadRequestResponse(value + " is not a run status.");
        }
    }

    static @Nullable String parseSingleService(final List<String> raw) {
        return singleValue(raw, "service");
    }

    static RunQuery.Sort parseSort(final @Nullable String raw) {
        final @Nullable String value = blankToNull(raw);
        if (value == null) {
            return RunQuery.Sort.WHEN;
        }
        return RunQuery.Sort.fromWire(value)
                .orElseThrow(() -> new BadRequestResponse(value + " is not a valid runs sort key."));
    }

    static boolean parseDirection(final @Nullable String raw) {
        final @Nullable String value = blankToNull(raw);
        if (value == null || "desc".equalsIgnoreCase(value)) {
            return false;
        }
        if ("asc".equalsIgnoreCase(value)) {
            return true;
        }
        throw new BadRequestResponse(value + " is not a valid sort direction.");
    }

    private static @Nullable String singleValue(final List<String> raw, final String name) {
        final List<String> values = raw.stream()
                .map(RunParams::blankToNull)
                .filter(Objects::nonNull)
                .toList();
        if (values.isEmpty()) {
            return null;
        }
        if (values.size() > 1 || values.getFirst().contains(",")) {
            throw new BadRequestResponse(name + " accepts a single value.");
        }
        return values.getFirst();
    }
}
