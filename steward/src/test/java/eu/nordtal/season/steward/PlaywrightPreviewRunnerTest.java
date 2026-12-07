package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifies Chromium binary resolution and fail-closed enforcement for Playwright preview tests. */
class PlaywrightPreviewRunnerTest {

    @TempDir
    Path temp;

    @Test
    void configuredChromiumWinsOverPlaywrightCache() throws Exception {
        final Path configured = executable(temp.resolve("custom-chrome"));
        final Path cache = temp.resolve("cache");
        executable(cache.resolve("chromium_headless_shell-1254/chrome-headless-shell-linux64/chrome-headless-shell"));

        final String resolved =
                PlaywrightPreviewRunner.resolveChromium(configured.toString(), List.of(cache), List.of(), true);

        assertEquals(configured.toString(), resolved);
    }

    @Test
    void brokenConfiguredChromiumPathFailsInsteadOfSkipping() {
        final Path missing = temp.resolve("does-not-exist");

        assertThrows(
                AssertionError.class,
                () -> PlaywrightPreviewRunner.resolveChromium(missing.toString(), List.of(temp), List.of(), false));
    }

    @Test
    void playwrightCacheResolvesNewestRevisionWhenEnvIsUnset() throws Exception {
        final Path cache = temp.resolve("cache");
        executable(cache.resolve("chromium_headless_shell-1100/chrome-headless-shell-linux64/chrome-headless-shell"));
        final Path newest = executable(
                cache.resolve("chromium_headless_shell-1254/chrome-headless-shell-linux64/chrome-headless-shell"));

        final String resolved = PlaywrightPreviewRunner.resolveChromium(null, List.of(cache), List.of(), true);

        assertEquals(newest.toString(), resolved);
    }

    @Test
    void macOsPlaywrightCacheRootIsSearchedWhenLinuxCacheIsAbsent() throws Exception {
        final Path macCache = temp.resolve("Library/Caches/ms-playwright");
        final Path linuxCache = temp.resolve(".cache/ms-playwright");
        final Path macBinary = executable(
                macCache.resolve("chromium_headless_shell-1254/chrome-headless-shell-mac-arm64/chrome-headless-shell"));

        final String resolved =
                PlaywrightPreviewRunner.resolveChromium(null, List.of(macCache, linuxCache), List.of(), true);

        assertEquals(macBinary.toString(), resolved);
    }

    @Test
    void missingBinaryFailsHardWhenBrowserTestsAreRequired() {
        assertThrows(
                AssertionError.class,
                () -> PlaywrightPreviewRunner.resolveChromium(null, List.of(temp.resolve("empty")), List.of(), true));
    }

    @Test
    void missingBinaryReturnsNullWhenBrowserTestsAreOptional() throws Exception {
        final String resolved =
                PlaywrightPreviewRunner.resolveChromium(null, List.of(temp.resolve("empty")), List.of(), false);

        assertNull(resolved);
    }

    private static Path executable(final Path path) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, "#!/bin/sh\n");
        if (!path.toFile().setExecutable(true)) {
            throw new IOException("could not mark executable: " + path);
        }
        return path;
    }
}
