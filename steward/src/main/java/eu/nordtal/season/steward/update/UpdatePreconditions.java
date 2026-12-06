package eu.nordtal.season.steward.update;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.inbox.StewardRequest;
import eu.nordtal.season.database.update.UpdateDirectory;
import eu.nordtal.season.database.update.UpdateKind;
import eu.nordtal.season.database.update.UpdateRequest;
import eu.nordtal.season.internalapi.agent.AgentClient;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.UpdatePreviewWire;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;
import java.util.function.LongConsumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Handles update precondition reservation, transactional bind and cleanup for {@link Updates}. */
final class UpdatePreconditions {

    private static final StewardTexts.Steward.Answer ANSWER =
            StewardTexts.TEXTS.steward().answer();
    private static final Logger log = LoggerFactory.getLogger(UpdatePreconditions.class);

    private UpdatePreconditions() {}

    static Updates.PreconditionVerifier using(
            final AgentClient agent,
            final BiFunction<@Nullable String, AgentWire.UpdatePreview, AgentWire.UpdatePreview> recorder) {
        return new Updates.PreconditionVerifier() {
            @Override
            public UpdatePreviewWire.PreconditionResult reserve(final UpdatePreviewWire.PreconditionCheck check) {
                return agent.reservePrecondition(check);
            }

            @Override
            public void bind(final String token, final long runId) {
                agent.bindPrecondition(token, runId);
            }

            @Override
            public void release(final String token) {
                agent.releasePrecondition(token);
            }

            @Override
            public void clearRun(final long runId) {
                agent.clearPreconditionRun(runId);
            }

            @Override
            public AgentWire.UpdatePreview recordFresh(
                    final @Nullable String service, final AgentWire.UpdatePreview preview) {
                return recorder.apply(service, preview);
            }
        };
    }

    static @Nullable String reserveOrConflict(
            final Updates.@Nullable PreconditionVerifier preconditions,
            final Context ctx,
            final @Nullable String precondition,
            final @Nullable List<String> services,
            final boolean replaceLocal,
            final Actor actor) {
        if (precondition == null) {
            return null;
        }
        if (preconditions == null) {
            throw new RequestRefused(503, ANSWER.noSources());
        }
        final List<String> cleaned = UpdateDirectory.cleaned(services);
        final UpdatePreviewWire.PreconditionResult check = preconditions.reserve(
                new UpdatePreviewWire.PreconditionCheck(cleaned, precondition, replaceLocal, actor));
        if (!check.matched() || check.token() == null) {
            // Never poison the whole-stack cache entry with a partial multi-service conflict preview.
            final AgentWire.UpdatePreview refreshed = cleaned.size() <= 1
                    ? preconditions.recordFresh(cleaned.size() == 1 ? cleaned.getFirst() : null, check.preview())
                    : check.preview();
            final UpdatePreviewWire.PreconditionConflictReason reason = check.conflictReason() == null
                    ? UpdatePreviewWire.PreconditionConflictReason.PLAN_CHANGED
                    : check.conflictReason();
            final String detail = check.detail() != null && !check.detail().isBlank()
                    ? check.detail()
                    : "The update plan changed before submission. Review the refreshed plan and confirm again.";
            ctx.status(409)
                    .json(new Updates.PreconditionConflict(detail, "UPDATE_PRECONDITION_FAILED", reason, refreshed));
            return null;
        }
        return check.token();
    }

    static UpdateRequest submitRun(
            final UpdateDirectory updates,
            final Updates.@Nullable PreconditionVerifier preconditions,
            final UpdateKind kind,
            final @Nullable List<String> services,
            final boolean replaceLocal,
            final Actor actor,
            final Duration delay,
            final @Nullable String reservationToken) {
        final StewardRequest request = replaceLocal ? new StewardRequest.Update(true) : kind.request();
        final AtomicLong boundRunId = new AtomicLong(-1L);
        final LongConsumer beforeCommit = reservationToken == null || preconditions == null
                ? ignored -> {}
                : runId -> {
                    preconditions.bind(reservationToken, runId);
                    boundRunId.set(runId);
                };
        try {
            return updates.submit(request, services, actor, delay, beforeCommit);
        } catch (final IllegalArgumentException named) {
            cleanupFailedSubmit(preconditions, reservationToken, boundRunId.get());
            throw new BadRequestResponse(named.getMessage());
        } catch (final RuntimeException failure) {
            cleanupFailedSubmit(preconditions, reservationToken, boundRunId.get());
            throw failure;
        }
    }

    static void clearRun(final Updates.@Nullable PreconditionVerifier preconditions, final long runId) {
        if (preconditions == null) {
            return;
        }
        try {
            preconditions.clearRun(runId);
        } catch (final RuntimeException failed) {
            log.debug("precondition clear failed: run={} cause={}", runId, failed.getMessage());
        }
    }

    private static void cleanupFailedSubmit(
            final Updates.@Nullable PreconditionVerifier preconditions,
            final @Nullable String token,
            final long boundRunId) {
        if (boundRunId > 0) {
            clearRun(preconditions, boundRunId);
        } else {
            release(preconditions, token);
        }
    }

    private static void release(
            final Updates.@Nullable PreconditionVerifier preconditions, final @Nullable String token) {
        if (token == null || preconditions == null) {
            return;
        }
        try {
            preconditions.release(token);
        } catch (final RuntimeException failed) {
            log.debug("precondition release failed: cause={}", failed.getMessage());
        }
    }
}
