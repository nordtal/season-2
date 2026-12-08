package eu.nordtal.season.steward.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.settings.Environment;
import eu.nordtal.season.settings.Group;
import eu.nordtal.season.settings.MemorySettingStore;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;

class SettingsDocumentTest {

    private static final Group<ExampleGroupSpec> EXAMPLE = Group.of("example", ExampleGroupSpec.class);

    private final MemorySettingStore store = new MemorySettingStore();

    private SettingsDocument document() throws Exception {
        store.settings("smp").load(EXAMPLE);
        final SettingStore.Group group = store.group("smp", "example").orElseThrow();
        return SettingsDocument.of(group, store.overrides(List.of("smp")), NAMES::get);
    }

    private static final Map<String, String> NAMES = Map.of("example.kind.counted", "Counted");

    @Test
    void theDocumentReturnsTypedValuesOverDefaultsAndListsOverriddenPaths() throws Exception {
        store.set("smp", "example", "motd", "Welcome");

        final SettingsDocument.Document doc = document().document();

        assertEquals("Welcome", doc.values().get("motd").getAsString());
        assertEquals(20, doc.values().get("max-players").getAsInt());
        assertEquals("msg", doc.values().getAsJsonArray("allowlist").get(0).getAsString());
        assertEquals(List.of("motd"), doc.overriddenPaths());
    }

    @Test
    void choiceLabelsCarryBundleNamesAndIconsBySchemaPath() throws Exception {
        final Map<String, SettingsDocument.ChoiceLabels> labels =
                Objects.requireNonNull(document().document().choiceLabels());
        final SettingsDocument.ChoiceLabels kinds = Objects.requireNonNull(labels.get("stages.kind"));

        assertEquals(Map.of("COUNTED", "Counted"), kinds.names(), "a value its bundle does not name has no name");
        assertEquals(Map.of("COUNTED", "minecraft:clock", "GIVEN", "minecraft:chest"), kinds.icons());
    }

    @Test
    void aStoredSectionLackingAFieldReceivesItsTemplateDefault() throws Exception {
        store.set("smp", "example", "stages", "[{\"key\":\"first\"}]");

        final JsonObject stage =
                document().document().values().getAsJsonArray("stages").get(0).getAsJsonObject();

        assertEquals("COUNTED", stage.get("kind").getAsString());
        assertEquals("first", stage.get("key").getAsString());
    }

    @Test
    void aStoredSectionWithARemovedFieldStripsItOnReadAndSavesCleanly() throws Exception {
        store.set("smp", "example", "stages", "[{\"key\":\"first\",\"kind\":\"COUNTED\",\"role\":\"obsolete\"}]");

        final SettingsDocument doc = document();
        final JsonArray stages = doc.document().values().getAsJsonArray("stages");
        final JsonObject stage = stages.get(0).getAsJsonObject();

        assertFalse(stage.has("role"));
        assertEquals("first", stage.get("key").getAsString());

        final JsonObject changes = new JsonObject();
        changes.add("stages", stages);
        final Map<String, String> rows = doc.rowsFor(changes);
        assertFalse(Objects.requireNonNull(rows.get("stages")).contains("role"));
    }

    @Test
    void aSecretIsStrippedFromTypedValuesAndRefusedOnWrite() throws Exception {
        final SettingsDocument.Document doc = document().document();

        assertFalse(doc.values().has("token"));
        assertNotNull(doc.revision());
    }

    @Test
    void aValueBackAtItsDefaultRemovesItsRow() throws Exception {
        final JsonObject changes = new JsonObject();
        changes.addProperty("max-players", 20);
        changes.addProperty("motd", "Welcome");

        final Map<String, String> rows = document().rowsFor(changes);

        assertNull(rows.get("max-players"));
        assertTrue(rows.containsKey("max-players"));
        assertEquals("\"Welcome\"", rows.get("motd"));
    }

