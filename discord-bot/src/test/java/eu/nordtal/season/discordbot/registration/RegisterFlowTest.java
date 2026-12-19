package eu.nordtal.season.discordbot.registration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RegisterFlowTest {

    @Test
    void parseMemberIdAcceptsValidUuidAndRejectsMalformedPayloads() {
        final UUID id = UUID.fromString("11111111-2222-3333-4444-555555555555");
        assertEquals(Optional.of(id), RegisterFlow.parseMemberId("hg:accept:" + id, "hg:accept:"));
        assertEquals(Optional.empty(), RegisterFlow.parseMemberId("hg:accept:not-a-uuid", "hg:accept:"));
        assertEquals(Optional.empty(), RegisterFlow.parseMemberId("hg:accept:", "hg:accept:"));
        assertEquals(Optional.empty(), RegisterFlow.parseMemberId("other:" + id, "hg:accept:"));
    }
}
