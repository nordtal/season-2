package eu.nordtal.season.map;

import eu.nordtal.season.database.game.GameCatalogue;
import eu.nordtal.season.database.game.GameDataStore;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Caches the {@code smp} game catalogue advancement icons and icon index between {@code GAME_DATA} refreshes. */
final class GameMetadataCache {

    private final @Nullable GameDataStore gameData;
    private volatile @Nullable Snapshot cached;

    GameMetadataCache(final @Nullable GameDataStore gameData) {
        this.gameData = gameData;
    }

    /** Returns the cached metadata, loading it once on first access if not yet refreshed. */
    Snapshot current() {
        final @Nullable Snapshot existing = cached;
        if (existing != null) {
            return existing;
        }
        final Snapshot loaded = readFromStore();
        cached = loaded;
        return loaded;
    }

    /** Reloads the {@code smp} catalogue and icon index from PostgreSQL and replaces the cached snapshot. */
    void refresh() {
        cached = readFromStore();
    }

    private Snapshot readFromStore() {
        if (gameData == null) {
            return Snapshot.EMPTY;
        }
        final @Nullable GameCatalogue smp = gameData.catalogue("smp").orElse(null);
        if (smp == null) {
            return Snapshot.EMPTY;
        }
        final Map<String, String> advancementIcons = new LinkedHashMap<>();
        final @Nullable List<GameCatalogue.Entry> advancements =
                smp.registries().get("advancement");
        if (advancements != null) {
            for (final GameCatalogue.Entry entry : advancements) {
                if (entry.icon() != null && !entry.icon().isBlank()) {
                    advancementIcons.put(
                            ObjectivePresentation.normalizeId(entry.id()),
                            ObjectivePresentation.normalizeId(entry.icon()));
                }
            }
        }
        final GameDataStore.@Nullable IconIndex iconIndex =
                gameData.iconIndex(smp.minecraftVersion()).orElse(null);
        final Set<String> availableSlots =
                iconIndex == null ? Set.of() : iconIndex.slots().keySet();
        return new Snapshot(smp.minecraftVersion(), advancementIcons, iconIndex, availableSlots);
    }

    /** Cached game version, advancement icon map, sprite sheet index and available icon ids. */
    record Snapshot(
            @Nullable String version,
            Map<String, String> advancementIcons,
            GameDataStore.@Nullable IconIndex iconIndex,
            Set<String> availableSlots) {

        static final Snapshot EMPTY = new Snapshot(null, Map.of(), null, Set.of());
    }
}
