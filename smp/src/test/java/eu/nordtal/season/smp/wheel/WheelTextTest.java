package eu.nordtal.season.smp.wheel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.document.AppliedDocuments;
import eu.nordtal.season.messagerendering.GameLines;
import eu.nordtal.season.messagerendering.MessageRenderer;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.messages.document.Sent;
import eu.nordtal.season.messages.value.GameContent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

class WheelTextTest {

    private static final AppliedDocuments DOCUMENTS =
            new AppliedDocuments(WheelTextTest.class.getClassLoader(), Set.of("smp"));

    private static final MessageRenderer RENDERER = MessageRenderer.of(
                    Messages.load("messages/database", Locale.ENGLISH, Locale.GERMAN))
            .reading(DOCUMENTS);

    @Test
    void theWheelNamesItsPrizeInTheClientsOwnLanguage() {
        for (final Locale locale : List.of(Locale.ENGLISH, Locale.GERMAN)) {
            final Component rendered = RENDERER.format(
                    locale, ItemHandout.WON.with(new ItemHandout.Won(3, GameContent.of("block.minecraft.stone"))));
            final List<Component> parts = new ArrayList<>();
            flatten(rendered, parts);
            assertTrue(
                    parts.stream()
                            .anyMatch(part -> part instanceof final TranslatableComponent translatable
                                    && "block.minecraft.stone".equals(translatable.key())),
                    locale + ": the item has to arrive as a translatable component. It came out as " + rendered);
        }
    }

    @Test
    void aWonItemWithACustomNameIsCalledByIt() {
        final Component name = Component.text("Old ").append(Component.text("Faithful"));
        for (final Locale locale : List.of(Locale.ENGLISH, Locale.GERMAN)) {
            final String line = PlainTextComponentSerializer.plainText()
                    .serialize(RENDERER.format(
                            locale,
                            ItemHandout.WON.with(new ItemHandout.Won(
                                    1, ItemHandout.named(name, null, "item.minecraft.diamond_sword")))));
            assertTrue(line.contains("1 × Old Faithful"), locale + ": the custom name is missing in " + line);
            assertFalse(line.contains("Diamond Sword"), locale + ": the material is named in " + line);
        }
    }

    @Test
    void aWonItemWithoutACustomNameKeepsItsMaterialsName() {
        assertEquals(
                GameContent.of("item.minecraft.diamond_sword"),
                ItemHandout.named(null, null, "item.minecraft.diamond_sword"));
    }

    @Test
    void aCustomNameComesBeforeAnItemNameOfItsOwn() {
        assertEquals(
                GameLines.of(Component.text("Old Faithful")),
                ItemHandout.named(
                        Component.text("Old Faithful"), Component.text("Ruby Blade"), "item.minecraft.diamond_sword"));
    }

    @Test
    void anItemNameOfItsOwnComesBeforeTheMaterialsName() {
        assertEquals(
                GameLines.of(Component.text("Ruby Blade")),
                ItemHandout.named(null, Component.text("Ruby Blade"), "item.minecraft.diamond_sword"));
    }

    @Test
    void theSpinsLeftNameTheirCountThroughTheTerm() {
        assertTrue(plain(Wheel.NONE.with(new Wheel.NoSpin(0))).equals("No spins left today."));
        assertTrue(plain(Wheel.NONE.with(new Wheel.NoSpin(1))).endsWith("Still waiting: 1 extra spin."));
        assertTrue(plain(Wheel.NONE.with(new Wheel.NoSpin(4))).endsWith("Still waiting: 4 extra spins."));
        assertEquals("You have no spins.", plain(Wheel.AVAILABLE.with(new Wheel.Available(0))));
        assertEquals("You have 1 spin.", plain(Wheel.AVAILABLE.with(new Wheel.Available(1))));
        assertEquals("You have 5 spins.", plain(Wheel.AVAILABLE.with(new Wheel.Available(5))));
    }

    @Test
    void theSpinCounterNamesEachCountInNaturalWords() {
        assertEquals(
                "Noch 3 Spins",
                Wheel.texts(RENDERER, DOCUMENTS, Locale.GERMAN, 3).spins());
        assertEquals(
                "Noch 1 Spin",
                Wheel.texts(RENDERER, DOCUMENTS, Locale.GERMAN, 1).spins());
        assertEquals(
                "Keine Spins mehr",
                Wheel.texts(RENDERER, DOCUMENTS, Locale.GERMAN, 0).spins());
        assertEquals(
                "Keine Spins mehr",
                Wheel.texts(RENDERER, DOCUMENTS, Locale.GERMAN, 0).none());
        assertEquals(
                "2 spins left",
                Wheel.texts(RENDERER, DOCUMENTS, Locale.ENGLISH, 2).spins());
        assertEquals(
                "No spins left",
                Wheel.texts(RENDERER, DOCUMENTS, Locale.ENGLISH, 0).spins());
    }

    private static String plain(final Sent<?> sent) {
        return PlainTextComponentSerializer.plainText().serialize(RENDERER.format(Locale.ENGLISH, sent));
    }

    private static void flatten(final Component component, final List<Component> out) {
        out.add(component);
        component.children().forEach(child -> flatten(child, out));
    }
}
