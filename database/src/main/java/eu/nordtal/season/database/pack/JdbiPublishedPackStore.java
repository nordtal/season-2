package eu.nordtal.season.database.pack;

import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.notify.Channel;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import javax.sql.DataSource;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jspecify.annotations.Nullable;

final class JdbiPublishedPackStore implements PublishedPackStore {

    private static final String SELECT_PACK =
            "SELECT kind, publication_id, url, sha1, updated, size_bytes, built_at, builder_image, legacy"
                    + " FROM published_pack";

    private static final String SELECT_PUBLICATION =
            "SELECT id, kind, url, sha1, size_bytes, built_at, attempt_id, builder_image, run_id, previous_id,"
                    + " published_at, legacy FROM pack_publication";

    private final Jdbi jdbi;

    JdbiPublishedPackStore(final DataSource dataSource) {
        this.jdbi = Jdbis.over(Objects.requireNonNull(dataSource, "dataSource"));
    }

    @Override
    public Optional<PublishedPack> read(final Kind kind) {
        Objects.requireNonNull(kind, "kind");
        return jdbi.withHandle(handle -> handle.createQuery(SELECT_PACK + " WHERE kind = :kind")
                .bind("kind", kind.name())
                .map((rows, ctx) -> rowOf(rows))
                .findOne());
    }

    @Override
    public Map<Kind, PublishedPack> readAll() {
        return jdbi.withHandle(handle -> {
            final Map<Kind, PublishedPack> found = new EnumMap<>(Kind.class);
            handle.createQuery(SELECT_PACK)
                    .map((rows, ctx) -> rowOf(rows))
                    .forEach(pack -> found.put(pack.kind(), pack));
            return Map.copyOf(found);
        });
    }

    @Override
    public Optional<Publication> publication(final long id) {
        return jdbi.withHandle(handle -> readPublication(handle, id));
    }

