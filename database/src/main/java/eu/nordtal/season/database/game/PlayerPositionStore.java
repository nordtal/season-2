package eu.nordtal.season.database.game;

import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.notify.Channel;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.core.statement.PreparedBatch;
import org.jspecify.annotations.Nullable;

/** Stores live horizontal player positions written by smp and read by the Overworld map. */
public final class PlayerPositionStore {

    /** One player's horizontal position in a world, stamped on the writer's clock. */
    public record PlayerPosition(UUID mcUuid, String world, double x, double z, Instant updated) {

        public PlayerPosition {
            Objects.requireNonNull(mcUuid, "mcUuid");
            Objects.requireNonNull(world, "world");
            if (world.isEmpty()) {
                throw new IllegalArgumentException("world must not be empty");
            }
            if (!Double.isFinite(x) || !Double.isFinite(z)) {
                throw new IllegalArgumentException("coordinates must be finite");
            }
            Objects.requireNonNull(updated, "updated");
        }
    }

    /** One fresh player row joined with the player's latest known name, optional country flag glyph and write time. */
    public record LivePlayerRow(
            UUID mcUuid,
            String name,
            double x,
            double z,
            @Nullable String flag,
            Instant updated) {

        public LivePlayerRow {
            Objects.requireNonNull(mcUuid, "mcUuid");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(updated, "updated");
        }
    }

    private final Jdbi jdbi;

    public PlayerPositionStore(final DataSource dataSource) {
        this.jdbi = Jdbis.over(Objects.requireNonNull(dataSource, "dataSource"));
    }

    /** Returns a store backed by {@code dataSource}. */
    public static PlayerPositionStore using(final DataSource dataSource) {
        return new PlayerPositionStore(dataSource);
    }

    /** Upserts a batch of player positions and notifies listeners in the same transaction. */
    public void upsertBatch(final List<PlayerPosition> positions) {
        Objects.requireNonNull(positions, "positions");
        if (positions.isEmpty()) {
            return;
        }
        final List<PlayerPosition> validated = List.copyOf(positions);
        jdbi.useTransaction(handle -> {
            final PreparedBatch batch = handle.prepareBatch("""
                    INSERT INTO smp_player_position (mc_uuid, world, x, z, updated)
                    VALUES (:mcUuid, :world, :x, :z, :updated)
                    ON CONFLICT (mc_uuid) DO UPDATE
                        SET world = EXCLUDED.world,
                            x = EXCLUDED.x,
                            z = EXCLUDED.z,
                            updated = EXCLUDED.updated""");
            for (final PlayerPosition position : validated) {
                batch.bind("mcUuid", position.mcUuid())
                        .bind("world", position.world())
                        .bind("x", position.x())
                        .bind("z", position.z())
                        .bind("updated", toUtc(position.updated()))
                        .add();
            }
            batch.execute();
            notifyChanged(handle);
        });
    }

    /** Deletes one player's live position row and notifies listeners in the same transaction. */
    public void delete(final UUID mcUuid) {
        Objects.requireNonNull(mcUuid, "mcUuid");
        jdbi.useTransaction(handle -> {
            handle.createUpdate("DELETE FROM smp_player_position WHERE mc_uuid = :mcUuid")
                    .bind("mcUuid", mcUuid)
                    .execute();
            notifyChanged(handle);
        });
    }

    /** Deletes every live position row and notifies listeners in the same transaction. */
    public void deleteAll() {
        jdbi.useTransaction(handle -> {
            handle.execute("DELETE FROM smp_player_position");
            notifyChanged(handle);
        });
    }

    /** Reads live player positions in {@code world} stamped at or after {@code cutoff}. */
    public List<LivePlayerRow> readFresh(final String world, final Instant cutoff) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(cutoff, "cutoff");
        return jdbi.withHandle(handle -> handle.createQuery("""
                        SELECT p.mc_uuid,
                               COALESCE(op.mc_name, pn.mc_name, al.mc_name, p.mc_uuid::text) AS name,
                               p.x,
                               p.z,
                               u.flag,
                               p.updated
                        FROM smp_player_position p
                                 LEFT JOIN online_player op ON op.mc_uuid = p.mc_uuid
                                 LEFT JOIN player_name pn ON pn.mc_uuid = p.mc_uuid
                                 LEFT JOIN account_link al ON al.mc_uuid = p.mc_uuid
                                 LEFT JOIN discord_user u ON u.discord_id = al.discord_id
                        WHERE p.world = :world
                          AND p.updated >= :cutoff
                        ORDER BY lower(COALESCE(op.mc_name, pn.mc_name, al.mc_name, p.mc_uuid::text)), p.mc_uuid""")
                .bind("world", world)
                .bind("cutoff", toUtc(cutoff))
                .map((rs, ctx) -> new LivePlayerRow(
                        Objects.requireNonNull(rs.getObject("mc_uuid", UUID.class), "mc_uuid"),
                        Objects.requireNonNull(rs.getString("name"), "name"),
                        rs.getDouble("x"),
                        rs.getDouble("z"),
                        rs.getString("flag"),
                        Objects.requireNonNull(rs.getObject("updated", OffsetDateTime.class), "updated")
                                .toInstant()))
                .list());
    }

    private static void notifyChanged(final Handle handle) {
        // In the same transaction, so a listener woken by the signal reads the committed rows.
        handle.createQuery("SELECT pg_notify(:channel, '') IS NULL")
                .bind("channel", Channel.PLAYER_POSITION.sqlName())
                .mapTo(Boolean.class)
                .one();
    }

    private static OffsetDateTime toUtc(final Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
