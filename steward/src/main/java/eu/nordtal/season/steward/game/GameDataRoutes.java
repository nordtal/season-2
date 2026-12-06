package eu.nordtal.season.steward.game;

import eu.nordtal.season.database.game.GameCatalogue;
import eu.nordtal.season.database.game.GameDataStore;
import io.javalin.http.Context;
import io.javalin.http.NotFoundResponse;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** Serves the game catalogue of the network's version and its icons to the pickers. */
public final class GameDataRoutes {

    /** The cache header of an icon sheet. The URL of a sheet names its painter. */
    public static final String ICONS_CACHE = "private, max-age=31536000, immutable";

    private final GameDataStore store;
    private @Nullable Merged merged;

    public GameDataRoutes(final GameDataStore store) {
        this.store = store;
    }

    /**
     * The game data of the newest export's version, plus per-server unfiltered catalogues for scoped existence checks.
     *
     * @param version {@code null} before any server exported, and then every registry is empty
     * @param icons {@code null} until steward-agent has drawn them
     * @param worlds the worlds each server reported at its last export, by server, kept while it is down
     * @param smp the datapacks SMP enabled at its last export, or {@code null} before SMP ever exported
     * @param servers each server's own unfiltered catalogue and complete registry list, keyed by server name
     */
    public record GameData(
            @Nullable String version,
            List<String> datapacks,
            Map<String, List<GameCatalogue.Entry>> registries,
            Map<String, List<GameCatalogue.Tag>> tags,
            @Nullable Icons icons,
            Map<String, List<String>> worlds,
            @Nullable SmpExport smp,
            @Nullable Map<String, ServerCatalogue> servers) {}

    /**
     * One server's unfiltered catalogue on its own version, separate from picker filters.
     *
     * @param version the Minecraft version this server exported
     * @param exportedAt when this server last exported its catalogue
     * @param datapacks the datapacks enabled at export
     * @param registries the unfiltered entries this server exported, by registry
     * @param tags the tags this server exported, by registry
     * @param completeRegistries registries whose exported list is complete for existence checks
     */
    public record ServerCatalogue(
            String version,
            @Nullable Instant exportedAt,
            List<String> datapacks,
            Map<String, List<GameCatalogue.Entry>> registries,
            Map<String, List<GameCatalogue.Tag>> tags,
            List<String> completeRegistries) {}

    /**
     * What SMP enabled and loaded at its last export, for datapack checks and advisory build heights.
     *
     * @param datapacks the enabled packs as Paper names them, such as {@code file/Terralith.zip}; empty when none
     * @param worldHeights build height bounds per loaded world
     */
    public record SmpExport(
            List<String> datapacks, Instant exportedAt, Map<String, GameCatalogue.WorldHeight> worldHeights) {}

    /**
     * The icon sheet of one version.
     *
     * @param url the sheet, with 32 pixels per icon
     * @param slots the slot of each item, counted left to right and then down with {@code columns} per row
     */
    public record Icons(String url, int columns, Map<String, Integer> slots) {}

    public void read(final Context ctx) {
        ctx.json(read());
    }

    /** Returns the exports and icon painters, which the live topic compares. */
    public Object changes() {
        return List.of(store.exports(), store.iconPainters());
    }

    public GameData read() {
        final Merged current = merged(store);
        final GameCatalogue catalogue = current.catalogue();
        if (catalogue == null) {
            return new GameData(
                    null, List.of(), Map.of(), Map.of(), null, current.worlds(), current.smp(), current.servers());
        }
        final String version = catalogue.minecraftVersion();
        final Icons icons = store.iconIndex(version)
                .map(index -> new Icons(iconsUrl(version, index.painter()), index.columns(), index.slots()))
                .orElse(null);
        return new GameData(
                version,
                catalogue.datapacks(),
                pickerRegistries(catalogue.registries()),
                catalogue.tags(),
                icons,
                current.worlds(),
                current.smp(),
                current.servers());
    }

