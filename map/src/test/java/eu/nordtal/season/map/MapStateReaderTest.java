package eu.nordtal.season.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import eu.nordtal.season.database.game.GameCatalogue;
import eu.nordtal.season.database.game.GameDataStore;
import eu.nordtal.season.database.game.TrackStateStore;
import eu.nordtal.season.messages.document.Document;
import java.io.PrintWriter;
import java.lang.reflect.RecordComponent;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifies borders, unlock labels, German tasks, item icons, live player fallback and rail simplification. */
final class MapStateReaderTest {

    private static final Instant NOW = Instant.parse("2026-12-26T12:00:00Z");

    @Test
    void earlyUnlockCountsAsDoneAndMilestonesAfterNextBorderAreAbsent() {
        final MapStateReader.BorderAndProgress result = resolveSampleProgress();

        assertNotNull(result.active());
        assertEquals("400 \u00d7 400", result.active().name());
        assertNotNull(result.next());
        assertEquals("900 \u00d7 900", result.next().name());
        assertNotNull(result.progress());
        assertEquals(5, result.progress().steps().size());
        assertEquals("done", result.progress().steps().get(0).state());
        assertEquals("done", result.progress().steps().get(1).state());
        assertEquals("done", result.progress().steps().get(2).state());
        assertEquals("active", result.progress().steps().get(3).state());
        assertEquals(1.25 / 3.0, result.progress().steps().get(3).share(), 1e-6);
        assertEquals("pending", result.progress().steps().get(4).state());

        final MapModel.ActiveMilestone active = result.progress().active();
        assertNotNull(active);
        assertEquals("Nether freischalten", active.name());
        assertEquals("minecraft:netherrack", active.icon());
        assertEquals(3, active.objectives().size());
        assertEquals("Obsidian abgeben", active.objectives().get(0).name());
        assertEquals("minecraft:obsidian", active.objectives().get(0).icon());
        assertEquals(1.0, active.objectives().get(0).share(), 1e-6);
        assertEquals("Golderz abbauen", active.objectives().get(1).name());
        assertEquals("minecraft:gold_ore", active.objectives().get(1).icon());
        assertEquals(0.0, active.objectives().get(1).share(), 1e-6);
        assertEquals("Obsidian formen", active.objectives().get(2).name());
        assertEquals("minecraft:obsidian", active.objectives().get(2).icon());
        assertEquals(0.25, active.objectives().get(2).share(), 1e-6);
    }

    @Test
    void selectUsedIconsIncludesOnlyActiveMilestoneSlots() {
        final MapStateReader.BorderAndProgress result = resolveSampleProgress();
        final GameDataStore.IconIndex fullIndex = new GameDataStore.IconIndex(
                32,
                Map.of(
                        "minecraft:netherrack", 4,
                        "minecraft:obsidian", 11,
                        "minecraft:gold_ore", 17,
                        "minecraft:diamond", 99,
                        "minecraft:ender_eye", 120),
                "painter-v1");
        final MapModel.GameIcons used = ObjectivePresentation.selectUsedIcons(result.progress(), "26.2", fullIndex);
        assertNotNull(used);
        assertEquals("/api/map/game-icons/26.2/icons.png?painter=painter-v1", used.url());
        assertEquals(32, used.columns());
        assertEquals(
                Map.of("minecraft:netherrack", 4, "minecraft:obsidian", 11, "minecraft:gold_ore", 17), used.slots());
    }

