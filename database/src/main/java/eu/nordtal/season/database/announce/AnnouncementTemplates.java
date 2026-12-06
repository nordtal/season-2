package eu.nordtal.season.database.announce;

import eu.nordtal.season.database.LayoutImages;
import eu.nordtal.season.database.notify.Channel;
import eu.nordtal.season.messages.document.Document;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jspecify.annotations.Nullable;

/** Persistence for saved copy-on-create announcement templates. */
final class AnnouncementTemplates {

    private AnnouncementTemplates() {}

    static List<AnnouncementBook.Template> all(final Jdbi jdbi) {
        return jdbi.withHandle(handle -> handle.createQuery("""
                        SELECT id, name, document::text AS document, changed FROM announcement_template
                        ORDER BY lower(name), id""")
                .map((rows, _) -> new AnnouncementBook.Template(
                        rows.getLong("id"),
                        rows.getString("name"),
                        Document.decode(rows.getString("document")),
                        rows.getTimestamp("changed").toInstant()))
                .list());
    }

    static Optional<AnnouncementBook.Template> find(final Jdbi jdbi, final long id) {
        return jdbi.withHandle(handle -> handle.createQuery("""
                        SELECT id, name, document::text AS document, changed FROM announcement_template
                        WHERE id = :id""")
                .bind("id", id)
                .map((rows, _) -> new AnnouncementBook.Template(
                        rows.getLong("id"),
                        rows.getString("name"),
                        Document.decode(rows.getString("document")),
                        rows.getTimestamp("changed").toInstant()))
                .findOne());
    }

    static long create(final Jdbi jdbi, final String name, final Document document) {
        final String clean = cleanName(name);
        Objects.requireNonNull(document, "document");
        return jdbi.inTransaction(handle -> {
            LayoutImages.requireStored(handle, document);
            final long id = handle.createQuery("""
                            INSERT INTO announcement_template (name, document, changed)
                            VALUES (:name, CAST(:document AS jsonb), now()) RETURNING id""")
                    .bind("name", clean)
                    .bind("document", document.json())
                    .mapTo(Long.class)
                    .one();
            notifyChange(handle);
            return id;
        });
    }

    static boolean change(
            final Jdbi jdbi,
            final long id,
            final String name,
            final Document document,
            final @Nullable Instant expected) {
        final String clean = cleanName(name);
        Objects.requireNonNull(document, "document");
        return jdbi.inTransaction(handle -> {
            LayoutImages.requireStored(handle, document);
            final int updated = handle.createUpdate("""
                            UPDATE announcement_template SET name = :name,
                                document = CAST(:document AS jsonb),
                                changed = greatest(clock_timestamp(), changed + interval '1 microsecond')
                            WHERE id = :id AND (CAST(:expected AS timestamptz) IS NULL OR changed = :expected)""")
                    .bind("expected", expected == null ? null : Timestamp.from(expected))
                    .bind("name", clean)
                    .bind("document", document.json())
                    .bind("id", id)
                    .execute();
            if (updated == 0) {
                return false;
            }
            notifyChange(handle);
            return true;
        });
    }

    static boolean delete(final Jdbi jdbi, final long id, final @Nullable Instant expected) {
        return jdbi.inTransaction(handle -> {
            final int deleted = handle.createUpdate("""
                            DELETE FROM announcement_template WHERE id = :id
                              AND (CAST(:expected AS timestamptz) IS NULL OR changed = :expected)""")
                    .bind("expected", expected == null ? null : Timestamp.from(expected))
                    .bind("id", id)
                    .execute();
            if (deleted == 0) {
                return false;
            }
            notifyChange(handle);
            return true;
        });
    }

    private static String cleanName(final String name) {
        final String trimmed = Objects.requireNonNull(name, "name").trim();
        if (trimmed.isEmpty() || trimmed.length() > 120) {
            throw new IllegalArgumentException("template name must be 1 to 120 characters");
        }
        return trimmed;
    }

    private static void notifyChange(final Handle handle) {
        handle.createQuery("SELECT pg_notify(:channel, '')")
                .bind("channel", Channel.ANNOUNCE.sqlName())
                .mapTo(String.class)
                .one();
    }
}
