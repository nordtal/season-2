package eu.nordtal.season.smp.npc;

import eu.nordtal.season.smp.milestone.Objective;
import io.papermc.paper.advancement.AdvancementDisplay;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.Predicate;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.advancement.Advancement;
import org.jspecify.annotations.Nullable;

/** Resolves the 16 by 16 Minecraft item icons shown beside {@link ObjectiveDialog} rows. */
final class ObjectiveIcons {

    private ObjectiveIcons() {}

    /**
     * Resolves the rendered 16 by 16 Minecraft item material for {@code objective}.
     * Uses the accepted material, block/mob subject or advancement icon, with a type-appropriate item fallback.
     */
    static Material material(
            final Objective objective,
            final Function<NamespacedKey, @Nullable Material> advancementIcon,
            final Predicate<Material> renderable) {
        return switch (objective.type()) {
            case HAND_IN -> firstItemMaterial(objective.items(), Material.CHEST, renderable);
            case ADVANCEMENT -> {
                final @Nullable Material icon =
                        objective.advancementKey().map(advancementIcon).orElse(null);
                yield icon != null && renderable.test(icon) ? icon : Material.KNOWLEDGE_BOOK;
            }
            case STATISTIC -> statisticMaterial(objective, renderable);
        };
    }

    /** Returns whether {@code material} is a non-air item that the client can render in a dialog item body. */
    static boolean isServerItem(final Material material) {
        return !material.isAir() && material.isItem();
    }

    /** Looks up the Bukkit advancement's display icon material when a server is running, or null otherwise. */
    static @Nullable Material advancementIconMaterial(final NamespacedKey key) {
        try {
            final @Nullable Advancement advancement = Bukkit.getAdvancement(key);
            if (advancement == null) {
                return null;
            }
            final @Nullable AdvancementDisplay display = advancement.getDisplay();
            if (display == null) {
                return null;
            }
            return display.icon().getType();
        } catch (final RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    private static Material statisticMaterial(final Objective objective, final Predicate<Material> renderable) {
        if (objective.statistic().toLowerCase(Locale.ROOT).contains("kill")) {
            if (objective.subjects().size() == 1) {
                final @Nullable Material head = mobHead(objective.subjects().getFirst());
                if (head != null) {
                    return head;
                }
            }
            return Material.IRON_SWORD;
        }
        return firstItemMaterial(objective.subjects(), Material.IRON_PICKAXE, renderable);
    }

    private static Material firstItemMaterial(
            final List<String> names, final Material fallback, final Predicate<Material> renderable) {
        for (final String name : names) {
            final @Nullable Material parsed = parseMaterial(name);
            if (parsed != null && renderable.test(parsed)) {
                return parsed;
            }
        }
        return fallback;
    }

    private static @Nullable Material parseMaterial(final String raw) {
        final String trimmed = raw.trim();
        final String stripped = trimmed.startsWith("minecraft:") ? trimmed.substring("minecraft:".length()) : trimmed;
        final @Nullable Material matched = Material.matchMaterial(stripped);
        return matched != null ? matched : Material.matchMaterial(trimmed);
    }

    private static @Nullable Material mobHead(final String rawSubject) {
        final String stripped = rawSubject.trim().toUpperCase(Locale.ROOT).replace("MINECRAFT:", "");
        return switch (stripped) {
            case "ZOMBIE" -> Material.ZOMBIE_HEAD;
            case "SKELETON" -> Material.SKELETON_SKULL;
            case "CREEPER" -> Material.CREEPER_HEAD;
            case "WITHER_SKELETON" -> Material.WITHER_SKELETON_SKULL;
            case "PIGLIN" -> Material.PIGLIN_HEAD;
            case "ENDER_DRAGON" -> Material.DRAGON_HEAD;
            default -> null;
        };
    }
}
