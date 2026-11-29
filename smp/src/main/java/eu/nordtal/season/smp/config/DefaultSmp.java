package eu.nordtal.season.smp.config;

import eu.nordtal.season.spec.Specs;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** The default lists of the smp groups. Every spec built here sets every key. */
final class DefaultSmp {

    static final List<CustomBorderSpec.World> BORDER_WORLDS = List.of(
            borderWorld(
                    "nordtal",
                    true,
                    List.of(
                            square("departure", 3958, 2167, 4000, 2209),
                            square("foothold", 3929, 2138, 4029, 2238),
                            square("settlement", 3779, 1988, 4179, 2388),
                            square("expanse", 3529, 1738, 4429, 2638),
                            square("frontier", 1979, 188, 5979, 4188))),
            borderWorld("nordtal_nether", true, List.of(square("Nether", -2500, -2500, 2499, 2499))),
            borderWorld("nordtal_the_end", true, List.of(square("End", -2500, -2500, 2499, 2499))));

    private static CustomBorderSpec.World borderWorld(
            final String world, final boolean enabled, final List<CustomBorderSpec.Polygon> polygons) {
        return Specs.createUnsafe(
                CustomBorderSpec.World.class, Map.of("world", world, "enabled", enabled, "polygons", polygons));
    }

    private static CustomBorderSpec.Polygon square(
            final String name, final int minX, final int minZ, final int maxX, final int maxZ) {
        return Specs.createUnsafe(
                CustomBorderSpec.Polygon.class,
                Map.of(
                        "name",
                        name,
                        "corners",
                        List.of(corner(minX, minZ), corner(maxX, minZ), corner(maxX, maxZ), corner(minX, maxZ))));
    }

    private static CustomBorderSpec.Corner corner(final int x, final int z) {
        return Specs.createUnsafe(CustomBorderSpec.Corner.class, Map.of("x", x, "z", z));
    }

    static final List<SpawnRegionSpec> SPAWN_REGIONS = List.of(
            region("Spawn", "nordtal", 7, 40, 56, 138, 140, 120),
            region("Nether spawn", "nordtal_nether", -32, 20, -32, 32, 120, 32));

    /** Both face north on the village plaza, the objectives to the reader's left of the aura board and its figures. */
    static final List<BoardSpec> BOARDS = List.of(
            board("OBJECTIVE", "nordtal", 3985.25, 84, 2194.5, 180f),
            board("AURA", "nordtal", 3978.75, 84, 2194.5, 180f));

    static final List<DuelAreaSpec> DUEL_NEGOTIATION_AREA =
            List.of(area("Negotiation", "nordtal", 99, 68, 87, 101, 69, 89));

    static final List<DuelAreaSpec> DUEL_ARENA = List.of(area("Arena", "nordtal", 115, 67, 80, 131, 76, 96));

    /** The two starts face each other across the arena, east and west. */
    static final SpotSpec DUEL_START_FIRST = spot("nordtal", 118.5, 68.0, 88.5, -90f, 0f);

    static final SpotSpec DUEL_START_SECOND = spot("nordtal", 128.5, 68.0, 88.5, 90f, 0f);

    /** Faces west, toward the negotiation area. */
    static final SpotSpec DUEL_EXIT = spot("nordtal", 103.5, 68.0, 88.5, 90f, 0f);

    static final List<WheelBlockSpec> WHEEL_BLOCKS =
            List.of(wheelBlock("nordtal", 3978, 75, 2171), wheelBlock("nordtal", 3978, 74, 2172));

    static final SpotSpec FIRST_JOIN_SPAWN = spot("nordtal", 106.5, 68.0, 88.5, 0f, 0f);
    static final List<AdvancementAwardSpec> ADVANCEMENT_AWARDS = List.of(
            award("minecraft:story/mine_stone", 2),
            award("minecraft:story/upgrade_tools", 2),
            award("minecraft:story/smelt_iron", 2),
            award("minecraft:story/iron_tools", 2),
            award("minecraft:husbandry/plant_seed", 2),
            award("minecraft:husbandry/breed_an_animal", 2),
            award("minecraft:story/mine_diamond", 4),
            award("minecraft:story/shiny_gear", 4),
            award("minecraft:story/enchant_item", 4),
            award("minecraft:husbandry/make_a_sign_glow", 4),
            award("minecraft:adventure/trade", 4),
            award("minecraft:nether/root", 6),
            award("minecraft:nether/obtain_blaze_rod", 6),
            award("minecraft:nether/find_fortress", 6),
            award("minecraft:nether/obtain_crying_obsidian", 6),
            award("minecraft:adventure/kill_a_mob", 6),
            award("minecraft:end/root", 8),
            award("minecraft:nether/obtain_ancient_debris", 8),
            award("minecraft:adventure/hero_of_the_village", 8),
            award("minecraft:end/find_end_city", 8),
            award("minecraft:end/kill_dragon", 10),
            award("minecraft:nether/netherite_armor", 10));

    static final List<WheelPrizeSpec> WHEEL_PRIZES = List.of(
            item("minecraft:cooked_beef", 32, 120),
            item("minecraft:oak_log", 64, 110),
            item("minecraft:coal", 32, 110),
            item("minecraft:torch", 64, 100),
            item("minecraft:stone_bricks", 128, 90),
            item("minecraft:oak_sapling", 16, 60),
            item("minecraft:bread", 32, 60),
            item("minecraft:glass", 64, 50),
            item("minecraft:iron_ingot", 32, 70),
            item("minecraft:redstone", 64, 50),
            item("minecraft:lapis_lazuli", 32, 40),
            item("minecraft:enchanted_book", 1, 40),
            item("minecraft:golden_apple", 4, 30),
            item("minecraft:experience_bottle", 16, 30),
            item("minecraft:ancient_debris", 2, 12),
            item("minecraft:shulker_shell", 2, 10),
            item("minecraft:end_crystal", 2, 8),
            item("minecraft:nether_star", 1, 4),
            item("minecraft:elytra", 1, 3),
            item("minecraft:totem_of_undying", 1, 3),
            item("minecraft:heart_of_the_sea", 1, 3),
            item("minecraft:vex_armor_trim_smithing_template", 1, 3),
            item("minecraft:buried_mineshaft_map", 1, 60, "minecraft:on_mineshaft_maps"));

