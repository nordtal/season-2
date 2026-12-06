package eu.nordtal.season.papercommon.game;

import eu.nordtal.season.database.game.GameCatalogue;
import io.papermc.paper.advancement.AdvancementDisplay;
import io.papermc.paper.datapack.Datapack;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.tag.Tag;
import io.papermc.paper.text.PaperComponents;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Keyed;
import org.bukkit.Registry;
import org.bukkit.Server;
import org.bukkit.Statistic;
import org.bukkit.World;
import org.bukkit.advancement.Advancement;
import org.bukkit.damage.DamageType;
import org.bukkit.enchantments.Enchantment;
import org.jspecify.annotations.Nullable;

/**
 * Reads every registry that the pickers offer, and the server's worlds, into one {@link GameCatalogue}.
 * English is the server's en_us.
 * Recipe advancements are left out.
 */
public final class GameDataExport {

    private static final List<Component> DEATH_ARGUMENTS =
            List.of(Component.text("Someone"), Component.text("something"));

    private static final class ServerPlain {
        private static final PlainTextComponentSerializer INSTANCE = PlainTextComponentSerializer.builder()
                .flattener(PaperComponents.flattener())
                .build();
    }

    private GameDataExport() {}

    /** Reads every registry on the main thread, after the server has loaded its datapacks. */
    public static GameCatalogue read(final Server server, final Consumer<String> warn) {
        final Map<String, List<GameCatalogue.Entry>> registries = new LinkedHashMap<>();
        final Map<String, List<GameCatalogue.Tag>> tags = new LinkedHashMap<>();
        final RegistryAccess access = RegistryAccess.registryAccess();
        named("item", access.getRegistry(RegistryKey.ITEM), registries, tags, warn);
        named("block", access.getRegistry(RegistryKey.BLOCK), registries, tags, warn);
        named("entity_type", access.getRegistry(RegistryKey.ENTITY_TYPE), registries, tags, warn);
        named("enchantment", access.getRegistry(RegistryKey.ENCHANTMENT), registries, tags, warn);
        named("biome", access.getRegistry(RegistryKey.BIOME), registries, tags, warn);
        named("mob_effect", access.getRegistry(RegistryKey.MOB_EFFECT), registries, tags, warn);
        named("sound_event", access.getRegistry(RegistryKey.SOUND_EVENT), registries, tags, warn);
        registries.put("damage_type", damageTypes(access.getRegistry(RegistryKey.DAMAGE_TYPE)));
        tags.put("damage_type", tagsOf(access.getRegistry(RegistryKey.DAMAGE_TYPE), warn));
        registries.put("statistic", statistics(warn));
        registries.put("advancement", advancements(server.advancementIterator()));
        final List<String> datapacks = server.getDatapackManager().getEnabledPacks().stream()
                .map(Datapack::getName)
                .sorted()
                .toList();
        final List<String> worlds = new ArrayList<>();
        final Map<String, GameCatalogue.WorldHeight> worldHeights = new LinkedHashMap<>();
        for (final World world : server.getWorlds()) {
            worlds.add(world.getName());
            worldHeights.put(
                    world.getName(), new GameCatalogue.WorldHeight(world.getMinHeight(), world.getMaxHeight()));
        }
        return new GameCatalogue(
                server.getMinecraftVersion(),
                datapacks,
                registries,
                tags,
                List.copyOf(worlds),
                Map.copyOf(worldHeights));
    }

    private static <T extends Keyed> void named(
            final String name,
            final Registry<T> registry,
            final Map<String, List<GameCatalogue.Entry>> registries,
            final Map<String, List<GameCatalogue.Tag>> tags,
            final Consumer<String> warn) {
        final List<GameCatalogue.Entry> entries = new ArrayList<>();
        registry.stream().forEach(value -> {
            final String key = keyOf(value);
            entries.add(GameCatalogue.Entry.named(value.getKey().toString(), key, nameOf(value, key)));
        });
        entries.sort(Comparator.comparing(GameCatalogue.Entry::id));
        registries.put(name, entries);
        tags.put(name, tagsOf(registry, warn));
    }

    private static List<GameCatalogue.Entry> damageTypes(final Registry<DamageType> registry) {
        return registry.stream()
                .map(type -> {
                    // A damage type is named by its death message, whose key suffix is the type's key.
                    final String key = "death.attack." + type.getTranslationKey();
                    return GameCatalogue.Entry.named(type.getKey().toString(), key, textOf(key, DEATH_ARGUMENTS));
                })
                .sorted(Comparator.comparing(GameCatalogue.Entry::id))
                .toList();
    }

    private static <T extends Keyed> List<GameCatalogue.Tag> tagsOf(
            final Registry<T> registry, final Consumer<String> warn) {
        final List<GameCatalogue.Tag> found = new ArrayList<>();
        try {
            for (final Tag<T> tag : registry.getTags()) {
                found.add(new GameCatalogue.Tag(
                        tag.tagKey().key().asString(),
                        tag.values().stream()
                                .map(value -> value.key().asString())
                                .sorted()
                                .toList()));
            }
        } catch (final UnsupportedOperationException noTags) {
            warn.accept("registry tags not exported: cause=" + noTags.getMessage());
        }
        found.sort(Comparator.comparing(GameCatalogue.Tag::id));
        return found;
    }