    @Override
    public boolean publish(final Kind kind, final String url, final String sha1) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(url, "url");
        Objects.requireNonNull(sha1, "sha1");
        return jdbi.inTransaction(handle -> {
            final Optional<PublishedPack> existing = readForUpdate(handle, kind);
            if (existing.isPresent()
                    && existing.get().url().equals(url)
                    && existing.get().sha1().equals(sha1)) {
                return false;
            }
            final Long previousId = existing.map(PublishedPack::publicationId).orElse(null);
            final long pubId = insertPublication(handle, kind, url, sha1, null, null, null, null, null, previousId);
            upsertPublishedPack(handle, kind, pubId, url, sha1, null, null, null, false);
            notifyChannels(handle, kind);
            return true;
        });
    }

    @Override
    public Publication publishMap(
            final String url, final String sha1, final @Nullable Long sizeBytes, final @Nullable Instant builtAt) {
        Objects.requireNonNull(url, "url");
        Objects.requireNonNull(sha1, "sha1");
        return jdbi.inTransaction(handle -> {
            final Optional<PublishedPack> existing = readForUpdate(handle, Kind.MAP);
            final Long previousId = existing.map(PublishedPack::publicationId).orElse(null);
            final long pubId =
                    insertPublication(handle, Kind.MAP, url, sha1, sizeBytes, builtAt, null, null, null, previousId);
            upsertPublishedPack(handle, Kind.MAP, pubId, url, sha1, sizeBytes, builtAt, null, false);
            notifyChannels(handle, Kind.MAP);
            return readPublication(handle, pubId).orElseThrow();
        });
    }

    @Override
    public Publication publishMain(
            final String url,
            final String sha1,
            final @Nullable Long sizeBytes,
            final @Nullable Instant builtAt,
            final @Nullable String builderImage,
            final @Nullable Long attemptId,
            final @Nullable Long runId) {
        Objects.requireNonNull(url, "url");
        Objects.requireNonNull(sha1, "sha1");
        return jdbi.inTransaction(handle -> {
            final Optional<PublishedPack> existing = readForUpdate(handle, Kind.MAIN);
            final Long previousId = existing.map(PublishedPack::publicationId).orElse(null);
            final long pubId = insertPublication(
                    handle, Kind.MAIN, url, sha1, sizeBytes, builtAt, attemptId, builderImage, runId, previousId);
            upsertPublishedPack(handle, Kind.MAIN, pubId, url, sha1, sizeBytes, builtAt, builderImage, false);
            notifyChannels(handle, Kind.MAIN);
            return readPublication(handle, pubId).orElseThrow();
        });
    }

    @Override
    public boolean restoreMainPublication(
            final long expectedPublicationId, final @Nullable Long previousPublicationId) {
        return jdbi.inTransaction(handle -> {
            final Optional<PublishedPack> current = readForUpdate(handle, Kind.MAIN);
            if (current.isEmpty()
                    || current.get().publicationId() == null
                    || current.get().publicationId() != expectedPublicationId) {
                return false;
            }
            if (previousPublicationId == null) {
                handle.createUpdate("DELETE FROM published_pack WHERE kind = 'MAIN'")
                        .execute();
                notifyChannels(handle, Kind.MAIN);
                return true;
            }
            final Optional<Publication> previous = readPublication(handle, previousPublicationId);
            if (previous.isEmpty() || previous.get().kind() != Kind.MAIN) {
                return false;
            }
            final Publication target = previous.get();
            upsertPublishedPack(
                    handle,
                    Kind.MAIN,
                    target.id(),
                    target.url(),
                    target.sha1(),
                    target.sizeBytes(),
                    target.builtAt(),
                    target.builderImage(),
                    target.legacy());
            restoreActiveBuildForAttempt(handle, target.attemptId());
            notifyChannels(handle, Kind.MAIN);
            return true;
        });
    }

    private static void restoreActiveBuildForAttempt(final Handle handle, final @Nullable Long attemptId) {
        if (attemptId == null) {
            return;
        }
        final Optional<Long> buildId = handle.createQuery(
                        "SELECT build_id FROM pack_build_attempt WHERE id = :id AND build_id IS NOT NULL")
                .bind("id", attemptId)
                .mapTo(Long.class)
                .findOne();
        if (buildId.isEmpty()) {
            return;
        }
        handle.createUpdate("UPDATE pack_build SET state = 'SUPERSEDED' WHERE state = 'ACTIVE' AND id <> :id")
                .bind("id", buildId.get())
                .execute();
        handle.createUpdate("UPDATE pack_build SET state = 'ACTIVE' WHERE id = :id AND state = 'SUPERSEDED'")
                .bind("id", buildId.get())
                .execute();
    }

    private static Optional<PublishedPack> readForUpdate(final Handle handle, final Kind kind) {
        return handle.createQuery(SELECT_PACK + " WHERE kind = :kind FOR UPDATE")
                .bind("kind", kind.name())
                .map((rows, ctx) -> rowOf(rows))
                .findOne();
    }

    private static Optional<Publication> readPublication(final Handle handle, final long id) {
        return handle.createQuery(SELECT_PUBLICATION + " WHERE id = :id")
                .bind("id", id)
                .map((rows, ctx) -> publicationOf(rows))
                .findOne();
    }

    private static long insertPublication(
            final Handle handle,
            final Kind kind,
            final String url,
            final String sha1,
            final @Nullable Long sizeBytes,
            final @Nullable Instant builtAt,
            final @Nullable Long attemptId,
            final @Nullable String builderImage,
            final @Nullable Long runId,
            final @Nullable Long previousId) {
        return handle.createUpdate("""
                        INSERT INTO pack_publication
                            (kind, url, sha1, size_bytes, built_at, attempt_id, builder_image, run_id, previous_id)
                        VALUES (:kind, :url, :sha1, :sizeBytes, :builtAt, :attemptId, :builderImage, :runId, :previousId)""")
                .bind("kind", kind.name())
                .bind("url", url)
                .bind("sha1", sha1)
                .bind("sizeBytes", sizeBytes)
                .bind("builtAt", at(builtAt))
                .bind("attemptId", attemptId)
                .bind("builderImage", builderImage)
                .bind("runId", runId)
                .bind("previousId", previousId)
                .executeAndReturnGeneratedKeys("id")
                .mapTo(Long.class)
                .one();
    }

    private static void upsertPublishedPack(
            final Handle handle,
            final Kind kind,
            final long publicationId,
            final String url,
            final String sha1,
            final @Nullable Long sizeBytes,
            final @Nullable Instant builtAt,
            final @Nullable String builderImage,
            final boolean legacy) {
        handle.createUpdate("""
                        INSERT INTO published_pack
                            (kind, publication_id, url, sha1, updated, size_bytes, built_at, builder_image, legacy)
                        VALUES (:kind, :pubId, :url, :sha1, now(), :sizeBytes, :builtAt, :builderImage, :legacy)
                        ON CONFLICT (kind) DO UPDATE
                            SET publication_id = excluded.publication_id,
                                url = excluded.url,
                                sha1 = excluded.sha1,
                                updated = excluded.updated,
                                size_bytes = excluded.size_bytes,
                                built_at = excluded.built_at,
                                builder_image = excluded.builder_image,
                                legacy = excluded.legacy""")
                .bind("kind", kind.name())
                .bind("pubId", publicationId)
                .bind("url", url)
                .bind("sha1", sha1)
                .bind("sizeBytes", sizeBytes)
                .bind("builtAt", at(builtAt))
                .bind("builderImage", builderImage)
                .bind("legacy", legacy)
                .execute();
    }

    private static void notifyChannels(final Handle handle, final Kind kind) {
        handle.createQuery("SELECT pg_notify(:channel, :kind) IS NULL")
                .bind("channel", Channel.PACK_BUILD.sqlName())
                .bind("kind", kind.name())
                .mapTo(Boolean.class)
                .one();
        if (kind == Kind.MAIN) {
            handle.createQuery("SELECT pg_notify(:channel, '') IS NULL")
                    .bind("channel", Channel.PACK.sqlName())
                    .mapTo(Boolean.class)
                    .one();
        }
    }

    private static PublishedPack rowOf(final ResultSet rows) throws SQLException {
        final long pubId = rows.getLong("publication_id");
        final Long publicationId = rows.wasNull() ? null : pubId;
        final long size = rows.getLong("size_bytes");
        final Long sizeBytes = rows.wasNull() ? null : size;
        final OffsetDateTime built = rows.getObject("built_at", OffsetDateTime.class);
        return new PublishedPack(
                Kind.valueOf(rows.getString("kind")),
                publicationId,
                rows.getString("url"),
                rows.getString("sha1").trim(),
                rows.getObject("updated", OffsetDateTime.class).toInstant(),
                sizeBytes,
                built == null ? null : built.toInstant(),
                rows.getString("builder_image"),
                rows.getBoolean("legacy"));
    }

    private static Publication publicationOf(final ResultSet rows) throws SQLException {
        final long size = rows.getLong("size_bytes");
        final Long sizeBytes = rows.wasNull() ? null : size;
        final long attempt = rows.getLong("attempt_id");
        final Long attemptId = rows.wasNull() ? null : attempt;
        final long run = rows.getLong("run_id");
        final Long runId = rows.wasNull() ? null : run;
        final long prev = rows.getLong("previous_id");
        final Long previousId = rows.wasNull() ? null : prev;
        final OffsetDateTime built = rows.getObject("built_at", OffsetDateTime.class);
        return new Publication(
                rows.getLong("id"),
                Kind.valueOf(rows.getString("kind")),
                rows.getString("url"),
                rows.getString("sha1").trim(),
                sizeBytes,
                built == null ? null : built.toInstant(),
                attemptId,
                rows.getString("builder_image"),
                runId,
                previousId,
                rows.getObject("published_at", OffsetDateTime.class).toInstant(),
                rows.getBoolean("legacy"));
    }

    private static @Nullable OffsetDateTime at(final @Nullable Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }
}
