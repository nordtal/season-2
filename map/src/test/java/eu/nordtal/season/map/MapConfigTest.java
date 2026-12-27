package eu.nordtal.season.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Verifies default-closed pre-launch gating, loopback binding and strict boolean parsing. */
final class MapConfigTest {

    @Test
    void prelaunchGateDefaultsToTrueAndHostDefaultsToLoopback() {
        final MapConfig config = MapConfig.fromEnv(Map.of());
        assertTrue(config.prelaunchGate());
        assertEquals("127.0.0.1", config.host());
        assertFalse(config.demoControls());
    }

    @Test
    void explicitTrueAndFalseStringsParseCleanly() {
        final MapConfig open = MapConfig.fromEnv(Map.of("MAP_PRELAUNCH_GATE", " false ", "MAP_DEMO_CONTROLS", "true"));
        assertFalse(open.prelaunchGate());
        assertTrue(open.demoControls());

        final MapConfig closed = MapConfig.fromEnv(Map.of("MAP_PRELAUNCH_GATE", "true"));
        assertTrue(closed.prelaunchGate());
    }

    @Test
    void invalidBooleanValuesRefuseToStart() {
        for (final String bad : new String[] {"1", "0", "yes", "no", "TRUE", "FALSE", "off"}) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> MapConfig.fromEnv(Map.of("MAP_PRELAUNCH_GATE", bad)),
                    "expected rejection for MAP_PRELAUNCH_GATE=" + bad);
            assertThrows(
                    IllegalArgumentException.class,
                    () -> MapConfig.fromEnv(Map.of("MAP_DEMO_CONTROLS", bad)),
                    "expected rejection for MAP_DEMO_CONTROLS=" + bad);
        }
    }
}
