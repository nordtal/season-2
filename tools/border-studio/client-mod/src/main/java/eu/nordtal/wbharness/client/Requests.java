package eu.nordtal.wbharness.client;

import com.google.gson.JsonObject;

/** Reads optional fields of a control request. */
final class Requests {

    private Requests() {}

    static String string(final JsonObject req, final String key, final String fallback) {
        return req.has(key) && !req.get(key).isJsonNull() ? req.get(key).getAsString() : fallback;
    }

    static int integer(final JsonObject req, final String key, final int fallback) {
        return req.has(key) && !req.get(key).isJsonNull() ? req.get(key).getAsInt() : fallback;
    }

    static long number(final JsonObject req, final String key, final long fallback) {
        return req.has(key) ? req.get(key).getAsLong() : fallback;
    }

    static boolean flag(final JsonObject req, final String key) {
        return req.has(key) && req.get(key).getAsBoolean();
    }
}
