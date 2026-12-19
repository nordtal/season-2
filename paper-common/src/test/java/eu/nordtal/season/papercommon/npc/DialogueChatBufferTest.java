package eu.nordtal.season.papercommon.npc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.papercommon.npc.DialoguePacketGuard.ChatBuffer;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Proves {@link ChatBuffer} enforces its cap while preserving signed chat delivery order on overflow. */
class DialogueChatBufferTest {

    @Test
    void protectedOverflowFlushesOldestEntriesInOrderBeforeBufferedReplay() {
        final ChatBuffer<String> buffer = new ChatBuffer<>(3);
        final List<String> delivered = new ArrayList<>();

        assertTrue(buffer.add("signed-1", true, delivered::add));
        assertTrue(buffer.add("signed-2", true, delivered::add));
        assertTrue(buffer.add("signed-3", true, delivered::add));
        assertEquals(List.of(), delivered, "nothing overflows until limit is exceeded");

        assertTrue(buffer.add("signed-4", true, delivered::add));
        assertTrue(buffer.add("signed-5", true, delivered::add));
        assertEquals(List.of("signed-1", "signed-2"), delivered, "overflow flushes oldest signed messages in order");

        final List<String> replayed = buffer.closeAndDrain(delivered::add);
        assertEquals(List.of("signed-3", "signed-4", "signed-5"), replayed);
        assertEquals(List.of("signed-1", "signed-2", "signed-3", "signed-4", "signed-5"), delivered);
    }

    @Test
    void protectedEntriesEvictUnprotectedEntriesSilentlyBeforeFlushingProtectedEntries() {
        final ChatBuffer<String> buffer = new ChatBuffer<>(3);
        final List<String> overflowed = new ArrayList<>();

        assertTrue(buffer.add("system-1", false, overflowed::add));
        assertTrue(buffer.add("signed-1", true, overflowed::add));
        assertTrue(buffer.add("system-2", false, overflowed::add));
        assertTrue(buffer.add("signed-2", true, overflowed::add));

        assertEquals(List.of(), overflowed, "unprotected entries are evicted without triggering overflow flush");
        assertEquals(List.of("signed-1", "system-2", "signed-2"), buffer.closeAndDrain(ignored -> {}));
    }

    @Test
    void unprotectedEntriesDoNotOverflowLimitWhenEveryEntryIsProtected() {
        final ChatBuffer<String> buffer = new ChatBuffer<>(3);
        final List<String> overflowed = new ArrayList<>();

        assertTrue(buffer.add("signed-1", true, overflowed::add));
        assertTrue(buffer.add("signed-2", true, overflowed::add));
        assertTrue(buffer.add("signed-3", true, overflowed::add));
        assertTrue(buffer.add("system-1", false, overflowed::add));
        assertTrue(buffer.add("system-2", false, overflowed::add));

        assertEquals(List.of(), overflowed);
        assertEquals(List.of("signed-1", "signed-2", "signed-3"), buffer.closeAndDrain(ignored -> {}));
    }

    @Test
    void rejectsNonPositiveLimit() {
        assertThrows(IllegalArgumentException.class, () -> new ChatBuffer<>(0));
        assertThrows(IllegalArgumentException.class, () -> new ChatBuffer<>(-5));
    }
}
