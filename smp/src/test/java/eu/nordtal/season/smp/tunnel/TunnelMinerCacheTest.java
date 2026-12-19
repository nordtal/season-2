package eu.nordtal.season.smp.tunnel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import org.bukkit.GameMode;
import org.bukkit.block.BlockFace;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

class TunnelMinerCacheTest {

    @Test
    void poseCacheMatchesWhileUnchangedAndExpiresAtTtl() {
        final TunnelMiner.PoseKey pose = basePose("nordtal", 10.5, 64.0, 20.5, 0f, 0f, 0, "miner-v1", 0L);
        final TunnelMiner.TargetKey target =
                baseTarget("nordtal", new BlockPos(10, 65, 22), BlockFace.NORTH, 64, 0, "miner-v1", 0L);
        final TunnelMiner.CachedTick cached = new TunnelMiner.CachedTick(pose, target, 100L);

        assertTrue(cached.poseMatches(pose, 100L, TunnelMiner.CACHE_TTL_TICKS));
        assertTrue(cached.poseMatches(pose, 119L, TunnelMiner.CACHE_TTL_TICKS));
        assertFalse(cached.poseMatches(pose, 120L, TunnelMiner.CACHE_TTL_TICKS));

        final TunnelMiner.PoseKey turned = basePose("nordtal", 10.5, 64.0, 20.5, 1.5f, 0f, 0, "miner-v1", 0L);
        assertFalse(cached.poseMatches(turned, 101L, TunnelMiner.CACHE_TTL_TICKS));

        final TunnelMiner.PoseKey slotChanged = basePose("nordtal", 10.5, 64.0, 20.5, 0f, 0f, 1, "miner-v1", 0L);
        assertFalse(cached.poseMatches(slotChanged, 101L, TunnelMiner.CACHE_TTL_TICKS));

        final TunnelMiner.PoseKey itemChanged = basePose("nordtal", 10.5, 64.0, 20.5, 0f, 0f, 0, "miner-v2", 0L);
        assertFalse(cached.poseMatches(itemChanged, 101L, TunnelMiner.CACHE_TTL_TICKS));

        final TunnelMiner.PoseKey worldChanged = basePose("nordtal", 10.5, 64.0, 20.5, 0f, 0f, 0, "miner-v1", 1L);
        assertFalse(cached.poseMatches(worldChanged, 101L, TunnelMiner.CACHE_TTL_TICKS));
    }

    @Test
    void targetCacheReusesFiveByFiveWhenPlayerMovesOnSameBlockAndFace() {
        final TunnelMiner.PoseKey pose = basePose("nordtal", 10.5, 64.0, 20.5, 0f, 0f, 0, "miner-v1", 0L);
        final TunnelMiner.TargetKey target =
                baseTarget("nordtal", new BlockPos(10, 65, 22), BlockFace.NORTH, 64, 0, "miner-v1", 0L);
        final TunnelMiner.CachedTick cached = new TunnelMiner.CachedTick(pose, target, 50L);

        // Moving slightly while aiming at the same block and face misses pose but hits target.
        final TunnelMiner.PoseKey movedPose = basePose("nordtal", 10.7, 64.0, 20.4, 2.0f, -1.0f, 0, "miner-v1", 0L);
        assertFalse(cached.poseMatches(movedPose, 51L, TunnelMiner.CACHE_TTL_TICKS));
        assertTrue(cached.targetMatches(target, 51L, TunnelMiner.CACHE_TTL_TICKS));

        // Aiming at another block, another face, stepping up, swapping item or changing blocks invalidates target.
        assertFalse(cached.targetMatches(
                baseTarget("nordtal", new BlockPos(11, 65, 22), BlockFace.NORTH, 64, 0, "miner-v1", 0L),
                51L,
                TunnelMiner.CACHE_TTL_TICKS));
        assertFalse(cached.targetMatches(
                baseTarget("nordtal", new BlockPos(10, 65, 22), BlockFace.EAST, 64, 0, "miner-v1", 0L),
                51L,
                TunnelMiner.CACHE_TTL_TICKS));
        assertFalse(cached.targetMatches(
                baseTarget("nordtal", new BlockPos(10, 65, 22), BlockFace.NORTH, 65, 0, "miner-v1", 0L),
                51L,
                TunnelMiner.CACHE_TTL_TICKS));
        assertFalse(cached.targetMatches(
                baseTarget("nordtal", new BlockPos(10, 65, 22), BlockFace.NORTH, 64, 0, "miner-v2", 0L),
                51L,
                TunnelMiner.CACHE_TTL_TICKS));
        assertFalse(cached.targetMatches(
                baseTarget("nordtal", new BlockPos(10, 65, 22), BlockFace.NORTH, 64, 0, "miner-v1", 1L),
                51L,
                TunnelMiner.CACHE_TTL_TICKS));
    }

    @Test
    void markWorldChangedIncrementsOnlyTheTargetWorldVersion() {
        final TunnelMiner miner = new TunnelMiner(
                fakePlugin(),
                () -> 1.0,
                (player, world, footprint, notify) -> true,
                b -> {},
                b -> false,
                (b, drop) -> false);

        assertEquals(0L, miner.worldBlockVersion("nordtal"));
        assertEquals(0L, miner.worldBlockVersion("world_nether"));

        miner.markWorldChanged("nordtal");
        assertEquals(1L, miner.worldBlockVersion("nordtal"));
        assertEquals(0L, miner.worldBlockVersion("world_nether"));
    }

    private static TunnelMiner.PoseKey basePose(
            final String world,
            final double x,
            final double y,
            final double z,
            final float yaw,
            final float pitch,
            final int slot,
            final Object item,
            final long blockVersion) {
        return new TunnelMiner.PoseKey(
                world,
                x,
                y,
                z,
                yaw,
                pitch,
                4.5,
                true,
                false,
                GameMode.SURVIVAL,
                slot,
                item,
                -1,
                -1,
                1.0,
                null,
                blockVersion);
    }

    private static TunnelMiner.TargetKey baseTarget(
            final String world,
            final BlockPos pos,
            final BlockFace face,
            final int floorY,
            final int slot,
            final Object item,
            final long blockVersion) {
        return new TunnelMiner.TargetKey(
                world, pos, face, floorY, true, false, GameMode.SURVIVAL, slot, item, -1, -1, 1.0, null, blockVersion);
    }

    @SuppressWarnings("ReferenceEquality")
    private static Plugin fakePlugin() {
        return (Plugin) Proxy.newProxyInstance(
                Plugin.class.getClassLoader(),
                new Class<?>[] {Plugin.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName", "namespace" -> "smp";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "FakePlugin";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
