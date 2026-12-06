package eu.nordtal.season.database.announce;

import eu.nordtal.season.common.json.Json;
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

    /** Reads the frozen payloads of every requested revision id, indexed by revision id. */
    static java.util.Map<Long, AnnouncementBook.FrozenDelivery> readMany(
            final Handle handle, final java.util.Set<Long> ids) {
        if (ids.isEmpty()) {
            return java.util.Map.of();
        }
        final java.util.Map<Long, String> sources = new java.util.LinkedHashMap<>();
        final java.util.Map<Long, List<AnnouncementBook.FrozenTarget>> targets = new java.util.LinkedHashMap<>();
        handle.createQuery("""
                        SELECT r.id, r.source, t.language, t.channel, t.payload::text AS payload
                        FROM announcement_delivery_revision r
                        JOIN announcement_delivery_target t ON t.revision = r.id
                        WHERE r.id = ANY(:ids)
                        ORDER BY r.id, t.language""")
                .bindArray("ids", Long.class, List.copyOf(ids))
                .map((rs, _) -> {
                    final long revId = rs.getLong("id");
                    sources.putIfAbsent(revId, rs.getString("source"));
                    targets.computeIfAbsent(revId, _ -> new ArrayList<>())
                            .add(new AnnouncementBook.FrozenTarget(
                                    rs.getString("language"), rs.getString("channel"), rs.getString("payload")));
                    return revId;
                })
                .list();
        final java.util.Map<Long, AnnouncementBook.FrozenDelivery> result = new java.util.LinkedHashMap<>();
        targets.forEach((revId, list) -> result.put(
                revId, new AnnouncementBook.FrozenDelivery(sources.getOrDefault(revId, ""), List.copyOf(list))));
        return result;
    }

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
        return pinTargets(handle, announcement.id(), announcement.targets(), draft);
    }

    static @Nullable Long pinTargets(
            final Handle handle,
            final long announcementId,
            final List<AnnouncementBook.Target> targets,
            final AnnouncementBook.@Nullable DeliveryDraft draft) {
        if (draft == null) {
            return null;
        }
        final long revision = handle.createQuery("""
                        INSERT INTO announcement_delivery_revision (announcement, source) VALUES (:id, :source)
                        RETURNING id""")
                .bind("id", announcementId)
                .bind("source", draft.source())
                .mapTo(Long.class)
                .one();
        for (final AnnouncementBook.Target target : targets) {
            final @Nullable String payload = draft.payloads().get(target.language());
            if (payload != null) {
                handle.createUpdate("""
                                INSERT INTO announcement_delivery_target (revision, language, channel, payload)
                                VALUES (:revision, :language, :channel, CAST(:payload AS jsonb))""")
                        .bind("revision", revision)
                        .bind("language", target.language())
                        .bind("channel", target.channel())
                        .bind("payload", payload)
                        .execute();
            }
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
                announcement.sourceTemplate(),
                announcement.removed());
        return pin(handle, updated, freeze.apply(updated));
    }

    /** Returns whether {@code existing} already stores identical source, channels and payloads for {@code targets}. */
    static boolean matches(
            final AnnouncementBook.FrozenDelivery existing,
            final List<AnnouncementBook.Target> targets,
            final AnnouncementBook.DeliveryDraft draft) {
        if (!Objects.equals(existing.source(), draft.source())) {
            return false;
        }
        for (final AnnouncementBook.Target target : targets) {
            final Optional<AnnouncementBook.FrozenTarget> frozen = existing.targets().stream()
                    .filter(each -> each.language().equals(target.language()))
                    .findFirst();
            final @Nullable String wanted = draft.payloads().get(target.language());
            if (frozen.isEmpty()
                    || !frozen.get().channel().equals(target.channel())
                    || wanted == null
                    || !Json.tree(frozen.get().payload()).equals(Json.tree(wanted))) {
                return false;
            }
        }
        return true;
    }
}
