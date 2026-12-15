package eu.nordtal.wbharness.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.lang.reflect.Method;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import org.jspecify.annotations.Nullable;
import org.lwjgl.opengl.GL11;

/** Reads render and world state on the client thread, including Sodium and Iris when they are installed. */
final class ClientProbe {

    private static final int FPS_WINDOW = 60;
    private static final long[] RECENT_FRAME_DT_NS = new long[FPS_WINDOW];

    private static int recentFrameIdx = 0;
    private static int recentFrameCount = 0;
    private static long lastRenderFrameNs = 0L;
    private static String glRenderer = "";

    private static boolean sodiumLookupDone = false;
    private static @Nullable Method sodiumInstanceNullable = null;
    private static @Nullable Method sodiumVisibleChunkCount = null;
    private static @Nullable Method sodiumIsTerrainRenderComplete = null;

    private ClientProbe() {}

    /** Records the time since the previous frame and reads the GL renderer string once. */
    static void sampleFrame(final long now) {
        if (lastRenderFrameNs != 0L) {
            final long dt = now - lastRenderFrameNs;
            if (dt > 0L && dt < 10_000_000_000L) {
                RECENT_FRAME_DT_NS[recentFrameIdx] = dt;
                recentFrameIdx = (recentFrameIdx + 1) % FPS_WINDOW;
                if (recentFrameCount < FPS_WINDOW) {
                    recentFrameCount++;
                }
            }
        }
        lastRenderFrameNs = now;
        if (glRenderer.isEmpty()) {
            try {
                final String renderer = GL11.glGetString(GL11.GL_RENDERER);
                if (renderer != null) {
                    glRenderer = renderer;
                }
            } catch (final Throwable ignored) {
                // The GL context is not current yet on the first frames.
            }
        }
    }

    static int visibleSections(final Minecraft mc) {
        initSodiumHandles();
        if (sodiumInstanceNullable != null && sodiumVisibleChunkCount != null) {
            try {
                final Object renderer = sodiumInstanceNullable.invoke(null);
                if (renderer != null) {
                    return (int) sodiumVisibleChunkCount.invoke(renderer);
                }
            } catch (final Throwable ignored) {
                // Fall back to the vanilla count.
            }
        }
        return mc.levelRenderer.visibleSections().size();
    }

    static boolean allSectionsRendered(final Minecraft mc) {
        initSodiumHandles();
        if (sodiumInstanceNullable != null && sodiumIsTerrainRenderComplete != null) {
            try {
                final Object renderer = sodiumInstanceNullable.invoke(null);
                if (renderer != null) {
                    return (boolean) sodiumIsTerrainRenderComplete.invoke(renderer);
                }
            } catch (final Throwable ignored) {
                // Fall back to the vanilla flag.
            }
        }
        return mc.levelRenderer.hasRenderedAllSections();
    }

    static int countItemDisplays(final Minecraft mc) {
        if (mc.level == null) {
            return 0;
        }
        int count = 0;
        for (final Entity entity : mc.level.entitiesForRendering()) {
            if (entity instanceof Display.ItemDisplay) {
                count++;
            }
        }
        return count;
    }

    static double roundTo(final double value, final double scale) {
        return Math.round(value * scale) / scale;
    }

