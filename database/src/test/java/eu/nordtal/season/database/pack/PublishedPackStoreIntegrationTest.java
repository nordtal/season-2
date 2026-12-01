package eu.nordtal.season.database.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.TestDatabase;
import org.jdbi.v3.core.statement.UnableToExecuteStatementException;
import org.junit.jupiter.api.Test;

/** Verifies published_pack storage, deduplication and read-only access for non-owner roles. */
class PublishedPackStoreIntegrationTest {

    private static final String SHA1 = "0123456789abcdef0123456789abcdef01234567";
    private static final String OTHER = "abcdef0123456789abcdef0123456789abcdef01";

    @Test
    void publishesMainAndMapPacksAndSkipsUnchangedWrites() {
        final TestDatabase database = TestDatabase.fresh();
        final PublishedPackStore owner = PublishedPackStore.using(database.dataSource());
        final PublishedPackStore proxy = PublishedPackStore.using(database.dataSourceAs(DatabaseRole.PROXY));

        assertTrue(owner.readAll().isEmpty());
        assertTrue(owner.publish(PublishedPackStore.Kind.MAIN, "https://pack.nordtal.eu/" + SHA1 + ".zip", SHA1));
        assertFalse(owner.publish(PublishedPackStore.Kind.MAIN, "https://pack.nordtal.eu/" + SHA1 + ".zip", SHA1));
        assertTrue(owner.publish(PublishedPackStore.Kind.MAP, "https://pack.nordtal.eu/" + OTHER + ".zip", OTHER));

        final PublishedPackStore.PublishedPack main =
                proxy.read(PublishedPackStore.Kind.MAIN).orElseThrow();
        assertEquals(SHA1, main.sha1());
        assertEquals("https://pack.nordtal.eu/" + SHA1 + ".zip", main.url());
        assertEquals(2, proxy.readAll().size());

        assertThrows(
                UnableToExecuteStatementException.class,
                () -> proxy.publish(PublishedPackStore.Kind.MAIN, "https://evil.example/a.zip", OTHER));
    }
}