    @Test
    void unlockLabelsFollowRulesForEveryUnlockType() {
        final Map<String, List<MapModel.Point2>> polys = samplePolygons();
        final ObjectivePresentation.UnlockLabel nether =
                ObjectivePresentation.unlockLabel(milestone(3, "nether", "NETHER", false, List.of(), List.of()), polys);
        assertEquals("Nether freischalten", nether.name());
        assertEquals("minecraft:netherrack", nether.icon());

        final ObjectivePresentation.UnlockLabel end =
                ObjectivePresentation.unlockLabel(milestone(5, "end", "END", false, List.of(), List.of()), polys);
        assertEquals("Ende freischalten", end.name());
        assertEquals("minecraft:ender_eye", end.icon());

        final ObjectivePresentation.UnlockLabel border = ObjectivePresentation.unlockLabel(
                milestone(4, "expanse", "BORDER", false, List.of("expanse"), List.of()), polys);
        assertEquals("900 \u00d7 900 Blöcke freischalten", border.name());
        assertEquals("minecraft:map", border.icon());

        final ObjectivePresentation.UnlockLabel nothing =
                ObjectivePresentation.unlockLabel(milestone(7, "extra", "NOTHING", false, List.of(), List.of()), polys);
        assertEquals("Nächster Schritt", nothing.name());
        assertNull(nothing.icon());
    }

    @Test
    void objectiveIconsAndConcreteGermanTextsCoverHandInStatisticAndAdvancement() {
        final WorldNames names = WorldNames.packaged();
        final ObjectivePresentation.ObjectiveSpec logsSpec =
                new ObjectivePresentation.ObjectiveSpec(List.of("minecraft:oak_log"), "", List.of(), "");
        assertEquals("minecraft:oak_log", ObjectivePresentation.objectiveIcon("HAND_IN", logsSpec, Map.of(), Set.of()));
        assertEquals(
                "Holzstämme abgeben",
                ObjectivePresentation.objectiveTextDe(
                        "foothold", objective(0, "logs", "HAND_IN", 2048), logsSpec, names));

        final ObjectivePresentation.ObjectiveSpec zombieSpec = new ObjectivePresentation.ObjectiveSpec(
                List.of(), "minecraft:kill_entity", List.of("minecraft:zombie"), "");
        assertEquals(
                "minecraft:zombie_head",
                ObjectivePresentation.objectiveIcon("STATISTIC", zombieSpec, Map.of(), Set.of()));
        assertEquals(
                "Zombies besiegen",
                ObjectivePresentation.objectiveTextDe(
                        "foothold", objective(2, "zombies", "STATISTIC", 500), zombieSpec, names));

        final ObjectivePresentation.ObjectiveSpec hostilesSpec = new ObjectivePresentation.ObjectiveSpec(
                List.of(), "minecraft:kill_entity", List.of("minecraft:zombie", "minecraft:skeleton"), "");
        assertEquals(
                "minecraft:iron_sword",
                ObjectivePresentation.objectiveIcon("STATISTIC", hostilesSpec, Map.of(), Set.of()));
        assertEquals(
                "Monster besiegen",
                ObjectivePresentation.objectiveTextDe(
                        "settlement", objective(2, "hostiles", "STATISTIC", 2000), hostilesSpec, names));
    }

