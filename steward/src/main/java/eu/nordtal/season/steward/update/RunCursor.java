package eu.nordtal.season.steward.update;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.database.update.RunQuery;
import eu.nordtal.season.database.update.UpdateKind;
import eu.nordtal.season.database.update.UpdateStatus;
import io.javalin.http.BadRequestResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Encodes and validates opaque base64url keyset cursors for {@code GET /api/updates?paginate=keyset}. */
final class RunCursor {

    private static final int VERSION = 1;
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private RunCursor() {}

    /** Decoded cursor state verified against the request's effective parameters. */
    record Decoded(RunQuery.Boundary boundary, @Nullable Instant asOf) {}

    static String encode(
            final RunQuery.Sort sort,
            final boolean ascending,
            final String q,
            final @Nullable UpdateKind kind,
            final @Nullable UpdateStatus status,
            final @Nullable String service,
            final @Nullable Instant asOf,
            final int limit,
            final RunQuery.Boundary boundary) {
        final JsonObject json = new JsonObject();
        json.addProperty("v", VERSION);
        json.addProperty("sort", sort.wireName());
        json.addProperty("dir", ascending ? "asc" : "desc");
        json.addProperty("q", q);
        addNullableString(json, "kind", kind == null ? null : kind.name());
        addNullableString(json, "status", status == null ? null : status.name());
        addNullableString(json, "service", service);
        if (asOf == null) {
            json.add("asOf", JsonNull.INSTANCE);
        } else {
            json.addProperty("asOf", asOf.toEpochMilli());
        }
        json.addProperty("limit", limit);
        json.addProperty("prefix", boundary.prefix());
        json.addProperty("n", boundary.count());
        addNullableString(json, "k", boundary.key());
        json.addProperty("id", boundary.id());
        return ENCODER.encodeToString(json.toString().getBytes(StandardCharsets.UTF_8));
    }

    static Decoded decode(
            final String raw,
            final RunQuery.Sort expectedSort,
            final boolean expectedAscending,
            final String expectedQ,
            final @Nullable UpdateKind expectedKind,
            final @Nullable UpdateStatus expectedStatus,
            final @Nullable String expectedService,
            final int expectedLimit) {
        final JsonObject json = parseObject(raw);
        if (requireInt(json, "v") != VERSION) {
            throw new BadRequestResponse("The runs cursor version is not supported.");
        }
        final String sort = requireString(json, "sort");
        final String dir = requireString(json, "dir");
        final String q = requireString(json, "q");
        final @Nullable String kind = optionalString(json, "kind");
        final @Nullable String status = optionalString(json, "status");
        final @Nullable String service = optionalString(json, "service");
        final int limit = requireInt(json, "limit");
        final String expectedDir = expectedAscending ? "asc" : "desc";
        if (!expectedSort.wireName().equals(sort)
                || !expectedDir.equals(dir)
                || !expectedQ.equals(q)
                || !Objects.equals(expectedKind == null ? null : expectedKind.name(), kind)
                || !Objects.equals(expectedStatus == null ? null : expectedStatus.name(), status)
                || !Objects.equals(expectedService, service)
                || expectedLimit != limit) {
            throw new BadRequestResponse("The runs cursor does not match the current query.");
        }
        final @Nullable Instant asOf = validateAsOf(json, expectedSort);
        final String prefix = requireString(json, "prefix");
        final int count = requireInt(json, "n");
        final long id = requireLong(json, "id");
        if (prefix.isBlank() || count <= 0 || id <= 0) {
            throw new BadRequestResponse("The runs cursor is malformed.");
        }
        final @Nullable String key = validateKey(optionalString(json, "k"), expectedSort, id);
        return new Decoded(new RunQuery.Boundary(prefix, count, key, id), asOf);
    }

    private static JsonObject parseObject(final String raw) {
        try {
            final byte[] decoded = DECODER.decode(raw);
            final JsonObject parsed = Json.decode(new String(decoded, StandardCharsets.UTF_8), JsonObject.class);
            if (parsed == null) {
                throw new BadRequestResponse("The runs cursor is malformed.");
            }
            return parsed;
        } catch (final IllegalArgumentException | JsonParseException malformed) {
            throw new BadRequestResponse("The runs cursor is malformed.");
        }
    }