    @Test
    void anExplicitResetRemovesAStoredOverrideEqualToTheDefault() throws Exception {
        store.set("smp", "example", "max-players", 20);
        final SettingsDocument document = document();
        final JsonObject reset = new JsonObject();
        reset.addProperty("reset", 20);
        final JsonObject changes = new JsonObject();
        changes.add("max-players", reset);

        assertEquals(List.of("max-players"), document.document().overriddenPaths());
        assertTrue(document.rowsFor(changes).containsKey("max-players"));
        assertNull(document.rowsFor(changes).get("max-players"));
    }

    @Test
    void aResetWithADifferentDefaultIsRefused() throws Exception {
        final JsonObject reset = new JsonObject();
        reset.addProperty("reset", 15);
        final JsonObject changes = new JsonObject();
        changes.add("max-players", reset);

        assertThrows(RequestRefused.class, () -> document().rowsFor(changes));
    }

    @Test
    void aNumberIsStoredAsANumberAndListsAsLists() throws Exception {
        final JsonObject changes = new JsonObject();
        changes.addProperty("max-players", 50);
        final JsonArray allowlist = new JsonArray();
        allowlist.add("msg");
        allowlist.add("tell");
        changes.add("allowlist", allowlist);

        final Map<String, String> rows = document().rowsFor(changes);

        assertEquals("50", rows.get("max-players"));
        assertEquals("[\"msg\",\"tell\"]", rows.get("allowlist"));
    }

    @Test
    void aWrongTypeAnUnknownPathAndASecretAreRefusedInTheBundlesWords() throws Exception {
        final SettingsDocument document = document();
        final StewardTexts.Steward.Answer answer = StewardTexts.TEXTS.steward().answer();
        final Map<String, MessageRef> refusals = Map.of(
                "max-players", answer.notOfType("max-players", StewardTexts.Expected.INTEGER, "many"),
                "nowhere", answer.noSetting("example", "nowhere"),
                "token", answer.secretSetting("token"));
        for (final Map.Entry<String, MessageRef> refusal : refusals.entrySet()) {
            final JsonObject changes = new JsonObject();
            changes.addProperty(refusal.getKey(), "many");
            final RequestRefused refused =
                    assertThrows(RequestRefused.class, () -> document.rowsFor(changes), refusal.getKey());
            assertEquals(refusal.getValue(), refused.why(), refusal.getKey());
        }
    }

    @Test
    void environmentOverridesExposeNonSecretRuntimeValuesAndVariableNamesWhileMaskingSecrets() throws Exception {
        final Map<String, String> env = Map.of(
                "NORDTAL_SMP_EXAMPLE_MAX_PLAYERS", "42",
                "NORDTAL_SMP_EXAMPLE_TOKEN", "super-secret-token");
        store.settings("smp", Environment.of("NORDTAL_SMP").reading(env::get)).load(EXAMPLE);
        final SettingStore.Group group = store.group("smp", "example").orElseThrow();
        final SettingsDocument.Document doc =
                SettingsDocument.of(group, List.of(), NAMES::get).document();

        final SettingsDocument.EnvOverride maxPlayers =
                Objects.requireNonNull(doc.environmentOverrides().get("max-players"));
        assertEquals("NORDTAL_SMP_EXAMPLE_MAX_PLAYERS", maxPlayers.variable());
        assertEquals(42, Objects.requireNonNull(maxPlayers.value()).getAsInt());

        final SettingsDocument.EnvOverride token =
                Objects.requireNonNull(doc.environmentOverrides().get("token"));
        assertEquals("NORDTAL_SMP_EXAMPLE_TOKEN", token.variable());
        assertNull(token.value(), "secret environment values must never be exposed");
    }