    @Test
    void advancementIconsAndSmartGermanVerbFallbacksResolveCleanly() {
        final WorldNames names = WorldNames.packaged();
        final ObjectivePresentation.ObjectiveSpec ironToolsSpec =
                new ObjectivePresentation.ObjectiveSpec(List.of(), "", List.of(), "minecraft:story/iron_tools");
        assertEquals(
                "minecraft:iron_pickaxe",
                ObjectivePresentation.objectiveIcon("ADVANCEMENT", ironToolsSpec, Map.of(), Set.of()));
        assertEquals(
                "Eisenspitzhacke herstellen",
                ObjectivePresentation.objectiveTextDe(
                        "foothold", objective(3, "iron-tools", "ADVANCEMENT", 10), ironToolsSpec, names));

        final ObjectivePresentation.ObjectiveSpec diamondAdvSpec =
                new ObjectivePresentation.ObjectiveSpec(List.of(), "", List.of(), "minecraft:story/mine_diamond");
        assertEquals(
                "minecraft:diamond",
                ObjectivePresentation.objectiveIcon("ADVANCEMENT", diamondAdvSpec, Map.of(), Set.of()));
        assertEquals(
                "Ersten Diamanten finden",
                ObjectivePresentation.objectiveTextDe(
                        "settlement", objective(3, "mine-diamond", "ADVANCEMENT", 10), diamondAdvSpec, names));

        final ObjectivePresentation.ObjectiveSpec unknownAdvSpec =
                new ObjectivePresentation.ObjectiveSpec(List.of(), "", List.of(), "minecraft:custom/deep_caves");
        assertEquals(
                "minecraft:knowledge_book",
                ObjectivePresentation.objectiveIcon("ADVANCEMENT", unknownAdvSpec, Map.of(), Set.of()));
        assertEquals(
                "Deep caves erreichen",
                ObjectivePresentation.objectiveTextDe(
                        "custom",
                        new TrackStateStore.AppliedObjective(0, "deep-caves", "Deep caves", "", "ADVANCEMENT", 5, 0, 0),
                        unknownAdvSpec,
                        names));

        assertEquals(
                "Copper abgeben",
                ObjectivePresentation.objectiveTextDe(
                        "custom",
                        new TrackStateStore.AppliedObjective(0, "copper", "Copper", "", "HAND_IN", 64, 0, 0),
                        ObjectivePresentation.ObjectiveSpec.EMPTY,
                        names));
        assertEquals(
                "Skeletons besiegen",
                ObjectivePresentation.objectiveTextDe(
                        "custom",
                        new TrackStateStore.AppliedObjective(0, "skeletons", "Skeletons", "", "STATISTIC", 50, 0, 0),
                        new ObjectivePresentation.ObjectiveSpec(
                                List.of(), "minecraft:kill_entity", List.of("minecraft:skeleton"), ""),
                        names));
        assertEquals(
                "Fische angeln",
                ObjectivePresentation.objectiveTextDe(
                        "custom",
                        new TrackStateStore.AppliedObjective(0, "fish", "Fische", "", "STATISTIC", 20, 0, 0),
                        new ObjectivePresentation.ObjectiveSpec(List.of(), "minecraft:fish_caught", List.of(), ""),
                        names));
    }

    @Test
    void adminConfiguredGermanNamesAreUsedVerbatimWithoutAddingSecondVerb() {
        final WorldNames names = WorldNames.packaged();
        assertEquals(
                "Fische angeln",
                ObjectivePresentation.objectiveTextDe(
                        "custom",
                        new TrackStateStore.AppliedObjective(
                                0, "fishing", "Catch fish", "Fische angeln", "STATISTIC", 10, 0, 0),
                        new ObjectivePresentation.ObjectiveSpec(List.of(), "minecraft:fish_caught", List.of(), ""),
                        names));
        assertEquals(
                "Enderdrachen erlegen",
                ObjectivePresentation.objectiveTextDe(
                        "custom",
                        new TrackStateStore.AppliedObjective(
                                0, "dragon", "Kill dragon", "Enderdrachen erlegen", "STATISTIC", 1, 0, 0),
                        new ObjectivePresentation.ObjectiveSpec(
                                List.of(), "minecraft:kill_entity", List.of("minecraft:ender_dragon"), ""),
                        names));
        assertEquals(
                "Eisen schmelzen",
                ObjectivePresentation.objectiveTextDe(
                        "custom",
                        new TrackStateStore.AppliedObjective(
                                0, "smelt-iron", "Smelt iron", "Eisen schmelzen", "HAND_IN", 64, 0, 0),
                        ObjectivePresentation.ObjectiveSpec.EMPTY,
                        names));
    }

