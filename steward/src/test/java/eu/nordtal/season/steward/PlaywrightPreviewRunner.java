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
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Assumptions;

/** Starts {@link StewardPreview} and runs a Chromium-backed Playwright script under Node. */
final class PlaywrightPreviewRunner {

    private static final List<String> PLAYWRIGHT_CANDIDATES = List.of(
            "chrome-headless-shell-linux64/chrome-headless-shell",
            "chrome-linux/headless_shell",
            "chrome-linux64/chrome",
            "chrome-linux/chrome",
            "chrome-headless-shell-mac-arm64/chrome-headless-shell",
            "chrome-mac-arm64/Google Chrome for Testing.app/Contents/MacOS/Google Chrome for Testing");

    private static final List<Path> SYSTEM_CANDIDATES = List.of(
            Path.of("/usr/bin/google-chrome"), Path.of("/usr/bin/chromium"), Path.of("/usr/bin/chromium-browser"));

    private PlaywrightPreviewRunner() {}

    static void run(
            final Path scratch,
            final String scriptPath,
            final String logFileName,
            final long timeoutMinutes,
            final BiFunction<StewardPreview.Running, Path, List<String>> buildArgs)
            throws Exception {
        final @Nullable String chromium = resolveChromium(
                System.getenv("NORDTAL_CHROMIUM"), defaultPlaywrightCaches(), SYSTEM_CANDIDATES, isBrowserRequired());
        Assumptions.assumeTrue(
                chromium != null, "No Chromium binary found via NORDTAL_CHROMIUM, Playwright cache or system paths.");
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

    static @Nullable String resolveChromium(
            final @Nullable String configured,
            final List<Path> playwrightCacheRoots,
            final List<Path> systemCandidates,
            final boolean requireChromium)
            throws IOException {
        if (configured != null && !configured.isBlank()) {
            final Path explicit = Path.of(configured);
            if (!Files.isExecutable(explicit)) {
                throw new AssertionError("NORDTAL_CHROMIUM names no executable file: " + configured);
            }
            return explicit.toString();
        }
        for (final Path cacheRoot : playwrightCacheRoots) {
            final @Nullable Path cached = findPlaywrightChromium(cacheRoot);
            if (cached != null) {
                return cached.toString();
            }
        }
        for (final Path candidate : systemCandidates) {
            if (Files.isExecutable(candidate)) {
                return candidate.toString();
            }
        }
        if (requireChromium) {
            throw new AssertionError(
                    "Browser tests are required, but no Chromium binary was found via NORDTAL_CHROMIUM, "
                            + "Playwright cache or system paths.");
        }
        return null;
    }

    private static @Nullable Path findPlaywrightChromium(final @Nullable Path cacheRoot) throws IOException {
        if (cacheRoot == null || !Files.isDirectory(cacheRoot)) {
            return null;
        }
        final List<Path> revisionDirs;
        try (Stream<Path> entries = Files.list(cacheRoot)) {
            revisionDirs = entries.filter(Files::isDirectory)
                    .filter(PlaywrightPreviewRunner::isChromiumDir)
                    .sorted(Comparator.comparingInt(PlaywrightPreviewRunner::revisionNumber)
                            .reversed()
                            .thenComparing(path -> path.getFileName().toString()))
                    .toList();
        }
        for (final Path dir : revisionDirs) {
            for (final String rel : PLAYWRIGHT_CANDIDATES) {
                final Path candidate = dir.resolve(rel);
                if (Files.isExecutable(candidate)) {
                    return candidate;
                }
            }
        }
        return null;
    }

    private static boolean isChromiumDir(final Path dir) {
        final Path fileName = dir.getFileName();
        if (fileName == null) {
            return false;
        }
        final String name = fileName.toString();
        return name.startsWith("chromium_headless_shell-") || name.startsWith("chromium-");
    }

    private static int revisionNumber(final Path dir) {
        final Path fileName = dir.getFileName();
        if (fileName == null) {
            return -1;
        }
        final String name = fileName.toString();
        final int dash = name.lastIndexOf('-');
        if (dash < 0 || dash + 1 >= name.length()) {
            return -1;
        }
        try {
            return Integer.parseInt(name.substring(dash + 1));
        } catch (final NumberFormatException ignored) {
            return -1;
        }
    }

    private static List<Path> defaultPlaywrightCaches() {
        final List<Path> roots = new ArrayList<>();
        final @Nullable String browsersPath = System.getenv("PLAYWRIGHT_BROWSERS_PATH");
        if (browsersPath != null && !browsersPath.isBlank() && !"0".equals(browsersPath)) {
            roots.add(Path.of(browsersPath));
        }
        final @Nullable String home = System.getProperty("user.home");
        if (home != null && !home.isBlank()) {
            roots.add(Path.of(home, "Library", "Caches", "ms-playwright"));
            roots.add(Path.of(home, ".cache", "ms-playwright"));
        }
        return roots;
    }

    private static boolean isBrowserRequired() {
        return "true".equalsIgnoreCase(System.getenv("CI"))
                || "true".equalsIgnoreCase(System.getProperty("steward.requireBrowserTests"));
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
