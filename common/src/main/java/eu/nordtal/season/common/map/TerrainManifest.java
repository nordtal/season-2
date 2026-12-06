package eu.nordtal.season.common.map;

import com.google.gson.Gson;
import eu.nordtal.season.common.json.Json;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** Shared filesystem manifest, attempt record, and path grammar for rendered terrain tiles. */
public final class TerrainManifest {

    /** Current on-disk manifest schema version. */
    public static final int VERSION = 1;

    /** Default expected cadence between renders, in hours. */
    public static final int DEFAULT_CADENCE_HOURS = 24;

    /** Blocks covered by one BlueMap level-1 tile along each axis, at one block per pixel. */
    public static final int TILE_SIZE = 500;

    /** First row of a BlueMap level-1 tile's lower metadata plane. */
    public static final int META_ROW = TILE_SIZE + 1;

    /** Minimum height in pixels of a valid BlueMap low-resolution tile. */
    public static final int MIN_TILE_HEIGHT = META_ROW + TILE_SIZE;

    /** Manifest filename inside the shared map directory. */
    public static final String MANIFEST_FILE = "manifest.json";

    /** Attempt filename inside the shared map directory. */
    public static final String ATTEMPT_FILE = "attempt.json";

    /** Subdirectory holding immutable published generations. */
    public static final String GENERATIONS_DIR = "generations";

    /** Subdirectory holding in-progress renders before publication. */
    public static final String STAGING_DIR = "staging";

    /** Fixed BlueMap map ID written by the renderer for the play Overworld. */
    public static final String BLUEMAP_MAP_ID = "nordtal";

    /** Play area bounds covering blocks 0..9983 on both horizontal axes. */
    public static final Bounds PLAY_BOUNDS = new Bounds(0, 0, 9984, 9984);

    private static final Pattern GENERATION_ID = Pattern.compile("^[0-9]{8}T[0-9]{6}Z-[0-9a-f]{4}$");
    private static final Pattern TILE_COORD = Pattern.compile("^-?(?:0|[1-9][0-9]{0,6})$");
    private static final Pattern WORLD_NAME = Pattern.compile("^[a-z0-9_.-]{1,64}$");
    private static final DateTimeFormatter ID_STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    private static final Gson PRETTY_WITH_NULLS =
            Json.gson().newBuilder().serializeNulls().setPrettyPrinting().create();

    private TerrainManifest() {}

    /** Horizontal block bounds of a rendered world, inclusive on min and exclusive on max. */
    public record Bounds(int minX, int minZ, int maxXExclusive, int maxZExclusive) {

        public Bounds {
            if (maxXExclusive <= minX || maxZExclusive <= minZ) {
                throw new IllegalArgumentException("bounds must have positive extent: " + minX + ".." + maxXExclusive);
            }
        }

        /** Returns whether the level-1 tile at {@code tileX}, {@code tileZ} intersects these bounds. */
        public boolean containsTile(final int tileX, final int tileZ) {
            final long startX = (long) tileX * TILE_SIZE;
            final long endX = startX + TILE_SIZE;
            final long startZ = (long) tileZ * TILE_SIZE;
            final long endZ = startZ + TILE_SIZE;
            return endX > minX && startX < maxXExclusive && endZ > minZ && startZ < maxZExclusive;
        }
    }

    /** Coverage and tile count of one world inside a published generation. */
    public record World(Bounds bounds, int tiles) {

        public World {
            Objects.requireNonNull(bounds, "bounds");
            if (tiles < 0) {
                throw new IllegalArgumentException("tile count must not be negative: " + tiles);
            }
        }
    }

    /** Metadata of one immutable rendered generation. */
    public record Generation(Instant sourceAt, Instant renderedAt, Map<String, World> worlds) {

        public Generation {
            Objects.requireNonNull(sourceAt, "sourceAt");
            Objects.requireNonNull(renderedAt, "renderedAt");
            worlds = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(worlds, "worlds")));
        }
    }

    /** Root document written to {@code manifest.json}. */
    public record Manifest(
            int version, @Nullable String active, Map<String, Generation> generations, int cadenceHours) {

        public Manifest {
            generations = Collections.unmodifiableMap(
                    new LinkedHashMap<>(Objects.requireNonNull(generations, "generations")));
            if (cadenceHours <= 0) {
                throw new IllegalArgumentException("cadenceHours must be positive: " + cadenceHours);
            }
        }

        /** Returns an empty manifest with no active or retained generations. */
        public static Manifest empty() {
            return new Manifest(VERSION, null, Map.of(), DEFAULT_CADENCE_HOURS);
        }

        /** Returns the active generation entry when {@link #active} names one present in {@link #generations}. */
        public Optional<Generation> activeGeneration() {
            return active == null ? Optional.empty() : Optional.ofNullable(generations.get(active));
        }
    }

    /** Latest render attempt written to {@code attempt.json} independently of the active generation. */
    public record Attempt(
            Instant startedAt,
            @Nullable Instant endedAt,
            boolean ok,
            @Nullable String reason) {

        public Attempt {
            Objects.requireNonNull(startedAt, "startedAt");
        }
    }

    /** Returns whether {@code id} matches the generation identifier grammar. */
    public static boolean isValidGenerationId(final @Nullable String id) {
        return id != null && GENERATION_ID.matcher(id).matches();
    }

    /** Returns whether {@code name} is a valid single-segment world identifier. */
    public static boolean isValidWorldName(final @Nullable String name) {
        return name != null
                && !".".equals(name)
                && !"..".equals(name)
                && WORLD_NAME.matcher(name).matches();
    }

    /** Parses a canonical tile coordinate, refusing leading plus, leading zeros, and {@code -0}. */
    public static Optional<Integer> parseTileCoordinate(final @Nullable String raw) {
        if (raw == null || "-0".equals(raw) || !TILE_COORD.matcher(raw).matches()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Integer.parseInt(raw));
        } catch (final NumberFormatException overflow) {
            return Optional.empty();
        }
    }

    /** Creates a unique generation identifier for {@code startedAt} with four random lower-case hex digits. */
    public static String generateId(final Instant startedAt, final SecureRandom random) {
        final int suffix = random.nextInt(0x10000);
        return ID_STAMP.format(startedAt) + "-" + String.format(java.util.Locale.ROOT, "%04x", suffix);
    }

    /** Encodes a manifest or attempt as formatted JSON keeping explicit {@code null} fields. */
    public static String encode(final Object value) {
        return PRETTY_WITH_NULLS.toJson(value);
    }

    /** Reads {@code manifest.json} from {@code mapsDir}, or empty when absent. */
    public static Optional<Manifest> readManifest(final Path mapsDir) throws IOException {
        final Path file = mapsDir.resolve(MANIFEST_FILE);
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        final Manifest decoded = Json.decode(Files.readString(file, StandardCharsets.UTF_8), Manifest.class);
        if (decoded == null || decoded.generations() == null) {
            throw new IOException("malformed terrain manifest: " + file);
        }
        return Optional.of(
                new Manifest(decoded.version(), decoded.active(), decoded.generations(), decoded.cadenceHours()));
    }

    /** Reads {@code attempt.json} from {@code mapsDir}, or empty when absent. */
    public static Optional<Attempt> readAttempt(final Path mapsDir) throws IOException {
        final Path file = mapsDir.resolve(ATTEMPT_FILE);
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        final Attempt decoded = Json.decode(Files.readString(file, StandardCharsets.UTF_8), Attempt.class);
        if (decoded == null || decoded.startedAt() == null) {
            throw new IOException("malformed terrain attempt: " + file);
        }
        return Optional.of(decoded);
    }
}
