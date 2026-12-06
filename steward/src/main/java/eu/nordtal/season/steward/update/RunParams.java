package eu.nordtal.season.steward.update;

import eu.nordtal.season.database.update.RunQuery;
import eu.nordtal.season.database.update.UpdateKind;
import eu.nordtal.season.database.update.UpdateStatus;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Parses query parameters for {@link Updates#list(Context)}. */
final class RunParams {

    private RunParams() {}

    static boolean hasKeysetParams(final Context ctx) {
        return blankToNull(ctx.queryParam("after")) != null
                || blankToNull(ctx.queryParam("sort")) != null
                || blankToNull(ctx.queryParam("dir")) != null
                || blankToNull(ctx.queryParam("q")) != null
                || blankToNull(ctx.queryParam("status")) != null
                || blankToNull(ctx.queryParam("service")) != null;
    }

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

    static Set<UpdateKind> parseKinds(final List<String> raw) {
        final Set<UpdateKind> parsed = EnumSet.noneOf(UpdateKind.class);
        for (final String param : raw) {
            for (final String token : param.split(",", -1)) {
                final String trimmed = token.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                try {
                    parsed.add(UpdateKind.valueOf(trimmed.toUpperCase(Locale.ROOT)));
                } catch (final IllegalArgumentException unknown) {
                    throw new BadRequestResponse(trimmed + " is not a kind of run");
                }
            }
        }
        return parsed;
    }

    static @Nullable Long parseBefore(final @Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            final long value = Long.parseLong(raw.trim());
            if (value <= 0) {
                throw new BadRequestResponse("before must be a positive run id");
            }
            return value;
        } catch (final NumberFormatException malformed) {
            throw new BadRequestResponse(raw + " is not a run id");
        }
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
            throw new BadRequestResponse(name + " accepts a single value in keyset mode.");
        }
        return values.getFirst();
    }
}
