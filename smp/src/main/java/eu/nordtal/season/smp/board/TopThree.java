package eu.nordtal.season.smp.board;

import eu.nordtal.season.packrendering.Glyphs;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.CustomModelData;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/**
 * Shows the first three of the aura board as breathing figures beside it. Main thread only.
 * A body part is a box of the pack with a tinted face per skin pixel, so a figure takes any account's skin in place.
 */
final class TopThree {

    private static final Key HEAD = Key.key("nordtal", "rig/head");
    private static final String HEAD_PART = "head";
    private static final Key FONT = Key.key(Glyphs.FONT_BOARD);
    private static final String[] SHIELDS = {Glyphs.BOARD_SHIELD_1, Glyphs.BOARD_SHIELD_2, Glyphs.BOARD_SHIELD_3};
    private static final String CAPE = "cape";

    /** The view range of the figures beside the aura board. */
    private static final float VIEW_RANGE = 2.0f;

    private static final float SHIELD_SCALE = 0.7f;

    /** Nobody sees a breath from further away, so none is sent. */
    private static final double BREATH_RANGE = 64.0;

    /** The accounts below the third whose skins a client fetches before a figure can show them. */
    private static final int HOLDERS = 4;

    /** One rank's figure: its displays by name, its shield and the look it shows. */
    private static final class Slot {
        final Map<String, ItemDisplay> parts = new HashMap<>();

        @Nullable
        TextDisplay shield;

        @Nullable
        RigSkin shown;

        @Nullable
        RigSkin wanted;
    }

    private final RigPoses poses = RigPoses.load();
    private final RigSkins skins;
    private final Slot[] slots = new Slot[RigPoses.SLOTS];
    private final List<ItemDisplay> holders = new ArrayList<>();
    private final List<@Nullable UUID> held = new ArrayList<>();

    private @Nullable BoardPlace place;
    private int tick;

    TopThree(final RigSkins skins) {
        this.skins = skins;
        for (int slot = 0; slot < slots.length; slot++) {
            slots[slot] = new Slot();
        }
    }

    /** Puts the accounts of {@code ranks}, the first rank first, beside the board at {@code at}. */
    void show(final BoardPlace at, final List<UUID> ranks) {
        if (!at.equals(place) || !intact()) {
            stop();
            place = at;
        }
        for (int slot = 0; slot < slots.length; slot++) {
            if (slot >= ranks.size()) {
                clear(slots[slot]);
                continue;
            }
            final Optional<RigSkin> skin = skins.of(ranks.get(slot));
            if (skin.isEmpty()) {
                final RigSkin shown = slots[slot].shown;
                if (shown != null && !shown.id().equals(ranks.get(slot))) {
                    // A rank never stands as another account while its own look is asked for.
                    clear(slots[slot]);
                }
                continue;
            }
            if (slots[slot].parts.isEmpty()) {
                spawn(at, slot, skin.get());
            } else {
                slots[slot].wanted = skin.get().looksLike(slots[slot].shown) ? null : skin.get();
            }
        }
        preload(at, ranks);
    }

    /** Moves the breath on by one server tick. */
    void tick() {
        final BoardPlace at = place;
        if (at == null) {
            return;
        }
        tick = (tick + 1) % (poses.steps() * poses.ticks());
        final int step = tick / poses.ticks();
        final int phase = tick % poses.ticks();
        // A change lands one tick before a key pose, where the displays are nearly at this one.
        if (phase == poses.ticks() - 1) {
            for (int slot = 0; slot < slots.length; slot++) {
                final RigSkin wanted = slots[slot].wanted;
                if (wanted != null && !slots[slot].parts.isEmpty()) {
                    change(at, slot, wanted, step);
                }
            }
        }
        if (phase == 0 && watched(at)) {
            for (int slot = 0; slot < slots.length; slot++) {
                breathe(at, slot, step);
            }
        }
    }

    void stop() {
        for (final Slot slot : slots) {
            clear(slot);
        }
        holders.forEach(Entity::remove);
        holders.clear();
        held.clear();
        place = null;
    }

    private boolean intact() {
        for (final Slot slot : slots) {
            if (slot.parts.values().stream().anyMatch(part -> !part.isValid())
                    || (slot.shield != null && !slot.shield.isValid())) {
                return false;
            }
        }
        return holders.stream().allMatch(Entity::isValid);
    }

    private static void clear(final Slot slot) {
        slot.parts.values().forEach(Entity::remove);
        slot.parts.clear();
        if (slot.shield != null) {
            slot.shield.remove();
        }
        slot.shield = null;
        slot.shown = null;
        slot.wanted = null;
    }

