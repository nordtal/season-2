package eu.nordtal.season.stewardagent.run;

import eu.nordtal.season.database.pack.PublishedPackStore;
import eu.nordtal.season.database.pack.PublishedPackStore.Kind;
import eu.nordtal.season.database.pack.PublishedPackStore.PublishedPack;
import eu.nordtal.season.database.update.RunStep;
import eu.nordtal.season.database.update.UpdateRequest;
import eu.nordtal.season.internalapi.agent.Topology;
import java.util.Objects;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

/**
 * The resource pack of an update, built before its countdown from the release that carries the run out.
 * Tracks exact publication lineage so cancelled runs only restore if no intervening publication landed.
 */
@Slf4j
final class UpdatePack {

    private UpdatePack() {}

    /** Run-owned provenance pair of a pack build authored during an update run. */
    record Change(
            @Nullable Long previousPublicationId,
            @Nullable String previousSha1,
            @Nullable String previousUrl,
            @Nullable Long newPublicationId,
            String newSha1) {}

    /**
     * Builds the pack and writes an install step when the published main pack changed.
     *
     * @return the run-owned previous and new publication pair, when the build changed the main pack
     */
    static Optional<Change> build(final Runner runner, final long runId, final Steps record) {
        if (runner.pack.equals(Runner.PackBuild.NONE)) {
            return Optional.empty();
        }
        final PublishedPackStore packs = PublishedPackStore.using(runner.database.dataSource());
        final @Nullable PublishedPack before = active(packs);
        runner.pack.build(runId);
        final @Nullable PublishedPack after = active(packs);
        if (after == null) {
            return Optional.empty();
        }
        final boolean samePub = before != null
                && Objects.equals(after.publicationId(), before.publicationId())
                && after.sha1().equals(before.sha1());
        if (samePub) {
            return Optional.empty();
        }
        final @Nullable String beforeSha = before == null ? null : before.sha1();
        log.info("pack built for the run: from={} to={}", beforeSha, after.sha1());
        record.begin(RunStep.Kind.INSTALL, null)
                .change(Topology.RESOURCE_PACK, beforeSha, after.sha1(), null)
                .done();
        return Optional.of(new Change(
                before == null ? null : before.publicationId(),
                beforeSha,
                before == null ? null : before.url(),
                after.publicationId(),
                after.sha1()));
    }

    /** Restores the previous publication on cancellation only when the run-owned publication is still active. */
    static void restore(final Runner runner, final UpdateRequest request, final Change change) {
        if (change.newPublicationId() == null) {
            log.info("run cancelled, no publication id to compare, new pack kept: request={}", request.id());
            return;
        }
        if (change.previousPublicationId() == null) {
            log.info("run cancelled, no previous pack, new pack kept: request={}", request.id());
            return;
        }
        try {
            final PublishedPackStore packs = PublishedPackStore.using(runner.database.dataSource());
            final boolean restored =
                    packs.restoreMainPublication(change.newPublicationId(), change.previousPublicationId());
            if (restored) {
                log.info(
                        "run cancelled, previous pack restored: request={} sha1={}",
                        request.id(),
                        change.previousSha1());
            } else {
                log.info(
                        "run cancelled, intervening publication preserved: request={} expectedPub={}",
                        request.id(),
                        change.newPublicationId());
            }
        } catch (final RuntimeException unwritten) {
            log.warn(
                    "run cancelled, previous pack not restored: request={} cause={}",
                    request.id(),
                    unwritten.getMessage());
        }
    }

    private static @Nullable PublishedPack active(final PublishedPackStore packs) {
        try {
            return packs.read(Kind.MAIN).orElse(null);
        } catch (final RuntimeException unread) {
            log.warn("active pack unreadable: cause={}", unread.getMessage());
            return null;
        }
    }
}
