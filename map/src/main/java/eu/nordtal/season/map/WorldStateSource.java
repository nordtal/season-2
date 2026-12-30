package eu.nordtal.season.map;

import eu.nordtal.season.database.game.GameDataStore;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Supplies Overworld state, live players, NPC skins and game icon sheets to {@link MapServer}. */
interface WorldStateSource {

    /** One live player entry with its latest position write time, or {@code null} for fixed overlay players. */
    record TimedPlayer(MapModel.LivePlayer player, @Nullable Instant updated) {

        public TimedPlayer {
            Objects.requireNonNull(player, "player");
        }
    }

    /** Refreshes cached game catalogue and icon index metadata from PostgreSQL. */
    default void refreshGameData() {}

    /** Reads the current Overworld document using the active terrain generation. */
    MapModel.WorldDocument readWorld(TerrainService terrainService);

    /** Reads currently online players with their write timestamps for the {@code players} SSE stream. */
    List<TimedPlayer> readPlayers();

    /** Reads raw PNG skin bytes for {@code skinId}. */
    Optional<byte[]> readNpcSkinPng(UUID skinId);

    /** Reads the game icon sprite sheet for {@code version}. */
    default Optional<GameDataStore.Icons> readGameIcons(final String version) {
        return Optional.empty();
    }
}
