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
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/**
 * Stands one board at spawn: the hanging sign, its two lanterns and the light they give. Main thread only.
 * Every reader sees the same sign, so its entities are shared.
 */
final class BoardScenery {

    static final int SHEET_LIGHT_LEVEL = 13;
    static final int LANTERN_LIGHT_LEVEL = 15;
    static final int SKY_LIGHT_LEVEL = 15;

    static final Display.Brightness SHEET_BRIGHTNESS = new Display.Brightness(SHEET_LIGHT_LEVEL, SKY_LIGHT_LEVEL);
    static final Display.Brightness LANTERN_BRIGHTNESS = new Display.Brightness(LANTERN_LIGHT_LEVEL, SKY_LIGHT_LEVEL);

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
    private static final String PREVIOUS_SHEET_LIGHT = "minecraft:light[level=15]";

    private final BoardPlace place;
    private final List<Entity> entities = new ArrayList<>();
    private final List<Block> lights = new ArrayList<>();

    BoardScenery(final BoardPlace place) {
        this.place = place;
        entities.add(place.world().spawn(place.at(0, SIGN_HEIGHT, 0), ItemDisplay.class, display -> {
            final ItemStack sign = ItemStack.of(Material.PAPER);
            sign.setData(DataComponentTypes.ITEM_MODEL, SIGN);
            display.setItemStack(sign);
            configureSign(display);
        }));
        final BlockData lantern = Bukkit.createBlockData("minecraft:lantern[hanging=true]");
        for (int side = 0; side < LANTERN_YAWS.length; side++) {
            final double x = side == 0 ? -LANTERN_X : LANTERN_X;
            final Quaternionf turn = new Quaternionf().rotationY((float) Math.toRadians(LANTERN_YAWS[side]));
            // A block display draws from the block's corner, so the turn is made around the block's middle.
            final Vector3f corner = turn.transform(new Vector3f(-0.5f, 0f, -0.5f));
            entities.add(place.world()
                    .spawn(
                            place.at(x, LANTERN_Y, 0),
                            BlockDisplay.class,
                            display -> configureLantern(display, lantern, corner, turn)));
            // A displayed lantern gives no light of its own.
            light(place.at(x, LIGHT_Y, 1), LANTERN_LIGHT_LEVEL, false);
            light(place.at(x, LIGHT_Y, -1), LANTERN_LIGHT_LEVEL, false);
        }
        light(place.at(0, LIGHT_Y, 0), SHEET_LIGHT_LEVEL, true);
        light(place.at(0, LIGHT_Y, 1), SHEET_LIGHT_LEVEL, true);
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
            clearLight(block);
        }
        lights.clear();
    }

    /** Configures the board sign display's visibility, scale and lighting. */
    static void configureSign(final ItemDisplay display) {
        display.setPersistent(false);
        display.setViewRange(VIEW_RANGE);
        display.setBrightness(SHEET_BRIGHTNESS);
        display.setTransformation(new Transformation(
                new Vector3f(),
                new Quaternionf(),
                new Vector3f(SIGN_SCALE, SIGN_SCALE, SIGN_SCALE),
                new Quaternionf()));
    }

    /** Configures a hanging lantern display's block, orientation and lighting. */
    static void configureLantern(
            final BlockDisplay display, final BlockData lantern, final Vector3f corner, final Quaternionf turn) {
        display.setPersistent(false);
        display.setViewRange(VIEW_RANGE);
        display.setBlock(lantern);
        display.setBrightness(LANTERN_BRIGHTNESS);
        display.setTransformation(new Transformation(corner, turn, new Vector3f(1f, 1f, 1f), new Quaternionf()));
    }

    // A light of the board's own level is one a stopped server left behind. Any other light is a builder's.
    private void light(final Location at, final int level, final boolean adoptPrevious) {
        final Block block = at.getBlock();
        final BlockData data = Bukkit.createBlockData("minecraft:light[level=" + level + "]");
        final @Nullable BlockData previous = adoptPrevious ? Bukkit.createBlockData(PREVIOUS_SHEET_LIGHT) : null;
        if (placeLight(block, data, level, previous)) {
            lights.add(block);
        }
    }

    /** Places or adopts a board light block when the target cell is air or a board-owned light. */
    static boolean placeLight(
            final Block block, final BlockData data, final int expectedLight, final @Nullable BlockData previous) {
        if (isAir(block.getType()) || (previous != null && block.getBlockData().matches(previous))) {
            block.setBlockData(data, false);
            return true;
        }
        if (block.getBlockData().matches(data)) {
            if (block.getLightFromBlocks() < expectedLight) {
                // Cycle a stale light block through air so chunk lighting recalculates without disturbing neighbors.
                block.setType(Material.AIR, false);
                block.setBlockData(data, false);
            }
            return true;
        }
        return false;
    }

    /** Clears a board-owned light block back to air. */
    static void clearLight(final Block block) {
        if (block.getType() == Material.LIGHT) {
            block.setType(Material.AIR, false);
        }
    }

    private static boolean isAir(final Material type) {
        return type == Material.AIR || type == Material.CAVE_AIR || type == Material.VOID_AIR;
    }
}
