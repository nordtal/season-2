package eu.nordtal.season.database.pack;

import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.notify.Channel;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import javax.sql.DataSource;
import org.jdbi.v3.core.Jdbi;

final class JdbiPublishedPackStore implements PublishedPackStore {

    private final Jdbi jdbi;

    JdbiPublishedPackStore(final DataSource dataSource) {
        this.jdbi = Jdbis.over(Objects.requireNonNull(dataSource, "dataSource"));
    }

    @Override
    public Optional<PublishedPack> read(final Kind kind) {
        Objects.requireNonNull(kind, "kind");
        return jdbi.withHandle(
                handle -> handle.createQuery("SELECT kind, url, sha1, updated FROM published_pack WHERE kind = :kind")
                        .bind("kind", kind.name())
                        .map((rows, ctx) -> rowOf(rows))
                        .findOne());
    }

    @Override
    public Map<Kind, PublishedPack> readAll() {
        return jdbi.withHandle(handle -> {
            final Map<Kind, PublishedPack> found = new EnumMap<>(Kind.class);
            handle.createQuery("SELECT kind, url, sha1, updated FROM published_pack")
                    .map((rows, ctx) -> rowOf(rows))
                    .forEach(pack -> found.put(pack.kind(), pack));
            return Map.copyOf(found);
        });
    }

    @Override
    public boolean publish(final Kind kind, final String url, final String sha1) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(url, "url");
        Objects.requireNonNull(sha1, "sha1");
        return jdbi.inTransaction(handle -> {
            final int written = handle.createUpdate("""
                            INSERT INTO published_pack (kind, url, sha1, updated)
                            VALUES (:kind, :url, :sha1, now())
                            ON CONFLICT (kind) DO UPDATE
                                SET url = excluded.url, sha1 = excluded.sha1, updated = excluded.updated
                                WHERE published_pack.url IS DISTINCT FROM excluded.url
                                   OR published_pack.sha1 IS DISTINCT FROM excluded.sha1""")
                    .bind("kind", kind.name())
                    .bind("url", url)
                    .bind("sha1", sha1)
                    .execute();
            if (written > 0) {
                handle.createQuery("SELECT pg_notify(:channel, :kind) IS NULL")
                        .bind("channel", Channel.PACK_BUILD.sqlName())
                        .bind("kind", kind.name())
                        .mapTo(Boolean.class)
                        .one();
            }
            return written > 0;
        });
    }

    private static PublishedPack rowOf(final ResultSet rows) throws SQLException {
        return new PublishedPack(
                Kind.valueOf(rows.getString("kind")),
                rows.getString("url"),
                rows.getString("sha1").trim(),
                rows.getTimestamp("updated").toInstant());
    }
}