    private static Map<String, List<GameCatalogue.Entry>> pickerRegistries(
            final Map<String, List<GameCatalogue.Entry>> registries) {
        final List<GameCatalogue.Entry> advancements = registries.get("advancement");
        if (advancements == null) {
            return registries;
        }
        final List<GameCatalogue.Entry> selectable = advancements.stream()
                .filter(entry -> !isRecipeAdvancement(entry.id()))
                .toList();
        final Map<String, List<GameCatalogue.Entry>> filtered = new LinkedHashMap<>(registries);
        filtered.put("advancement", selectable);
        return Map.copyOf(filtered);
    }

    private static boolean isRecipeAdvancement(final String id) {
        final int colon = id.indexOf(':');
        final String path = colon >= 0 ? id.substring(colon + 1) : id;
        return path.startsWith("recipes/");
    }

    /** Returns the SMP's item IDs once it has exported its item registry. */
    public Optional<Set<String>> smpItems() {
        return Optional.ofNullable(store.catalogues().get("smp"))
                .map(catalogue -> catalogue.registries().get("item"))
                .map(items -> items.stream().map(GameCatalogue.Entry::id).collect(Collectors.toUnmodifiableSet()));
    }

    /** Answers the icon sheet of one version. */
    public void icons(final Context ctx) {
        final GameDataStore.Icons icons = store.icons(ctx.pathParam("version"))
                .orElseThrow(() -> new NotFoundResponse("no icons are drawn for this version"));
        ctx.header("Cache-Control", ICONS_CACHE);
        ctx.contentType("image/png");
        ctx.result(icons.png());
    }

    static String iconsUrl(final String version, final String painter) {
        return "/api/game-data/" + URLEncoder.encode(version, StandardCharsets.UTF_8) + "/icons.png?painter="
                + URLEncoder.encode(painter, StandardCharsets.UTF_8);
    }

    /** Returns the newest version's union catalogue and every server's worlds, merged again after an export. */
    private synchronized Merged merged(final GameDataStore store) {
        final Map<String, Instant> exports = store.exports();
        if (merged != null && merged.exports().equals(exports)) {
            return merged;
        }
        final Map<String, GameCatalogue> catalogues = store.catalogues();
        final String newest = exports.entrySet().stream()
                .max(Map.Entry.comparingByValue(Comparator.naturalOrder()))
                .map(Map.Entry::getKey)
                .orElse(null);
        final GameCatalogue latest = newest == null ? null : catalogues.get(newest);
        final GameCatalogue union =
                latest == null ? null : GameCatalogue.union(latest.minecraftVersion(), catalogues.values());
        final Map<String, List<String>> worlds = new TreeMap<>();
        final Map<String, ServerCatalogue> servers = new TreeMap<>();
        catalogues.forEach((server, catalogue) -> {
            worlds.put(server, catalogue.worlds());
            final List<String> complete =
                    catalogue.registries().keySet().stream().sorted().toList();
            servers.put(
                    server,
                    new ServerCatalogue(
                            catalogue.minecraftVersion(),
                            exports.get(server),
                            catalogue.datapacks(),
                            catalogue.registries(),
                            catalogue.tags(),
                            complete));
        });
        final GameCatalogue smpCatalogue = catalogues.get("smp");
        final Instant smpExportedAt = exports.get("smp");
        final SmpExport smp = smpCatalogue == null || smpExportedAt == null
                ? null
                : new SmpExport(smpCatalogue.datapacks(), smpExportedAt, smpCatalogue.worldHeights());
        merged = new Merged(exports, union, worlds, smp, Map.copyOf(servers));
        return merged;
    }

    private record Merged(
            Map<String, Instant> exports,
            @Nullable GameCatalogue catalogue,
            Map<String, List<String>> worlds,
            @Nullable SmpExport smp,
            Map<String, ServerCatalogue> servers) {}
}
