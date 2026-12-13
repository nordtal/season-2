package eu.nordtal.wbharness.client;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.WritableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Util;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import org.lwjgl.opengl.GL11;

public final class WbClientController {

    private static final Gson GSON = new Gson();
    private static final int FPS_WINDOW = 60;

    private static volatile boolean started = false;
    private static volatile String glRenderer = "";
    private static volatile String glVendor = "";
    private static volatile String glVersion = "";

    private static final long[] recentFrameDtNs = new long[FPS_WINDOW];
    private static int recentFrameIdx = 0;
    private static int recentFrameCount = 0;
    private static long lastRenderFrameNs = 0L;

    private static boolean sodiumLookupDone = false;
    private static Method sodiumInstanceNullable = null;
    private static Method sodiumVisibleChunkCount = null;
    private static Method sodiumIsTerrainRenderComplete = null;

    private static volatile WaitChunksState activeWaitChunks = null;
    private static volatile MotionState activeMotion = null;
    private static volatile RecordState activeRecord = null;

    private static final class RecordState {
        final Path outPath;
        final int width;
        final int height;
        final int fps;
        final long frameIntervalNs;
        final Process ffmpeg;
        final WritableByteChannel stdinChannel;
        final ExecutorService writer;
        final AtomicInteger inFlight = new AtomicInteger(0);
        final AtomicInteger writtenFrames = new AtomicInteger(0);
        volatile boolean stopping = false;
        long lastCaptureNs = 0L;

