package eu.nordtal.season.map;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.nordtal.season.database.npc.Npc;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Optional review overlay JSON loaded from {@code MAP_DEMO_OVERLAY} with sample stations, rails, NPCs and players. */
record DemoOverlay(
        List<MapModel.StationMarker> stations,
        List<List<List<Integer>>> rails,
        List<MapModel.NpcMarker> npcs,
        List<MapModel.LivePlayer> players) {

    private static final Logger log = LoggerFactory.getLogger(DemoOverlay.class);

    static final DemoOverlay EMPTY = new DemoOverlay(List.of(), List.of(), List.of(), List.of());

    DemoOverlay {
        stations = List.copyOf(stations);
        rails = rails.stream()
                .map(line -> line.stream().map(List::copyOf).toList())
                .toList();
        npcs = List.copyOf(npcs);
        players = List.copyOf(players);
    }

    /** Reads {@code path} into an overlay, returning {@link #EMPTY} when unset or unreadable. */
    static DemoOverlay read(final @Nullable Path path) {
        if (path == null || !Files.isRegularFile(path)) {
            return EMPTY;
        }
        try {
            final JsonElement parsed = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8));
            if (!parsed.isJsonObject()) {
                return EMPTY;
            }
            final JsonObject root = parsed.getAsJsonObject();
            return new DemoOverlay(
                    readStations(root.get("stations")),
                    readRails(root.get("rails")),
                    readNpcs(root.get("npcs")),
                    readPlayers(root.get("players")));
        } catch (final IOException | RuntimeException error) {
            log.warn("could not read demo overlay: path={} cause={}", path, error.getMessage());
            return EMPTY;
        }
    }

    private static List<MapModel.StationMarker> readStations(final @Nullable JsonElement el) {
        if (el == null || !el.isJsonArray()) {
            return List.of();
        }
        final List<MapModel.StationMarker> out = new ArrayList<>();
        for (final JsonElement item : el.getAsJsonArray()) {
            if (!item.isJsonObject()) {
                continue;
            }
            final JsonObject obj = item.getAsJsonObject();
            final String id = str(obj, "id");
            final String name = str(obj, "name");
            if (!id.isEmpty() && !name.isEmpty() && obj.has("x") && obj.has("z")) {
                out.add(new MapModel.StationMarker(
                        id, name, obj.get("x").getAsInt(), obj.get("z").getAsInt()));
            }
        }
        return out;
    }

    private static List<List<List<Integer>>> readRails(final @Nullable JsonElement el) {
        if (el == null || !el.isJsonArray()) {
            return List.of();
        }
        final List<List<List<Integer>>> out = new ArrayList<>();
        for (final JsonElement lineEl : el.getAsJsonArray()) {
            if (!lineEl.isJsonArray()) {
                continue;
            }
            final List<MapModel.Point2> points = new ArrayList<>();
            for (final JsonElement ptEl : lineEl.getAsJsonArray()) {
                if (!ptEl.isJsonArray()) {
                    continue;
                }
                final JsonArray arr = ptEl.getAsJsonArray();
                if (arr.size() >= 2) {
                    points.add(new MapModel.Point2(
                            arr.get(0).getAsInt(), arr.get(1).getAsInt()));
                }
            }
            final List<List<Integer>> simplified = MapStateReader.simplifyRail(points);
            if (simplified.size() >= 2) {
                out.add(simplified);
            }
        }
        return out;
    }

    private static List<MapModel.NpcMarker> readNpcs(final @Nullable JsonElement el) {
        if (el == null || !el.isJsonArray()) {
            return List.of();
        }
        final List<MapModel.NpcMarker> out = new ArrayList<>();
        for (final JsonElement item : el.getAsJsonArray()) {
            if (!item.isJsonObject()) {
                continue;
            }
            final JsonObject obj = item.getAsJsonObject();
            final String id = str(obj, "id");
            final String name = str(obj, "name");
            if (id.isEmpty() || name.isEmpty() || !obj.has("x") || !obj.has("z")) {
                continue;
            }
            final String colour = resolveColour(str(obj, "colour"));
            final @Nullable String symbol = optionalStr(obj, "symbol");
            final @Nullable String head = optionalStr(obj, "head");
            out.add(new MapModel.NpcMarker(
                    id, name, obj.get("x").getAsDouble(), obj.get("z").getAsDouble(), colour, symbol, head));
        }
        return out;
    }

    private static List<MapModel.LivePlayer> readPlayers(final @Nullable JsonElement el) {
        if (el == null || !el.isJsonArray()) {
            return List.of();
        }
        final List<MapModel.LivePlayer> out = new ArrayList<>();
        for (final JsonElement item : el.getAsJsonArray()) {
            if (!item.isJsonObject()) {
                continue;
            }
            final JsonObject obj = item.getAsJsonObject();
            final String id = str(obj, "id");
            final String name = str(obj, "name");
            if (id.isEmpty() || name.isEmpty() || !obj.has("x") || !obj.has("z")) {
                continue;
            }
            final @Nullable String flag = WorldNames.normalizeFlag(optionalStr(obj, "flag"));
            final @Nullable String explicitCountry = optionalStr(obj, "country");
            final @Nullable String country = explicitCountry != null ? explicitCountry : WorldNames.countryNameDe(flag);
            out.add(new MapModel.LivePlayer(
                    id, name, obj.get("x").getAsDouble(), obj.get("z").getAsDouble(), flag, country));
        }
        return out;
    }

    private static String resolveColour(final String raw) {
        if (raw.startsWith("#") && raw.length() == 7) {
            return raw.toLowerCase(Locale.ROOT);
        }
        try {
            final Npc.PlateColour colour = Npc.PlateColour.valueOf(raw.toUpperCase(Locale.ROOT));
            return MapStateReader.hexColour(colour);
        } catch (final IllegalArgumentException ignored) {
            return MapStateReader.hexColour(Npc.PlateColour.BLUE);
        }
    }

    private static String str(final JsonObject obj, final String key) {
        final @Nullable JsonElement el = obj.get(key);
        return el != null && el.isJsonPrimitive() ? el.getAsString().strip() : "";
    }

    private static @Nullable String optionalStr(final JsonObject obj, final String key) {
        final String value = str(obj, key);
        return value.isEmpty() ? null : value;
    }
}
