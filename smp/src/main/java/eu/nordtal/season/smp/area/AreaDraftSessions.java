package eu.nordtal.season.smp.area;

import eu.nordtal.season.database.inbox.AreaShape;
import eu.nordtal.season.database.inbox.SmpRequest;
import eu.nordtal.season.smp.capture.CaptureMode;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * Tracks ID-bound area editor drafts, revision checks and idempotent operation outcomes independently of Bukkit.
 */
final class AreaDraftSessions {

    private static final int MAX_REMEMBERED = 64;

    private final Map<UUID, AreaDraft> active = new HashMap<>();
    private final Map<String, SmpRequest.AreaDraft.Answer> openOutcomes = boundedMap();
    private final Map<String, SmpRequest.AreaDraft.Answer> opOutcomes = boundedMap();
    private final Map<String, Boolean> closedIds = boundedMap();

    /** Opens an ID-bound draft, returning a cached outcome when {@code requestId} was already processed. */
    SmpRequest.AreaDraft.Answer open(
            final UUID playerId,
            final @Nullable String requestId,
            final String purpose,
            final String mode,
            final String world,
            final boolean heights,
            final List<AreaShape> shapes,
            final boolean worldLoaded,
            final String playerWorld,
            final BooleanSupplier tryBeginCapture,
            final Supplier<Optional<CaptureMode>> activeMode,
            final BooleanSupplier equipTool,
            final Runnable releaseCapture) {
        final String reqKey = requestId == null || requestId.isBlank() ? null : playerId + ":" + requestId;
        if (reqKey != null && openOutcomes.containsKey(reqKey)) {
            final SmpRequest.AreaDraft.Answer cached = openOutcomes.get(reqKey);
            final @Nullable AreaDraft current = active.get(playerId);
            if (current != null && cached.draftId() != null && cached.draftId().equals(current.draftId())) {
                return ok(current, playerWorld);
            }
            final String status =
                    cached.draftId() != null && closedIds.containsKey(cached.draftId()) ? "closed" : "gone";
            return SmpRequest.AreaDraft.Answer.statusOnly(status, cached.draftId(), null, playerWorld);
        }
        if (!worldLoaded) {
            return SmpRequest.AreaDraft.Answer.statusOnly("unloaded-world", null, null, playerWorld);
        }
        if (!tryBeginCapture.getAsBoolean()) {
            return SmpRequest.AreaDraft.Answer.statusOnly(
                    "capture-active", null, activeMode.get().map(Enum::name).orElse(null), playerWorld);
        }
        if (!equipTool.getAsBoolean()) {
            releaseCapture.run();
            return SmpRequest.AreaDraft.Answer.statusOnly("hotbar-full", null, null, playerWorld);
        }
        final String draftId = UUID.randomUUID().toString();
        final AreaDraft draft = new AreaDraft(draftId, purpose, mode, world, heights, shapes);
        active.put(playerId, draft);
        final SmpRequest.AreaDraft.Answer answer = ok(draft, playerWorld);
        if (reqKey != null) {
            openOutcomes.put(reqKey, answer);
        }
        return answer;
    }

    /** Registers a legacy draft opened without an explicit request ID. */
    AreaDraft registerLegacy(
            final UUID playerId, final String world, final boolean heights, final List<AreaShape> shapes) {
        final AreaDraft draft = new AreaDraft(world, heights, shapes);
        active.put(playerId, draft);
        return draft;
    }

    /** Returns the active draft for {@code playerId}, or {@code null}. */
    @Nullable
    AreaDraft get(final UUID playerId) {
        return active.get(playerId);
    }

    /** Reads the named draft or probes for any active draft when {@code draftId} is null. */
    SmpRequest.AreaDraft.Answer read(
            final UUID playerId,
            final @Nullable String draftId,
            final Supplier<Optional<CaptureMode>> activeMode,
            final String playerWorld) {
        final @Nullable AreaDraft current = active.get(playerId);
        if (draftId == null || draftId.isBlank()) {
            if (current != null) {
                return ok(current, playerWorld);
            }
            return SmpRequest.AreaDraft.Answer.statusOnly(
                    "none", null, activeMode.get().map(Enum::name).orElse(null), playerWorld);
        }
        if (current != null && draftId.equals(current.draftId())) {
            return ok(current, playerWorld);
        }
        if (closedIds.containsKey(draftId)) {
            return SmpRequest.AreaDraft.Answer.statusOnly("closed", draftId, null, playerWorld);
        }
        return SmpRequest.AreaDraft.Answer.statusOnly("gone", draftId, null, playerWorld);
    }