    @Test
    void storedObjectiveMessageOverrideTakesPrecedenceOverFixedTables() {
        final Document overridden = Document.decode("""
                {
                  "parts": [
                    {
                      "type": "TEXT",
                      "when": "milestone=nether",
                      "lines": [
                        {
                          "when": "objective=form-obsidian",
                          "text": { "en": "Obsidian in hand", "de": "Obsidian im Inventar" }
                        },
                        {
                          "when": "objective=gold",
                          "text": { "en": "Gold ore", "de": "Golderz im Nether" }
                        }
                      ]
                    },
                    {
                      "type": "TEXT",
                      "when": "milestone=settlement",
                      "lines": [
                        {
                          "when": "objective=hostiles",
                          "text": { "en": "Hostile mobs", "de": "Feindliche Monster" }
                        }
                      ]
                    }
                  ]
                }
                """);
        final WorldNames names = WorldNames.withObjectiveDocument(overridden);
        final ObjectivePresentation.ObjectiveSpec formObsidianSpec =
                new ObjectivePresentation.ObjectiveSpec(List.of(), "", List.of(), "minecraft:story/form_obsidian");
        assertEquals(
                "Obsidian im Inventar",
                ObjectivePresentation.objectiveTextDe(
                        "nether", objective(2, "form-obsidian", "ADVANCEMENT", 4), formObsidianSpec, names));
        assertEquals(
                "Golderz im Nether",
                ObjectivePresentation.objectiveTextDe(
                        "nether",
                        objective(1, "gold", "STATISTIC", 100),
                        new ObjectivePresentation.ObjectiveSpec(List.of(), "minecraft:mine_block", List.of(), ""),
                        names));
        // Unchanged entry matching packaged text still uses the fixed natural table.
        assertEquals(
                "Monster besiegen",
                ObjectivePresentation.objectiveTextDe(
                        "settlement",
                        objective(2, "hostiles", "STATISTIC", 2000),
                        new ObjectivePresentation.ObjectiveSpec(List.of(), "minecraft:kill_entity", List.of(), ""),
                        names));
    }

    @Test
    void gameMetadataReadsOnlySmpCatalogueAndReusesCacheUntilRefreshed() {
        final SmpOnlyGameDataStore store = new SmpOnlyGameDataStore();
        final MapStateReader reader = new MapStateReader(null, store, "nordtal", null, InstantSource.fixed(NOW));

        final GameMetadataCache.Snapshot first = reader.currentGameMetadata();
        final GameMetadataCache.Snapshot second = reader.currentGameMetadata();
        assertEquals("26.2", first.version());
        assertEquals("minecraft:obsidian", first.advancementIcons().get("minecraft:story/form_obsidian"));
        assertEquals(first, second);
        assertEquals(1, store.catalogueReads.get());
        assertEquals(1, store.iconIndexReads.get());

        reader.refreshGameData();
        assertEquals(2, store.catalogueReads.get());
        assertEquals(2, store.iconIndexReads.get());
    }

    private static final class SmpOnlyGameDataStore implements GameDataStore {

        final AtomicInteger catalogueReads = new AtomicInteger();
        final AtomicInteger iconIndexReads = new AtomicInteger();

        private final GameCatalogue smpCatalogue = new GameCatalogue(
                "26.2",
                List.of("vanilla"),
                Map.of(
                        "advancement",
                        List.of(new GameCatalogue.Entry(
                                "minecraft:story/form_obsidian",
                                "",
                                "",
                                null,
                                "",
                                "task",
                                "minecraft:obsidian",
                                false,
                                null))),
                Map.of(),
                List.of("nordtal"));

        @Override
        public void publish(final String server, final GameCatalogue catalogue) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Map<String, Instant> exports() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Map<String, GameCatalogue> catalogues() {
            throw new AssertionError("must read only smp catalogue");
        }

        @Override
        public Optional<GameCatalogue> catalogue(final String server) {
            assertEquals("smp", server);
            catalogueReads.incrementAndGet();
            return Optional.of(smpCatalogue);
        }

        @Override
        public List<String> versionsToDraw(final String painter) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Map<String, String> iconPainters() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void storeIcons(final String minecraftVersion, final Icons icons) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<Icons> icons(final String minecraftVersion) {
            return Optional.empty();
        }

