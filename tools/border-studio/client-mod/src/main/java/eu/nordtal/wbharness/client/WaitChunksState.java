package eu.nordtal.wbharness.client;

import com.google.gson.JsonObject;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

/** Waits until the client shows the expected world, position, chunks and item displays for a stable stretch. */
final class WaitChunksState {

    private final CompletableFuture<JsonObject> future = new CompletableFuture<>();
    private final Consumer<WaitChunksState> release;
    private final long startNs = System.nanoTime();
    private final long timeoutMs;
    private final long deadlineNs;
    private final int minFrames;
    private final long minSettleNs;
    private final String expectedWorld;
    private final boolean hasExpectedPos;
    private final double expectedX;
    private final double expectedY;
    private final double expectedZ;
    private final boolean lockCamera;
    private final float yaw;
    private final float pitch;
    private final int expectedMinDisplays;
    private final int expectedMaxDisplays;
    private int stableFrames = 0;
    private long stableStartNs = 0L;
    private int lastLoadedChunks = -1;

    /** What one frame shows. */
    private record Observation(
            boolean ready, boolean allRendered, int loadedChunks, int visibleSections, int itemDisplays) {}

    private WaitChunksState(final JsonObject req, final Consumer<WaitChunksState> release) {
        this.release = release;
        this.timeoutMs = req.has("timeoutMs") ? req.get("timeoutMs").getAsLong() : 30000L;
        this.deadlineNs = startNs + timeoutMs * 1_000_000L;
        this.minFrames = Math.max(1, req.has("minFrames") ? req.get("minFrames").getAsInt() : 20);
        this.minSettleNs =
                Math.max(0L, req.has("minSettleMs") ? req.get("minSettleMs").getAsLong() : 600L) * 1_000_000L;
        this.expectedWorld = Requests.string(req, "expectedWorld", "");
        this.hasExpectedPos = req.has("expectedX") && req.has("expectedY") && req.has("expectedZ");
        this.expectedX = hasExpectedPos ? req.get("expectedX").getAsDouble() : 0.0;
        this.expectedY = hasExpectedPos ? req.get("expectedY").getAsDouble() : 0.0;
        this.expectedZ = hasExpectedPos ? req.get("expectedZ").getAsDouble() : 0.0;
        this.lockCamera = req.has("yaw") && req.has("pitch");
        this.yaw = lockCamera ? req.get("yaw").getAsFloat() : 0f;
        this.pitch = lockCamera ? req.get("pitch").getAsFloat() : 0f;
        this.expectedMinDisplays = Requests.integer(req, "expectedMinDisplays", -1);
        this.expectedMaxDisplays = Requests.integer(req, "expectedMaxDisplays", -1);
    }

    /** Parses a request. The release callback receives the state when it frees its controller slot. */
    static WaitChunksState parse(final JsonObject req, final Consumer<WaitChunksState> release) {
        return new WaitChunksState(req, release);
    }

    CompletableFuture<JsonObject> future() {
        return future;
    }

    long timeoutMs() {
        return timeoutMs;
    }

    /** Advances the wait by one rendered frame and completes the future on settling or on the deadline. */
    void onFrame(final Minecraft mc, final long now) {
        final Observation obs = observe(mc);
        if (obs.ready()) {
            if (stableFrames == 0) {
                stableStartNs = now;
            }
            stableFrames++;
        } else {
            stableFrames = 0;
            stableStartNs = 0L;
        }
        final boolean settled =
                obs.ready() && stableFrames >= minFrames && stableStartNs > 0L && (now - stableStartNs) >= minSettleNs;
        final boolean expired = now >= deadlineNs;
        if (settled || expired) {
            release.accept(this);
            future.complete(result(obs, now, settled && !expired));
        }
    }

    private Observation observe(final Minecraft mc) {
        final LocalPlayer p = mc.player;
        if (mc.level == null || p == null) {
            return new Observation(false, false, 0, 0, 0);
        }
        if (lockCamera) {
            p.setYRot(yaw);
            p.setYHeadRot(yaw);
            p.setXRot(pitch);
        }
        final String dim = mc.level.dimension().identifier().toString();
        final boolean worldOk = expectedWorld.isEmpty() || expectedWorld.equals(dim);
        final boolean posOk = !hasExpectedPos
                || (Math.hypot(p.getX() - expectedX, p.getZ() - expectedZ) <= 2.5
                        && Math.abs(p.getY() - expectedY) <= 3.0);
        final int itemDisplays = ClientProbe.countItemDisplays(mc);
        final boolean displaysOk = (expectedMinDisplays < 0 || itemDisplays >= expectedMinDisplays)
                && (expectedMaxDisplays < 0 || itemDisplays <= expectedMaxDisplays);
        final int loadedChunks = mc.level.getChunkSource().getLoadedChunksCount();
        final int visibleSections = ClientProbe.visibleSections(mc);
        final boolean allRendered = ClientProbe.allSectionsRendered(mc);
        final boolean chunksStable = loadedChunks > 0 && loadedChunks == lastLoadedChunks;
        lastLoadedChunks = loadedChunks;
        final boolean ready = worldOk && posOk && displaysOk && chunksStable && allRendered && visibleSections > 0;
        return new Observation(ready, allRendered, loadedChunks, visibleSections, itemDisplays);
    }

    private JsonObject result(final Observation obs, final long now, final boolean onTime) {
        final JsonObject r = new JsonObject();
        r.addProperty("ok", true);
        r.addProperty("allSectionsRendered", obs.allRendered());
        r.addProperty("visibleSections", obs.visibleSections());
        r.addProperty("loadedChunks", obs.loadedChunks());
        r.addProperty("itemDisplayCount", obs.itemDisplays());
        r.addProperty("timedOut", !onTime);
        r.addProperty("elapsedMs", (now - startNs) / 1_000_000L);
        return r;
    }
}
