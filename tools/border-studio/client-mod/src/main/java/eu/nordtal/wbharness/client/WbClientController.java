package eu.nordtal.wbharness.client;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;

/** Serves line-delimited JSON requests on a loopback socket and drives the client from them. */
public final class WbClientController {

    private static final Gson GSON = new Gson();
    private static final long OP_TIMEOUT_S = 90L;
    /** A task queued during a tick may follow the frame it was queued after, so wait for the second frame end. */
    private static final int POSE_SETTLE_FRAMES = 2;

    private static final Object SLOT_LOCK = new Object();
    private static final Object RECORD_LOCK = new Object();

    /** Touched on the client thread only. */
    private static final List<FrameTask> frameTasks = new ArrayList<>();

    private static long frameSeq = 0L;
    private static volatile boolean started = false;
    private static volatile @Nullable WaitChunksState activeWaitChunks = null;
    private static volatile @Nullable MotionState activeMotion = null;
    private static volatile @Nullable RecordState activeRecord = null;

    private WbClientController() {}

    public static void start(final int port) {
        if (started) {
            return;
        }
        started = true;
        final Thread t = new Thread(() -> runServer(port), "wb-client-control");
        t.setDaemon(true);
        t.start();
    }

    /** Runs once per rendered frame, after the frame is drawn. */
    public static void onFrameEnd(final Minecraft mc) {
        final long now = System.nanoTime();
        ClientProbe.sampleFrame(now);
        frameSeq++;
        runDueFrameTasks();
        final WaitChunksState wait = activeWaitChunks;
        if (wait != null) {
            wait.onFrame(mc, now);
        }
        final MotionState motion = activeMotion;
        if (motion != null) {
            motion.onFrame(mc, now);
        }
        final RecordState record = activeRecord;
        if (record != null) {
            record.onFrame(mc, now);
        }
    }

    private static void runDueFrameTasks() {
        for (int i = 0; i < frameTasks.size(); ) {
            final FrameTask due = frameTasks.get(i);
            if (due.dueFrame() <= frameSeq) {
                frameTasks.remove(i);
                due.task().run();
            } else {
                i++;
            }
        }
    }

    private static void runServer(final int port) {
        try (ServerSocket ss = new ServerSocket(port, 8, InetAddress.getByName("127.0.0.1"))) {
            System.out.println("[wb-client-mod] Control server listening on 127.0.0.1:" + port);
            while (true) {
                final Socket sock = ss.accept();
                final Thread conn = new Thread(() -> handleSocket(sock), "wb-client-conn");
                conn.setDaemon(true);
                conn.start();
            }
        } catch (final Exception e) {
            System.err.println("[wb-client-mod] Control server failed: " + e);
            e.printStackTrace();
        }
    }

    private static void handleSocket(final Socket sock) {
        try (sock;
                BufferedReader in =
                        new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
                BufferedWriter out =
                        new BufferedWriter(new OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                out.write(GSON.toJson(reply(line)));
                out.write('\n');
                out.flush();
            }
        } catch (final Exception ignored) {
            // The runner closed the connection.
        }
    }

    private static JsonObject reply(final String line) {
        try {
            return dispatch(JsonParser.parseString(line).getAsJsonObject());
        } catch (final Exception e) {
            return error(e.toString());
        }
    }

