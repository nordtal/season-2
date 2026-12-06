package eu.nordtal.season.database.pack;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.Request;
import eu.nordtal.season.database.inbox.Schedule;
import eu.nordtal.season.database.inbox.SmpRequest;
import eu.nordtal.season.database.inbox.StewardRequest;
import eu.nordtal.season.database.notify.Channel;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jspecify.annotations.Nullable;

final class JdbiPackOfferStore implements PackOfferStore {

    private static final String OFFER_COLUMNS = """
            SELECT id, run_id, inbox_request_id, source, effect_version, main_publication_id, main_sha1, main_url,
                   main_protocol_id, map_publication_id, map_sha1, map_url, map_protocol_id, target_generation,
                   deadline, state, refusal_reason, zero_offer_proved, audience_unknown, resolved_at, created_at,
                   claimed_at, completed_at
            FROM pack_offer""";

    private static final String RECIPIENT_COLUMNS = """
            SELECT offer_id, player_uuid, session_id, state, main_status, map_status, recorded_at, updated_at
            FROM pack_offer_recipient""";

    private final Jdbi jdbi;

    JdbiPackOfferStore(final DataSource dataSource) {
        this.jdbi = Jdbis.over(Objects.requireNonNull(dataSource, "dataSource"));
    }

    @Override
    public ProcessGeneration registerGeneration(
            final UUID generation, final int effectVersion, final Instant startedAt) {
        Objects.requireNonNull(generation, "generation");
        Objects.requireNonNull(startedAt, "startedAt");
        return jdbi.inTransaction(handle -> {
            handle.createUpdate("""
                            UPDATE smp_process_generation SET active = false, ended_at = COALESCE(ended_at, :now)
                            WHERE active = true""").bind("now", at(startedAt)).execute();
            handle.createUpdate("""
                            INSERT INTO smp_process_generation (generation, effect_version, started_at, active)
                            VALUES (:gen, :version, :now, true)""")
                    .bind("gen", generation)
                    .bind("version", effectVersion)
                    .bind("now", at(startedAt))
                    .execute();
            reconcilePreviousGenerationOffers(handle, generation, startedAt);
            notifyPack(handle);
            return new ProcessGeneration(generation, effectVersion, startedAt, null, true);
        });
    }

    private static void reconcilePreviousGenerationOffers(
            final Handle handle, final UUID currentGeneration, final Instant now) {
        handle.createUpdate("""
                        UPDATE pack_offer o
                        SET state = 'UNCERTAIN',
                            completed_at = COALESCE(o.completed_at, :now),
                            audience_unknown = o.audience_unknown OR NOT EXISTS (
                                SELECT 1 FROM pack_offer_recipient r
                                WHERE r.offer_id = o.id AND r.state IN ('POSSIBLE', 'SENT')
                            )
                        WHERE o.state IN ('CLAIMED', 'SENDING')
                          AND NOT o.zero_offer_proved
                          AND o.target_generation IS DISTINCT FROM :gen""")
                .bind("now", at(now))
                .bind("gen", currentGeneration)
                .execute();
        final List<UUID> staleIds = handle.createQuery("""
                        UPDATE pack_offer
                        SET state = 'REFUSED', refusal_reason = 'PACK_OFFER_STALE',
                            zero_offer_proved = true, completed_at = :now
                        WHERE state = 'QUEUED'
                          AND target_generation IS DISTINCT FROM :gen
                        RETURNING id""")
                .bind("now", at(now))
                .bind("gen", currentGeneration)
                .mapTo(UUID.class)
                .list();
        for (final UUID staleId : staleIds) {
            releaseReservationWithin(handle, staleId, now);
        }
    }

    @Override
    public void closeGeneration(final UUID generation, final Instant endedAt) {
        Objects.requireNonNull(generation, "generation");
        Objects.requireNonNull(endedAt, "endedAt");
        jdbi.useHandle(handle -> handle.createUpdate("""
                        UPDATE smp_process_generation SET active = false, ended_at = :now
                        WHERE generation = :gen AND active = true""")
                .bind("now", at(endedAt))
                .bind("gen", generation)
                .execute());
    }