    /** Every default kit wears the same armour and food, so only the weapon decides. */
    private static final List<DuelLoadoutItemSpec> DUEL_ARMOUR = List.of(
            loadoutItem("minecraft:iron_helmet", 1),
            loadoutItem("minecraft:iron_chestplate", 1),
            loadoutItem("minecraft:iron_leggings", 1),
            loadoutItem("minecraft:iron_boots", 1),
            loadoutItem("minecraft:cooked_beef", 8));

    static final List<DuelKitSpec> DUEL_KITS = List.of(
            kit("Sword", "Schwert", "minecraft:iron_sword", "minecraft:shield", 1),
            kit("Bow", "Bogen", "minecraft:bow", "minecraft:arrow", 64),
            kit("Axe", "Axt", "minecraft:iron_axe", "minecraft:shield", 1),
            kit("Trident", "Dreizack", "minecraft:trident", null, 0));

    private DefaultSmp() {}

    private static SpawnRegionSpec region(
            final String name,
            final String world,
            final int minX,
            final int minY,
            final int minZ,
            final int maxX,
            final int maxY,
            final int maxZ) {
        final Map<String, Object> values = new LinkedHashMap<>();
        values.put("name", name);
        values.put("world", world);
        values.put("min-y", minY);
        values.put("max-y", maxY);
        values.put("corners", rectangle(minX, minZ, maxX, maxZ));
        return Specs.createUnsafe(SpawnRegionSpec.class, values);
    }

    private static BoardSpec board(
            final String kind, final String world, final double x, final double y, final double z, final float yaw) {
        final Map<String, Object> values = new LinkedHashMap<>();
        values.put("kind", kind);
        values.put("world", world);
        values.put("x", x);
        values.put("y", y);
        values.put("z", z);
        values.put("yaw", yaw);
        return Specs.createUnsafe(BoardSpec.class, values);
    }

    private static DuelAreaSpec area(
            final String name,
            final String world,
            final int minX,
            final int minY,
            final int minZ,
            final int maxX,
            final int maxY,
            final int maxZ) {
        final Map<String, Object> values = new LinkedHashMap<>();
        values.put("name", name);
        values.put("world", world);
        values.put("min-y", minY);
        values.put("max-y", maxY);
        values.put("corners", rectangle(minX, minZ, maxX, maxZ));
        return Specs.createUnsafe(DuelAreaSpec.class, values);
    }

    private static List<CustomBorderSpec.Corner> rectangle(
            final int minX, final int minZ, final int maxX, final int maxZ) {
        return List.of(corner(minX, minZ), corner(maxX, minZ), corner(maxX, maxZ), corner(minX, maxZ));
    }

    private static WheelBlockSpec wheelBlock(final String world, final int x, final int y, final int z) {
        final Map<String, Object> values = new LinkedHashMap<>();
        values.put("world", world);
        values.put("x", x);
        values.put("y", y);
        values.put("z", z);
        return Specs.createUnsafe(WheelBlockSpec.class, values);
    }

    private static DuelKitSpec kit(
            final String name,
            final String nameDe,
            final String weapon,
            final @Nullable String companion,
            final int companionAmount) {
        final List<DuelLoadoutItemSpec> loadout = new ArrayList<>();
        loadout.add(loadoutItem(weapon, 1));
        if (companion != null) {
            loadout.add(loadoutItem(companion, companionAmount));
        }
        loadout.addAll(DUEL_ARMOUR);
        final Map<String, Object> values = new LinkedHashMap<>();
        values.put("name", name);
        values.put("name-de", nameDe);
        values.put("icon", weapon);
        values.put("loadout", List.copyOf(loadout));
        return Specs.createUnsafe(DuelKitSpec.class, values);
    }

    private static SpotSpec spot(
            final String world, final double x, final double y, final double z, final float yaw, final float pitch) {
        final Map<String, Object> values = new LinkedHashMap<>();
        values.put("world", world);
        values.put("x", x);
        values.put("y", y);
        values.put("z", z);
        values.put("yaw", yaw);
        values.put("pitch", pitch);
        return Specs.createUnsafe(SpotSpec.class, values);
    }

    private static AdvancementAwardSpec award(final String advancement, final int aura) {
        final Map<String, Object> values = new LinkedHashMap<>();
        values.put("advancement", advancement);
        values.put("aura", aura);
        values.put("spins", 0);
        return Specs.createUnsafe(AdvancementAwardSpec.class, values);
    }

    private static WheelPrizeSpec item(final String item, final int amount, final int weight) {
        return item(item, amount, weight, "");
    }

    private static WheelPrizeSpec item(final String item, final int amount, final int weight, final String structure) {
        return Specs.createUnsafe(
                WheelPrizeSpec.class,
                Map.of("item", item, "amount", amount, "weight", weight, "data", "", "structure", structure));
    }

    private static DuelLoadoutItemSpec loadoutItem(final String item, final int amount) {
        final Map<String, Object> values = new LinkedHashMap<>();
        values.put("item", item);
        values.put("amount", amount);
        return Specs.createUnsafe(DuelLoadoutItemSpec.class, values);
    }
}
