package eu.nordtal.wbharness.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;

/** Turns the camera along an eased path and holds movement keys for a fixed time. */
final class MotionState {

    private static final long SAMPLE_INTERVAL_NS = 50_000_000L;

    private final CompletableFuture<JsonObject> future = new CompletableFuture<>();
    private final Consumer<MotionState> release;
    private final long startNs = System.nanoTime();
    private final long durationMs;
    private final long durationNs;
    private final boolean hasYawRange;
    private final float startYaw;
    private final float endYaw;
    private final boolean hasPitchRange;
    private final float startPitch;
    private final float endPitch;
    private final boolean forward;
    private final boolean back;
    private final boolean left;
    private final boolean right;
    private final boolean jump;
    private final boolean sneak;
    private final boolean sprint;
    private final boolean use;
    private final boolean doubleTapJump;
    private final long secondTapHoldNs;
    private final boolean sampleTelemetry;
    private final List<JsonObject> samples = new ArrayList<>();
    private long secondTapStartedNs = 0L;
    private boolean sawAirborne = false;
    private long lastSampleNs = 0L;

    private MotionState(final JsonObject req, final Consumer<MotionState> release) {
        this.release = release;
        this.durationMs = Requests.number(req, "durationMs", 1000L);
        this.durationNs = Math.max(1L, durationMs) * 1_000_000L;
        this.hasYawRange = req.has("startYaw") && req.has("endYaw");
        this.startYaw = hasYawRange ? req.get("startYaw").getAsFloat() : 0f;
        this.endYaw = hasYawRange ? req.get("endYaw").getAsFloat() : 0f;
        this.hasPitchRange = req.has("startPitch") && req.has("endPitch");
        this.startPitch = hasPitchRange ? req.get("startPitch").getAsFloat() : 0f;
        this.endPitch = hasPitchRange ? req.get("endPitch").getAsFloat() : 0f;
        this.forward = Requests.flag(req, "forward");
        this.back = Requests.flag(req, "back");
        this.left = Requests.flag(req, "left");
        this.right = Requests.flag(req, "right");
        this.jump = Requests.flag(req, "jump");
        this.sneak = Requests.flag(req, "sneak");
        this.sprint = Requests.flag(req, "sprint");
        this.use = Requests.flag(req, "use");
        this.doubleTapJump = Requests.flag(req, "doubleTapJump");
        this.secondTapHoldNs = Requests.number(req, "secondTapHoldMs", 100L) * 1_000_000L;
        this.sampleTelemetry = Requests.flag(req, "telemetry");
    }

    /** Parses a request. The release callback receives the state when it frees its controller slot. */
    static MotionState parse(final JsonObject req, final Consumer<MotionState> release) {
        return new MotionState(req, release);
    }

    CompletableFuture<JsonObject> future() {
        return future;
    }

    long durationMs() {
        return durationMs;
    }

    static void releaseAllKeys(final Minecraft mc) {
        mc.options.keyUp.setDown(false);
        mc.options.keyDown.setDown(false);
        mc.options.keyLeft.setDown(false);
        mc.options.keyRight.setDown(false);
        mc.options.keyJump.setDown(false);
        mc.options.keyShift.setDown(false);
        mc.options.keySprint.setDown(false);
        mc.options.keyUse.setDown(false);
    }

    /** Advances the motion by one rendered frame and completes the future when its duration has passed. */
    void onFrame(final Minecraft mc, final long now) {
        final LocalPlayer p = mc.player;
        if (p == null) {
            releaseAllKeys(mc);
            release.accept(this);
            final JsonObject err = new JsonObject();
            err.addProperty("ok", false);
            err.addProperty("error", "Player disconnected during motion");
            future.complete(err);
            return;
        }
        final long elapsed = now - startNs;
        applyLook(p, elapsed);
        applyKeys(mc, p, elapsed, now);
        if (sampleTelemetry && (lastSampleNs == 0L || now - lastSampleNs >= SAMPLE_INTERVAL_NS)) {
            lastSampleNs = now;
            samples.add(sample(mc, p, elapsed));
        }
        if (elapsed >= durationNs) {
            releaseAllKeys(mc);
            release.accept(this);
            future.complete(result(p));
        }
    }

