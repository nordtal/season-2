package eu.nordtal.season.steward.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import eu.nordtal.season.database.update.RunQuery;
import eu.nordtal.season.database.update.UpdateKind;
import eu.nordtal.season.database.update.UpdateStatus;
import io.javalin.http.BadRequestResponse;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Verifies opaque keyset cursor encoding and 400 validation for malformed sort keys. */
class RunCursorTest {

    @Test
    void acceptsValidIdKindAndStatusKeys() {
        final String validId = cursor(RunQuery.Sort.ID, false, "42", 42L);
        final RunCursor.Decoded decodedId =
                RunCursor.decode(validId, RunQuery.Sort.ID, false, "", null, null, null, 20);
        assertEquals("42", decodedId.boundary().key());
        assertEquals(42L, decodedId.boundary().id());

        final String validKind = cursor(RunQuery.Sort.KIND, true, UpdateKind.UPDATE.name(), 42L);
        assertEquals(
                "UPDATE",
                RunCursor.decode(validKind, RunQuery.Sort.KIND, true, "", null, null, null, 20)
                        .boundary()
                        .key());

        final String validStatus = cursor(RunQuery.Sort.STATUS, true, UpdateStatus.PENDING.name(), 42L);
        assertEquals(
                "PENDING",
                RunCursor.decode(validStatus, RunQuery.Sort.STATUS, true, "", null, null, null, 20)
                        .boundary()
                        .key());
    }

    @Test
    void rejectsMalformedIdKindAndStatusKeysWithBadRequest() {
        for (final String badIdKey : new String[] {null, "abc", "99", "042"}) {
            final String encoded = cursor(RunQuery.Sort.ID, false, badIdKey, 42L);
            assertThrows(
                    BadRequestResponse.class,
                    () -> RunCursor.decode(encoded, RunQuery.Sort.ID, false, "", null, null, null, 20),
                    "expected 400 for ID key: " + badIdKey);
        }

        for (final String badKindKey : new String[] {null, "", "NOT_A_KIND", "update"}) {
            final String encoded = cursor(RunQuery.Sort.KIND, true, badKindKey, 42L);
            assertThrows(
                    BadRequestResponse.class,
                    () -> RunCursor.decode(encoded, RunQuery.Sort.KIND, true, "", null, null, null, 20),
                    "expected 400 for KIND key: " + badKindKey);
        }

        for (final String badStatusKey : new String[] {null, "", "NOT_A_STATUS", "done"}) {
            final String encoded = cursor(RunQuery.Sort.STATUS, true, badStatusKey, 42L);
            assertThrows(
                    BadRequestResponse.class,
                    () -> RunCursor.decode(encoded, RunQuery.Sort.STATUS, true, "", null, null, null, 20),
                    "expected 400 for STATUS key: " + badStatusKey);
        }

        final java.time.Instant asOf = java.time.Instant.parse("2026-12-06T10:00:00Z");
        for (final String badDurationKey : new String[] {"-5", "05", "abc"}) {
            final String encoded = RunCursor.encode(
                    RunQuery.Sort.DURATION,
                    false,
                    "",
                    null,
                    null,
                    null,
                    asOf,
                    20,
                    new RunQuery.Boundary("abc", 2, badDurationKey, 42L));
            assertThrows(
                    BadRequestResponse.class,
                    () -> RunCursor.decode(encoded, RunQuery.Sort.DURATION, false, "", null, null, null, 20),
                    "expected 400 for DURATION key: " + badDurationKey);
        }
    }

    private static String cursor(
            final RunQuery.Sort sort, final boolean ascending, final @Nullable String key, final long id) {
        return RunCursor.encode(
                sort, ascending, "", null, null, null, null, 20, new RunQuery.Boundary("abc", 2, key, id));
    }
}