    /** Adds a polygon around the player if they are in the draft's world, deduplicating by {@code opId}. */
    SmpRequest.AreaDraft.Answer add(
            final UUID playerId,
            final @Nullable String draftId,
            final @Nullable String opId,
            final String name,
            final String playerWorld,
            final int x,
            final int y,
            final int z) {
        final @Nullable String opKey = opKey(playerId, draftId, opId);
        if (opKey != null && opOutcomes.containsKey(opKey)) {
            return opOutcomes.get(opKey);
        }
        final @Nullable AreaDraft current = active.get(playerId);
        if (current == null || (draftId != null && !draftId.isBlank() && !draftId.equals(current.draftId()))) {
            final String status = draftId != null && closedIds.containsKey(draftId) ? "closed" : "gone";
            return SmpRequest.AreaDraft.Answer.statusOnly(status, draftId, null, playerWorld);
        }
        if (!playerWorld.equals(current.world())) {
            return SmpRequest.AreaDraft.Answer.statusOnly("wrong-world", current.draftId(), null, playerWorld);
        }
        current.add(name, x, y, z);
        final SmpRequest.AreaDraft.Answer answer = ok(current, playerWorld);
        if (opKey != null) {
            opOutcomes.put(opKey, answer);
        }
        return answer;
    }

    /** Closes the draft when the ID and optional expected revision match, deduplicating by {@code opId}. */
    SmpRequest.AreaDraft.Answer close(
            final UUID playerId,
            final @Nullable String draftId,
            final @Nullable String opId,
            final @Nullable Long expectedRevision,
            final String playerWorld,
            final Runnable onClosed) {
        final @Nullable String opKey = opKey(playerId, draftId, opId);
        if (opKey != null && opOutcomes.containsKey(opKey)) {
            return opOutcomes.get(opKey);
        }
        final @Nullable AreaDraft current = active.get(playerId);
        if (draftId == null || draftId.isBlank()) {
            if (current == null) {
                return SmpRequest.AreaDraft.Answer.statusOnly("closed", null, null, playerWorld);
            }
            final SmpRequest.AreaDraft.Answer answer = ok(current, playerWorld);
            active.remove(playerId);
            closedIds.put(current.draftId(), Boolean.TRUE);
            onClosed.run();
            return answer;
        }
        if (current == null || !draftId.equals(current.draftId())) {
            final String status = closedIds.containsKey(draftId) ? "closed" : "gone";
            return SmpRequest.AreaDraft.Answer.statusOnly(status, draftId, null, playerWorld);
        }
        if (expectedRevision != null && expectedRevision != current.revision()) {
            return new SmpRequest.AreaDraft.Answer(
                    "changed",
                    current.draftId(),
                    current.purpose(),
                    current.mode(),
                    current.world(),
                    current.heights(),
                    current.revision(),
                    current.shapes(),
                    null,
                    playerWorld);
        }
        final SmpRequest.AreaDraft.Answer answer = ok(current, playerWorld);
        active.remove(playerId);
        closedIds.put(draftId, Boolean.TRUE);
        onClosed.run();
        if (opKey != null) {
            opOutcomes.put(opKey, answer);
        }
        return answer;
    }

    /** Drops any active draft on player quit without marking it closed so subsequent reads report {@code gone}. */
    void onQuit(final UUID playerId) {
        active.remove(playerId);
    }

    /** Cancels any active draft in-game, marking it closed so Steward resets live. */
    boolean cancel(final UUID playerId, final Runnable onClosed) {
        final @Nullable AreaDraft current = active.remove(playerId);
        if (current == null) {
            return false;
        }
        closedIds.put(current.draftId(), Boolean.TRUE);
        onClosed.run();
        return true;
    }

    private static SmpRequest.AreaDraft.Answer ok(final AreaDraft draft, final String playerWorld) {
        return new SmpRequest.AreaDraft.Answer(
                "ok",
                draft.draftId(),
                draft.purpose(),
                draft.mode(),
                draft.world(),
                draft.heights(),
                draft.revision(),
                draft.shapes(),
                null,
                playerWorld);
    }

    private static @Nullable String opKey(
            final UUID playerId, final @Nullable String draftId, final @Nullable String opId) {
        if (opId == null || opId.isBlank()) {
            return null;
        }
        return playerId + ":" + (draftId == null ? "" : draftId) + ":" + opId;
    }

    private static <V> Map<String, V> boundedMap() {
        return new LinkedHashMap<>(MAX_REMEMBERED, 0.75f, false) {
            @Override
            protected boolean removeEldestEntry(final Map.Entry<String, V> eldest) {
                return size() > MAX_REMEMBERED;
            }
        };
    }
}
