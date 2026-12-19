package eu.nordtal.season.smp.tunnel;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class TunnelExecutorTest {

    @Test
    void carvingInSurvivalCountsMinedBlocksForBothBrokenAndReducedDropRocks() {
        final Map<BlockPos, Material> blocks = new HashMap<>();
        blocks.put(new BlockPos(0, 64, 0), Material.STONE);
        blocks.put(new BlockPos(1, 64, 0), Material.IRON_ORE);
        blocks.put(new BlockPos(2, 64, 0), Material.AIR);
        blocks.put(new BlockPos(3, 64, 0), Material.WATER);

        final List<Material> mined = new ArrayList<>();
        final Player player = fakePlayer(GameMode.SURVIVAL, mined);
        final World world = fakeWorld(blocks);
        // Always suppress reduced-drop rock drops so STONE takes the setType(AIR) branch while IRON_ORE breaks.
        final TunnelExecutor executor = new TunnelExecutor(_ -> {}, _ -> false, (_, _) -> false, () -> 1.0, _ -> false);
        final TunnelFrame frame = new TunnelFrame("world", new BlockPos(0, 64, 0), TunnelHeading.NORTH, 0);
        final TunnelPlan.StepPlan plan = new TunnelPlan.StepPlan(
                List.of(),
                List.of(),
                List.of(new BlockPos(0, 64, 0), new BlockPos(1, 64, 0), new BlockPos(2, 64, 0), new BlockPos(3, 64, 0)),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                false,
                frame);

        executor.execute(player, world, new ItemStack() {}, plan, null, null);

        assertEquals(List.of(Material.STONE, Material.IRON_ORE), mined);
    }

    @Test
    void carvingInCreativeDoesNotCountMinedBlocks() {
        final Map<BlockPos, Material> blocks = new HashMap<>();
        blocks.put(new BlockPos(0, 64, 0), Material.STONE);

        final List<Material> mined = new ArrayList<>();
        final Player player = fakePlayer(GameMode.CREATIVE, mined);
        final World world = fakeWorld(blocks);
        final TunnelExecutor executor = new TunnelExecutor(_ -> {}, _ -> false, (_, _) -> false, () -> 0.0, _ -> false);
        final TunnelFrame frame = new TunnelFrame("world", new BlockPos(0, 64, 0), TunnelHeading.NORTH, 0);
        final TunnelPlan.StepPlan plan = new TunnelPlan.StepPlan(
                List.of(),
                List.of(),
                List.of(new BlockPos(0, 64, 0)),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                false,
                frame);

        executor.execute(player, world, new ItemStack() {}, plan, null, null);

        assertEquals(List.of(), mined);
    }

    private static Player fakePlayer(final GameMode mode, final List<Material> mined) {
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[] {Player.class},
                (_, method, args) -> switch (method.getName()) {
                    case "getGameMode" -> mode;
                    case "incrementStatistic" -> {
                        if (args.length == 2 && args[0] == Statistic.MINE_BLOCK) {
                            mined.add((Material) args[1]);
                        }
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException("Player." + method.getName());
                });
    }

    private static World fakeWorld(final Map<BlockPos, Material> blocks) {
        final BlockState plainState = (BlockState) Proxy.newProxyInstance(
                BlockState.class.getClassLoader(), new Class<?>[] {BlockState.class}, (_, method, _) -> {
                    throw new UnsupportedOperationException("BlockState." + method.getName());
                });
        return (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[] {World.class},
                (_, method, args) -> switch (method.getName()) {
                    case "getEnvironment" -> World.Environment.NORMAL;
                    case "getBlockAt" -> {
                        final BlockPos pos = new BlockPos((int) args[0], (int) args[1], (int) args[2]);
                        yield (Block) Proxy.newProxyInstance(
                                Block.class.getClassLoader(),
                                new Class<?>[] {Block.class},
                                (_, bMethod, bArgs) -> switch (bMethod.getName()) {
                                    case "getType" -> blocks.getOrDefault(pos, Material.AIR);
                                    case "isLiquid" -> {
                                        final Material m = blocks.getOrDefault(pos, Material.AIR);
                                        yield m == Material.WATER || m == Material.LAVA;
                                    }
                                    case "getState" -> plainState;
                                    case "setType" -> {
                                        blocks.put(pos, (Material) bArgs[0]);
                                        yield null;
                                    }
                                    case "breakNaturally" -> {
                                        blocks.put(pos, Material.AIR);
                                        yield true;
                                    }
                                    default -> throw new UnsupportedOperationException("Block." + bMethod.getName());
                                });
                    }
                    default -> throw new UnsupportedOperationException("World." + method.getName());
                });
    }
}