    static JsonObject status(final Minecraft mc) {
        final JsonObject r = new JsonObject();
        r.addProperty("ok", true);
        r.addProperty("inWorld", mc.level != null && mc.player != null);
        if (mc.player != null && mc.level != null) {
            r.addProperty("world", mc.level.dimension().identifier().toString());
            r.addProperty("x", mc.player.getX());
            r.addProperty("y", mc.player.getY());
            r.addProperty("z", mc.player.getZ());
            r.addProperty("yaw", mc.player.getYRot());
            r.addProperty("pitch", mc.player.getXRot());
            r.addProperty("flying", mc.player.getAbilities().flying);
            r.addProperty("gliding", mc.player.isFallFlying());
            r.addProperty("dayTime", Math.floorMod(mc.level.getOverworldClockTime(), 24000L));
            r.addProperty("loadedChunks", mc.level.getChunkSource().getLoadedChunksCount());
            r.addProperty("allSectionsRendered", allSectionsRendered(mc));
            r.addProperty("visibleSections", visibleSections(mc));
        }
        r.addProperty("itemDisplayCount", countItemDisplays(mc));
        final double avgFrameMs = averageFrameMs();
        r.addProperty("fps", avgFrameMs > 0 ? (int) Math.round(1000.0 / avgFrameMs) : mc.getFps());
        r.addProperty("frameTimeMs", roundTo(avgFrameMs, 100.0));
        r.addProperty("glRenderer", glRenderer);
        r.addProperty("fbWidth", mc.getWindow().getWidth());
        r.addProperty("fbHeight", mc.getWindow().getHeight());
        r.addProperty("improvedTransparency", mc.options.improvedTransparency().get());
        addIrisState(r);
        return r;
    }

    static JsonObject displays(final Minecraft mc) {
        final JsonObject r = new JsonObject();
        r.addProperty("ok", true);
        final JsonArray arr = new JsonArray();
        if (mc.level != null) {
            for (final Entity entity : mc.level.entitiesForRendering()) {
                if (entity instanceof Display.ItemDisplay d) {
                    arr.add(describeDisplay(d));
                }
            }
        }
        r.addProperty("count", arr.size());
        r.add("displays", arr);
        return r;
    }

    private static JsonObject describeDisplay(final Display.ItemDisplay d) {
        final JsonObject o = new JsonObject();
        o.addProperty("id", d.getId());
        o.addProperty("x", roundTo(d.getX(), 1000.0));
        o.addProperty("y", roundTo(d.getY(), 1000.0));
        o.addProperty("z", roundTo(d.getZ(), 1000.0));
        o.addProperty("yaw", roundTo(d.getYRot(), 100.0));
        final var renderState = d.renderState();
        if (renderState != null) {
            final var transformation = renderState.transformation().get(1.0f);
            o.addProperty("ty", roundTo(transformation.translation().y(), 1000.0));
            o.addProperty("sx", roundTo(transformation.scale().x(), 1000.0));
            o.addProperty("sy", roundTo(transformation.scale().y(), 1000.0));
        }
        return o;
    }

    private static void addIrisState(final JsonObject r) {
        boolean shadersEnabled = false;
        String packName = "";
        try {
            final Class<?> irisCls = Class.forName("net.irisshaders.iris.Iris");
            final Object cfg = irisCls.getMethod("getIrisConfig").invoke(null);
            if (cfg != null) {
                shadersEnabled =
                        (boolean) cfg.getClass().getMethod("areShadersEnabled").invoke(cfg);
                @SuppressWarnings("unchecked")
                final Optional<String> pack = (Optional<String>)
                        cfg.getClass().getMethod("getShaderPackName").invoke(cfg);
                packName = pack.orElse("");
            }
        } catch (final Throwable ignored) {
            // Iris is not installed in the vanilla profiles.
        }
        r.addProperty("irisShadersEnabled", shadersEnabled);
        r.addProperty("irisPackName", packName);
    }

    private static double averageFrameMs() {
        final int n = recentFrameCount;
        if (n < 2) {
            return 0.0;
        }
        long sumNs = 0L;
        for (int i = 0; i < n; i++) {
            sumNs += RECENT_FRAME_DT_NS[i];
        }
        return (sumNs / (double) n) / 1_000_000.0;
    }

    private static void initSodiumHandles() {
        if (sodiumLookupDone) {
            return;
        }
        sodiumLookupDone = true;
        try {
            final Class<?> cls = Class.forName("net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer");
            sodiumInstanceNullable = cls.getMethod("instanceNullable");
            sodiumVisibleChunkCount = cls.getMethod("getVisibleChunkCount");
            sodiumIsTerrainRenderComplete = cls.getMethod("isTerrainRenderComplete");
        } catch (final Throwable ignored) {
            sodiumInstanceNullable = null;
        }
    }
}