    private static JsonObject dispatch(final JsonObject req) throws Exception {
        final String op = req.get("op").getAsString();
        final Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return error("Minecraft instance not ready");
        }
        return switch (op) {
            case "status" -> mc.submit(() -> ClientProbe.status(mc)).get(OP_TIMEOUT_S, TimeUnit.SECONDS);
            case "displays" -> mc.submit(() -> ClientProbe.displays(mc)).get(OP_TIMEOUT_S, TimeUnit.SECONDS);
            case "set_hud" -> setHud(mc, req.get("hidden").getAsBoolean());
            case "set_camera" ->
                setCamera(mc, req.get("yaw").getAsFloat(), req.get("pitch").getAsFloat());
            case "motion" -> motion(req);
            case "wait_chunks" -> waitChunks(req);
            case "screenshot" -> screenshot(mc, req);
            case "record_start" -> recordStart(mc, req);
            case "record_stop" -> stopRecording();
            case "quit" -> quit(mc);
            default -> error("Unknown op: " + op);
        };
    }

    private static JsonObject ok() {
        final JsonObject r = new JsonObject();
        r.addProperty("ok", true);
        return r;
    }

    private static JsonObject error(final String message) {
        final JsonObject r = new JsonObject();
        r.addProperty("ok", false);
        r.addProperty("error", message);
        return r;
    }

    /** Hides the HUD and fails when the field is missing, the write fails or the value did not change. */
    private static JsonObject setHud(final Minecraft mc, final boolean hidden) throws Exception {
        mc.submit(() -> {
                    try {
                        final var field = mc.gui.hud.getClass().getDeclaredField("isHidden");
                        field.setAccessible(true);
                        field.setBoolean(mc.gui.hud, hidden);
                        if (field.getBoolean(mc.gui.hud) != hidden) {
                            throw new IllegalStateException("The HUD did not take hidden=" + hidden);
                        }
                    } catch (final ReflectiveOperationException e) {
                        throw new IllegalStateException("Cannot set the HUD state: " + e, e);
                    }
                })
                .get(OP_TIMEOUT_S, TimeUnit.SECONDS);
        return ok();
    }

    private static JsonObject setCamera(final Minecraft mc, final float yaw, final float pitch) throws Exception {
        mc.submit(() -> {
                    final LocalPlayer p = mc.player;
                    if (p == null) {
                        throw new IllegalStateException("The client is not in a world");
                    }
                    p.setYRot(yaw);
                    p.setYHeadRot(yaw);
                    p.setXRot(pitch);
                })
                .get(OP_TIMEOUT_S, TimeUnit.SECONDS);
        return ok();
    }

    private static JsonObject motion(final JsonObject req) throws Exception {
        final MotionState state = MotionState.parse(req, WbClientController::releaseMotion);
        synchronized (SLOT_LOCK) {
            if (activeMotion != null) {
                throw new IllegalStateException("A motion request is already running");
            }
            activeMotion = state;
        }
        try {
            return state.future().get(state.durationMs() + 15000L, TimeUnit.MILLISECONDS);
        } finally {
            releaseMotion(state);
        }
    }

    private static JsonObject waitChunks(final JsonObject req) throws Exception {
        final WaitChunksState state = WaitChunksState.parse(req, WbClientController::releaseWaitChunks);
        synchronized (SLOT_LOCK) {
            if (activeWaitChunks != null) {
                throw new IllegalStateException("A wait_chunks request is already running");
            }
            activeWaitChunks = state;
        }
        try {
            return state.future().get(state.timeoutMs() + 10000L, TimeUnit.MILLISECONDS);
        } finally {
            releaseWaitChunks(state);
        }
    }

    /** Frees the motion slot only while {@code state} still owns it. */
    private static void releaseMotion(final MotionState state) {
        synchronized (SLOT_LOCK) {
            if (activeMotion == state) {
                activeMotion = null;
            }
        }
    }

    /** Frees the chunk-wait slot only while {@code state} still owns it. */
    private static void releaseWaitChunks(final WaitChunksState state) {
        synchronized (SLOT_LOCK) {
            if (activeWaitChunks == state) {
                activeWaitChunks = null;
            }
        }
    }

    private static JsonObject screenshot(final Minecraft mc, final JsonObject req) throws Exception {
        final String path = req.get("path").getAsString();
        final boolean lockCam = req.has("yaw") && req.has("pitch");
        final float yaw = lockCam ? req.get("yaw").getAsFloat() : 0f;
        final float pitch = lockCam ? req.get("pitch").getAsFloat() : 0f;
        final CompletableFuture<JsonObject> fut = new CompletableFuture<>();
        mc.execute(() -> {
            try {
                if (lockCam && mc.player != null) {
                    mc.player.setYRot(yaw);
                    mc.player.setYHeadRot(yaw);
                    mc.player.setXRot(pitch);
                    // The camera interpolates from the old rotation, which would blend in the previous view.
                    mc.player.setOldRot();
                    afterFrames(POSE_SETTLE_FRAMES, () -> captureScreenshot(mc, path, fut));
                } else {
                    captureScreenshot(mc, path, fut);
                }
            } catch (final Exception e) {
                fut.completeExceptionally(e);
            }
        });
        return fut.get(60, TimeUnit.SECONDS);
    }

    /** Copies the last rendered frame and reads the client state in the same step, so the image and its metadata agree. */
    private static void captureScreenshot(
            final Minecraft mc, final String path, final CompletableFuture<JsonObject> fut) {
        try {
            final JsonObject liveMeta = ClientProbe.status(mc);
            Screenshot.takeScreenshot(
                    mc.gameRenderer.mainRenderTarget(),
                    image -> Util.ioPool().execute(() -> {
                        try (image) {
                            final Path p = Path.of(path);
                            if (p.getParent() != null) {
                                Files.createDirectories(p.getParent());
                            }
                            image.writeToFile(p);
                            final JsonObject r = ok();
                            r.addProperty("path", p.toAbsolutePath().toString());
                            r.addProperty("width", image.getWidth());
                            r.addProperty("height", image.getHeight());
                            r.add("client_meta", liveMeta);
                            fut.complete(r);
                        } catch (final Exception e) {
                            fut.completeExceptionally(e);
                        }
                    }));
        } catch (final Exception e) {
            fut.completeExceptionally(e);
        }
    }

    /** Runs the task at the end of the frame that is the given number of frames after the current one. */
    private static void afterFrames(final int frames, final Runnable task) {
        frameTasks.add(new FrameTask(frameSeq + frames, task));
    }

    /** A task that waits for a frame number on the client thread. */
    private record FrameTask(long dueFrame, Runnable task) {}

    private static JsonObject recordStart(final Minecraft mc, final JsonObject req) throws Exception {
        final String path = req.get("path").getAsString();
        final int fps = Requests.integer(req, "fps", 25);
        synchronized (RECORD_LOCK) {
            if (activeRecord != null) {
                stopRecording();
            }
            final int[] dims = mc.submit(() -> {
                        final var target = mc.gameRenderer.mainRenderTarget();
                        return new int[] {target.width, target.height};
                    })
                    .get(30, TimeUnit.SECONDS);
            activeRecord = new RecordState(Path.of(path), dims[0], dims[1], fps);
            final JsonObject r = ok();
            r.addProperty("width", dims[0]);
            r.addProperty("height", dims[1]);
            r.addProperty("fps", fps);
            return r;
        }
    }

    private static JsonObject stopRecording() throws Exception {
        synchronized (RECORD_LOCK) {
            final RecordState record = activeRecord;
            activeRecord = null;
            if (record == null) {
                throw new IllegalStateException("No recording is active");
            }
            return record.finish();
        }
    }

    private static JsonObject quit(final Minecraft mc) {
        if (activeRecord != null) {
            try {
                stopRecording();
            } catch (final Throwable ignored) {
                // The client is closing, so a failed clip has nobody left to tell.
            }
        }
        mc.execute(mc::stop);
        return ok();
    }
}
