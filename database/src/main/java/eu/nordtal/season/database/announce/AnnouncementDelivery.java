package eu.nordtal.season.database.announce;

import eu.nordtal.season.messages.document.Document;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import org.jdbi.v3.core.Handle;
import org.jspecify.annotations.Nullable;

/** Persistence for an immutable Discord delivery approval. */
final class AnnouncementDelivery {

    private AnnouncementDelivery() {}

    static Optional<AnnouncementBook.FrozenDelivery> read(final Handle handle, final String condition, final long id) {
        final var query = handle.createQuery("""
                        SELECT r.source, t.language, t.channel, t.payload::text
                        FROM announcement_delivery_revision r
                        JOIN announcement_delivery_target t ON t.revision = r.id
                        WHERE """ + " " + condition + " ORDER BY t.language")
                .bind("id", id);
        return query.scanResultSet((supplier, _) -> {
            try (var rows = supplier.get()) {
                final List<AnnouncementBook.FrozenTarget> targets = new ArrayList<>();
                String source = "";
                while (rows.next()) {
                    source = rows.getString("source");
                    targets.add(new AnnouncementBook.FrozenTarget(
                            rows.getString("language"), rows.getString("channel"), rows.getString("payload")));
                }
                return targets.isEmpty()
                        ? Optional.empty()
                        : Optional.of(new AnnouncementBook.FrozenDelivery(source, List.copyOf(targets)));
            }
        });
    }

    static @Nullable Long pin(
            final Handle handle,
            final AnnouncementBook.Announcement announcement,
            final AnnouncementBook.@Nullable DeliveryDraft draft) {
        if (draft == null) {
            return null;
        }
        final long revision = handle.createQuery("""
                        INSERT INTO announcement_delivery_revision (announcement, source) VALUES (:id, :source)
                        RETURNING id""")
                .bind("id", announcement.id())
                .bind("source", draft.source())
                .mapTo(Long.class)
                .one();
        for (final AnnouncementBook.Target target : announcement.targets()) {
            handle.createUpdate("""
                            INSERT INTO announcement_delivery_target (revision, language, channel, payload)
                            VALUES (:revision, :language, :channel, CAST(:payload AS jsonb))""")
                    .bind("revision", revision)
                    .bind("language", target.language())
                    .bind("channel", target.channel())
                    .bind("payload", Objects.requireNonNull(draft.payloads().get(target.language())))
                    .execute();
        }
        return revision;
    }

    static @Nullable Long pinDocument(
            final Handle handle,
            final AnnouncementBook.Announcement announcement,
            final Document document,
            final Function<AnnouncementBook.Announcement, AnnouncementBook.@Nullable DeliveryDraft> freeze) {
        final AnnouncementBook.Announcement updated = new AnnouncementBook.Announcement(
                announcement.id(),
                document,
                announcement.changed(),
                announcement.sent(),
                announcement.scheduledAt(),
                announcement.scheduledBy(),
                announcement.targets(),
                null,
                announcement.sourceTemplate());
        return pin(handle, updated, freeze.apply(updated));
    }
}