    private void spawn(final BoardPlace at, final int slot, final RigSkin skin) {
        final RigPoses.Spot home = poses.home(slot);
        final int own = tick / poses.ticks() - poses.late(slot);
        poses.pose(slot, skin.slim(), own)
                .forEach((name, part) -> slots[slot].parts.put(
                        name,
                        at.world().spawn(at.unturned(home.x(), home.y(), home.z()), ItemDisplay.class, display -> {
                            display.setPersistent(false);
                            display.setViewRange(VIEW_RANGE);
                            display.setItemStack(item(slot, name, skin));
                            display.setTransformation(transformation(at, part));
                        })));
        final RigPoses.Spot badge = poses.badge(slot);
        slots[slot].shield = at.world().spawn(at.at(badge.x(), badge.y(), badge.z()), TextDisplay.class, display -> {
            display.setPersistent(false);
            display.setViewRange(VIEW_RANGE);
            display.setBillboard(Display.Billboard.CENTER);
            display.setDefaultBackground(false);
            display.setBackgroundColor(Color.fromARGB(0));
            display.setShadowed(false);
            display.setBrightness(new Display.Brightness(15, 15));
            display.setTransformation(new Transformation(
                    new Vector3f(),
                    new Quaternionf(),
                    new Vector3f(SHIELD_SCALE, SHIELD_SCALE, SHIELD_SCALE),
                    new Quaternionf()));
            // The space of one pixel centres the shield's ink on the entity.
            display.text(
                    Component.text(Glyphs.BOARD_SPACE_PLUS_1 + SHIELDS[slot]).font(FONT));
        });
        slots[slot].shown = skin;
    }

    private void change(final BoardPlace at, final int slot, final RigSkin skin, final int step) {
        final Map<String, RigPoses.Part> pose = poses.pose(slot, skin.slim(), step - poses.late(slot));
        slots[slot].parts.forEach((name, display) -> {
            if (!poses.held(slot).containsKey(name)) {
                display.setItemStack(item(slot, name, skin));
            }
            final RigPoses.Part part = pose.get(name);
            if (part != null) {
                move(display, transformation(at, part), 0);
            }
        });
        slots[slot].shown = skin;
        slots[slot].wanted = null;
    }

    private void breathe(final BoardPlace at, final int slot, final int step) {
        final RigSkin shown = slots[slot].shown;
        if (shown == null) {
            return;
        }
        final Map<String, RigPoses.Part> pose = poses.pose(slot, shown.slim(), step - poses.late(slot));
        for (final String name : poses.moving(slot, shown.slim())) {
            final ItemDisplay display = slots[slot].parts.get(name);
            final RigPoses.Part part = pose.get(name);
            if (display != null && part != null) {
                move(display, transformation(at, part), poses.ticks());
            }
        }
    }

    private static void move(final ItemDisplay display, final Transformation to, final int ticks) {
        display.setInterpolationDelay(0);
        display.setInterpolationDuration(ticks);
        display.setTransformation(to);
    }

    private Transformation transformation(final BoardPlace at, final RigPoses.Part part) {
        final Vector3f translation = at.turn(new Vector3f(part.translation()));
        return new Transformation(
                translation, at.turn().mul(part.left()), new Vector3f(part.scale()), new Quaternionf(part.right()));
    }

    private ItemStack item(final int slot, final String name, final RigSkin skin) {
        final String heldItem = poses.held(slot).get(name);
        if (heldItem != null) {
            final Material material = Material.matchMaterial(heldItem);
            return ItemStack.of(material == null ? Material.AIR : material);
        }
        if (name.equals(CAPE)) {
            final ItemStack cape = ItemStack.of(Material.PAPER);
            cape.setData(DataComponentTypes.ITEM_MODEL, Key.key("nordtal", "rig/cape/" + skin.cape()));
            return cape;
        }
        if (name.equals(HEAD_PART)) {
            return head(skin);
        }
        final ItemStack box = ItemStack.of(Material.PAPER);
        final String model = name.equals(RigBody.NECK)
                ? RigBody.NECK_MODEL
                : RigBody.part(name, skin.slim()).model();
        box.setData(DataComponentTypes.ITEM_MODEL, Key.key("nordtal", model));
        box.setData(
                DataComponentTypes.CUSTOM_MODEL_DATA,
                CustomModelData.customModelData()
                        .addColors(skin.image().colors(name, skin.slim()))
                        .build());
        return box;
    }

    // The client fetches the skin of a head itself and draws the head with its outer layer.
    private static ItemStack head(final RigSkin skin) {
        final ItemStack head = ItemStack.of(Material.PLAYER_HEAD);
        head.setData(DataComponentTypes.PROFILE, ResolvableProfile.resolvableProfile(skin.profile()));
        head.setData(DataComponentTypes.ITEM_MODEL, HEAD);
        return head;
    }

    // A client that never fetched a skin shows the default skin for a few frames when a figure takes it.
    private void preload(final BoardPlace at, final List<UUID> ranks) {
        while (holders.size() < HOLDERS) {
            holders.add(at.world().spawn(at.unturned(0, 1, 0), ItemDisplay.class, display -> {
                display.setPersistent(false);
                display.setViewRange(VIEW_RANGE);
                display.setTransformation(
                        new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(), new Quaternionf()));
            }));
            held.add(null);
        }
        for (int holder = 0; holder < HOLDERS; holder++) {
            final int rank = RigPoses.SLOTS + holder;
            if (rank >= ranks.size() || ranks.get(rank).equals(held.get(holder))) {
                continue;
            }
            final Optional<RigSkin> skin = skins.of(ranks.get(rank));
            if (skin.isPresent()) {
                holders.get(holder).setItemStack(head(skin.get()));
                held.set(holder, ranks.get(rank));
            }
        }
    }

    private static boolean watched(final BoardPlace at) {
        for (final Player player : at.world().getPlayers()) {
            final double x = player.getX() - at.x();
            final double z = player.getZ() - at.z();
            if (x * x + z * z < BREATH_RANGE * BREATH_RANGE) {
                return true;
            }
        }
        return false;
    }
}