    @Override
    public Optional<ProcessGeneration> activeGeneration() {
        return jdbi.withHandle(handle -> readActiveGeneration(handle));
    }

    private static Optional<ProcessGeneration> readActiveGeneration(final Handle handle) {
        return handle.createQuery("""
                        SELECT generation, effect_version, started_at, ended_at, active
                        FROM smp_process_generation WHERE active = true ORDER BY started_at DESC LIMIT 1""")
                .map((rows, ctx) -> {
                    final OffsetDateTime ended = rows.getObject("ended_at", OffsetDateTime.class);
                    return new ProcessGeneration(
                            rows.getObject("generation", UUID.class),
                            rows.getInt("effect_version"),
                            rows.getObject("started_at", OffsetDateTime.class).toInstant(),
                            ended == null ? null : ended.toInstant(),
                            rows.getBoolean("active"));
                })
                .findOne();
    }

    @Override
    public HandoffResult enqueueOffer(
            final long runId,
            final StewardRequest.LiveSwap.Source source,
            final @Nullable Long expectedMainPublicationId,
            final @Nullable String expectedMainSha1,
            final Duration offerValidity,
            final Duration reservationTtl,
            final Instant now,
            final Actor actor,
            final Inbox<SmpRequest> smpInbox) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(offerValidity, "offerValidity");
        Objects.requireNonNull(reservationTtl, "reservationTtl");
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(smpInbox, "smpInbox");
        return jdbi.inTransaction(handle -> {
            final Optional<Offer> existing = readOfferByRun(handle, runId);
            if (existing.isPresent()) {
                return new HandoffResult(
                        HandoffStatus.ALREADY_ENQUEUED,
                        existing.get(),
                        existing.get().inboxRequestId());
            }
            if (hasUnknownAudienceGuardWithin(handle)) {
                return new HandoffResult(HandoffStatus.RECOVERY_GUARD, null, null);
            }
            final Optional<ProcessGeneration> activeGen = readActiveGeneration(handle);
            if (activeGen.isEmpty()) {
                return new HandoffResult(HandoffStatus.NO_GENERATION, null, null);
            }
            if (activeGen.get().effectVersion() < CURRENT_EFFECT_VERSION) {
                return new HandoffResult(HandoffStatus.UNSUPPORTED_EFFECT_VERSION, null, null);
            }
            final Optional<PackRow> main = readPackRow(handle, "MAIN");
            if (main.isEmpty() || !matchesMain(main.get(), expectedMainPublicationId, expectedMainSha1)) {
                return new HandoffResult(HandoffStatus.PACK_CHANGED, null, null);
            }
            final Optional<PackRow> map = readPackRow(handle, "MAP");
            return writeOfferAndRequest(
                    handle,
                    runId,
                    source,
                    activeGen.get(),
                    main.get(),
                    map.orElse(null),
                    offerValidity,
                    reservationTtl,
                    now,
                    actor,
                    smpInbox);
        });
    }

    private static boolean matchesMain(
            final PackRow main, final @Nullable Long expectedPubId, final @Nullable String expectedSha1) {
        if (expectedPubId != null && !expectedPubId.equals(main.publicationId())) {
            return false;
        }
        return expectedSha1 == null || expectedSha1.equals(main.sha1());
    }

    private static HandoffResult writeOfferAndRequest(
            final Handle handle,
            final long runId,
            final StewardRequest.LiveSwap.Source source,
            final ProcessGeneration gen,
            final PackRow main,
            final @Nullable PackRow map,
            final Duration offerValidity,
            final Duration reservationTtl,
            final Instant now,
            final Actor actor,
            final Inbox<SmpRequest> smpInbox) {
        final UUID offerId = UUID.randomUUID();
        final UUID mainProtocolId = UUID.randomUUID();
        final @Nullable UUID mapProtocolId = map == null ? null : UUID.randomUUID();
        final Instant deadline = now.plus(offerValidity);
        final Instant reserveUntil = now.plus(reservationTtl);
        handle.createUpdate("""
                        INSERT INTO pack_offer
                            (id, run_id, source, effect_version, main_publication_id, main_sha1, main_url,
                             main_protocol_id, map_publication_id, map_sha1, map_url, map_protocol_id,
                             target_generation, deadline, state, created_at)
                        VALUES (:id, :runId, :source, :effectVersion, :mainPubId, :mainSha1, :mainUrl,
                                :mainProto, :mapPubId, :mapSha1, :mapUrl, :mapProto,
                                :gen, :deadline, 'QUEUED', :now)""")
                .bind("id", offerId)
                .bind("runId", runId)
                .bind("source", source.name())
                .bind("effectVersion", CURRENT_EFFECT_VERSION)
                .bind("mainPubId", main.publicationId())
                .bind("mainSha1", main.sha1())
                .bind("mainUrl", main.url())
                .bind("mainProto", mainProtocolId)
                .bind("mapPubId", map == null ? null : map.publicationId())
                .bind("mapSha1", map == null ? null : map.sha1())
                .bind("mapUrl", map == null ? null : map.url())
                .bind("mapProto", mapProtocolId)
                .bind("gen", gen.generation())
                .bind("deadline", at(deadline))
                .bind("now", at(now))
                .execute();
        insertReservation(handle, main.sha1(), runId, offerId, now, reserveUntil);
        if (map != null) {
            insertReservation(handle, map.sha1(), runId, offerId, now, reserveUntil);
        }
        final SmpRequest.SendPack requestPayload = new SmpRequest.SendPack(
                main.url(),
                main.sha1(),
                map == null ? null : map.url(),
                map == null ? null : map.sha1(),
                offerId,
                mainProtocolId,
                mapProtocolId,
                gen.generation(),
                deadline,
                CURRENT_EFFECT_VERSION);
        final Request<SmpRequest> request =
                smpInbox.submitWithin(handle, requestPayload, actor, Schedule.within(offerValidity));
        handle.createUpdate("UPDATE pack_offer SET inbox_request_id = :reqId WHERE id = :id")
                .bind("reqId", request.id())
                .bind("id", offerId)
                .execute();
        notifyPack(handle);
        final Offer offer = readOffer(handle, offerId).orElseThrow();
        return new HandoffResult(HandoffStatus.ENQUEUED, offer, request.id());
    }

    private static void insertReservation(
            final Handle handle,
            final String sha1,
            final long runId,
            final UUID offerId,
            final Instant now,
            final Instant expiresAt) {
        handle.createUpdate("""
                        INSERT INTO pack_artifact_reservation (sha1, run_id, offer_id, reserved_at, expires_at)
                        VALUES (:sha1, :runId, :offerId, :now, :expires)""")
                .bind("sha1", sha1)
                .bind("runId", runId)
                .bind("offerId", offerId)
                .bind("now", at(now))
                .bind("expires", at(expiresAt))
                .execute();
    }

    @Override
    public boolean claimOffer(final UUID offerId, final UUID expectedGeneration, final Instant now) {
        return jdbi.inTransaction(handle -> {
            final int updated = handle.createUpdate("""
                            UPDATE pack_offer
                            SET state = 'CLAIMED', claimed_at = :now
                            WHERE id = :id
                              AND state = 'QUEUED'
                              AND target_generation = :gen
                              AND deadline > :now""")
                    .bind("id", offerId)
                    .bind("gen", expectedGeneration)
                    .bind("now", at(now))
                    .execute();
            if (updated > 0) {
                notifyPack(handle);
            }
            return updated > 0;
        });
    }

    @Override
    public void refuseOfferZeroProved(final UUID offerId, final String refusalReason, final Instant now) {
        jdbi.useTransaction(handle -> {
            final int updated = handle.createUpdate("""
                            UPDATE pack_offer
                            SET state = 'REFUSED', refusal_reason = :reason, zero_offer_proved = true,
                                completed_at = :now
                            WHERE id = :id
                              AND (state IN ('QUEUED', 'CLAIMED')
                                   OR (state = 'SENDING'
                                       AND NOT EXISTS (
                                           SELECT 1 FROM pack_offer_recipient r
                                           WHERE r.offer_id = pack_offer.id AND r.state <> 'POSSIBLE'
                                       )))""")
                    .bind("id", offerId)
                    .bind("reason", refusalReason)
                    .bind("now", at(now))
                    .execute();
            if (updated > 0) {
                handle.createUpdate("""
                                UPDATE pack_offer_recipient
                                SET state = 'SKIPPED', updated_at = :now
                                WHERE offer_id = :id AND state = 'POSSIBLE'""")
                        .bind("id", offerId)
                        .bind("now", at(now))
                        .execute();
                releaseReservationWithin(handle, offerId, now);
                notifyPack(handle);
            }
        });
    }

    @Override
    public void recordPossibleRecipientsAndMarkSending(
            final UUID offerId, final Map<UUID, UUID> playerSessions, final Instant now) {
        jdbi.useTransaction(handle -> {
            for (final Map.Entry<UUID, UUID> entry : playerSessions.entrySet()) {
                handle.createUpdate("""
                                INSERT INTO pack_offer_recipient
                                    (offer_id, player_uuid, session_id, state, recorded_at, updated_at)
                                VALUES (:offerId, :player, :session, 'POSSIBLE', :now, :now)
                                ON CONFLICT (offer_id, player_uuid) DO NOTHING""")
                        .bind("offerId", offerId)
                        .bind("player", entry.getKey())
                        .bind("session", entry.getValue())
                        .bind("now", at(now))
                        .execute();
            }
            handle.createUpdate("UPDATE pack_offer SET state = 'SENDING' WHERE id = :id AND state = 'CLAIMED'")
                    .bind("id", offerId)
                    .execute();
            notifyPack(handle);
        });
    }

    @Override
    public void markRecipientSent(final UUID offerId, final UUID playerUuid, final Instant now) {
        updateRecipientState(offerId, playerUuid, RecipientState.SENT, now);
    }

    @Override
    public void markRecipientSkipped(final UUID offerId, final UUID playerUuid, final Instant now) {
        updateRecipientState(offerId, playerUuid, RecipientState.SKIPPED, now);
    }

    private void updateRecipientState(
            final UUID offerId, final UUID playerUuid, final RecipientState state, final Instant now) {
        jdbi.useHandle(handle -> handle.createUpdate("""
                        UPDATE pack_offer_recipient SET state = :state, updated_at = :now
                        WHERE offer_id = :offerId AND player_uuid = :player AND state = 'POSSIBLE'""")
                .bind("state", state.name())
                .bind("now", at(now))
                .bind("offerId", offerId)
                .bind("player", playerUuid)
                .execute());
    }

    @Override
    public void recordRecipientReceipt(
            final UUID offerId,
            final UUID playerUuid,
            final RecipientState state,
            final @Nullable String mainStatus,
            final @Nullable String mapStatus,
            final Instant now) {
        jdbi.useHandle(handle -> handle.createUpdate("""
                        UPDATE pack_offer_recipient
                        SET state = CASE
                                WHEN :state = 'SENT'
                                     AND state IN ('LOADED', 'DECLINED', 'FAILED', 'DISCONNECTED', 'TIMED_OUT')
                                THEN state
                                ELSE :state
                            END,
                            main_status = COALESCE(:mainStatus, main_status),
                            map_status = COALESCE(:mapStatus, map_status),
                            updated_at = :now
                        WHERE offer_id = :offerId AND player_uuid = :player""")
                .bind("state", state.name())
                .bind("mainStatus", mainStatus)
                .bind("mapStatus", mapStatus)
                .bind("now", at(now))
                .bind("offerId", offerId)
                .bind("player", playerUuid)
                .execute());
    }

    @Override
    public void markOfferCompleted(final UUID offerId, final boolean zeroOfferProved, final Instant now) {
        jdbi.useTransaction(handle -> {
            handle.createUpdate("""
                            UPDATE pack_offer
                            SET state = 'SENT', zero_offer_proved = :zeroProved, completed_at = :now
                            WHERE id = :id AND state IN ('CLAIMED', 'SENDING')""")
                    .bind("id", offerId)
                    .bind("zeroProved", zeroOfferProved)
                    .bind("now", at(now))
                    .execute();
            releaseReservationWithin(handle, offerId, now);
            notifyPack(handle);
        });
    }

    @Override
    public void markOfferUncertain(final UUID offerId, final boolean audienceUnknown, final Instant now) {
        jdbi.useTransaction(handle -> {
            handle.createUpdate("""
                            UPDATE pack_offer
                            SET state = 'UNCERTAIN',
                                audience_unknown = audience_unknown OR :unknown,
                                completed_at = COALESCE(completed_at, :now)
                            WHERE id = :id AND state IN ('CLAIMED', 'SENDING')""")
                    .bind("id", offerId)
                    .bind("unknown", audienceUnknown)
                    .bind("now", at(now))
                    .execute();
            notifyPack(handle);
        });
    }

    @Override
    public boolean resolveOffer(final UUID offerId, final Instant now) {
        return jdbi.inTransaction(handle -> {
            final int updated = handle.createUpdate("""
                            UPDATE pack_offer SET resolved_at = :now
                            WHERE id = :id
                              AND state IN ('CLAIMED', 'SENDING', 'UNCERTAIN')
                              AND NOT zero_offer_proved
                              AND resolved_at IS NULL""")
                    .bind("id", offerId)
                    .bind("now", at(now))
                    .execute();
            if (updated > 0) {
                notifyPack(handle);
            }
            return updated > 0;
        });
    }

    @Override
    public Optional<Offer> offer(final UUID offerId) {
        return jdbi.withHandle(handle -> readOffer(handle, offerId));
    }

    @Override
    public Optional<Offer> offerForRun(final long runId) {
        return jdbi.withHandle(handle -> readOfferByRun(handle, runId));
    }

    @Override
    public Map<Long, Offer> offersForRuns(final Collection<Long> runIds) {
        if (runIds.isEmpty()) {
            return Map.of();
        }
        return jdbi.withHandle(handle -> {
            final Map<Long, Offer> byRun = new HashMap<>();
            handle.createQuery(OFFER_COLUMNS + " WHERE run_id = ANY(:runIds)")
                    .bindArray("runIds", Long.class, List.copyOf(runIds))
                    .map((rows, ctx) -> offerOf(rows))
                    .forEach(offer -> {
                        if (offer.runId() != null) {
                            byRun.put(offer.runId(), offer);
                        }
                    });
            return Map.copyOf(byRun);
        });
    }

    @Override
    public List<Offer> unresolvedOffers() {
        return jdbi.withHandle(handle -> handle.createQuery(OFFER_COLUMNS + "\n" + """
                        WHERE state IN ('CLAIMED', 'SENDING', 'UNCERTAIN')
                          AND NOT zero_offer_proved
                          AND resolved_at IS NULL
                        ORDER BY created_at DESC""")
                .map((rows, ctx) -> offerOf(rows))
                .list());
    }

    @Override
    public boolean hasUnknownAudienceGuard() {
        return jdbi.withHandle(JdbiPackOfferStore::hasUnknownAudienceGuardWithin);
    }

    private static boolean hasUnknownAudienceGuardWithin(final Handle handle) {
        return handle.createQuery("""
                        SELECT EXISTS (
                            SELECT 1 FROM pack_offer
                            WHERE state IN ('CLAIMED', 'SENDING', 'UNCERTAIN')
                              AND NOT zero_offer_proved
                              AND audience_unknown
                              AND resolved_at IS NULL
                        )""").mapTo(Boolean.class).one();
    }

    @Override
    public Set<UUID> pausedPlayers() {
        return jdbi.withHandle(handle -> new HashSet<>(handle.createQuery("""
                        SELECT DISTINCT r.player_uuid
                        FROM pack_offer_recipient r
                        JOIN pack_offer o ON o.id = r.offer_id
                        WHERE o.state IN ('CLAIMED', 'SENDING', 'UNCERTAIN')
                          AND NOT o.zero_offer_proved
                          AND o.resolved_at IS NULL
                          AND r.state IN ('POSSIBLE', 'SENT')""")
                .map((rows, ctx) -> rows.getObject("player_uuid", UUID.class))
                .list()));
    }

    @Override
    public Set<String> activeReservedSha1s(final Instant now) {
        return jdbi.withHandle(handle -> new HashSet<>(
                handle.createQuery("""
                        SELECT DISTINCT trim(sha1) AS sha1 FROM pack_artifact_reservation
                        WHERE released_at IS NULL AND expires_at > :now
                        UNION
                        SELECT DISTINCT trim(main_sha1) AS sha1 FROM pack_offer
                        WHERE state IN ('QUEUED', 'CLAIMED', 'SENDING') AND deadline > :now
                        UNION
                        SELECT DISTINCT trim(map_sha1) AS sha1 FROM pack_offer
                        WHERE map_sha1 IS NOT NULL AND state IN ('QUEUED', 'CLAIMED', 'SENDING') AND deadline > :now""").bind("now", at(now)).mapTo(String.class).list()));
    }

    @Override
    public boolean hasActiveReservation(final UUID offerId, final Instant now) {
        return jdbi.withHandle(handle -> {
            final Optional<Offer> offer = readOffer(handle, offerId);
            if (offer.isEmpty()) {
                return false;
            }
            final Set<String> needed = new HashSet<>();
            needed.add(offer.get().mainSha1());
            if (offer.get().mapSha1() != null) {
                needed.add(offer.get().mapSha1());
            }
            final int reserved = handle.createQuery("""
                            SELECT count(DISTINCT trim(sha1)) FROM pack_artifact_reservation
                            WHERE offer_id = :offerId
                              AND trim(sha1) = ANY(:sha1s)
                              AND released_at IS NULL
                              AND expires_at > :now""")
                    .bind("offerId", offerId)
                    .bindArray("sha1s", String.class, List.copyOf(needed))
                    .bind("now", at(now))
                    .mapTo(Integer.class)
                    .one();
            return reserved >= needed.size();
        });
    }

    @Override
    public List<Recipient> recipients(final UUID offerId) {
        return jdbi.withHandle(handle -> handle.createQuery(
                        RECIPIENT_COLUMNS + " WHERE offer_id = :offerId ORDER BY recorded_at ASC, player_uuid ASC")
                .bind("offerId", offerId)
                .map((rows, ctx) -> recipientOf(rows))
                .list());
    }

    @Override
    public Map<UUID, List<Recipient>> recipientsForOffers(final Collection<UUID> offerIds) {
        if (offerIds.isEmpty()) {
            return Map.of();
        }
        return jdbi.withHandle(handle -> {
            final Map<UUID, List<Recipient>> grouped = new HashMap<>();
            handle.createQuery(
                            RECIPIENT_COLUMNS + " WHERE offer_id = ANY(:ids) ORDER BY recorded_at ASC, player_uuid ASC")
                    .bindArray("ids", UUID.class, List.copyOf(offerIds))
                    .map((rows, ctx) -> recipientOf(rows))
                    .forEach(recipient -> grouped.computeIfAbsent(recipient.offerId(), ignored -> new ArrayList<>())
                            .add(recipient));
            return Map.copyOf(grouped);
        });
    }

    private static void releaseReservationWithin(final Handle handle, final UUID offerId, final Instant now) {
        handle.createUpdate("""
                        UPDATE pack_artifact_reservation SET released_at = :now
                        WHERE offer_id = :offerId AND released_at IS NULL""").bind("now", at(now)).bind("offerId", offerId).execute();
    }

    private static Optional<Offer> readOffer(final Handle handle, final UUID offerId) {
        return handle.createQuery(OFFER_COLUMNS + " WHERE id = :id")
                .bind("id", offerId)
                .map((rows, ctx) -> offerOf(rows))
                .findOne();
    }

    private static Optional<Offer> readOfferByRun(final Handle handle, final long runId) {
        return handle.createQuery(OFFER_COLUMNS + " WHERE run_id = :runId")
                .bind("runId", runId)
                .map((rows, ctx) -> offerOf(rows))
                .findOne();
    }

    private record PackRow(@Nullable Long publicationId, String url, String sha1) {}

    private static Optional<PackRow> readPackRow(final Handle handle, final String kind) {
        return handle.createQuery("SELECT publication_id, url, sha1 FROM published_pack WHERE kind = :kind FOR SHARE")
                .bind("kind", kind)
                .map((rows, ctx) -> {
                    final long pubId = rows.getLong("publication_id");
                    return new PackRow(
                            rows.wasNull() ? null : pubId,
                            rows.getString("url"),
                            rows.getString("sha1").trim());
                })
                .findOne();
    }

    private static void notifyPack(final Handle handle) {
        handle.createQuery("SELECT pg_notify(:channel, '') IS NULL")
                .bind("channel", Channel.PACK.sqlName())
                .mapTo(Boolean.class)
                .one();
    }

    private static Offer offerOf(final ResultSet rows) throws SQLException {
        final long run = rows.getLong("run_id");
        final Long runId = rows.wasNull() ? null : run;
        final long req = rows.getLong("inbox_request_id");
        final Long inboxRequestId = rows.wasNull() ? null : req;
        final long mainPub = rows.getLong("main_publication_id");
        final Long mainPublicationId = rows.wasNull() ? null : mainPub;
        final long mapPub = rows.getLong("map_publication_id");
        final Long mapPublicationId = rows.wasNull() ? null : mapPub;
        final String mapSha = rows.getString("map_sha1");
        final OffsetDateTime resolved = rows.getObject("resolved_at", OffsetDateTime.class);
        final OffsetDateTime claimed = rows.getObject("claimed_at", OffsetDateTime.class);
        final OffsetDateTime completed = rows.getObject("completed_at", OffsetDateTime.class);
        return new Offer(
                rows.getObject("id", UUID.class),
                runId,
                inboxRequestId,
                StewardRequest.LiveSwap.Source.valueOf(rows.getString("source")),
                rows.getInt("effect_version"),
                mainPublicationId,
                rows.getString("main_sha1").trim(),
                rows.getString("main_url"),
                rows.getObject("main_protocol_id", UUID.class),
                mapPublicationId,
                mapSha == null ? null : mapSha.trim(),
                rows.getString("map_url"),
                rows.getObject("map_protocol_id", UUID.class),
                rows.getObject("target_generation", UUID.class),
                rows.getObject("deadline", OffsetDateTime.class).toInstant(),
                OfferState.valueOf(rows.getString("state")),
                rows.getString("refusal_reason"),
                rows.getBoolean("zero_offer_proved"),
                rows.getBoolean("audience_unknown"),
                resolved == null ? null : resolved.toInstant(),
                rows.getObject("created_at", OffsetDateTime.class).toInstant(),
                claimed == null ? null : claimed.toInstant(),
                completed == null ? null : completed.toInstant());
    }

    private static Recipient recipientOf(final ResultSet rows) throws SQLException {
        return new Recipient(
                rows.getObject("offer_id", UUID.class),
                rows.getObject("player_uuid", UUID.class),
                rows.getObject("session_id", UUID.class),
                RecipientState.valueOf(rows.getString("state")),
                rows.getString("main_status"),
                rows.getString("map_status"),
                rows.getObject("recorded_at", OffsetDateTime.class).toInstant(),
                rows.getObject("updated_at", OffsetDateTime.class).toInstant());
    }

    private static OffsetDateTime at(final Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