        @Override
        public Optional<IconIndex> iconIndex(final String minecraftVersion) {
            assertEquals("26.2", minecraftVersion);
            iconIndexReads.incrementAndGet();
            return Optional.of(new IconIndex(32, Map.of("minecraft:obsidian", 7), "p1"));
        }
    }

    private static MapStateReader.BorderAndProgress resolveSampleProgress() {
        final Map<String, ObjectivePresentation.ObjectiveSpec> specs = Map.of(
                "nether:obsidian",
                        new ObjectivePresentation.ObjectiveSpec(List.of("minecraft:obsidian"), "", List.of(), ""),
                "nether:gold",
                        new ObjectivePresentation.ObjectiveSpec(
                                List.of(),
                                "minecraft:mine_block",
                                List.of("minecraft:gold_ore", "minecraft:deepslate_gold_ore"),
                                ""),
                "nether:form-obsidian",
                        new ObjectivePresentation.ObjectiveSpec(
                                List.of(), "", List.of(), "minecraft:story/form_obsidian"));
        return MapStateReader.resolveBordersAndProgress(
                sampleApplied(),
                sampleLiveMilestones(),
                sampleLiveObjectives(),
                samplePolygons(),
                WorldNames.packaged(),
                specs,
                Map.of("minecraft:story/form_obsidian", "minecraft:obsidian"),
                Set.of("minecraft:obsidian", "minecraft:gold_ore", "minecraft:netherrack"));
    }

    @Test
    void parseObjectiveSpecsReadsItemsStatisticsSubjectsAndAdvancements() {
        final String raw = """
                {
                  "milestones": [
                    {
                      "key": "nether",
                      "objectives": [
                        { "key": "obsidian", "items": ["minecraft:obsidian"] },
                        { "key": "gold", "statistic": "minecraft:mine_block", "subjects": ["minecraft:gold_ore"] },
                        { "key": "form-obsidian", "advancement": "minecraft:story/form_obsidian" }
                      ]
                    }
                  ]
                }
                """;
        final Map<String, ObjectivePresentation.ObjectiveSpec> parsed = ObjectivePresentation.parseObjectiveSpecs(
                JsonParser.parseString(raw).getAsJsonObject());
        assertEquals(
                List.of("minecraft:obsidian"), parsed.get("nether:obsidian").items());
        assertEquals("minecraft:mine_block", parsed.get("nether:gold").statistic());
        assertEquals(List.of("minecraft:gold_ore"), parsed.get("nether:gold").subjects());
        assertEquals(
                "minecraft:story/form_obsidian",
                parsed.get("nether:form-obsidian").advancement());
    }

    @Test
    void undefinedPlayerPositionTableReturnsEmptyWithoutFailing() {
        final SQLException missingTable = new SQLException("relation \"smp_player_position\" does not exist", "42P01");
        assertTrue(MapStateReader.isUndefinedTableError(new RuntimeException(missingTable)));
        assertFalse(MapStateReader.isUndefinedTableError(new RuntimeException(new SQLException("outage", "08006"))));

        final MapStateReader reader =
                new MapStateReader(failingDataSource(missingTable), "nordtal", null, InstantSource.fixed(NOW));
        assertEquals(List.of(), reader.readPlayers());
        assertEquals(List.of(), reader.readPlayers());
    }

    @Test
    void dialogueIsAbsentFromNpcQueryAndWireModel() {
        assertFalse(MapStateReader.NPC_QUERY.toLowerCase(Locale.ROOT).contains("dialogue"));
        final boolean hasDialogueField = Arrays.stream(MapModel.NpcMarker.class.getRecordComponents())
                .map(RecordComponent::getName)
                .anyMatch(name -> name.toLowerCase(Locale.ROOT).contains("dialogue"));
        assertFalse(hasDialogueField);
    }