        RecordState(Path outPath, int width, int height, int fps) throws Exception {
            this.outPath = outPath;
            this.width = width;
            this.height = height;
            this.fps = Math.max(1, fps);
            this.frameIntervalNs = 1_000_000_000L / this.fps;
            if (outPath.getParent() != null) {
                Files.createDirectories(outPath.getParent());
            }
            ProcessBuilder pb = new ProcessBuilder(
                    "ffmpeg", "-y", "-loglevel", "error",
                    "-use_wallclock_as_timestamps", "1",
                    "-f", "rawvideo", "-pix_fmt", "rgba",
                    "-s", width + "x" + height,
                    "-i", "pipe:0",
                    "-fps_mode", "cfr", "-r", String.valueOf(this.fps),
                    "-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p",
                    outPath.toAbsolutePath().toString()
            );
            pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
            this.ffmpeg = pb.start();
            this.stdinChannel = Channels.newChannel(this.ffmpeg.getOutputStream());
            this.writer = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "wb-clip-writer");
                t.setDaemon(true);
                return t;
            });
        }
    }

    private static final class WaitChunksState {
        final CompletableFuture<JsonObject> future = new CompletableFuture<>();
        final long startNs = System.nanoTime();
        final long deadlineNs;
        final int minFrames;
        final long minSettleNs;
        final String expectedWorld;
        final boolean hasExpectedPos;
        final double expectedX, expectedY, expectedZ;
        final boolean lockCamera;
        final float yaw, pitch;
        final int expectedMinDisplays, expectedMaxDisplays;
        int stableFrames = 0;
        long stableStartNs = 0L;
        int lastLoadedChunks = -1;

        WaitChunksState(long timeoutMs, int minFrames, long minSettleMs,
                        String expectedWorld, boolean hasExpectedPos,
                        double expectedX, double expectedY, double expectedZ,
                        boolean lockCamera, float yaw, float pitch,
                        int expectedMinDisplays, int expectedMaxDisplays) {
            this.deadlineNs = this.startNs + timeoutMs * 1_000_000L;
            this.minFrames = Math.max(1, minFrames);
            this.minSettleNs = Math.max(0L, minSettleMs) * 1_000_000L;
            this.expectedWorld = expectedWorld != null ? expectedWorld : "";
            this.hasExpectedPos = hasExpectedPos;
            this.expectedX = expectedX;
            this.expectedY = expectedY;
            this.expectedZ = expectedZ;
            this.lockCamera = lockCamera;
            this.yaw = yaw;
            this.pitch = pitch;
            this.expectedMinDisplays = expectedMinDisplays;
            this.expectedMaxDisplays = expectedMaxDisplays;
        }
    }

    private static final class MotionState {
        final CompletableFuture<JsonObject> future = new CompletableFuture<>();
        final long startNs = System.nanoTime();
        final long durationNs;
        final boolean hasYawRange;
        final float startYaw, endYaw;
        final boolean hasPitchRange;
        final float startPitch, endPitch;
        final boolean forward, back, left, right, jump, sneak, sprint, use;
        final boolean doubleTapJump;
        final long secondTapDelayNs;
        final long secondTapHoldNs;
        long secondTapStartedNs = 0L;
        boolean sawAirborne = false;
        final boolean sampleTelemetry;
        final List<JsonObject> samples = new ArrayList<>();
        long lastSampleNs = 0L;

        MotionState(long durationMs,
                    boolean hasYawRange, float startYaw, float endYaw,
                    boolean hasPitchRange, float startPitch, float endPitch,
                    boolean forward, boolean back, boolean left, boolean right,
                    boolean jump, boolean sneak, boolean sprint, boolean use,
                    boolean doubleTapJump, long secondTapDelayMs, long secondTapHoldMs,
                    boolean sampleTelemetry) {
            this.durationNs = Math.max(1L, durationMs) * 1_000_000L;
            this.hasYawRange = hasYawRange;
            this.startYaw = startYaw;
            this.endYaw = endYaw;
            this.hasPitchRange = hasPitchRange;
            this.startPitch = startPitch;
            this.endPitch = endPitch;
            this.forward = forward;
            this.back = back;
            this.left = left;
            this.right = right;
            this.jump = jump;
            this.sneak = sneak;
            this.sprint = sprint;
            this.use = use;
            this.doubleTapJump = doubleTapJump;
            this.secondTapDelayNs = secondTapDelayMs * 1_000_000L;
            this.secondTapHoldNs = secondTapHoldMs * 1_000_000L;
            this.sampleTelemetry = sampleTelemetry;
        }
    }

    public static void start(int port) {
        if (started) return;
        started = true;
        Thread t = new Thread(() -> runServer(port), "wb-client-control");
        t.setDaemon(true);
        t.start();
    }

    private static void runServer(int port) {
        try (ServerSocket ss = new ServerSocket(port, 8, InetAddress.getByName("127.0.0.1"))) {
            System.out.println("[wb-client-mod] Control server listening on 127.0.0.1:" + port);
            while (true) {
                Socket sock = ss.accept();
                Thread conn = new Thread(() -> handleSocket(sock), "wb-client-conn");
                conn.setDaemon(true);
                conn.start();
            }
        } catch (Exception e) {
            System.err.println("[wb-client-mod] Control server failed: " + e);
            e.printStackTrace();
        }
    }

    private static void handleSocket(Socket sock) {
        try (sock;
             BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
             BufferedWriter out = new BufferedWriter(new OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.isBlank()) continue;
                JsonObject reply;
                try {
                    JsonObject req = JsonParser.parseString(line).getAsJsonObject();
                    reply = dispatch(req);
                } catch (Exception e) {
                    reply = new JsonObject();
                    reply.addProperty("ok", false);
                    reply.addProperty("error", e.toString());
                }
                out.write(GSON.toJson(reply));
                out.write('\n');
                out.flush();
            }
        } catch (Exception ignored) {
        }
    }

    private static JsonObject dispatch(JsonObject req) throws Exception {
        String op = req.get("op").getAsString();
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            JsonObject r = new JsonObject();
            r.addProperty("ok", false);
            r.addProperty("error", "Minecraft instance not ready");
            return r;
        }
        return switch (op) {
            case "status" -> mc.submit(() -> buildStatus(mc)).get(90, TimeUnit.SECONDS);
            case "displays" -> mc.submit(() -> dumpDisplays(mc)).get(90, TimeUnit.SECONDS);
            case "set_hud" -> {
                boolean hidden = req.get("hidden").getAsBoolean();
                mc.submit(() -> {
                    try {
                        var f = mc.gui.hud.getClass().getDeclaredField("isHidden");
                        f.setAccessible(true);
                        f.setBoolean(mc.gui.hud, hidden);
                    } catch (Exception ignored) {
                    }
                }).get(90, TimeUnit.SECONDS);
                JsonObject r = new JsonObject();
                r.addProperty("ok", true);
                yield r;
            }
            case "set_camera" -> {
                float yaw = req.get("yaw").getAsFloat();
                float pitch = req.get("pitch").getAsFloat();
                mc.submit(() -> {
                    LocalPlayer p = mc.player;
                    if (p != null) {
                        p.setYRot(yaw);
                        p.setYHeadRot(yaw);
                        p.setXRot(pitch);
                    }
                }).get(90, TimeUnit.SECONDS);
                JsonObject r = new JsonObject();
                r.addProperty("ok", true);
                yield r;
            }
            case "motion" -> {
                long durationMs = req.has("durationMs") ? req.get("durationMs").getAsLong() : 1000L;
                boolean hasYaw = req.has("startYaw") && req.has("endYaw");
                float startYaw = hasYaw ? req.get("startYaw").getAsFloat() : 0f;
                float endYaw = hasYaw ? req.get("endYaw").getAsFloat() : 0f;
                boolean hasPitch = req.has("startPitch") && req.has("endPitch");
                float startPitch = hasPitch ? req.get("startPitch").getAsFloat() : 0f;
                float endPitch = hasPitch ? req.get("endPitch").getAsFloat() : 0f;
                boolean fwd = req.has("forward") && req.get("forward").getAsBoolean();
                boolean back = req.has("back") && req.get("back").getAsBoolean();
                boolean left = req.has("left") && req.get("left").getAsBoolean();
                boolean right = req.has("right") && req.get("right").getAsBoolean();
                boolean jump = req.has("jump") && req.get("jump").getAsBoolean();
                boolean sneak = req.has("sneak") && req.get("sneak").getAsBoolean();
                boolean sprint = req.has("sprint") && req.get("sprint").getAsBoolean();
                boolean use = req.has("use") && req.get("use").getAsBoolean();
                boolean dtJump = req.has("doubleTapJump") && req.get("doubleTapJump").getAsBoolean();
                long dtDelay = req.has("secondTapDelayMs") ? req.get("secondTapDelayMs").getAsLong() : 170L;
                long dtHold = req.has("secondTapHoldMs") ? req.get("secondTapHoldMs").getAsLong() : 100L;
                boolean telemetry = req.has("telemetry") && req.get("telemetry").getAsBoolean();
                MotionState ms = new MotionState(
                        durationMs, hasYaw, startYaw, endYaw, hasPitch, startPitch, endPitch,
                        fwd, back, left, right, jump, sneak, sprint, use,
                        dtJump, dtDelay, dtHold, telemetry);
                activeMotion = ms;
                yield ms.future.get(durationMs + 15000L, TimeUnit.MILLISECONDS);
            }
            case "wait_chunks" -> {
                long timeoutMs = req.has("timeoutMs") ? req.get("timeoutMs").getAsLong() : 30000L;
                int minFrames = req.has("minFrames") ? req.get("minFrames").getAsInt() : 20;
                long minSettleMs = req.has("minSettleMs") ? req.get("minSettleMs").getAsLong() : 600L;
                String expectedWorld = req.has("expectedWorld") && !req.get("expectedWorld").isJsonNull()
                        ? req.get("expectedWorld").getAsString() : "";
                boolean hasPos = req.has("expectedX") && req.has("expectedY") && req.has("expectedZ");
                double ex = hasPos ? req.get("expectedX").getAsDouble() : 0.0;
                double ey = hasPos ? req.get("expectedY").getAsDouble() : 0.0;
                double ez = hasPos ? req.get("expectedZ").getAsDouble() : 0.0;
                boolean lockCam = req.has("yaw") && req.has("pitch");
                float yaw = lockCam ? req.get("yaw").getAsFloat() : 0f;
                float pitch = lockCam ? req.get("pitch").getAsFloat() : 0f;
                int minDisp = req.has("expectedMinDisplays") && !req.get("expectedMinDisplays").isJsonNull()
                        ? req.get("expectedMinDisplays").getAsInt() : -1;
                int maxDisp = req.has("expectedMaxDisplays") && !req.get("expectedMaxDisplays").isJsonNull()
                        ? req.get("expectedMaxDisplays").getAsInt() : -1;

                WaitChunksState st = new WaitChunksState(
                        timeoutMs, minFrames, minSettleMs, expectedWorld, hasPos, ex, ey, ez,
                        lockCam, yaw, pitch, minDisp, maxDisp);
                activeWaitChunks = st;
                yield st.future.get(timeoutMs + 10000L, TimeUnit.MILLISECONDS);
            }
            case "screenshot" -> {
                String path = req.get("path").getAsString();
                boolean lockCam = req.has("yaw") && req.has("pitch");
                float yaw = lockCam ? req.get("yaw").getAsFloat() : 0f;
                float pitch = lockCam ? req.get("pitch").getAsFloat() : 0f;
                CompletableFuture<JsonObject> fut = new CompletableFuture<>();
                mc.execute(() -> {
                    try {
                        if (lockCam && mc.player != null) {
                            mc.player.setYRot(yaw);
                            mc.player.setYHeadRot(yaw);
                            mc.player.setXRot(pitch);
                        }
                        JsonObject liveMeta = buildStatus(mc);
                        Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), image -> Util.ioPool().execute(() -> {
                            try (image) {
                                Path p = Path.of(path);
                                if (p.getParent() != null) Files.createDirectories(p.getParent());
                                image.writeToFile(p);
                                JsonObject r = new JsonObject();
                                r.addProperty("ok", true);
                                r.addProperty("path", p.toAbsolutePath().toString());
                                r.addProperty("width", image.getWidth());
                                r.addProperty("height", image.getHeight());
                                r.add("client_meta", liveMeta);
                                fut.complete(r);
                            } catch (Exception e) {
                                fut.completeExceptionally(e);
                            }
                        }));
                    } catch (Exception e) {
                        fut.completeExceptionally(e);
                    }
                });
                yield fut.get(60, TimeUnit.SECONDS);
            }
            case "record_start" -> {
                String path = req.get("path").getAsString();
                int fps = req.has("fps") ? req.get("fps").getAsInt() : 25;
                if (activeRecord != null) {
                    stopRecording();
                }
                int[] dims = mc.submit(() -> {
                    var rt = mc.gameRenderer.mainRenderTarget();
                    return new int[]{rt.width, rt.height};
                }).get(30, TimeUnit.SECONDS);
                activeRecord = new RecordState(Path.of(path), dims[0], dims[1], fps);
                JsonObject r = new JsonObject();
                r.addProperty("ok", true);
                r.addProperty("width", dims[0]);
                r.addProperty("height", dims[1]);
                r.addProperty("fps", fps);
                yield r;
            }
            case "record_stop" -> stopRecording();
            case "quit" -> {
                if (activeRecord != null) {
                    try {
                        stopRecording();
                    } catch (Throwable ignored) {
                    }
                }
                mc.execute(mc::stop);
                JsonObject r = new JsonObject();
                r.addProperty("ok", true);
                yield r;
            }
            default -> {
                JsonObject r = new JsonObject();
                r.addProperty("ok", false);
                r.addProperty("error", "Unknown op: " + op);
                yield r;
            }
        };
    }

    private static JsonObject stopRecording() throws Exception {
        RecordState rec = activeRecord;
        activeRecord = null;
        JsonObject r = new JsonObject();
        r.addProperty("ok", true);
        if (rec == null) {
            r.addProperty("frames", 0);
            return r;
        }
        rec.stopping = true;
        long deadline = System.nanoTime() + 4_000_000_000L;
        while (rec.inFlight.get() > 0 && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        rec.writer.shutdown();
        rec.writer.awaitTermination(5, TimeUnit.SECONDS);
        try {
            rec.stdinChannel.close();
        } catch (Throwable ignored) {
        }
        if (!rec.ffmpeg.waitFor(20, TimeUnit.SECONDS)) {
            rec.ffmpeg.destroyForcibly();
        }
        r.addProperty("frames", rec.writtenFrames.get());
        r.addProperty("path", rec.outPath.toAbsolutePath().toString());
        return r;
    }

    private static JsonObject dumpDisplays(Minecraft mc) {
        JsonObject r = new JsonObject();
        r.addProperty("ok", true);
        JsonArray arr = new JsonArray();
        if (mc.level != null) {
            for (Entity entity : mc.level.entitiesForRendering()) {
                if (entity instanceof Display.ItemDisplay d) {
                    JsonObject o = new JsonObject();
                    o.addProperty("id", d.getId());
                    o.addProperty("x", Math.round(d.getX() * 1000.0) / 1000.0);
                    o.addProperty("y", Math.round(d.getY() * 1000.0) / 1000.0);
                    o.addProperty("z", Math.round(d.getZ() * 1000.0) / 1000.0);
                    o.addProperty("yaw", Math.round(d.getYRot() * 100.0) / 100.0);
                    var rs = d.renderState();
                    if (rs != null) {
                        var tr = rs.transformation().get(1.0f);
                        var t = tr.translation();
                        var s = tr.scale();
                        o.addProperty("ty", Math.round(t.y() * 1000.0) / 1000.0);
                        o.addProperty("sx", Math.round(s.x() * 1000.0) / 1000.0);
                        o.addProperty("sy", Math.round(s.y() * 1000.0) / 1000.0);
                    }
                    arr.add(o);
                }
            }
        }
        r.addProperty("count", arr.size());
        r.add("displays", arr);
        return r;
    }

    private static void initSodiumHandles() {
        if (sodiumLookupDone) return;
        sodiumLookupDone = true;
        try {
            Class<?> swrCls = Class.forName("net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer");
            sodiumInstanceNullable = swrCls.getMethod("instanceNullable");
            sodiumVisibleChunkCount = swrCls.getMethod("getVisibleChunkCount");
            sodiumIsTerrainRenderComplete = swrCls.getMethod("isTerrainRenderComplete");
        } catch (Throwable ignored) {
            sodiumInstanceNullable = null;
        }
    }

    private static int getVisibleSections(Minecraft mc) {
        initSodiumHandles();
        if (sodiumInstanceNullable != null && sodiumVisibleChunkCount != null) {
            try {
                Object swr = sodiumInstanceNullable.invoke(null);
                if (swr != null) return (int) sodiumVisibleChunkCount.invoke(swr);
            } catch (Throwable ignored) {
            }
        }
        return mc.levelRenderer.visibleSections().size();
    }

    private static boolean isAllSectionsRendered(Minecraft mc) {
        initSodiumHandles();
        if (sodiumInstanceNullable != null && sodiumIsTerrainRenderComplete != null) {
            try {
                Object swr = sodiumInstanceNullable.invoke(null);
                if (swr != null) return (boolean) sodiumIsTerrainRenderComplete.invoke(swr);
            } catch (Throwable ignored) {
            }
        }
        return mc.levelRenderer.hasRenderedAllSections();
    }

    private static int countItemDisplays(Minecraft mc) {
        if (mc.level == null) return 0;
        int count = 0;
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (entity instanceof Display.ItemDisplay) count++;
        }
        return count;
    }

    private static double computeAvgFrameMs() {
        int n = recentFrameCount;
        if (n < 2) return 0.0;
        long sumNs = 0L;
        for (int i = 0; i < n; i++) sumNs += recentFrameDtNs[i];
        return (sumNs / (double) n) / 1_000_000.0;
    }

    private static void releaseAllKeys(Minecraft mc) {
        mc.options.keyUp.setDown(false);
        mc.options.keyDown.setDown(false);
        mc.options.keyLeft.setDown(false);
        mc.options.keyRight.setDown(false);
        mc.options.keyJump.setDown(false);
        mc.options.keyShift.setDown(false);
        mc.options.keySprint.setDown(false);
        mc.options.keyUse.setDown(false);
    }

    public static void onFrameEnd(Minecraft mc) {
        long now = System.nanoTime();
        if (lastRenderFrameNs != 0L) {
            long dt = now - lastRenderFrameNs;
            if (dt > 0L && dt < 10_000_000_000L) {
                recentFrameDtNs[recentFrameIdx] = dt;
                recentFrameIdx = (recentFrameIdx + 1) % FPS_WINDOW;
                if (recentFrameCount < FPS_WINDOW) recentFrameCount++;
            }
        }
        lastRenderFrameNs = now;

        if (glRenderer.isEmpty()) {
            try {
                String r = GL11.glGetString(GL11.GL_RENDERER);
                if (r != null) glRenderer = r;
                String v = GL11.glGetString(GL11.GL_VENDOR);
                if (v != null) glVendor = v;
                String ver = GL11.glGetString(GL11.GL_VERSION);
                if (ver != null) glVersion = ver;
            } catch (Throwable ignored) {
            }
        }

        WaitChunksState wc = activeWaitChunks;
        if (wc != null) {
            LocalPlayer p = mc.player;
            boolean inWorld = mc.level != null && p != null;
            if (inWorld && wc.lockCamera) {
                p.setYRot(wc.yaw);
                p.setYHeadRot(wc.yaw);
                p.setXRot(wc.pitch);
            }
            boolean worldOk = false, posOk = false, displaysOk = false, allRendered = false, chunksStable = false;
            int loadedChunks = 0, visibleSections = 0, itemDisplayCount = 0;
            if (inWorld) {
                String dim = mc.level.dimension().identifier().toString();
                worldOk = wc.expectedWorld.isEmpty() || wc.expectedWorld.equals(dim);
                posOk = !wc.hasExpectedPos || (Math.hypot(p.getX() - wc.expectedX, p.getZ() - wc.expectedZ) <= 2.5
                        && Math.abs(p.getY() - wc.expectedY) <= 3.0);
                itemDisplayCount = countItemDisplays(mc);
                displaysOk = (wc.expectedMinDisplays < 0 || itemDisplayCount >= wc.expectedMinDisplays)
                        && (wc.expectedMaxDisplays < 0 || itemDisplayCount <= wc.expectedMaxDisplays);
                loadedChunks = mc.level.getChunkSource().getLoadedChunksCount();
                visibleSections = getVisibleSections(mc);
                allRendered = isAllSectionsRendered(mc);
                chunksStable = loadedChunks > 0 && loadedChunks == wc.lastLoadedChunks;
                wc.lastLoadedChunks = loadedChunks;
            }
            boolean ready = inWorld && worldOk && posOk && displaysOk && chunksStable && allRendered && visibleSections > 0;
            if (ready) {
                if (wc.stableFrames == 0) wc.stableStartNs = now;
                wc.stableFrames++;
            } else {
                wc.stableFrames = 0;
                wc.stableStartNs = 0L;
            }
            boolean settled = ready && wc.stableFrames >= wc.minFrames && wc.stableStartNs > 0L
                    && (now - wc.stableStartNs) >= wc.minSettleNs;
            if (settled || now >= wc.deadlineNs) {
                activeWaitChunks = null;
                JsonObject r = new JsonObject();
                r.addProperty("ok", true);
                r.addProperty("allSectionsRendered", allRendered);
                r.addProperty("visibleSections", visibleSections);
                r.addProperty("loadedChunks", loadedChunks);
                r.addProperty("itemDisplayCount", itemDisplayCount);
                r.addProperty("timedOut", !settled);
                r.addProperty("elapsedMs", (now - wc.startNs) / 1_000_000L);
                wc.future.complete(r);
            }
        }

        MotionState ms = activeMotion;
        if (ms != null) {
            LocalPlayer p = mc.player;
            if (p == null) {
                releaseAllKeys(mc);
                activeMotion = null;
                JsonObject err = new JsonObject();
                err.addProperty("ok", false);
                err.addProperty("error", "Player disconnected during motion");
                ms.future.complete(err);
                return;
            }
            long elapsed = now - ms.startNs;
            double frac = Math.min(1.0, Math.max(0.0, (double) elapsed / ms.durationNs));
            double eased = frac * frac * (3.0 - 2.0 * frac);
            if (ms.hasYawRange) {
                float yaw = (float) (ms.startYaw + (ms.endYaw - ms.startYaw) * eased);
                p.setYRot(yaw);
                p.setYHeadRot(yaw);
            }
            if (ms.hasPitchRange) {
                float pitch = (float) (ms.startPitch + (ms.endPitch - ms.startPitch) * eased);
                p.setXRot(pitch);
            }
            mc.options.keyUp.setDown(ms.forward);
            mc.options.keyDown.setDown(ms.back);
            mc.options.keyLeft.setDown(ms.left);
            mc.options.keyRight.setDown(ms.right);
            mc.options.keyShift.setDown(ms.sneak);
            mc.options.keySprint.setDown(ms.sprint);
            mc.options.keyUse.setDown(ms.use);

            if (ms.doubleTapJump) {
                // First tap 0..90ms launches jump; release until airborne & falling (apex), then tap Jump to trigger Elytra!
                boolean firstTap = elapsed < 90_000_000L;
                if (!p.onGround()) {
                    ms.sawAirborne = true;
                }
                if (ms.secondTapStartedNs == 0L
                        && elapsed >= 120_000_000L
                        && ms.sawAirborne
                        && !p.onGround()
                        && p.getDeltaMovement().y < 0.0) {
                    ms.secondTapStartedNs = now;
                }
                boolean secondTap = ms.secondTapStartedNs > 0L
                        && (now - ms.secondTapStartedNs) < Math.max(150_000_000L, ms.secondTapHoldNs);
                mc.options.keyJump.setDown(firstTap || secondTap);
            } else {
                mc.options.keyJump.setDown(ms.jump);
            }

            if (ms.sampleTelemetry && (ms.lastSampleNs == 0L || now - ms.lastSampleNs >= 50_000_000L)) {
                ms.lastSampleNs = now;
                JsonObject s = new JsonObject();
                s.addProperty("t_ms", elapsed / 1_000_000L);
                s.addProperty("x", Math.round(p.getX() * 1000.0) / 1000.0);
                s.addProperty("y", Math.round(p.getY() * 1000.0) / 1000.0);
                s.addProperty("z", Math.round(p.getZ() * 1000.0) / 1000.0);
                s.addProperty("vx", Math.round(p.getDeltaMovement().x * 1000.0) / 1000.0);
                s.addProperty("vy", Math.round(p.getDeltaMovement().y * 1000.0) / 1000.0);
                s.addProperty("vz", Math.round(p.getDeltaMovement().z * 1000.0) / 1000.0);
                s.addProperty("gliding", p.isFallFlying());
                s.addProperty("onGround", p.onGround());
                s.addProperty("chest", p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).getItem().toString());
                s.addProperty("mayfly", p.getAbilities().mayfly);
                s.addProperty("jumpDown", mc.options.keyJump.isDown());
                // Also track max display height to detect border skyward shoot-up!
                double maxDispHeight = 0.0;
                int dispCount = 0;
                if (mc.level != null) {
                    for (Entity e : mc.level.entitiesForRendering()) {
                        if (e instanceof Display.ItemDisplay d) {
                            dispCount++;
                            var rs = d.renderState();
                            if (rs != null) {
                                maxDispHeight = Math.max(maxDispHeight, rs.transformation().get(1.0f).scale().y());
                            }
                        }
                    }
                }
                s.addProperty("displays", dispCount);
                s.addProperty("maxDisplayScaleY", Math.round(maxDispHeight * 100.0) / 100.0);
                ms.samples.add(s);
            }

            if (elapsed >= ms.durationNs) {
                releaseAllKeys(mc);
                activeMotion = null;
                JsonObject r = new JsonObject();
                r.addProperty("ok", true);
                r.addProperty("x", p.getX());
                r.addProperty("y", p.getY());
                r.addProperty("z", p.getZ());
                r.addProperty("yaw", p.getYRot());
                r.addProperty("pitch", p.getXRot());
                if (ms.sampleTelemetry) {
                    JsonArray arr = new JsonArray();
                    for (JsonObject s : ms.samples) arr.add(s);
                    r.add("samples", arr);
                }
                ms.future.complete(r);
            }
        }

        RecordState rec = activeRecord;
        if (rec != null && !rec.stopping) {
            if ((rec.lastCaptureNs == 0L || now - rec.lastCaptureNs >= rec.frameIntervalNs)
                    && rec.inFlight.get() < 4) {
                var rt = mc.gameRenderer.mainRenderTarget();
                if (rt != null && rt.width == rec.width && rt.height == rec.height) {
                    rec.lastCaptureNs = now;
                    rec.inFlight.incrementAndGet();
                    Screenshot.takeScreenshot(rt, image -> {
                        try {
                            if (rec.stopping) {
                                image.close();
                                rec.inFlight.decrementAndGet();
                                return;
                            }
                            rec.writer.execute(() -> {
                                try (image) {
                                    ByteBuffer buf = image.getPixelBytes().duplicate();
                                    while (buf.hasRemaining()) {
                                        rec.stdinChannel.write(buf);
                                    }
                                    rec.writtenFrames.incrementAndGet();
                                } catch (Throwable ignored) {
                                } finally {
                                    rec.inFlight.decrementAndGet();
                                }
                            });
                        } catch (Throwable t) {
                            image.close();
                            rec.inFlight.decrementAndGet();
                        }
                    });
                }
            }
        }
    }

    private static JsonObject buildStatus(Minecraft mc) {
        JsonObject r = new JsonObject();
        r.addProperty("ok", true);
        r.addProperty("inWorld", mc.level != null && mc.player != null);
        if (mc.player != null && mc.level != null) {
            String dim = mc.level.dimension().identifier().toString();
            long worldTime = mc.level.getOverworldClockTime();
            boolean allRendered = isAllSectionsRendered(mc);
            r.addProperty("world", dim);
            r.addProperty("x", mc.player.getX());
            r.addProperty("y", mc.player.getY());
            r.addProperty("z", mc.player.getZ());
            r.addProperty("yaw", mc.player.getYRot());
            r.addProperty("pitch", mc.player.getXRot());
            r.addProperty("flying", mc.player.getAbilities().flying);
            r.addProperty("gliding", mc.player.isFallFlying());
            r.addProperty("dayTime", Math.floorMod(worldTime, 24000L));
            r.addProperty("loadedChunks", mc.level.getChunkSource().getLoadedChunksCount());
            r.addProperty("allSectionsRendered", allRendered);
            r.addProperty("visibleSections", getVisibleSections(mc));
        }
        r.addProperty("itemDisplayCount", countItemDisplays(mc));
        double avgFrameMs = computeAvgFrameMs();
        r.addProperty("fps", avgFrameMs > 0 ? (int) Math.round(1000.0 / avgFrameMs) : mc.getFps());
        r.addProperty("frameTimeMs", Math.round(avgFrameMs * 100.0) / 100.0);
        r.addProperty("glRenderer", glRenderer);
        r.addProperty("fbWidth", mc.getWindow().getWidth());
        r.addProperty("fbHeight", mc.getWindow().getHeight());
        r.addProperty("improvedTransparency", mc.options.improvedTransparency().get());
        boolean irisShadersEnabled = false;
        String irisPackName = "";
        try {
            Class<?> irisCls = Class.forName("net.irisshaders.iris.Iris");
            Object cfg = irisCls.getMethod("getIrisConfig").invoke(null);
            if (cfg != null) {
                irisShadersEnabled = (boolean) cfg.getClass().getMethod("areShadersEnabled").invoke(cfg);
                @SuppressWarnings("unchecked")
                Optional<String> pack = (Optional<String>) cfg.getClass().getMethod("getShaderPackName").invoke(cfg);
                irisPackName = pack.orElse("");
            }
        } catch (Throwable ignored) {
        }
        r.addProperty("irisShadersEnabled", irisShadersEnabled);
        r.addProperty("irisPackName", irisPackName);
        return r;
    }
}
