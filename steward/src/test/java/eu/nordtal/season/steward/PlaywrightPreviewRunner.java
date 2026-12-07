package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.RepositoryRoot;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Assumptions;

/** Starts {@link StewardPreview} and runs a Chromium-backed Playwright script under Node. */
final class PlaywrightPreviewRunner {

    private PlaywrightPreviewRunner() {}

    static void run(
            final Path scratch,
            final String scriptPath,
            final String logFileName,
            final long timeoutMinutes,
            final BiFunction<StewardPreview.Running, Path, List<String>> buildArgs)
            throws Exception {
        final String chromium = System.getenv("NORDTAL_CHROMIUM");
        Assumptions.assumeTrue(chromium != null, "NORDTAL_CHROMIUM names no Chromium to drive the page with.");
        final Path state = scratch.resolve("state.json");
        final Path log = scratch.resolve(logFileName);
        try (StewardPreview.Running preview =
                StewardPreview.start(new StewardPreview.Options(freePort(), null, state, null))) {
            final List<String> command = new ArrayList<>();
            command.add(property("steward.node"));
            command.add(RepositoryRoot.resolve(scriptPath).toString());
            command.addAll(buildArgs.apply(preview, state));
            command.add(chromium);
            final Process browser = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .redirectOutput(log.toFile())
                    .start();
            final boolean ended = browser.waitFor(timeoutMinutes, TimeUnit.MINUTES);
            browser.destroyForcibly();
            final String output = Files.readString(log);
            assertTrue(ended, "the browser run did not end within " + timeoutMinutes + " minutes: " + output);
            assertEquals(0, browser.exitValue(), output);
        }
    }

    static String property(final String name) {
        final @Nullable String value = System.getProperty(name);
        if (value == null) {
            throw new IllegalStateException(name + " is not set: steward's build.gradle.kts sets it for the tests");
        }
        return value;
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 0, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }
}