    private static List<GameCatalogue.Entry> statistics(final Consumer<String> warn) {
        final Map<Statistic, String> vanilla = vanillaStatistics(warn);
        final List<GameCatalogue.Entry> entries = new ArrayList<>();
        for (final Statistic statistic : Registry.STATISTIC) {
            final String subject = switch (statistic.getType()) {
                case UNTYPED -> null;
                case ITEM -> "item";
                case BLOCK -> "block";
                case ENTITY -> "entity_type";
            };
            final String id = vanilla.get(statistic);
            final String key = id == null ? null : (subject == null ? "stat." : "stat_type.") + id.replace(':', '.');
            entries.add(new GameCatalogue.Entry(
                    statistic.getKey().toString(),
                    key,
                    statisticText(statistic, key),
                    null,
                    null,
                    null,
                    null,
                    null,
                    subject));
        }
        entries.sort(Comparator.comparing(GameCatalogue.Entry::id));
        return entries;
    }

    /**
     * Returns the statistics by their vanilla id, for example {@code minecraft:mined}.
     * The API has no translation key, so this reads the server's mapping.
     */
    private static Map<Statistic, String> vanillaStatistics(final Consumer<String> warn) {
        final Map<Statistic, String> ids = new HashMap<>();
        try {
            final Class<?> type = Class.forName("org.bukkit.craftbukkit.CraftStatistic");
            final Field key = type.getDeclaredField("key");
            final Field bukkit = type.getDeclaredField("bukkit");
            key.setAccessible(true);
            bukkit.setAccessible(true);
            for (final Object constant : type.getEnumConstants()) {
                if (bukkit.get(constant) instanceof Statistic statistic && key.get(constant) != null) {
                    ids.put(statistic, String.valueOf(key.get(constant)));
                }
            }
        } catch (final ReflectiveOperationException | RuntimeException changed) {
            warn.accept("statistic mapping unreadable, statistics exported without names: cause=" + changed);
        }
        return ids;
    }

    private static List<GameCatalogue.Entry> advancements(final Iterator<Advancement> all) {
        final List<GameCatalogue.Entry> entries = new ArrayList<>();
        all.forEachRemaining(advancement -> {
            if (advancement.getKey().getKey().startsWith("recipes/")) {
                return;
            }
            final AdvancementDisplay display = advancement.getDisplay();
            final Advancement parent = advancement.getParent();
            final String parentId = parent == null ? null : parent.getKey().toString();
            if (display == null) {
                entries.add(new GameCatalogue.Entry(
                        advancement.getKey().toString(), null, null, parentId, null, null, null, null, null));
                return;
            }
            final Component title = display.title();
            entries.add(new GameCatalogue.Entry(
                    advancement.getKey().toString(),
                    title instanceof TranslatableComponent translatable ? translatable.key() : null,
                    ServerPlain.INSTANCE.serialize(title),
                    parentId,
                    ServerPlain.INSTANCE.serialize(display.description()),
                    display.frame().name().toLowerCase(Locale.ROOT),
                    display.icon().getType().getKey().toString(),
                    display.isHidden(),
                    null));
        });
        entries.sort(Comparator.comparing(GameCatalogue.Entry::id));
        return entries;
    }

    private static @Nullable String keyOf(final Object value) {
        if (value instanceof net.kyori.adventure.translation.Translatable translatable) {
            return translatable.translationKey();
        }
        return null;
    }

    /** Returns the English name of a registry entry, falling back to an enchantment's own description when custom. */
    static @Nullable String nameOf(final Object value, final @Nullable String key) {
        final String text = textOf(key, List.of());
        if (text != null) {
            return text;
        }
        if (value instanceof Enchantment enchantment) {
            return descriptionText(enchantment.description(), key, ServerPlain.INSTANCE);
        }
        return null;
    }

    /** Flattens {@code description} to English text, or returns null when it resolves only to {@code key} or blank. */
    static @Nullable String descriptionText(
            final Component description, final @Nullable String key, final PlainTextComponentSerializer serializer) {
        final String rendered = serializer.serialize(description);
        return rendered.isBlank() || rendered.equals(key) ? null : rendered;
    }

    /**
     * Returns the English name of a statistic, for example {@code Times Mined}.
     * A statistic that the game words as a sentence takes its name from the key.
     */
    private static @Nullable String statisticText(final Statistic statistic, final @Nullable String key) {
        final String text = textOf(key, List.of());
        if (text == null || text.equals(textOf(key, List.of(Component.text("1"), Component.text("2"))))) {
            return text;
        }
        final String words = statistic.getKey().getKey().replace('_', ' ');
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    /** Returns the English text of {@code key} in the server's language, or null if it has none. */
    private static @Nullable String textOf(final @Nullable String key, final List<Component> arguments) {
        if (key == null) {
            return null;
        }
        final String text = ServerPlain.INSTANCE.serialize(Component.translatable(key, arguments));
        return text.isBlank() || text.equals(key) ? null : text;
    }
}
