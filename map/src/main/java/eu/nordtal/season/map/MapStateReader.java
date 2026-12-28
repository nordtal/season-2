package eu.nordtal.season.map;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.nordtal.season.database.document.DocumentStore;
import eu.nordtal.season.database.game.GameDataStore;
import eu.nordtal.season.database.game.PlayerPositionStore;
import eu.nordtal.season.database.game.TrackStateStore;
import eu.nordtal.season.database.npc.Npc;
import eu.nordtal.season.database.setting.SettingStore;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import javax.sql.DataSource;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Reads Overworld map state, borders, milestones, rails and live players from PostgreSQL. */
public final class MapStateReader implements WorldStateSource {

    private static final Logger log = LoggerFactory.getLogger(MapStateReader.class);

    static final String NPC_QUERY = """
            SELECT id, name_en, name_de, x, z, plate_colour, plate_icon, skin
            FROM npc
            WHERE world = :world
            ORDER BY changed, id
            """;

    static final Duration LIVE_PLAYER_MAX_AGE = Duration.ofSeconds(10);
    private static final String UNDEFINED_TABLE_SQLSTATE = "42P01";
    private static final MapModel.Point2 DEFAULT_SPAWN = new MapModel.Point2(3979, 2188);

    private final @Nullable Jdbi jdbi;
    private final @Nullable SettingStore settings;
    private final @Nullable DocumentStore documents;
    private final @Nullable GameDataStore gameData;
    private final GameMetadataCache gameMetaCache;
    private final @Nullable PlayerPositionStore playerPositions;
    private final String overworld;
    private final @Nullable Path demoOverlayPath;
    private final InstantSource clock;
    private final AtomicBoolean missingPlayerTableLogged = new AtomicBoolean();

    public MapStateReader(
            final @Nullable DataSource dataSource,
            final String overworld,
            final @Nullable Path demoOverlayPath,
            final InstantSource clock) {
        this(
                dataSource,
                dataSource == null ? null : GameDataStore.using(dataSource),
                overworld,
                demoOverlayPath,
                clock);
    }

