package eu.nordtal.wbharness;

import org.bukkit.Material;
import org.bukkit.World;

/** Builds the test terrain around the east wall and finds standing heights on it. */
final class WbTerrain {

    static final int NETHER_Y = 64;
    static final int END_Y = 64;

    private static final int CLEAR_HEIGHT = 56;

    private WbTerrain() {}

    /** Prepares all three dimensions and returns the overworld standing height on the meadow. */
    static int prepare(final World overworld, final World nether, final World end) {
        final int baseY = naturalGroundY(overworld, 186, 0);
        prepareMeadow(overworld, baseY);
        prepareHill(overworld, baseY);
        prepareValley(overworld, baseY);
        prepareNether(nether);
        prepareEnd(end);
        return baseY + 1;
    }

    /** Whether the terrain at the column is one of the flat or sculpted areas, free of trees. */
    static boolean isPrepared(final int x, final int z) {
        final boolean meadow = x >= 105 && x <= 220 && z >= -17 && z <= 26 && (x >= 155 || Math.abs(z) <= 14);
        final boolean hill = x >= 160 && x <= 220 && z >= -56 && z <= -18;
        final boolean valley = x >= 170 && x <= 220 && z >= 27 && z <= 86;
        return meadow || hill || valley;
    }

    /** Returns the height at which a player stands on the column. */
    static int standingY(final World world, final int x, final int z) {
        return naturalGroundY(world, x, z) + 1;
    }

    static boolean isFoliageOrTree(final Material m) {
        if (m == Material.GLASS || m == Material.STONE_BRICKS || m == Material.COBBLESTONE) {
            return true;
        }
        final String n = m.name();
        return n.endsWith("_LEAVES")
                || n.endsWith("_LOG")
                || n.endsWith("_WOOD")
                || n.contains("VINE")
                || n.contains("MUSHROOM")
                || n.contains("SAPLING")
                || n.contains("FLOWER")
                || (n.contains("GRASS") && !n.equals("GRASS_BLOCK"))
                || n.contains("FERN")
                || n.contains("BUSH")
                || n.contains("LEAF_LITTER")
                || n.contains("BAMBOO")
                || n.contains("SUGAR_CANE")
                || n.equals("SNOW")
                || n.equals("BEE_NEST");
    }

    static int naturalGroundY(final World w, final int x, final int z) {
        final int top = w.getHighestBlockYAt(x, z);
        for (int y = top; y >= w.getMinHeight(); y--) {
            final Material m = w.getBlockAt(x, y, z).getType();
            if (!m.isAir() && (m.isSolid() || m == Material.WATER) && !isFoliageOrTree(m)) {
                return y;
            }
        }
        return 64;
    }

    /** Flat meadow plus a long sightline corridor (x=105..220, z=-17..26) for near-to-far walks and pillaring. */
    private static void prepareMeadow(final World ow, final int baseY) {
        for (int x = 105; x <= 220; x++) {
            for (int z = -17; z <= 26; z++) {
                if (x < 155 && (z < -14 || z > 14)) {
                    continue;
                }
                for (int y = baseY - 4; y <= baseY - 1; y++) {
                    final Material cur = ow.getBlockAt(x, y, z).getType();
                    if (cur.isAir() || cur == Material.WATER || isFoliageOrTree(cur)) {
                        ow.getBlockAt(x, y, z).setType(Material.DIRT, false);
                    }
                }
                ow.getBlockAt(x, baseY, z).setType(Material.GRASS_BLOCK, false);
                clearAbove(ow, x, z, baseY + 1, baseY + CLEAR_HEIGHT);
            }
        }
    }

    /**
     * Border ridge (x=196..220) rises 0..14 blocks from z=-18 to z=-36 and plateaus to z=-52. The inner lookout hill
     * (x=176..195, z=-48..-28) rises up to 25 blocks above the meadow, which is above the float start of 22.
     */
    private static void prepareHill(final World ow, final int baseY) {
        for (int z = -56; z <= -18; z++) {
            final int ridgeH = ridgeHeight(z);
            for (int x = 160; x <= 220; x++) {
                final int topY = baseY + hillHeight(x, z, ridgeH);
                for (int y = baseY - 4; y <= topY - 1; y++) {
                    ow.getBlockAt(x, y, z).setType(y < topY - 3 ? Material.STONE : Material.DIRT, false);
                }
                ow.getBlockAt(x, topY, z).setType(Material.GRASS_BLOCK, false);
                clearAbove(ow, x, z, topY + 1, baseY + CLEAR_HEIGHT);
            }
        }
    }

    private static int ridgeHeight(final int z) {
        if (z >= -35) {
            return (int) Math.round(14.0 * (-17 - z) / 18.0);
        }
        if (z >= -50) {
            return 14;
        }
        return (int) Math.round(14.0 * (z + 57) / 7.0);
    }

