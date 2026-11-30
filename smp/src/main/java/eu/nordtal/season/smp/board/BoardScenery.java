package eu.nordtal.season.smp.board;

import io.papermc.paper.datacomponent.DataComponentTypes;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Stands one board at spawn: the hanging sign, its two lanterns and the light they give. Main thread only.
 * Every reader sees the same sign, so its entities are shared.
 */
final class BoardScenery {

    private static final Key SIGN = Key.key("nordtal", "board/sign");

    /** The pack's model is half the board's size and has its middle 2 blocks above the ground. */
    private static final float SIGN_SCALE = 2f;

    private static final double SIGN_HEIGHT = 2.0;
    private static final float VIEW_RANGE = 4.0f;

    /** A lantern hangs this far beside the board's middle, with its hook on the beam. */
    private static final double LANTERN_X = 2.25;

    private static final double LANTERN_Y = 2.75;
    private static final float[] LANTERN_YAWS = {30f, -20f};

    private static final int LIGHT_Y = 2;
    private static final String LANTERN_LIGHT = "minecraft:light[level=15]";
    private static final String SHEET_LIGHT = "minecraft:light[level=15]";
    private static final String PREVIOUS_SHEET_LIGHT = "minecraft:light[level=13]";

    private final BoardPlace place;
    private final List<Entity> entities = new ArrayList<>();
    private final List<Block> lights = new ArrayList<>();

    BoardScenery(final BoardPlace place) {
        this.place = place;
        entities.add(place.world().spawn(place.at(0, SIGN_HEIGHT, 0), ItemDisplay.class, display -> {
            final ItemStack sign = ItemStack.of(Material.PAPER);
            sign.setData(DataComponentTypes.ITEM_MODEL, SIGN);
            display.setPersistent(false);
            display.setViewRange(VIEW_RANGE);
            display.setItemStack(sign);
            display.setTransformation(new Transformation(
                    new Vector3f(),
                    new Quaternionf(),
                    new Vector3f(SIGN_SCALE, SIGN_SCALE, SIGN_SCALE),
                    new Quaternionf()));
        }));
        final BlockData lantern = Bukkit.createBlockData("minecraft:lantern[hanging=true]");
        for (int side = 0; side < LANTERN_YAWS.length; side++) {
            final double x = side == 0 ? -LANTERN_X : LANTERN_X;
            final Quaternionf turn = new Quaternionf().rotationY((float) Math.toRadians(LANTERN_YAWS[side]));
            // A block display draws from the block's corner, so the turn is made around the block's middle.
            final Vector3f corner = turn.transform(new Vector3f(-0.5f, 0f, -0.5f));
            entities.add(place.world().spawn(place.at(x, LANTERN_Y, 0), BlockDisplay.class, display -> {
                display.setPersistent(false);
                display.setViewRange(VIEW_RANGE);
                display.setBlock(lantern);
                display.setTransformation(
                        new Transformation(corner, turn, new Vector3f(1f, 1f, 1f), new Quaternionf()));
            }));
            // A displayed lantern gives no light of its own.
            light(place.at(x, LIGHT_Y, 1), LANTERN_LIGHT, false);
            light(place.at(x, LIGHT_Y, -1), LANTERN_LIGHT, false);
        }
        light(place.at(0, LIGHT_Y, 0), SHEET_LIGHT, false);
        light(place.at(0, LIGHT_Y, 1), SHEET_LIGHT, true);
    }

    BoardPlace place() {
        return place;
    }

    boolean intact() {
        return entities.stream().allMatch(Entity::isValid);
    }

    void remove() {
        entities.forEach(Entity::remove);
        entities.clear();
        for (final Block block : lights) {
            if (block.getType() == Material.LIGHT) {
                block.setType(Material.AIR, false);
            }
        }
        lights.clear();
    }

    // A light of the board's own level is one a stopped server left behind. Any other light is a builder's.
    private void light(final Location at, final String light, final boolean upgradePrevious) {
        final Block block = at.getBlock();
        final BlockData data = Bukkit.createBlockData(light);
        if (block.getType().isAir()
                || (upgradePrevious && block.getBlockData().matches(Bukkit.createBlockData(PREVIOUS_SHEET_LIGHT)))) {
            block.setBlockData(data, false);
            lights.add(block);
        } else if (block.getBlockData().matches(data)) {
            lights.add(block);
        }
    }
}
