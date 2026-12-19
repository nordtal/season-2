package eu.nordtal.season.stewardagent.map;

import eu.nordtal.season.common.map.TerrainManifest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;

/** Runs the BlueMap CLI as a bounded child process to render level-1 tiles for one world copy. */
@FunctionalInterface
public interface BlueMapRenderer {

    /** Default pinned BlueMap CLI version for terrain renders. */
    String PINNED_VERSION = "5.30";

    /** Child JVM heap ceiling in MiB, sized to fit inside steward-agent's 2g container alongside its own JVM. */
    int CHILD_HEAP_MB = 768;

    /** Child JVM metaspace ceiling in MiB so native class metadata stays bounded inside the 2g container. */
    int CHILD_METASPACE_MB = 192;

    /** Timeout for a full world render before killing the child and its descendants. */
    Duration RENDER_TIMEOUT = Duration.ofHours(3);

    /** Renders BlueMap low-resolution tiles from {@code worldDir} into {@code tilesOut} (with {@code 1/} below it). */
    void render(Path worldDir, Path tilesOut, Duration timeout) throws IOException, InterruptedException;

    /** Signals that a render timed out after its child process tree was killed. */
    final class RenderTimeoutException extends IOException {
        public RenderTimeoutException(final String message) {
            super(message);
        }
    }

    /**
     * Returns a renderer invoking {@code cliJar} with map defaults from {@code renderConf}.
     *
     * @param cliJar path to the BlueMap CLI jar, or {@code null} when not configured
     * @param renderConf path to the deploy BlueMap map render config, or {@code null} when not configured
     */
    static BlueMapRenderer cli(final @Nullable Path cliJar, final @Nullable Path renderConf) {
        return (worldDir, tilesOut, timeout) -> {
            if (cliJar == null || !Files.isRegularFile(cliJar)) {
                throw new IOException("bluemap-cli-missing");
            }
            if (renderConf == null || !Files.isRegularFile(renderConf)) {
                throw new IOException("bluemap-render-conf-missing");
            }
            final Path workDir = tilesOut.resolveSibling("bluemap-work");
            final Path configDir = workDir.resolve("config");
            final Path mapsDir = configDir.resolve("maps");
            final Path webroot = workDir.resolve("web");
            Files.createDirectories(mapsDir);
            Files.createDirectories(webroot);
            writeConfigs(configDir, mapsDir, webroot, worldDir, renderConf);
            runCli(cliJar, workDir, configDir, workDir.resolve("bluemap.log"), timeout);
            final Path renderedTiles = webroot.resolve("maps")
                    .resolve(TerrainManifest.BLUEMAP_MAP_ID)
                    .resolve("tiles");
            if (!Files.isDirectory(renderedTiles)) {
                throw new IOException("empty-render");
            }
            copyDirectory(renderedTiles, tilesOut);
        };
    }

    static void writeConfigs(
            final Path configDir, final Path mapsDir, final Path webroot, final Path worldDir, final Path renderConf)
            throws IOException {
        final Path storagesDir = configDir.resolve("storages");
        Files.createDirectories(storagesDir);
        final String webrootPath = webroot.toAbsolutePath().toString().replace("\\", "/");
        final String mapsStorageRoot =
                webroot.resolve("maps").toAbsolutePath().toString().replace("\\", "/");
        final int renderThreads = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
        final String core = String.join(
                "\n",
                "accept-download: true",
                "render-thread-count: " + renderThreads,
                "metrics: false",
                "data: \""
                        + configDir.resolve("data").toAbsolutePath().toString().replace("\\", "/") + "\"",
                "");
        final String webserver = String.join("\n", "enabled: false", "webroot: \"" + webrootPath + "\"", "");
        final String webapp = String.join("\n", "enabled: false", "webroot: \"" + webrootPath + "\"", "");
        final String fileStorage =
                String.join("\n", "storage-type: file", "root: \"" + mapsStorageRoot + "\"", "compression: gzip", "");
        final String renderDefaults = Files.readString(renderConf, StandardCharsets.UTF_8);
        final String map = String.join(
                        "\n",
                        "world: \"" + worldDir.toAbsolutePath().toString().replace("\\", "/") + "\"",
                        "dimension: \"minecraft:overworld\"",
                        "name: \"Nordtal\"",
                        "sorting: 0",
                        "")
                + renderDefaults;
        Files.writeString(configDir.resolve("core.conf"), core, StandardCharsets.UTF_8);
        Files.writeString(configDir.resolve("webserver.conf"), webserver, StandardCharsets.UTF_8);
        Files.writeString(configDir.resolve("webapp.conf"), webapp, StandardCharsets.UTF_8);
        Files.writeString(storagesDir.resolve("file.conf"), fileStorage, StandardCharsets.UTF_8);
        Files.writeString(mapsDir.resolve(TerrainManifest.BLUEMAP_MAP_ID + ".conf"), map, StandardCharsets.UTF_8);
    }

    /** Builds the bounded BlueMap CLI command for one low-resolution world render. */
    static List<String> cliCommand(final Path cliJar, final Path configDir) {
        return List.of(
                "nice",
                "-n",
                "19",
                ProcessHandle.current().info().command().orElse("java"),
                "-Xmx" + CHILD_HEAP_MB + "m",
                "-XX:MaxMetaspaceSize=" + CHILD_METASPACE_MB + "m",
                "-jar",
                cliJar.toAbsolutePath().toString(),
                "-c",
                configDir.toAbsolutePath().toString(),
                "-r");
    }

    private static void runCli(
            final Path cliJar, final Path workDir, final Path configDir, final Path logFile, final Duration timeout)
            throws IOException, InterruptedException {
        runProcess(cliCommand(cliJar, configDir), workDir, logFile, timeout);
    }

    /** Runs a render subprocess inside {@code workDir} with output redirected to {@code logFile}. */
    static void runProcess(final List<String> command, final Path workDir, final Path logFile, final Duration timeout)
            throws IOException, InterruptedException {
        final Process child = new ProcessBuilder(command)
                .directory(workDir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.to(logFile.toFile()))
                .start();
        try {
            if (!child.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                TerrainArchives.killTree(child);
                throw new RenderTimeoutException("timeout");
            }
            if (child.exitValue() != 0) {
                throw new IOException("bluemap-exit-" + child.exitValue());
            }
        } catch (final InterruptedException interrupted) {
            TerrainArchives.killTree(child);
            throw interrupted;
        }
    }

    private static void copyDirectory(final Path source, final Path target) throws IOException {
        try (var stream = Files.walk(source)) {
            for (final Path path : stream.toList()) {
                final Path destination = target.resolve(source.relativize(path));
                if (Files.isDirectory(path)) {
                    Files.createDirectories(destination);
                } else {
                    final Path parent = destination.getParent();
                    if (parent != null) {
                        Files.createDirectories(parent);
                    }
                    Files.copy(path, destination);
                }
            }
        }
    }
}
