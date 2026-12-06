package eu.nordtal.season.smp.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.junit.jupiter.api.Test;

class WorldsTest {
    @Test
    void onlyAnActiveCustomBorderSetsTheMapLimit() {
        final List<String> changes = new ArrayList<>();
        final WorldBorder border = (WorldBorder) Proxy.newProxyInstance(
                WorldBorder.class.getClassLoader(), new Class<?>[] {WorldBorder.class}, (proxy, method, args) -> {
                    changes.add(method.getName() + List.of(args));
                    return null;
                });
        assertFalse(Worlds.applyOuterLimit(border, false));
        assertTrue(changes.isEmpty());
        assertTrue(Worlds.applyOuterLimit(border, true));
        assertEquals(List.of("setCenter[5120.0, 5120.0]", "setSize[10240.0]"), changes);
    }

    @Test
    void namesACoreWorldOfAnotherEnvironmentOrNone() {
        assertTrue(Worlds.mismatch("nordtal_nether", World.Environment.NETHER, World.Environment.NETHER)
                .isEmpty());
        assertEquals(
                "world=nordtal_nether expected=NETHER actual=NORMAL",
                Worlds.mismatch("nordtal_nether", World.Environment.NETHER, World.Environment.NORMAL)
                        .orElseThrow());
        assertEquals(
                "world=nordtal_the_end expected=THE_END actual=missing",
                Worlds.mismatch("nordtal_the_end", World.Environment.THE_END, null)
                        .orElseThrow());
    }
}
