package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.RepositoryRoot;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifies Steward's rendered UI invariants across five viewports in Chromium against {@link StewardPreview}. */
class RenderedInvariantsEndToEndTest {

    @TempDir
    Path scratch;

    @Test
    void renderedPagesSatisfyLayoutTypographyContrastControlAndFocusInvariantsAcrossFiveViewports() throws Exception {
        final String chromium = System.getenv("NORDTAL_CHROMIUM");
        Assumptions.assumeTrue(chromium != null, "NORDTAL_CHROMIUM names no Chromium to drive the page with.");
        final Path state = scratch.resolve("state.json");
        final Path log = scratch.resolve("rendered-invariants.log");
        try (StewardPreview.Running preview =
                StewardPreview.start(new StewardPreview.Options(freePort(), null, state, null))) {
            final Process browser = new ProcessBuilder(
                            property("steward.node"),
                            RepositoryRoot.resolve("steward/frontend/e2e/rendered-invariants.ts")
                                    .toString(),
                            preview.base(),
                            state.toString(),
                            property("steward.shots"),
                            chromium)
                    .redirectErrorStream(true)
                    .redirectOutput(log.toFile())
                    .start();
            final boolean ended = browser.waitFor(4, TimeUnit.MINUTES);
            browser.destroyForcibly();
            final String output = Files.readString(log);
            assertTrue(ended, "the rendered invariants run did not end within 4 minutes: " + output);
            assertEquals(0, browser.exitValue(), output);
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 0, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    private static String property(final String name) {
        final @Nullable String value = System.getProperty(name);
        if (value == null) {
            throw new IllegalStateException(name + " is not set: steward's build.gradle.kts sets it for the tests");
        }
        return value;
    }
}
