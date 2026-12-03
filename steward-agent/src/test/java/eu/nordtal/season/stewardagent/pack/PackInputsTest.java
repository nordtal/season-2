package eu.nordtal.season.stewardagent.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.messages.AdminBlock;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.messages.Tone;
import eu.nordtal.season.messages.context.MessageEnvironment;
import eu.nordtal.season.messages.context.NetworkContext;
import eu.nordtal.season.messages.context.SeasonContext;
import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.packbuilder.json.Json;
import eu.nordtal.season.packbuilder.wheel.WheelPack;
import eu.nordtal.season.settings.MemorySettingStore;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The prizes come from an admin, else from what smp published, else from the release.
 * The pack sees item and amount.
 */
class PackInputsTest {

    @TempDir
    Path dir;

    private final MemorySettingStore settings = new MemorySettingStore();

    private Path shipped() throws IOException {
        return Files.writeString(dir.resolve("wheel-prizes.json"), "[{\"item\":\"stone\",\"amount\":64}]");
    }

    @Test
    void anAdminsPrizesComeFirstAndKeepOnlyWhatThePackDraws() throws IOException {
        settings.publish(
                "smp", "wheel", "{}", "{\"wheel-prizes\":[{\"item\":\"dirt\",\"amount\":3}]}", List.of(), true);
        settings.set("smp", "wheel", "wheel-prizes", "[{\"item\":\"diamond\",\"weight\":5,\"data\":\"x\"}]");

        assertEquals("[{\"item\":\"diamond\",\"amount\":1}]", PackInputs.prizes(settings, shipped()));
    }

    @Test
    void withoutAnAdminsPrizesSmpsPublishedDefaultsCount() throws IOException {
        settings.publish(
                "smp", "wheel", "{}", "{\"wheel-prizes\":[{\"item\":\"dirt\",\"amount\":3}]}", List.of(), true);

        assertEquals("[{\"item\":\"dirt\",\"amount\":3}]", PackInputs.prizes(settings, shipped()));
    }

    @Test
    void anSmpThatNeverStartedGetsTheReleasesPrizes() throws IOException {
        assertEquals("[{\"item\":\"stone\",\"amount\":64}]", PackInputs.prizes(settings, shipped()));
    }

    @Test
    void thePrizesAsTheDatabaseSpellsThemDrawTheSamePack() {
        final PackInputs built =
                new PackInputs("[{\"item\":\"diamond\",\"amount\":2}]", "{}", Map.of("de", "Drehen"), "{}", "{}");
        final PackInputs stored =
                new PackInputs("[{\"item\": \"diamond\", \"amount\": 2}]", "", Map.of("de", "Drehen"), "{}", "{}");
        final PackInputs reordered =
                new PackInputs("[{\"amount\": 2, \"item\": \"diamond\"}]", "", Map.of("de", "Drehen"), "{}", "{}");

        assertTrue(stored.drawsSame(built));
        assertTrue(reordered.drawsSame(built));
        assertFalse(built.drawsSame(
                new PackInputs("[{\"item\":\"diamond\",\"amount\":3}]", "{}", Map.of("de", "Drehen"), "{}", "{}")));
    }

    @Test
    void anotherArtworkDrawsAnotherPack() {
        final String npc = "00000000-0000-0000-0000-0000000000aa";
        final PackInputs before = new PackInputs("[]", "{}", Map.of("de", "Drehen"), "{}", "{}");
        final PackInputs after = new PackInputs(
                "[]",
                "{}",
                Map.of("de", "Drehen"),
                "{}",
                "{\"" + npc + "\": \"00000000-0000-0000-0000-0000000000cc\"}");

        assertFalse(after.drawsSame(before));
        assertTrue(after.drawsSame(after));
    }

    @Test
    void expandSpinButtonResolvesAdminBlocksAndEnvironmentGlobals() {
        final Messages messages = Messages.load(
                        PackInputsTest.class.getClassLoader(), List.of("messages/terms"), Locale.ENGLISH, Locale.GERMAN)
                .within(MessageEnvironment.of(
                        "smp",
                        new SeasonContext(9, "Season 9"),
                        new NetworkContext("Nordtal", "play.nordtal.eu", "discord.gg/test"),
                        ZoneId.of("Europe/Berlin"),
                        Tone::hex));
        messages.adminBlocks(List.of(new AdminBlock(
                "snippets.spin", "Spin", List.of(), Map.of("en", "Spin {season.name}", "de", "Dreh {season.name}"))));
        final Document wheel = Document.decode("""
                {"parts":[{"type":"TEXT","slot":"spin-button","lines":[{"text":{"en":"{@snippets.spin}","de":"{@snippets.spin}"}}]}]}""");

        final Document expanded = PackInputs.expandSpinButton(wheel, messages);
        assertEquals(
                Map.of("de", "Dreh Season 9", "en", "Spin Season 9"),
                WheelPack.labels(Json.parse(expanded.json().getBytes(StandardCharsets.UTF_8))));
    }
}
