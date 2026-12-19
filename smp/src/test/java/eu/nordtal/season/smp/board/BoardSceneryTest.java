package eu.nordtal.season.smp.board;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class BoardSceneryTest {

    @Test
    void signDisplaySetsExplicitSheetBrightnessForNightReadability() {
        final AtomicReference<Display.@Nullable Brightness> brightness = new AtomicReference<>();
        final ItemDisplay display = fakeItemDisplay(brightness);

        BoardScenery.configureSign(display);

        assertEquals(BoardScenery.SHEET_BRIGHTNESS, brightness.get());
        assertEquals(BoardScenery.SHEET_LIGHT_LEVEL, BoardScenery.SHEET_BRIGHTNESS.getBlockLight());
        assertEquals(BoardScenery.SKY_LIGHT_LEVEL, BoardScenery.SHEET_BRIGHTNESS.getSkyLight());
    }

    @Test
    void lanternDisplaySetsFullLanternBrightness() {
        final AtomicReference<Display.@Nullable Brightness> brightness = new AtomicReference<>();
        final BlockDisplay display = fakeBlockDisplay(brightness);
        final BlockData lantern = fakeBlockData("minecraft:lantern[hanging=true]");

        BoardScenery.configureLantern(display, lantern, new Vector3f(-0.5f, 0f, -0.5f), new Quaternionf());

        assertEquals(BoardScenery.LANTERN_BRIGHTNESS, brightness.get());
    }

    @Test
    void placeLightWritesAirAndUpgradesPreviousSheetLightWithoutPhysics() {
        final BlockData sheetLight = fakeBlockData("minecraft:light[level=13]");
        final BlockData previousLight = fakeBlockData("minecraft:light[level=15]");

        final FakeBlock air = new FakeBlock(Material.AIR, fakeBlockData("minecraft:air"), (byte) 0);
        assertTrue(BoardScenery.placeLight(air.block, sheetLight, BoardScenery.SHEET_LIGHT_LEVEL, previousLight));
        assertEquals(List.of("setBlockData:minecraft:light[level=13]:false"), air.calls);

        final FakeBlock previous = new FakeBlock(Material.LIGHT, previousLight, (byte) 15);
        assertTrue(BoardScenery.placeLight(previous.block, sheetLight, BoardScenery.SHEET_LIGHT_LEVEL, previousLight));
        assertEquals(List.of("setBlockData:minecraft:light[level=13]:false"), previous.calls);
    }

    @Test
    void placeLightRefreshesStaleMatchingLightAndPreservesBuilderBlocks() {
        final BlockData lanternLight = fakeBlockData("minecraft:light[level=15]");
        final BlockData builderLight = fakeBlockData("minecraft:light[level=9]");

        final FakeBlock staleZero = new FakeBlock(Material.LIGHT, lanternLight, (byte) 0);
        assertTrue(BoardScenery.placeLight(staleZero.block, lanternLight, BoardScenery.LANTERN_LIGHT_LEVEL, null));
        assertEquals(
                List.of("setType:AIR:false", "setBlockData:minecraft:light[level=15]:false"),
                staleZero.calls,
                "stale zero-light block cycles through air to recalculate chunk light");

        final FakeBlock stalePartial = new FakeBlock(Material.LIGHT, lanternLight, (byte) 6);
        assertTrue(BoardScenery.placeLight(stalePartial.block, lanternLight, BoardScenery.LANTERN_LIGHT_LEVEL, null));
        assertEquals(
                List.of("setType:AIR:false", "setBlockData:minecraft:light[level=15]:false"),
                stalePartial.calls,
                "under-lit matching light block also cycles through air");

        final FakeBlock lit = new FakeBlock(Material.LIGHT, lanternLight, (byte) 15);
        assertTrue(BoardScenery.placeLight(lit.block, lanternLight, BoardScenery.LANTERN_LIGHT_LEVEL, null));
        assertTrue(lit.calls.isEmpty(), "active matching light block is adopted without rewriting");

        final FakeBlock solid = new FakeBlock(Material.STONE, fakeBlockData("minecraft:stone"), (byte) 0);
        assertFalse(BoardScenery.placeLight(solid.block, lanternLight, BoardScenery.LANTERN_LIGHT_LEVEL, null));
        assertTrue(solid.calls.isEmpty());

        final FakeBlock customLight = new FakeBlock(Material.LIGHT, builderLight, (byte) 9);
        assertFalse(BoardScenery.placeLight(customLight.block, lanternLight, BoardScenery.LANTERN_LIGHT_LEVEL, null));
        assertTrue(customLight.calls.isEmpty());
    }

    @Test
    void clearLightRemovesOnlyLightBlocksWithoutPhysics() {
        final FakeBlock light = new FakeBlock(Material.LIGHT, fakeBlockData("minecraft:light[level=15]"), (byte) 15);
        BoardScenery.clearLight(light.block);
        assertEquals(List.of("setType:AIR:false"), light.calls);

        final FakeBlock solid = new FakeBlock(Material.STONE, fakeBlockData("minecraft:stone"), (byte) 0);
        BoardScenery.clearLight(solid.block);
        assertTrue(solid.calls.isEmpty());
    }

    @SuppressWarnings("ReferenceEquality")
    private static ItemDisplay fakeItemDisplay(final AtomicReference<Display.@Nullable Brightness> brightness) {
        return (ItemDisplay) Proxy.newProxyInstance(
                ItemDisplay.class.getClassLoader(),
                new Class<?>[] {ItemDisplay.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "setBrightness" -> {
                        brightness.set((Display.Brightness) args[0]);
                        yield null;
                    }
                    case "setPersistent", "setViewRange", "setTransformation", "setItemStack" -> null;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "FakeItemDisplay";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    @SuppressWarnings("ReferenceEquality")
    private static BlockDisplay fakeBlockDisplay(final AtomicReference<Display.@Nullable Brightness> brightness) {
        return (BlockDisplay) Proxy.newProxyInstance(
                BlockDisplay.class.getClassLoader(),
                new Class<?>[] {BlockDisplay.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "setBrightness" -> {
                        brightness.set((Display.Brightness) args[0]);
                        yield null;
                    }
                    case "setPersistent", "setViewRange", "setTransformation", "setBlock" -> null;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "FakeBlockDisplay";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    @SuppressWarnings("ReferenceEquality")
    private static BlockData fakeBlockData(final String spec) {
        return (BlockData) Proxy.newProxyInstance(
                BlockData.class.getClassLoader(),
                new Class<?>[] {BlockData.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "matches" -> args[0] != null && spec.equals(args[0].toString());
                    case "getAsString" -> spec;
                    case "hashCode" -> spec.hashCode();
                    case "equals" -> proxy == args[0];
                    case "toString" -> spec;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    @SuppressWarnings("ReferenceEquality")
    private static final class FakeBlock {
        final List<String> calls = new ArrayList<>();
        private Material type;
        private BlockData data;
        private final byte blockLight;
        final Block block;

        FakeBlock(final Material type, final BlockData data, final byte blockLight) {
            this.type = type;
            this.data = data;
            this.blockLight = blockLight;
            this.block = (Block) Proxy.newProxyInstance(
                    Block.class.getClassLoader(),
                    new Class<?>[] {Block.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "getType" -> this.type;
                        case "getBlockData" -> this.data;
                        case "getLightFromBlocks" -> this.blockLight;
                        case "setBlockData" -> {
                            this.data = (BlockData) args[0];
                            this.calls.add("setBlockData:" + this.data + ":" + args[1]);
                            yield null;
                        }
                        case "setType" -> {
                            this.type = (Material) args[0];
                            this.calls.add("setType:" + this.type + ":" + args[1]);
                            yield null;
                        }
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        case "toString" -> "FakeBlock";
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }
    }
}