    MapStateReader(
            final @Nullable DataSource dataSource,
            final @Nullable GameDataStore gameData,
            final String overworld,
            final @Nullable Path demoOverlayPath,
            final InstantSource clock) {
        this.jdbi = dataSource == null ? null : Jdbi.create(dataSource);
        this.settings = dataSource == null ? null : SettingStore.using(dataSource);
        this.documents = dataSource == null ? null : DocumentStore.using(dataSource);
        this.gameData = gameData;
        this.gameMetaCache = new GameMetadataCache(gameData);
        this.playerPositions = dataSource == null ? null : PlayerPositionStore.using(dataSource);
        this.overworld = Objects.requireNonNull(overworld, "overworld");
        this.demoOverlayPath = demoOverlayPath;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Refreshes the cached {@code smp} catalogue and icon index from PostgreSQL. */
    @Override
    public void refreshGameData() {
        gameMetaCache.refresh();
    }

    /** Reads the current Overworld document, merging any configured review overlay. */
    @Override
    public MapModel.WorldDocument readWorld(final TerrainService terrainService) {
        final DemoOverlay overlay = DemoOverlay.read(demoOverlayPath);
        if (jdbi == null || settings == null) {
            final MapModel.TerrainInfo terrain = terrainService.activeTerrain(null);
            return new MapModel.WorldDocument(
                    terrain,
                    DEFAULT_SPAWN,
                    null,
                    null,
                    null,
                    null,
                    overlay.npcs(),
                    overlay.stations(),
                    overlay.rails());
        }

        final List<SettingStore.Value> smpOverrides = settings.overrides(List.of("smp"));
        final JsonObject spawnTree = mergedSettings("spawn", smpOverrides);
        final JsonObject borderTree = mergedSettings("border", smpOverrides);
        final WorldNames names = readWorldNames();

        final TrackData trackData = readTrackData(jdbi);
        final JsonObject customBorderTree =
                mergedAppliedSettings(TrackStateStore.GROUP_CUSTOM_BORDER, trackData.appliedBorderOverrides());
        final Map<String, List<MapModel.Point2>> polygons = readBorderPolygons(customBorderTree, overworld);
        final JsonObject milestonesTree =
                mergedAppliedSettings(TrackStateStore.GROUP_MILESTONES, trackData.appliedMilestoneOverrides());
        final Map<String, ObjectivePresentation.ObjectiveSpec> objectiveSpecs =
                ObjectivePresentation.parseObjectiveSpecs(milestonesTree);
        final GameMetadataCache.Snapshot gameMeta = gameMetaCache.current();
        final BorderAndProgress resolved = resolveBordersAndProgress(
                trackData.applied(),
                trackData.milestones(),
                trackData.objectives(),
                polygons,
                names,
                objectiveSpecs,
                gameMeta.advancementIcons(),
                gameMeta.availableSlots());
        final MapModel.@Nullable GameIcons icons =
                ObjectivePresentation.selectUsedIcons(resolved.progress(), gameMeta.version(), gameMeta.iconIndex());
        final MapModel.Point2 spawn = readSpawnPoint(spawnTree, borderTree, polygons, resolved.active());
        final MapModel.TerrainInfo terrain = terrainService.activeTerrain(resolved.active());
        final List<MapModel.NpcMarker> npcs =
                mergeById(readNpcs(jdbi, overworld, resolved.active()), overlay.npcs(), MapModel.NpcMarker::id);
        final List<MapModel.StationMarker> stations =
                mergeById(readStations(jdbi, overworld), overlay.stations(), MapModel.StationMarker::id);
        final List<List<List<Integer>>> rails = mergeRails(readRailLines(jdbi, overworld), overlay.rails());

        return new MapModel.WorldDocument(
                terrain, spawn, resolved.active(), resolved.next(), resolved.progress(), icons, npcs, stations, rails);
    }

    /** Reads fresh live Overworld players from PostgreSQL and merges any review overlay players. */
    @Override
    public List<TimedPlayer> readPlayers() {
        final List<TimedPlayer> overlay = DemoOverlay.read(demoOverlayPath).players().stream()
                .map(player -> new TimedPlayer(player, null))
                .toList();
        if (playerPositions == null) {
            return overlay;
        }
        final Instant cutoff = clock.instant().minus(LIVE_PLAYER_MAX_AGE);
        final List<TimedPlayer> live = readFreshLivePlayers(playerPositions, overworld, cutoff);
        return mergeById(live, overlay, timed -> timed.player().id());
    }

    /** Reads raw PNG skin bytes for {@code skinId} from {@code npc_skin}. */
    @Override
    public Optional<byte[]> readNpcSkinPng(final UUID skinId) {
        if (jdbi == null) {
            return Optional.empty();
        }
        return jdbi.withHandle(handle -> handle.createQuery("SELECT png FROM npc_skin WHERE id = :id")
                .bind("id", skinId)
                .map((rs, ctx) -> rs.getBytes("png"))
                .findOne());
    }

    /** Reads the game icon sprite sheet for {@code version} from {@code game_assets}. */
    @Override
    public Optional<GameDataStore.Icons> readGameIcons(final String version) {
        if (gameData == null) {
            return Optional.empty();
        }
        return gameData.icons(version);
    }

    /** Resolves active border, next border and progress up to the next border without leaking later milestones. */
    static BorderAndProgress resolveBordersAndProgress(
            final List<TrackStateStore.AppliedMilestone> milestones,
            final Map<String, TrackStateStore.StoredMilestoneRow> liveMilestones,
            final Map<String, TrackStateStore.StoredObjectiveRow> liveObjectives,
            final Map<String, List<MapModel.Point2>> polygons,
            final WorldNames names,
            final Map<String, ObjectivePresentation.ObjectiveSpec> objectiveSpecs,
            final Map<String, String> advancementIcons,
            final Set<String> availableSlots) {
        MapModel.@Nullable BorderInfo active = null;
        MapModel.@Nullable BorderInfo next = null;
        int nextBorderIndex = -1;
        int activeMilestoneIndex = -1;

        for (int i = 0; i < milestones.size(); i++) {
            final TrackStateStore.AppliedMilestone m = milestones.get(i);
            final boolean unlocked = isUnlocked(m, liveMilestones.get(m.key()));
            final String liveState = liveStateOf(liveMilestones.get(m.key()));
            if (!unlocked && activeMilestoneIndex < 0 && "ACTIVE".equalsIgnoreCase(liveState)) {
                activeMilestoneIndex = i;
            }
            if (!"BORDER".equalsIgnoreCase(m.unlocks())) {
                continue;
            }
            final MapModel.@Nullable BorderInfo border = borderForMilestone(m, polygons);
            if (border == null) {
                continue;
            }
            if (unlocked) {
                active = border;
            } else if (next == null) {
                next = border;
                nextBorderIndex = i;
            }
        }
        if (active == null) {
            final @Nullable List<MapModel.Point2> spawnPoly = ObjectivePresentation.lookupPolygon(polygons, "Spawn");
            if (spawnPoly != null && spawnPoly.size() >= 3) {
                active =
                        new MapModel.BorderInfo(ObjectivePresentation.formatDimensions(spawnPoly), toCoords(spawnPoly));
            }
        }
        if (milestones.isEmpty()) {
            return new BorderAndProgress(active, next, null);
        }
        final int cutoff = nextBorderIndex >= 0 ? nextBorderIndex : milestones.size() - 1;
        if (activeMilestoneIndex < 0) {
            activeMilestoneIndex = firstLockedIndex(milestones, cutoff, liveMilestones);
        }
        final MapModel.ProgressInfo progress = buildProgress(
                milestones,
                cutoff,
                activeMilestoneIndex,
                liveMilestones,
                liveObjectives,
                polygons,
                names,
                objectiveSpecs,
                advancementIcons,
                availableSlots);
        return new BorderAndProgress(active, next, progress);
    }

    /** Simplifies a sequence of rail block coordinates by dropping consecutive duplicates and straight-run points. */
    static List<List<Integer>> simplifyRail(final List<MapModel.Point2> raw) {
        final List<MapModel.Point2> deduped = new ArrayList<>(raw.size());
        for (final MapModel.Point2 p : raw) {
            if (deduped.isEmpty() || !deduped.getLast().equals(p)) {
                deduped.add(p);
            }
        }
        if (deduped.size() <= 2) {
            return toCoords(deduped);
        }
        final List<MapModel.Point2> kept = new ArrayList<>();
        kept.add(deduped.getFirst());
        for (int i = 1; i < deduped.size() - 1; i++) {
            final MapModel.Point2 prev = kept.getLast();
            final MapModel.Point2 curr = deduped.get(i);
            final MapModel.Point2 next = deduped.get(i + 1);
            final long dx1 = (long) curr.x() - prev.x();
            final long dz1 = (long) curr.z() - prev.z();
            final long dx2 = (long) next.x() - curr.x();
            final long dz2 = (long) next.z() - curr.z();
            final boolean collinear = dx1 * dz2 == dz1 * dx2;
            final boolean sameDir = dx1 * dx2 + dz1 * dz2 >= 0;
            if (!(collinear && sameDir)) {
                kept.add(curr);
            }
        }
        kept.add(deduped.getLast());
        return toCoords(kept);
    }

    /** Returns whether {@code (x, z)} lies inside or on the boundary of {@code polygon}. */
    static boolean pointInPolygon(final double x, final double z, final List<List<Integer>> polygon) {
        final int n = polygon.size();
        if (n < 3) {
            return true;
        }
        boolean inside = false;
        for (int i = 0, j = n - 1; i < n; j = i++) {
            final double xi = polygon.get(i).get(0);
            final double zi = polygon.get(i).get(1);
            final double xj = polygon.get(j).get(0);
            final double zj = polygon.get(j).get(1);
            if (onSegment(x, z, xi, zi, xj, zj)) {
                return true;
            }
            final boolean intersects = ((zi > z) != (zj > z)) && (x < (xj - xi) * (z - zi) / (zj - zi) + xi);
            if (intersects) {
                inside = !inside;
            }
        }
        return inside;
    }

    /** Formats a {@link Npc.PlateColour} as lowercase {@code #rrggbb}. */
    static String hexColour(final Npc.PlateColour colour) {
        return String.format(Locale.ROOT, "#%06x", colour.rgb() & 0xFFFFFF);
    }

    /** Returns whether any cause in {@code error} is a PostgreSQL undefined-table ({@code 42P01}) exception. */
    static boolean isUndefinedTableError(final Throwable error) {
        @Nullable Throwable current = error;
        while (current != null) {
            if (current instanceof SQLException sql && UNDEFINED_TABLE_SQLSTATE.equals(sql.getSQLState())) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private List<TimedPlayer> readFreshLivePlayers(
            final PlayerPositionStore store, final String world, final Instant cutoff) {
        final List<PlayerPositionStore.LivePlayerRow> rows;
        try {
            rows = store.readFresh(world, cutoff);
        } catch (final RuntimeException error) {
            if (isUndefinedTableError(error)) {
                if (missingPlayerTableLogged.compareAndSet(false, true)) {
                    log.warn("smp_player_position table is absent, returning no live players");
                }
                return List.of();
            }
            throw error;
        }
        final List<TimedPlayer> out = new ArrayList<>(rows.size());
        for (final PlayerPositionStore.LivePlayerRow row : rows) {
            final @Nullable String flag = WorldNames.normalizeFlag(row.flag());
            final @Nullable String country = WorldNames.countryNameDe(flag);
            final MapModel.LivePlayer player =
                    new MapModel.LivePlayer(row.mcUuid().toString(), row.name(), row.x(), row.z(), flag, country);
            out.add(new TimedPlayer(player, row.updated()));
        }
        return List.copyOf(out);
    }

    GameMetadataCache.Snapshot currentGameMetadata() {
        return gameMetaCache.current();
    }

    private static int firstLockedIndex(
            final List<TrackStateStore.AppliedMilestone> milestones,
            final int cutoff,
            final Map<String, TrackStateStore.StoredMilestoneRow> liveMilestones) {
        for (int i = 0; i <= cutoff; i++) {
            final TrackStateStore.AppliedMilestone m = milestones.get(i);
            if (!isUnlocked(m, liveMilestones.get(m.key()))) {
                return i;
            }
        }
        return -1;
    }

    private static boolean onSegment(
            final double px, final double pz, final double x1, final double z1, final double x2, final double z2) {
        final double cross = Math.abs((pz - z1) * (x2 - x1) - (px - x1) * (z2 - z1));
        if (cross > 1e-6) {
            return false;
        }
        return px >= Math.min(x1, x2) - 1e-6
                && px <= Math.max(x1, x2) + 1e-6
                && pz >= Math.min(z1, z2) - 1e-6
                && pz <= Math.max(z1, z2) + 1e-6;
    }

    private static MapModel.ProgressInfo buildProgress(
            final List<TrackStateStore.AppliedMilestone> milestones,
            final int cutoff,
            final int activeIndex,
            final Map<String, TrackStateStore.StoredMilestoneRow> liveMilestones,
            final Map<String, TrackStateStore.StoredObjectiveRow> liveObjectives,
            final Map<String, List<MapModel.Point2>> polygons,
            final WorldNames names,
            final Map<String, ObjectivePresentation.ObjectiveSpec> objectiveSpecs,
            final Map<String, String> advancementIcons,
            final Set<String> availableSlots) {
        final List<MapModel.ProgressStep> steps = new ArrayList<>(cutoff + 1);
        MapModel.@Nullable ActiveMilestone activeInfo = null;
        for (int i = 0; i <= cutoff; i++) {
            final TrackStateStore.AppliedMilestone m = milestones.get(i);
            if (isUnlocked(m, liveMilestones.get(m.key()))) {
                steps.add(new MapModel.ProgressStep("done", null));
            } else if (i == activeIndex) {
                final ActiveEval eval = evaluateActive(
                        m, liveObjectives, polygons, names, objectiveSpecs, advancementIcons, availableSlots);
                steps.add(new MapModel.ProgressStep("active", eval.share()));
                activeInfo = eval.milestone();
            } else {
                steps.add(new MapModel.ProgressStep("pending", null));
            }
        }
        return new MapModel.ProgressInfo(steps, activeInfo);
    }

    private static ActiveEval evaluateActive(
            final TrackStateStore.AppliedMilestone m,
            final Map<String, TrackStateStore.StoredObjectiveRow> liveObjectives,
            final Map<String, List<MapModel.Point2>> polygons,
            final WorldNames names,
            final Map<String, ObjectivePresentation.ObjectiveSpec> objectiveSpecs,
            final Map<String, String> advancementIcons,
            final Set<String> availableSlots) {
        final List<MapModel.ObjectiveProgress> list =
                new ArrayList<>(m.objectives().size());
        double total = 0.0;
        for (final TrackStateStore.AppliedObjective obj : m.objectives()) {
            final String compositeKey = m.key() + ":" + obj.key();
            final TrackStateStore.@Nullable StoredObjectiveRow live = liveObjectives.get(compositeKey);
            final double share;
            if (live != null && live.completed() != null) {
                share = 1.0;
            } else {
                final long target = live != null && live.target() > 0 ? live.target() : obj.target();
                final long amount = live != null ? Math.max(0L, live.amount()) : 0L;
                share = target > 0 ? Math.min(1.0, (double) amount / target) : 0.0;
            }
            total += share;
            final ObjectivePresentation.ObjectiveSpec spec =
                    objectiveSpecs.getOrDefault(compositeKey, ObjectivePresentation.ObjectiveSpec.EMPTY);
            final String label = ObjectivePresentation.objectiveTextDe(m.key(), obj, spec, names);
            final String icon = ObjectivePresentation.objectiveIcon(obj.type(), spec, advancementIcons, availableSlots);
            list.add(new MapModel.ObjectiveProgress(label, share, icon));
        }
        final double mean = list.isEmpty() ? 0.0 : total / list.size();
        final ObjectivePresentation.UnlockLabel unlock = ObjectivePresentation.unlockLabel(m, polygons);
        return new ActiveEval(mean, new MapModel.ActiveMilestone(unlock.name(), unlock.icon(), list));
    }

    private static MapModel.@Nullable BorderInfo borderForMilestone(
            final TrackStateStore.AppliedMilestone m, final Map<String, List<MapModel.Point2>> polygons) {
        final String regionName =
                m.borderRegions().isEmpty() ? m.key() : m.borderRegions().getLast();
        final @Nullable List<MapModel.Point2> corners = ObjectivePresentation.lookupPolygon(polygons, regionName);
        if (corners == null || corners.size() < 3) {
            return null;
        }
        return new MapModel.BorderInfo(ObjectivePresentation.formatDimensions(corners), toCoords(corners));
    }

    private static boolean isUnlocked(
            final TrackStateStore.AppliedMilestone m, final TrackStateStore.@Nullable StoredMilestoneRow live) {
        return m.adminUnlocked() || "UNLOCKED".equalsIgnoreCase(liveStateOf(live));
    }

    private static String liveStateOf(final TrackStateStore.@Nullable StoredMilestoneRow live) {
        return live == null ? "LOCKED" : live.state();
    }

    private WorldNames readWorldNames() {
        return WorldNames.fromStore(documents);
    }

    private static TrackData readTrackData(final Jdbi jdbi) {
        return jdbi.withHandle(MapStateReader::readTrackDataOnHandle);
    }

    private static TrackData readTrackDataOnHandle(final Handle handle) {
        final TrackStateStore.AppliedSnapshot applied = TrackStateStore.readSnapshot(handle);
        final Map<String, TrackStateStore.StoredMilestoneRow> milestones = new LinkedHashMap<>();
        for (final TrackStateStore.StoredMilestoneRow row : TrackStateStore.readStoredMilestones(handle)) {
            milestones.put(row.key(), row);
        }
        final Map<String, TrackStateStore.StoredObjectiveRow> objectives = new LinkedHashMap<>();
        for (final TrackStateStore.StoredObjectiveRow row : TrackStateStore.readStoredObjectives(handle)) {
            objectives.put(row.milestoneKey() + ":" + row.key(), row);
        }
        final Map<String, String> appliedMilestoneOverrides =
                TrackStateStore.readBootableOverrides(handle, TrackStateStore.GROUP_MILESTONES);
        final Map<String, String> appliedBorderOverrides =
                TrackStateStore.readBootableOverrides(handle, TrackStateStore.GROUP_CUSTOM_BORDER);
        return new TrackData(
                applied.milestones(), milestones, objectives, appliedMilestoneOverrides, appliedBorderOverrides);
    }

    private JsonObject mergedSettings(final String groupName, final List<SettingStore.Value> smpOverrides) {
        final JsonObject tree = defaultSettingsTree(groupName);
        for (final SettingStore.Value override : smpOverrides) {
            if (!groupName.equals(override.group())) {
                continue;
            }
            applyPath(tree, override.path(), JsonParser.parseString(override.value()));
        }
        return tree;
    }

    private JsonObject mergedAppliedSettings(final String groupName, final Map<String, String> appliedOverrides) {
        final JsonObject tree = defaultSettingsTree(groupName);
        for (final Map.Entry<String, String> entry : appliedOverrides.entrySet()) {
            applyPath(tree, entry.getKey(), JsonParser.parseString(entry.getValue()));
        }
        return tree;
    }

    private JsonObject defaultSettingsTree(final String groupName) {
        final JsonObject tree = new JsonObject();
        if (settings == null) {
            return tree;
        }
        final Optional<SettingStore.Group> group = settings.group("smp", groupName);
        if (group.isPresent()) {
            final JsonElement parsed = JsonParser.parseString(group.get().defaults());
            if (parsed.isJsonObject()) {
                for (final Map.Entry<String, JsonElement> entry :
                        parsed.getAsJsonObject().entrySet()) {
                    tree.add(entry.getKey(), entry.getValue().deepCopy());
                }
            }
        }
        return tree;
    }

    private static void applyPath(final JsonObject root, final String path, final JsonElement value) {
        final String[] parts = path.split("\\.", -1);
        JsonObject current = root;
        for (int i = 0; i < parts.length - 1; i++) {
            final @Nullable JsonElement child = current.get(parts[i]);
            if (child != null && child.isJsonObject()) {
                current = child.getAsJsonObject();
            } else {
                final JsonObject created = new JsonObject();
                current.add(parts[i], created);
                current = created;
            }
        }
        current.add(parts[parts.length - 1], value);
    }

    private static Map<String, List<MapModel.Point2>> readBorderPolygons(
            final JsonObject tree, final String overworld) {
        final Map<String, List<MapModel.Point2>> result = new LinkedHashMap<>();
        final @Nullable JsonElement worldsEl = tree.get("worlds");
        if (worldsEl == null || !worldsEl.isJsonArray()) {
            return result;
        }
        for (final JsonElement worldEl : worldsEl.getAsJsonArray()) {
            if (!worldEl.isJsonObject()) {
                continue;
            }
            final JsonObject worldObj = worldEl.getAsJsonObject();
            if (!overworld.equals(stringField(worldObj, "world"))) {
                continue;
            }
            final @Nullable JsonElement polygonsEl = worldObj.get("polygons");
            if (polygonsEl == null || !polygonsEl.isJsonArray()) {
                continue;
            }
            for (final JsonElement polyEl : polygonsEl.getAsJsonArray()) {
                if (!polyEl.isJsonObject()) {
                    continue;
                }
                final JsonObject polyObj = polyEl.getAsJsonObject();
                final String name = stringField(polyObj, "name");
                final List<MapModel.Point2> corners = readCorners(polyObj.get("corners"));
                if (!name.isEmpty() && corners.size() >= 3) {
                    result.put(name, corners);
                }
            }
        }
        return result;
    }

    private static MapModel.Point2 readSpawnPoint(
            final JsonObject spawnTree,
            final JsonObject borderTree,
            final Map<String, List<MapModel.Point2>> polygons,
            final MapModel.@Nullable BorderInfo activeBorder) {
        final @Nullable JsonElement spawnEl = spawnTree.get("nordtal-spawn");
        if (spawnEl != null && spawnEl.isJsonObject()) {
            final JsonObject obj = spawnEl.getAsJsonObject();
            if (obj.has("x") && obj.has("z")) {
                final int x = (int) Math.floor(obj.get("x").getAsDouble());
                final int z = (int) Math.floor(obj.get("z").getAsDouble());
                if (activeBorder == null || pointInPolygon(x, z, activeBorder.points())) {
                    return new MapModel.Point2(x, z);
                }
            }
        }
        final @Nullable List<MapModel.Point2> spawnPoly = ObjectivePresentation.lookupPolygon(polygons, "Spawn");
        if (spawnPoly != null && !spawnPoly.isEmpty()) {
            long sumX = 0;
            long sumZ = 0;
            for (final MapModel.Point2 corner : spawnPoly) {
                sumX += corner.x();
                sumZ += corner.z();
            }
            return new MapModel.Point2((int) (sumX / spawnPoly.size()), (int) (sumZ / spawnPoly.size()));
        }
        final @Nullable JsonElement centreEl = borderTree.get("border-centre");
        if (centreEl != null && centreEl.isJsonObject()) {
            final JsonObject obj = centreEl.getAsJsonObject();
            if (obj.has("x") && obj.has("z")) {
                return new MapModel.Point2((int) Math.floor(obj.get("x").getAsDouble()), (int)
                        Math.floor(obj.get("z").getAsDouble()));
            }
        }
        return DEFAULT_SPAWN;
    }

    private static List<MapModel.NpcMarker> readNpcs(
            final Jdbi jdbi, final String overworld, final MapModel.@Nullable BorderInfo activeBorder) {
        final List<MapModel.NpcMarker> rows = jdbi.withHandle(handle -> handle.createQuery(NPC_QUERY)
                .bind("world", overworld)
                .map((rs, ctx) -> {
                    final UUID id = rs.getObject("id", UUID.class);
                    final @Nullable String nameDe = rs.getString("name_de");
                    final @Nullable String nameEn = rs.getString("name_en");
                    final String name = nameDe != null && !nameDe.isBlank()
                            ? nameDe.strip()
                            : (nameEn != null ? nameEn.strip() : id.toString());
                    final double x = rs.getDouble("x");
                    final double z = rs.getDouble("z");
                    final String colour = parsePlateColour(rs.getString("plate_colour"));
                    final @Nullable String symbol = rs.getString("plate_icon");
                    final @Nullable UUID skin = rs.getObject("skin", UUID.class);
                    final @Nullable String head = skin == null ? null : "/api/map/npc-head/" + skin + ".png";
                    return new MapModel.NpcMarker(id.toString(), name, x, z, colour, symbol, head);
                })
                .list());
        if (activeBorder == null) {
            return rows;
        }
        return rows.stream()
                .filter(npc -> pointInPolygon(npc.x(), npc.z(), activeBorder.points()))
                .toList();
    }

    private static String parsePlateColour(final @Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return hexColour(Npc.PlateColour.BLUE);
        }
        try {
            return hexColour(Npc.PlateColour.valueOf(raw.strip().toUpperCase(Locale.ROOT)));
        } catch (final IllegalArgumentException ignored) {
            return hexColour(Npc.PlateColour.BLUE);
        }
    }

    private static List<MapModel.StationMarker> readStations(final Jdbi jdbi, final String overworld) {
        return jdbi.withHandle(handle -> handle.createQuery("""
                        SELECT id, name, x, z, (placed_by IS NULL) AS is_spawn
                        FROM smp_rail_station
                        WHERE world = :world AND hidden = FALSE
                        ORDER BY (placed_by IS NULL) DESC, name NULLS LAST, x, z
                        """)
                .bind("world", overworld)
                .map((rs, ctx) -> {
                    final UUID id = rs.getObject("id", UUID.class);
                    final @Nullable String rawName = rs.getString("name");
                    final boolean spawn = rs.getBoolean("is_spawn");
                    final String name = rawName != null && !rawName.isBlank() ? rawName : (spawn ? "Spawn" : "Bahnhof");
                    return new MapModel.StationMarker(id.toString(), name, rs.getInt("x"), rs.getInt("z"));
                })
                .list());
    }

    private static List<List<List<Integer>>> readRailLines(final Jdbi jdbi, final String overworld) {
        return jdbi.withHandle(handle -> {
            final Map<UUID, List<MapModel.Point2>> byEdge = new LinkedHashMap<>();
            handle.createQuery("""
                            SELECT e.id AS edge_id, r.x, r.z
                            FROM smp_rail_edge e
                            JOIN smp_rail_edge_rail r ON r.edge = e.id
                            WHERE e.world = :world
                            ORDER BY e.id, r.ordinal
                            """)
                    .bind("world", overworld)
                    .map((rs, ctx) -> {
                        final UUID edgeId = rs.getObject("edge_id", UUID.class);
                        byEdge.computeIfAbsent(edgeId, ignored -> new ArrayList<>())
                                .add(new MapModel.Point2(rs.getInt("x"), rs.getInt("z")));
                        return edgeId;
                    })
                    .list();
            final List<List<List<Integer>>> lines = new ArrayList<>(byEdge.size());
            for (final List<MapModel.Point2> points : byEdge.values()) {
                final List<List<Integer>> simplified = simplifyRail(points);
                if (simplified.size() >= 2) {
                    lines.add(simplified);
                }
            }
            return lines;
        });
    }

    private static <T> List<T> mergeById(
            final List<T> live, final List<T> extra, final Function<T, String> idExtractor) {
        if (extra.isEmpty()) {
            return live;
        }
        final List<T> merged = new ArrayList<>(live);
        final Set<String> seen = new LinkedHashSet<>();
        for (final T item : live) {
            seen.add(idExtractor.apply(item));
        }
        for (final T item : extra) {
            if (seen.add(idExtractor.apply(item))) {
                merged.add(item);
            }
        }
        return List.copyOf(merged);
    }

    private static List<List<List<Integer>>> mergeRails(
            final List<List<List<Integer>>> live, final List<List<List<Integer>>> extra) {
        if (extra.isEmpty()) {
            return live;
        }
        final List<List<List<Integer>>> merged = new ArrayList<>(live.size() + extra.size());
        merged.addAll(live);
        merged.addAll(extra);
        return List.copyOf(merged);
    }

    private static List<MapModel.Point2> readCorners(final @Nullable JsonElement cornersEl) {
        final List<MapModel.Point2> corners = new ArrayList<>();
        if (cornersEl == null || !cornersEl.isJsonArray()) {
            return corners;
        }
        for (final JsonElement el : cornersEl.getAsJsonArray()) {
            if (!el.isJsonObject()) {
                continue;
            }
            final JsonObject obj = el.getAsJsonObject();
            if (obj.has("x") && obj.has("z")) {
                corners.add(new MapModel.Point2(
                        obj.get("x").getAsInt(), obj.get("z").getAsInt()));
            }
        }
        return corners;
    }

    private static String stringField(final JsonObject obj, final String key) {
        final @Nullable JsonElement el = obj.get(key);
        return el != null && el.isJsonPrimitive() ? el.getAsString().strip() : "";
    }

    private static List<List<Integer>> toCoords(final List<MapModel.Point2> points) {
        final List<List<Integer>> list = new ArrayList<>(points.size());
        for (final MapModel.Point2 point : points) {
            list.add(List.of(point.x(), point.z()));
        }
        return list;
    }

    private record TrackData(
            List<TrackStateStore.AppliedMilestone> applied,
            Map<String, TrackStateStore.StoredMilestoneRow> milestones,
            Map<String, TrackStateStore.StoredObjectiveRow> objectives,
            Map<String, String> appliedMilestoneOverrides,
            Map<String, String> appliedBorderOverrides) {}

    private record ActiveEval(double share, MapModel.ActiveMilestone milestone) {}

    /** Resolved active border, next border and visible progress bar. */
    record BorderAndProgress(
            MapModel.@Nullable BorderInfo active,
            MapModel.@Nullable BorderInfo next,
            MapModel.@Nullable ProgressInfo progress) {}
}