    private void applyLook(final LocalPlayer p, final long elapsed) {
        final double frac = Math.min(1.0, Math.max(0.0, (double) elapsed / durationNs));
        final double eased = frac * frac * (3.0 - 2.0 * frac);
        if (hasYawRange) {
            final float yaw = (float) (startYaw + (endYaw - startYaw) * eased);
            p.setYRot(yaw);
            p.setYHeadRot(yaw);
        }
        if (hasPitchRange) {
            p.setXRot((float) (startPitch + (endPitch - startPitch) * eased));
        }
    }

    private void applyKeys(final Minecraft mc, final LocalPlayer p, final long elapsed, final long now) {
        mc.options.keyUp.setDown(forward);
        mc.options.keyDown.setDown(back);
        mc.options.keyLeft.setDown(left);
        mc.options.keyRight.setDown(right);
        mc.options.keyShift.setDown(sneak);
        mc.options.keySprint.setDown(sprint);
        mc.options.keyUse.setDown(use);
        if (!doubleTapJump) {
            mc.options.keyJump.setDown(jump);
            return;
        }
        // The first tap launches the jump. The second tap starts at the apex of the fall and opens the elytra.
        final boolean firstTap = elapsed < 90_000_000L;
        if (!p.onGround()) {
            sawAirborne = true;
        }
        if (secondTapStartedNs == 0L
                && elapsed >= 120_000_000L
                && sawAirborne
                && !p.onGround()
                && p.getDeltaMovement().y < 0.0) {
            secondTapStartedNs = now;
        }
        final boolean secondTap =
                secondTapStartedNs > 0L && (now - secondTapStartedNs) < Math.max(150_000_000L, secondTapHoldNs);
        mc.options.keyJump.setDown(firstTap || secondTap);
    }

    private JsonObject sample(final Minecraft mc, final LocalPlayer p, final long elapsed) {
        final JsonObject s = new JsonObject();
        s.addProperty("t_ms", elapsed / 1_000_000L);
        s.addProperty("x", ClientProbe.roundTo(p.getX(), 1000.0));
        s.addProperty("y", ClientProbe.roundTo(p.getY(), 1000.0));
        s.addProperty("z", ClientProbe.roundTo(p.getZ(), 1000.0));
        s.addProperty("vx", ClientProbe.roundTo(p.getDeltaMovement().x, 1000.0));
        s.addProperty("vy", ClientProbe.roundTo(p.getDeltaMovement().y, 1000.0));
        s.addProperty("vz", ClientProbe.roundTo(p.getDeltaMovement().z, 1000.0));
        s.addProperty("gliding", p.isFallFlying());
        s.addProperty("onGround", p.onGround());
        s.addProperty("chest", p.getItemBySlot(EquipmentSlot.CHEST).getItem().toString());
        s.addProperty("mayfly", p.getAbilities().mayfly);
        s.addProperty("jumpDown", mc.options.keyJump.isDown());
        // The tallest display shows a border that shoots up into the sky.
        double maxDispHeight = 0.0;
        int dispCount = 0;
        if (mc.level != null) {
            for (final Entity e : mc.level.entitiesForRendering()) {
                if (e instanceof Display.ItemDisplay d) {
                    dispCount++;
                    final var renderState = d.renderState();
                    if (renderState != null) {
                        maxDispHeight = Math.max(
                                maxDispHeight,
                                renderState.transformation().get(1.0f).scale().y());
                    }
                }
            }
        }
        s.addProperty("displays", dispCount);
        s.addProperty("maxDisplayScaleY", ClientProbe.roundTo(maxDispHeight, 100.0));
        return s;
    }

    private JsonObject result(final LocalPlayer p) {
        final JsonObject r = new JsonObject();
        r.addProperty("ok", true);
        r.addProperty("x", p.getX());
        r.addProperty("y", p.getY());
        r.addProperty("z", p.getZ());
        r.addProperty("yaw", p.getYRot());
        r.addProperty("pitch", p.getXRot());
        if (sampleTelemetry) {
            final JsonArray arr = new JsonArray();
            for (final JsonObject s : samples) {
                arr.add(s);
            }
            r.add("samples", arr);
        }
        return r;
    }
}
