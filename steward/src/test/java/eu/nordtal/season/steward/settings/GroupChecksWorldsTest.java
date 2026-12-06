package eu.nordtal.season.steward.settings;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import eu.nordtal.season.database.setting.SettingRule;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.settings.MemorySettingStore;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

class GroupChecksWorldsTest {

    private static final SettingStore.Group WORLDS =
            new SettingStore.Group("smp", "worlds", "{}", "{}", List.of(), false, null, Instant.EPOCH);

    @Test
    void refusesExtraWorldMatchingEffectiveCoreWorldAndInvalidEntriesWithFieldBreach() {
        final MemorySettingStore store = new MemorySettingStore();

        assertDoesNotThrow(() -> GroupChecks.check(
                WORLDS,
                candidate(
                        "nordtal",
                        "hell",
                        "nordtal_the_end",
                        List.of("nordtal_nether", "event_arena"),
                        List.of("Incendium")),
                store));

        final SettingsRefusal coreClash = assertThrows(
                SettingsRefusal.class,
                () -> GroupChecks.check(
                        WORLDS,
                        candidate("nordtal", "hell", "nordtal_the_end", List.of("hell"), List.of("Incendium")),
                        store));
        assertNotNull(coreClash.breach());
        assertEquals("extra-worlds", Objects.requireNonNull(coreClash.breach()).setting());
        assertEquals(
                SettingRule.UNIQUE, Objects.requireNonNull(coreClash.breach()).rule());
        assertEquals("hell", Objects.requireNonNull(coreClash.breach()).value());

        final SettingsRefusal badWorld = assertThrows(
                SettingsRefusal.class,
                () -> GroupChecks.check(
                        WORLDS,
                        candidate("nordtal", "nordtal_nether", "nordtal_the_end", List.of("Event Arena"), List.of()),
                        store));
        assertEquals("extra-worlds", Objects.requireNonNull(badWorld.breach()).setting());
        assertEquals(
                SettingRule.VALID, Objects.requireNonNull(badWorld.breach()).rule());

        final SettingsRefusal badPack = assertThrows(
                SettingsRefusal.class,
                () -> GroupChecks.check(
                        WORLDS,
                        candidate("nordtal", "nordtal_nether", "nordtal_the_end", List.of(), List.of("Terra\tlith")),
                        store));
        assertEquals(
                "required-datapacks", Objects.requireNonNull(badPack.breach()).setting());
        assertEquals(SettingRule.VALID, Objects.requireNonNull(badPack.breach()).rule());
    }

    private static JsonObject candidate(
            final String nordtal,
            final String nether,
            final String end,
            final List<String> extras,
            final List<String> packs) {
        final JsonObject tree = new JsonObject();
        tree.addProperty("world-nordtal", nordtal);
        tree.addProperty("world-nether", nether);
        tree.addProperty("world-end", end);
        final JsonArray extraArray = new JsonArray();
        extras.forEach(extraArray::add);
        tree.add("extra-worlds", extraArray);
        final JsonArray packArray = new JsonArray();
        packs.forEach(packArray::add);
        tree.add("required-datapacks", packArray);
        return tree;
    }
}
