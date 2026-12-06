package eu.nordtal.season.papercommon.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import eu.nordtal.season.database.game.GameCatalogue;
import java.lang.reflect.Proxy;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.NamespacedKey;
import org.bukkit.advancement.Advancement;
import org.junit.jupiter.api.Test;

class GameDataExportTest {

    @Test
    void customEnchantmentDescriptionFallbackResolvesToReadableEnglishName() {
        final Component description = Component.translatable("enchantment.nordtal.tunnel_miner", "Tunnel Miner");
        assertEquals(
                "Tunnel Miner",
                GameDataExport.descriptionText(
                        description, "enchantment.nordtal.tunnel_miner", PlainTextComponentSerializer.plainText()));
    }

    @Test
    void untranslatedKeyWithoutFallbackReturnsNull() {
        final Component bare = Component.translatable("enchantment.nordtal.unknown");
        assertNull(GameDataExport.descriptionText(
                bare, "enchantment.nordtal.unknown", PlainTextComponentSerializer.plainText()));
    }

    @Test
    void recipeAdvancementsAreExportedIntoTheUnfilteredCatalogue() {
        final Advancement recipe = advancement("recipes/decorations/torch");
        final Advancement root = advancement("story/root");

        final List<GameCatalogue.Entry> exported =
                GameDataExport.advancements(List.of(root, recipe).iterator());

        assertEquals(
                List.of("minecraft:recipes/decorations/torch", "minecraft:story/root"),
                exported.stream().map(GameCatalogue.Entry::id).toList());
    }

    private static Advancement advancement(final String path) {
        final NamespacedKey key = NamespacedKey.minecraft(path);
        return (Advancement) Proxy.newProxyInstance(
                Advancement.class.getClassLoader(),
                new Class<?>[] {Advancement.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getKey" -> key;
                    case "getDisplay", "getParent" -> null;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
