package eu.nordtal.wbharness.client;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.WritableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import org.jspecify.annotations.Nullable;

/** Streams captured frames into an FFmpeg process and reports whether FFmpeg finalized the clip. */
final class RecordState {

    private static final int MAX_IN_FLIGHT = 4;

    private final Path outPath;
    private final int width;
    private final int height;
    private final long frameIntervalNs;
    private final Process ffmpeg;
    private final WritableByteChannel stdinChannel;
    private final ExecutorService writer;
    private final AtomicInteger inFlight = new AtomicInteger(0);
    private final AtomicInteger writtenFrames = new AtomicInteger(0);
    private final AtomicReference<@Nullable Throwable> writeError = new AtomicReference<>();
    private volatile boolean stopping = false;
    private long lastCaptureNs = 0L;

    RecordState(final Path outPath, final int width, final int height, final int requestedFps) throws IOException {
        this.outPath = outPath;
        this.width = width;
        this.height = height;
        final int fps = Math.max(1, requestedFps);
        this.frameIntervalNs = 1_000_000_000L / fps;
        if (outPath.getParent() != null) {
            Files.createDirectories(outPath.getParent());
        }
        final ProcessBuilder pb = new ProcessBuilder(
                "ffmpeg",
                "-y",
                "-loglevel",
                "error",
                "-use_wallclock_as_timestamps",
                "1",
                "-f",
                "rawvideo",
                "-pix_fmt",
                "rgba",
                "-s",
                width + "x" + height,
                "-i",
                "pipe:0",
                "-fps_mode",
                "cfr",
                "-r",
                String.valueOf(fps),
                "-c:v",
                "libx264",
                "-preset",
                "veryfast",
                "-crf",
                "20",
                "-pix_fmt",
                "yuv420p",
                outPath.toAbsolutePath().toString());
        pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        pb.redirectError(ProcessBuilder.Redirect.INHERIT);
        this.ffmpeg = pb.start();
        this.stdinChannel = Channels.newChannel(this.ffmpeg.getOutputStream());
        this.writer = Executors.newSingleThreadExecutor(r -> {
            final Thread t = new Thread(r, "wb-clip-writer");
            t.setDaemon(true);
            return t;
        });
    }

    /** Starts one framebuffer capture when the frame interval has passed and the writer keeps up. */
    void onFrame(final Minecraft mc, final long now) {
        if (stopping
                || (lastCaptureNs != 0L && now - lastCaptureNs < frameIntervalNs)
                || inFlight.get() >= MAX_IN_FLIGHT) {
            return;
        }
        final var target = mc.gameRenderer.mainRenderTarget();
        if (target == null || target.width != width || target.height != height) {
            return;
        }
        lastCaptureNs = now;
        inFlight.incrementAndGet();
        Screenshot.takeScreenshot(target, image -> {
            try {
                if (stopping) {
                    image.close();
                    inFlight.decrementAndGet();
                    return;
                }
                writer.execute(new FrameWrite(image));
            } catch (final Throwable t) {
                image.close();
                inFlight.decrementAndGet();
            }
        });
    }

    /** A queued write that owns its image until the writer runs it or abort discards it. */
    private final class FrameWrite implements Runnable {

        private final NativeImage image;

        FrameWrite(final NativeImage image) {
            this.image = image;
        }

        @Override
        public void run() {
            writeFrame(image);
        }
    }

    private void writeFrame(final NativeImage image) {
        try (image) {
            final ByteBuffer buf = image.getPixelBytes().duplicate();
            while (buf.hasRemaining()) {
                stdinChannel.write(buf);
            }
            writtenFrames.incrementAndGet();
        } catch (final Throwable t) {
            writeError.compareAndSet(null, t);
        } finally {
            inFlight.decrementAndGet();
        }
    }

    /** Stops capturing, lets FFmpeg finalize the file and throws unless it produced a usable clip. */
    JsonObject finish() throws Exception {
        stopping = true;
        final long deadline = System.nanoTime() + 4_000_000_000L;
        while (inFlight.get() > 0 && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        writer.shutdown();
        if (!writer.awaitTermination(5, TimeUnit.SECONDS)) {
            throw abort("the encoder stopped reading frames");
        }
        closeEncoderInput();
        if (!ffmpeg.waitFor(20, TimeUnit.SECONDS)) {
            throw abort("ffmpeg did not finish within 20 s");
        }
        final Throwable error = writeError.get();
        if (error != null) {
            throw new IllegalStateException("writing a frame to ffmpeg failed: " + error, error);
        }
        if (ffmpeg.exitValue() != 0) {
            throw new IllegalStateException("ffmpeg exited with status " + ffmpeg.exitValue());
        }
        if (writtenFrames.get() == 0 || !Files.isRegularFile(outPath) || Files.size(outPath) == 0L) {
            throw new IllegalStateException("the recording produced no usable clip at " + outPath);
        }
        final JsonObject r = new JsonObject();
        r.addProperty("ok", true);
        r.addProperty("frames", writtenFrames.get());
        r.addProperty("path", outPath.toAbsolutePath().toString());
        return r;
    }

    /** Closes the pipe off the request thread, because close() blocks while the encoder has stopped reading. */
    private void closeEncoderInput() throws Exception {
        final CompletableFuture<Void> closing = CompletableFuture.runAsync(() -> {
            try {
                stdinChannel.close();
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        try {
            closing.get(10, TimeUnit.SECONDS);
        } catch (final TimeoutException e) {
            throw abort("closing the encoder input blocked");
        } catch (final ExecutionException e) {
            // A broken pipe means ffmpeg is gone. Its exit status is checked next.
        }
    }

    /**
     * Kills FFmpeg without touching the possibly blocked input stream and returns the recording failure.
     * Closes the images of the queued writes, which {@code shutdownNow} removes without running them.
     */
    private IllegalStateException abort(final String reason) throws InterruptedException {
        ffmpeg.destroyForcibly();
        for (final Runnable discarded : writer.shutdownNow()) {
            if (discarded instanceof FrameWrite write) {
                write.image.close();
            }
        }
        ffmpeg.waitFor(5, TimeUnit.SECONDS);
        return new IllegalStateException("recording failed: " + reason);
    }
}