    @Test
    void bothHyphenatedFlagsResolveWithGermanCountryNames() {
        assertEquals("unitedkingdom", WorldNames.normalizeFlag("flag-united-kingdom"));
        assertEquals("Vereinigtes Königreich", WorldNames.countryNameDe("unitedkingdom"));
        assertEquals("unitedstates", WorldNames.normalizeFlag("flag-united-states"));
        assertEquals("Vereinigte Staaten", WorldNames.countryNameDe("unitedstates"));
        assertEquals("germany", WorldNames.normalizeFlag("flag-germany"));
        assertEquals("Deutschland", WorldNames.countryNameDe("germany"));
        assertNull(WorldNames.normalizeFlag("unknown-flag"));
        assertNull(WorldNames.normalizeFlag(null));
    }

    @Test
    void straightRailsCollapseToTwoPointsAndKeepTurns() {
        final List<MapModel.Point2> straight = List.of(
                new MapModel.Point2(10, 20),
                new MapModel.Point2(11, 20),
                new MapModel.Point2(12, 20),
                new MapModel.Point2(13, 20),
                new MapModel.Point2(14, 20));
        assertEquals(List.of(List.of(10, 20), List.of(14, 20)), MapStateReader.simplifyRail(straight));

        final List<MapModel.Point2> bent = List.of(
                new MapModel.Point2(10, 20),
                new MapModel.Point2(11, 20),
                new MapModel.Point2(12, 20),
                new MapModel.Point2(12, 21),
                new MapModel.Point2(12, 22));
        assertEquals(List.of(List.of(10, 20), List.of(12, 20), List.of(12, 22)), MapStateReader.simplifyRail(bent));
    }

    @Test
    void pointInPolygonFiltersUnreachableNpcs() {
        final List<List<Integer>> box =
                List.of(List.of(3779, 1988), List.of(4179, 1988), List.of(4179, 2388), List.of(3779, 2388));
        assertTrue(MapStateReader.pointInPolygon(3980, 2194, box));
        assertFalse(MapStateReader.pointInPolygon(3600, 2194, box));
    }

    @Test
    void databaseErrorPropagatesInsteadOfReturningEmptyState(@TempDir final Path temp) {
        final DataSource broken = failingDataSource(new SQLException("simulated database outage", "08006"));
        final MapStateReader reader = new MapStateReader(broken, "nordtal", null, InstantSource.fixed(NOW));
        try (TerrainService terrain =
                new TerrainService(temp.resolve("tiles"), temp.resolve("cache"), "nordtal", ctx -> true, null)) {
            assertThrows(RuntimeException.class, () -> reader.readWorld(terrain));
            assertThrows(RuntimeException.class, () -> reader.readPlayers());
            assertThrows(RuntimeException.class, () -> reader.readNpcSkinPng(UUID.randomUUID()));
        }
    }

    private static List<TrackStateStore.AppliedMilestone> sampleApplied() {
        return List.of(
                milestone(0, "departure", "BORDER", false, List.of("departure"), List.of()),
                milestone(1, "foothold", "BORDER", false, List.of("foothold"), List.of()),
                milestone(
                        2,
                        "settlement",
                        "BORDER",
                        true,
                        List.of("settlement"),
                        List.of(objective(0, "iron", "HAND_IN", 1000), objective(1, "diamonds", "HAND_IN", 100))),
                milestone(
                        3,
                        "nether",
                        "NETHER",
                        false,
                        List.of(),
                        List.of(
                                objective(0, "obsidian", "HAND_IN", 100),
                                objective(1, "gold", "STATISTIC", 100),
                                objective(2, "form-obsidian", "ADVANCEMENT", 4))),
                milestone(4, "expanse", "BORDER", false, List.of("expanse"), List.of()),
                milestone(5, "end", "END", false, List.of(), List.of()),
                milestone(6, "frontier", "BORDER", false, List.of("frontier"), List.of()));
    }

