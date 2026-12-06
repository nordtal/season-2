package eu.nordtal.season.stewardagent.pack;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.npc.NpcArtwork;
import eu.nordtal.season.database.npc.NpcSkin;
import eu.nordtal.season.database.npc.NpcStore;
import eu.nordtal.season.database.pack.PackBuildStore;
import eu.nordtal.season.database.setting.SettingStore;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import javax.sql.DataSource;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.transaction.TransactionIsolationLevel;
import org.jspecify.annotations.Nullable;

/**
 * Effective inputs that determine the main resource pack besides fixed image assets.
 * Spin button text renders on the server and is not a pack input.
 *
 * @param prizes ordered wheel prize list as JSON of {@code item} and {@code amount}
 * @param npcs uploaded skin id per NPC as a JSON object
 * @param artworks uploaded portrait artwork id per NPC as a JSON object
 * @param skins uploaded skin bytes by NPC id, empty when reconstructed from build history
 * @param pictures uploaded artwork bytes by NPC id, empty when reconstructed from build history
 * @param snapshot PostgreSQL {@code pg_current_snapshot()} text captured in the repeatable-read input transaction
 * @param sourceRevision monotonic revision fingerprint of wheel settings and NPC versions in the same transaction
 */
record PackInputs(
        String prizes,
        String npcs,
        String artworks,
        Map<UUID, NpcSkin> skins,
        Map<UUID, NpcArtwork> pictures,
        @Nullable String snapshot,
        @Nullable String sourceRevision) {

    static final String SERVICE = "smp";
    static final String GROUP = "wheel";
    static final String PRIZES = "wheel-prizes";

    PackInputs {
        skins = Map.copyOf(skins);
        pictures = Map.copyOf(pictures);
    }

    /** Inputs without NPC skins and artworks to draw, as build history holds them. */
    PackInputs(final String prizes, final String npcs, final String artworks) {
        this(prizes, npcs, artworks, Map.of(), Map.of(), null, null);
    }

    /** Inputs with NPC skins and artworks and no MVCC snapshot (for unit tests). */
    PackInputs(
            final String prizes,
            final String npcs,
            final String artworks,
            final Map<UUID, NpcSkin> skins,
            final Map<UUID, NpcArtwork> pictures) {
        this(prizes, npcs, artworks, skins, pictures, null, null);
    }

    /** Returns the inputs {@code build} drew, as far as its record holds them. */
    static PackInputs drawnBy(final PackBuildStore.PackBuild build) {
        return new PackInputs(build.prizes(), build.npcs(), build.artworks());
    }

    /** Reads effective inputs in one repeatable-read PostgreSQL transaction and records its MVCC snapshot. */
    static PackInputs readSnapshot(final DataSource dataSource, final Path shippedPrizes) throws IOException {
        final String fallbackPrizes = Files.readString(shippedPrizes, StandardCharsets.UTF_8);
        return Jdbis.over(dataSource).inTransaction(TransactionIsolationLevel.REPEATABLE_READ, handle -> {
            handle.execute("SET TRANSACTION READ ONLY");
            final String snapshot = handle.createQuery("SELECT pg_current_snapshot()::text")
                    .mapTo(String.class)
                    .one();
            final String prizes = readPrizesWithin(handle, fallbackPrizes);
            final Map<UUID, NpcSkin> skins = readSkinsWithin(handle);
            final Map<UUID, NpcArtwork> pictures = readArtworksWithin(handle);
            final String sourceRevision = readSourceRevisionWithin(handle);
            return new PackInputs(
                    prizes,
                    ids(skins, NpcSkin::id),
                    ids(pictures, NpcArtwork::id),
                    skins,
                    pictures,
                    snapshot,
                    sourceRevision);
        });
    }

    private static String readSourceRevisionWithin(final Handle handle) {
        final String wheel = handle.createQuery("""
                        SELECT coalesce(max(changed)::text, '')
                               || '|' || count(*)
                               || '|' || coalesce(string_agg(
                                   path || '=' || coalesce(setting_override_value(service, name, path)::text, ''),
                                   ',' ORDER BY path), '')
                        FROM setting_override
                        WHERE service = :service AND name = :group""")
                .bind("service", SERVICE)
                .bind("group", GROUP)
                .mapTo(String.class)
                .one();
        final long npcVersion = handle.createQuery("SELECT coalesce(max(id), 0) FROM npc_dialogue_version")
                .mapTo(Long.class)
                .one();
        return wheel + "|" + npcVersion;
    }

    /** Reads effective inputs from stores without an MVCC snapshot. */
    static PackInputs read(final SettingStore settings, final Path shippedPrizes, final NpcStore npcs)
            throws IOException {
        final Map<UUID, NpcSkin> skins = npcs.skins();
        final Map<UUID, NpcArtwork> pictures = npcs.artworks();
        return new PackInputs(
                prizes(settings, shippedPrizes),
                ids(skins, NpcSkin::id),
                ids(pictures, NpcArtwork::id),
                skins,
                pictures,
                null,
                null);
    }

    private static String readPrizesWithin(final Handle handle, final String fallbackPrizes) {
        final Optional<String> override = handle.createQuery("""
                        SELECT setting_override_value(service, name, path)::text
                        FROM setting_override
                        WHERE service = :service AND name = :group AND path = :path""")
                .bind("service", SERVICE)
                .bind("group", GROUP)
                .bind("path", PRIZES)
                .mapTo(String.class)
                .findOne();
        if (override.isPresent()) {
            return normalized(JsonParser.parseString(override.get()));
        }
        final Optional<String> defaults = handle.createQuery("""
                        SELECT defaults::text FROM setting_group
                        WHERE service = :service AND name = :group""")
                .bind("service", SERVICE)
                .bind("group", GROUP)
                .mapTo(String.class)
                .findOne();
        if (defaults.isPresent()) {
            final JsonElement parsed = JsonParser.parseString(defaults.get());
            if (parsed.isJsonObject() && parsed.getAsJsonObject().has(PRIZES)) {
                return normalized(parsed.getAsJsonObject().get(PRIZES));
            }
        }
        return normalized(JsonParser.parseString(fallbackPrizes));
    }

    private static Map<UUID, NpcSkin> readSkinsWithin(final Handle handle) {
        final Map<UUID, NpcSkin> skins = new TreeMap<>();
        handle.createQuery("""
                        SELECT npc.id AS npc, npc_skin.id, npc_skin.model, npc_skin.png
                        FROM npc JOIN npc_skin ON npc_skin.id = npc.skin ORDER BY npc.id""")
                .map((rows, ctx) -> Map.entry(
                        rows.getObject("npc", UUID.class),
                        new NpcSkin(
                                rows.getObject("id", UUID.class),
                                NpcSkin.SkinModel.valueOf(rows.getString("model")),
                                Base64.getEncoder().encodeToString(rows.getBytes("png")))))
                .forEach(entry -> skins.put(entry.getKey(), entry.getValue()));
        return skins;
    }

    private static Map<UUID, NpcArtwork> readArtworksWithin(final Handle handle) {
        final Map<UUID, NpcArtwork> pictures = new TreeMap<>();
        handle.createQuery("""
                        SELECT npc.id AS npc, npc_artwork.id, npc_artwork.png
                        FROM npc JOIN npc_artwork ON npc_artwork.id = npc.artwork ORDER BY npc.id""")
                .map((rows, ctx) -> Map.entry(
                        rows.getObject("npc", UUID.class),
                        new NpcArtwork(
                                rows.getObject("id", UUID.class),
                                Base64.getEncoder().encodeToString(rows.getBytes("png")))))
                .forEach(entry -> pictures.put(entry.getKey(), entry.getValue()));
        return pictures;
    }

    /** Returns the id of each NPC's skin or artwork as a JSON object by NPC. */
    static <T> String ids(final Map<UUID, T> uploads, final Function<T, UUID> id) {
        final JsonObject ids = new JsonObject();
        new TreeMap<>(uploads)
                .forEach((npc, upload) ->
                        ids.addProperty(npc.toString(), id.apply(upload).toString()));
        return ids.toString();
    }

    /** Returns whether {@code other} draws the same pack (ordered prizes, NPC skins, and NPC artworks). */
    boolean drawsSame(final PackInputs other) {
        return JsonParser.parseString(prizes).equals(JsonParser.parseString(other.prizes))
                && JsonParser.parseString(npcs).equals(JsonParser.parseString(other.npcs))
                && JsonParser.parseString(artworks).equals(JsonParser.parseString(other.artworks));
    }

    /** Returns the prize list: admin override, else published defaults, else shipped defaults. */
    static String prizes(final SettingStore settings, final Path shippedPrizes) throws IOException {
        final Optional<String> stored = settings.overrides(List.of(SERVICE)).stream()
                .filter(value -> GROUP.equals(value.group()) && PRIZES.equals(value.path()))
                .map(SettingStore.Value::value)
                .findFirst();
        if (stored.isPresent()) {
            return normalized(JsonParser.parseString(stored.get()));
        }
        final Optional<JsonElement> published = settings.group(SERVICE, GROUP)
                .map(group -> JsonParser.parseString(group.defaults()))
                .filter(JsonElement::isJsonObject)
                .map(defaults -> defaults.getAsJsonObject().get(PRIZES));
        if (published.isPresent()) {
            return normalized(published.get());
        }
        return normalized(JsonParser.parseString(Files.readString(shippedPrizes, StandardCharsets.UTF_8)));
    }

    /** Keeps of each prize what the pack draws, {@code item} and {@code amount}, with default amount 1. */
    static String normalized(final JsonElement prizes) {
        if (!prizes.isJsonArray()) {
            throw new IllegalArgumentException("the wheel prizes are no list: " + prizes);
        }
        final JsonArray out = new JsonArray();
        for (final JsonElement each : prizes.getAsJsonArray()) {
            if (!each.isJsonObject() || !each.getAsJsonObject().has("item")) {
                throw new IllegalArgumentException("a wheel prize has no item: " + each);
            }
            final JsonObject prize = each.getAsJsonObject();
            final JsonObject kept = new JsonObject();
            kept.addProperty("item", prize.get("item").getAsString());
            kept.addProperty("amount", prize.has("amount") ? prize.get("amount").getAsInt() : 1);
            out.add(kept);
        }
        return out.toString();
    }
}