    @Test
    void unknownPathsAndInvalidValuesAreIgnoredInEnvironmentMetadata() throws Exception {
        store.settings("smp").load(EXAMPLE);
        final SettingStore.Group schema = store.group("smp", "example").orElseThrow();
        store.publishDetailed(
                "smp",
                "example",
                schema.schema(),
                schema.defaults(),
                List.of(
                        new SettingStore.EnvOverride("max-players", "MAX", "\"42\""),
                        new SettingStore.EnvOverride("motd", "MOTD", "{broken"),
                        new SettingStore.EnvOverride("allowlist", "ALLOW", "[12]"),
                        new SettingStore.EnvOverride("stages", "STAGES", "[{\"key\":\"first\"}]"),
                        new SettingStore.EnvOverride("stages.key", "KEY", "\"first\""),
                        new SettingStore.EnvOverride("unknown", "UNKNOWN", "\"secret\""),
                        new SettingStore.EnvOverride("__proto__.guard", "PROTOTYPE", "true")),
                true);
        final SettingStore.Group group = store.group("smp", "example").orElseThrow();
        final SettingsDocument settings = SettingsDocument.of(group, List.of(), NAMES::get);
        final SettingsDocument.Document doc = settings.document();

        assertEquals(List.of("allowlist", "max-players", "motd", "stages"), doc.environment());
        assertEquals(doc.environment(), settings.location().environment());
        assertEquals(doc.environmentOverrides(), settings.location().environmentOverrides());
        assertEquals(
                "MAX",
                Objects.requireNonNull(doc.environmentOverrides().get("max-players"))
                        .variable());
        for (final String path : List.of("max-players", "motd", "allowlist")) {
            assertNull(
                    Objects.requireNonNull(doc.environmentOverrides().get(path)).value(), path);
        }
        assertEquals(
                "[{\"key\":\"first\"}]",
                Objects.requireNonNull(Objects.requireNonNull(
                                        doc.environmentOverrides().get("stages"))
                                .value())
                        .toString());
        assertEquals(4, doc.environmentOverrides().size());
    }

    @Test
    void aSaveOnAStaleRevisionWritesNothing() throws Exception {
        final String read = document().document().revision();
        store.set("smp", "example", "motd", "changed in between");
        final String now = document().document().revision();

        final boolean written = store.change(
                "smp",
                "example",
                Map.of("motd", "\"mine\""),
                Actor.STEWARD,
                held -> SettingsDocument.revisionOf(held).equals(read));

        assertNotEquals(read, now);
        assertFalse(written);
        assertEquals(
                "changed in between", document().document().values().get("motd").getAsString());
    }

    @Test
    void rowsForRefusesEnvironmentPinnedPathAndRequireRulesMergesEnvironmentValues() throws Exception {
        final Map<String, String> env = Map.of("NORDTAL_SMP_EXAMPLE_MAX_PLAYERS", "42");
        store.settings("smp", Environment.of("NORDTAL_SMP").reading(env::get)).load(EXAMPLE);
        final SettingStore.Group group = store.group("smp", "example").orElseThrow();
        final SettingsDocument settings = SettingsDocument.of(group, List.of(), NAMES::get);

        final JsonObject pinnedWrite = new JsonObject();
        pinnedWrite.addProperty("max-players", 10);
        final SettingsRefusal refused = assertThrows(SettingsRefusal.class, () -> settings.rowsFor(pinnedWrite));
        assertNotNull(refused.breach());
        assertEquals("max-players", Objects.requireNonNull(refused.breach()).setting());
        assertEquals(
                "steward.settings.pinned",
                Objects.requireNonNull(refused.breach()).reason());
        assertEquals(
                "NORDTAL_SMP_EXAMPLE_MAX_PLAYERS",
                Objects.requireNonNull(refused.breach()).value());

        final JsonObject otherWrite = new JsonObject();
        otherWrite.addProperty("motd", "Updated");
        final JsonObject merged = settings.requireRules(settings.rowsFor(otherWrite));
        assertEquals(42, merged.get("max-players").getAsInt());
        assertEquals("Updated", merged.get("motd").getAsString());
    }
}
