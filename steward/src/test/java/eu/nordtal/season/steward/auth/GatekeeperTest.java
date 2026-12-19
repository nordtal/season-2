package eu.nordtal.season.steward.auth;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Verifies constant-time CSRF token matching in {@link Gatekeeper}. */
class GatekeeperTest {

    @Test
    void matchesIdenticalTokensAndRefusesDifferences() {
        assertTrue(Gatekeeper.matches("token-abc-123", "token-abc-123"));
        assertFalse(Gatekeeper.matches("token-abc-124", "token-abc-123"));
        assertFalse(Gatekeeper.matches("token-abc", "token-abc-123"));
        assertFalse(Gatekeeper.matches("", "token-abc-123"));
    }
}