    private static int hillHeight(final int x, final int z, final int ridgeH) {
        if (x >= 174 && x <= 195 && z >= -50 && z <= -24) {
            final double dx = Math.max(0.0, Math.abs(x - 186.0) - 5.0) / 8.0;
            final double dz = Math.max(0.0, Math.abs(z + 38.0) - 6.0) / 8.0;
            final double r = Math.min(1.0, Math.hypot(dx, dz));
            final double extra = 11.0 * (1.0 - r * r * (3.0 - 2.0 * r));
            return Math.max(ridgeH, (int) Math.round(ridgeH + extra));
        }
        if (x < 196) {
            return (int) Math.round(ridgeH * Math.max(0.0, (x - 160.0) / 36.0));
        }
        return ridgeH;
    }

    /** Deep valley along z=27..86 across x=170..220: dips 14 blocks at z=46..58, then rises 6 at z=74..86. */
    private static void prepareValley(final World ow, final int baseY) {
        for (int z = 27; z <= 86; z++) {
            final int topY = baseY + valleyOffset(z);
            for (int x = 170; x <= 220; x++) {
                for (int y = topY - 4; y <= topY - 1; y++) {
                    ow.getBlockAt(x, y, z).setType(y < topY - 2 ? Material.STONE : Material.DIRT, false);
                }
                ow.getBlockAt(x, topY, z).setType(Material.GRASS_BLOCK, false);
                clearAbove(ow, x, z, topY + 1, baseY + CLEAR_HEIGHT);
            }
        }
    }

    private static int valleyOffset(final int z) {
        if (z <= 45) {
            final double t = (z - 26.0) / 19.0;
            return -(int) Math.round(14.0 * (t * t * (3.0 - 2.0 * t)));
        }
        if (z <= 58) {
            return -14;
        }
        if (z <= 76) {
            final double t = (z - 58.0) / 18.0;
            return -14 + (int) Math.round(20.0 * (t * t * (3.0 - 2.0 * t)));
        }
        return 6;
    }

    /**
     * Open shelf, lava chasm and stepped ledges across x=105..215, z=-24..24 around y=64. The viewing bridge reaches
     * x=110, so near, mid and far views of the east wall have a clean sightline.
     */
    private static void prepareNether(final World nether) {
        final int y0 = NETHER_Y;
        for (int x = 105; x <= 215; x++) {
            for (int z = -24; z <= 24; z++) {
                for (int y = y0 - 8; y <= y0 + 18; y++) {
                    nether.getBlockAt(x, y, z).setType(Material.AIR, false);
                }
                nether.getBlockAt(x, y0 - 9, z).setType(Material.NETHERRACK, false);
            }
        }
        for (int x = 106; x <= 214; x++) {
            for (int z = -23; z <= 23; z++) {
                nether.getBlockAt(x, y0 - 8, z).setType(Material.LAVA, false);
            }
        }
        for (int x = 110; x <= 192; x++) {
            for (int z = -3; z <= 4; z++) {
                nether.getBlockAt(x, y0 - 1, z).setType(Material.NETHER_BRICKS, false);
            }
        }
        // Stepped shelf and ledge crossing the border at x=191..208.
        for (int x = 191; x <= 208; x++) {
            for (int z = -16; z <= -1; z++) {
                final int shelfY = z < -10 ? y0 + 2 : y0 - 1;
                nether.getBlockAt(x, shelfY, z).setType(Material.NETHERRACK, false);
                nether.getBlockAt(x, shelfY - 1, z).setType(Material.NETHERRACK, false);
            }
        }
    }

    /** Viewing bridge (x=110..194) plus an island outcrop across x=195..207, z=-12..0. */
    private static void prepareEnd(final World end) {
        final int y0 = END_Y;
        for (int x = 110; x <= 194; x++) {
            for (int z = -4; z <= 4; z++) {
                end.getBlockAt(x, y0 - 1, z).setType(Material.END_STONE, false);
                for (int dy = 0; dy <= 8; dy++) {
                    end.getBlockAt(x, y0 + dy, z).setType(Material.AIR, false);
                }
            }
        }
        for (int x = 195; x <= 207; x++) {
            for (int z = -12; z <= 0; z++) {
                end.getBlockAt(x, y0 - 1, z).setType(Material.END_STONE, false);
                end.getBlockAt(x, y0 - 2, z).setType(Material.END_STONE, false);
            }
        }
    }

    private static void clearAbove(final World w, final int x, final int z, final int fromY, final int toY) {
        for (int y = fromY; y <= toY; y++) {
            if (!w.getBlockAt(x, y, z).getType().isAir()) {
                w.getBlockAt(x, y, z).setType(Material.AIR, false);
            }
        }
    }
}