    private static Map<String, TrackStateStore.StoredMilestoneRow> sampleLiveMilestones() {
        return Map.of(
                "departure", new TrackStateStore.StoredMilestoneRow("departure", "UNLOCKED", Instant.EPOCH),
                "foothold", new TrackStateStore.StoredMilestoneRow("foothold", "UNLOCKED", Instant.EPOCH),
                "settlement", new TrackStateStore.StoredMilestoneRow("settlement", "UNLOCKED", Instant.EPOCH),
                "nether", new TrackStateStore.StoredMilestoneRow("nether", "ACTIVE", null),
                "expanse", new TrackStateStore.StoredMilestoneRow("expanse", "LOCKED", null),
                "end", new TrackStateStore.StoredMilestoneRow("end", "LOCKED", null),
                "frontier", new TrackStateStore.StoredMilestoneRow("frontier", "LOCKED", null));
    }

    private static Map<String, TrackStateStore.StoredObjectiveRow> sampleLiveObjectives() {
        return Map.of(
                "settlement:iron",
                        new TrackStateStore.StoredObjectiveRow("settlement", "iron", "HAND_IN", 0, 1000, null),
                "nether:obsidian",
                        new TrackStateStore.StoredObjectiveRow(
                                "nether", "obsidian", "HAND_IN", 100, 100, Instant.EPOCH),
                "nether:gold", new TrackStateStore.StoredObjectiveRow("nether", "gold", "STATISTIC", 0, 100, null),
                "nether:form-obsidian",
                        new TrackStateStore.StoredObjectiveRow("nether", "form-obsidian", "ADVANCEMENT", 1, 4, null));
    }

    private static Map<String, List<MapModel.Point2>> samplePolygons() {
        return Map.of(
                "departure", rect(3900, 2100, 4050, 2250),
                "foothold", rect(3850, 2050, 4100, 2300),
                "settlement", rect(3779, 1988, 4179, 2388),
                "expanse", rect(3529, 1738, 4429, 2638),
                "frontier", rect(3000, 1200, 5000, 3200));
    }

    private static DataSource failingDataSource(final SQLException error) {
        return new DataSource() {
            @Override
            public Connection getConnection() throws SQLException {
                throw error;
            }

            @Override
            public Connection getConnection(final String username, final String password) throws SQLException {
                throw error;
            }

            @Override
            public PrintWriter getLogWriter() {
                throw new UnsupportedOperationException();
            }

            @Override
            public void setLogWriter(final PrintWriter out) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void setLoginTimeout(final int seconds) {
                throw new UnsupportedOperationException();
            }

            @Override
            public int getLoginTimeout() {
                return 0;
            }

            @Override
            public Logger getParentLogger() {
                return Logger.getGlobal();
            }

            @Override
            public <T> T unwrap(final Class<T> iface) throws SQLException {
                throw new SQLException("not a wrapper");
            }

            @Override
            public boolean isWrapperFor(final Class<?> iface) {
                return false;
            }
        };
    }

    private static TrackStateStore.AppliedMilestone milestone(
            final int ordinal,
            final String key,
            final String unlocks,
            final boolean adminUnlocked,
            final List<String> regions,
            final List<TrackStateStore.AppliedObjective> objectives) {
        return new TrackStateStore.AppliedMilestone(ordinal, key, "", "", unlocks, adminUnlocked, regions, objectives);
    }

    private static TrackStateStore.AppliedObjective objective(
            final int ordinal, final String key, final String type, final long target) {
        return new TrackStateStore.AppliedObjective(ordinal, key, "", "", type, target, 0, 0);
    }

    private static List<MapModel.Point2> rect(final int minX, final int minZ, final int maxX, final int maxZ) {
        return List.of(
                new MapModel.Point2(minX, minZ),
                new MapModel.Point2(maxX, minZ),
                new MapModel.Point2(maxX, maxZ),
                new MapModel.Point2(minX, maxZ));
    }
}