    private static @Nullable Instant validateAsOf(final JsonObject json, final RunQuery.Sort sort) {
        final @Nullable Long millis = optionalLong(json, "asOf");
        if (sort == RunQuery.Sort.DURATION) {
            if (millis == null) {
                throw new BadRequestResponse("The duration cursor is missing its frozen clock.");
            }
            return Instant.ofEpochMilli(millis);
        }
        if (millis != null) {
            throw new BadRequestResponse("The runs cursor does not match the current sort.");
        }
        return null;
    }

    private static @Nullable String validateKey(final @Nullable String key, final RunQuery.Sort sort, final long id) {
        return switch (sort) {
            case ID -> validateIdKey(key, id);
            case WHEN -> validateInstantKey(key);
            case KIND -> validateEnumKey(key, UpdateKind.class, "kind");
            case STATUS -> validateEnumKey(key, UpdateStatus.class, "status");
            case DURATION -> validateDurationKey(key);
        };
    }

    private static String validateIdKey(final @Nullable String key, final long id) {
        if (key == null) {
            throw new BadRequestResponse("The runs cursor is missing its sort key.");
        }
        final long parsed;
        try {
            parsed = Long.parseLong(key);
        } catch (final NumberFormatException malformed) {
            throw new BadRequestResponse("The runs cursor has a malformed id key.");
        }
        if (parsed != id || !Long.toString(parsed).equals(key)) {
            throw new BadRequestResponse("The runs cursor id key does not match its boundary id.");
        }
        return key;
    }

    private static String validateInstantKey(final @Nullable String key) {
        if (key == null) {
            throw new BadRequestResponse("The runs cursor is missing its sort key.");
        }
        try {
            Instant.parse(key);
        } catch (final DateTimeParseException malformed) {
            throw new BadRequestResponse("The runs cursor has a malformed timestamp key.");
        }
        return key;
    }

    private static <E extends Enum<E>> String validateEnumKey(
            final @Nullable String key, final Class<E> enumType, final String label) {
        if (key == null || key.isBlank()) {
            throw new BadRequestResponse("The runs cursor is missing its sort key.");
        }
        try {
            return Enum.valueOf(enumType, key).name();
        } catch (final IllegalArgumentException malformed) {
            throw new BadRequestResponse("The runs cursor has a malformed " + label + " key.");
        }
    }

    private static @Nullable String validateDurationKey(final @Nullable String key) {
        if (key != null) {
            try {
                final long parsed = Long.parseLong(key);
                if (parsed < 0 || !Long.toString(parsed).equals(key)) {
                    throw new BadRequestResponse("The runs cursor has a malformed duration key.");
                }
            } catch (final NumberFormatException malformed) {
                throw new BadRequestResponse("The runs cursor has a malformed duration key.");
            }
        }
        return key;
    }

    private static void addNullableString(final JsonObject json, final String key, final @Nullable String value) {
        if (value == null) {
            json.add(key, JsonNull.INSTANCE);
        } else {
            json.addProperty(key, value);
        }
    }

    private static String requireString(final JsonObject json, final String key) {
        final JsonElement element = json.get(key);
        if (element == null
                || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isString()) {
            throw new BadRequestResponse("The runs cursor is malformed.");
        }
        return element.getAsString();
    }

    private static @Nullable String optionalString(final JsonObject json, final String key) {
        final JsonElement element = json.get(key);
        if (element == null || element.isJsonNull()) {
            return null;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw new BadRequestResponse("The runs cursor is malformed.");
        }
        return element.getAsString();
    }

    private static int requireInt(final JsonObject json, final String key) {
        final JsonElement element = json.get(key);
        if (element == null
                || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isNumber()) {
            throw new BadRequestResponse("The runs cursor is malformed.");
        }
        try {
            return element.getAsInt();
        } catch (final NumberFormatException malformed) {
            throw new BadRequestResponse("The runs cursor is malformed.");
        }
    }

    private static long requireLong(final JsonObject json, final String key) {
        final JsonElement element = json.get(key);
        if (element == null
                || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isNumber()) {
            throw new BadRequestResponse("The runs cursor is malformed.");
        }
        try {
            return element.getAsLong();
        } catch (final NumberFormatException malformed) {
            throw new BadRequestResponse("The runs cursor is malformed.");
        }
    }

    private static @Nullable Long optionalLong(final JsonObject json, final String key) {
        final JsonElement element = json.get(key);
        if (element == null || element.isJsonNull()) {
            return null;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            throw new BadRequestResponse("The runs cursor is malformed.");
        }
        try {
            return element.getAsLong();
        } catch (final NumberFormatException malformed) {
            throw new BadRequestResponse("The runs cursor is malformed.");
        }
    }
}
