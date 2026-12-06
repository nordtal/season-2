package eu.nordtal.season.settings;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import eu.nordtal.season.common.Sha256;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Computes a canonical SHA-256 hex digest over SMP {@code protected-areas} definitions. */
public final class ProtectedAreasFingerprint {

    /** One corner in block coordinates. */
    public record Corner(int x, int z) {}

    /** One normalized 3D protected area entry. */
    public record Area(String name, String world, int minY, int maxY, List<Corner> corners) {
        public Area {
            name = Objects.requireNonNull(name, "name").strip();
            world = Objects.requireNonNull(world, "world").strip();
            corners = List.copyOf(Objects.requireNonNull(corners, "corners"));
        }
    }

    private ProtectedAreasFingerprint() {}

    /** Returns the canonical SHA-256 hex digest over {@code areas} in configuration order. */
    public static String of(final List<Area> areas) {
        Objects.requireNonNull(areas, "areas");
        final StringBuilder canonical = new StringBuilder(256);
        canonical.append("v1|").append(areas.size());
        for (final Area area : areas) {
            canonical
                    .append('\n')
                    .append(area.world().length())
                    .append(':')
                    .append(area.world())
                    .append('|')
                    .append(area.name().length())
                    .append(':')
                    .append(area.name())
                    .append('|')
                    .append(area.minY())
                    .append("..")
                    .append(area.maxY())
                    .append('|')
                    .append(area.corners().size());
            for (final Corner corner : area.corners()) {
                canonical.append('|').append(corner.x()).append(',').append(corner.z());
            }
        }
        return Sha256.hex(canonical.toString());
    }

    /** Parses the {@code protected-areas} JSON array from {@code smp/spawn} and returns its canonical digest. */
    public static String fromJson(final @Nullable JsonElement element) {
        if (element == null || !element.isJsonArray()) {
            return of(List.of());
        }
        final JsonArray array = element.getAsJsonArray();
        final List<Area> areas = new ArrayList<>(array.size());
        for (final JsonElement item : array) {
            if (!(item instanceof final JsonObject obj)) {
                continue;
            }
            final String name = stringOf(obj, "name");
            final String world = stringOf(obj, "world");
            final int minY = intOf(obj, "min-y", -64);
            final int maxY = intOf(obj, "max-y", 320);
            final List<Corner> corners = new ArrayList<>();
            final JsonElement rawCorners = obj.get("corners");
            if (rawCorners != null && rawCorners.isJsonArray()) {
                for (final JsonElement cornerEl : rawCorners.getAsJsonArray()) {
                    if (cornerEl instanceof final JsonObject cornerObj) {
                        corners.add(new Corner(intOf(cornerObj, "x", 0), intOf(cornerObj, "z", 0)));
                    }
                }
            }
            areas.add(new Area(name, world, minY, maxY, corners));
        }
        return of(areas);
    }

    private static String stringOf(final JsonObject obj, final String key) {
        final @Nullable JsonElement el = obj.get(key);
        return el != null && el.isJsonPrimitive() ? el.getAsString().strip() : "";
    }

    private static int intOf(final JsonObject obj, final String key, final int fallback) {
        final @Nullable JsonElement el = obj.get(key);
        if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
            return el.getAsInt();
        }
        return fallback;
    }
}
