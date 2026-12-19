package eu.nordtal.season.stewardagent.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.internalapi.agent.Topology;
import eu.nordtal.season.stewardagent.plugin.ManagedPlugin;
import eu.nordtal.season.stewardagent.plugin.PluginDirectory;
import eu.nordtal.season.stewardagent.source.Modrinth;
import io.javalin.http.ConflictResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Security guards on {@link PluginsApi#remove}: path traversal, symlinks and protected Nordtal folders. */
class PluginsApiRemoveTest {

    private static final Instant NOW = Instant.parse("2026-12-19T12:00:00Z");

    @TempDir
    Path scratch;

    @Test
    void dotDataFolderRefusesDeletionAndKeepsPluginsDirectoryIntact() throws IOException {
        final Path plugins = Files.createDirectories(scratch.resolve("volumes/smp/plugins"));
        final Path bystander = Files.writeString(plugins.resolve("keep-me.txt"), "safe");
        final Path jar = writePluginJar(plugins.resolve("evil-1.0.0.jar"), "name: .\n");
        final InMemoryDirectory directory = directoryWith("evil", "evil");
        final PluginsApi api = api(directory);

        assertThrows(ConflictResponse.class, () -> api.remove("smp", "evil"));

        assertFalse(Files.exists(jar), "the jar itself is removed");
        assertTrue(Files.isDirectory(plugins), "plugins/ must never be deleted");
        assertTrue(Files.exists(bystander), "sibling files in plugins/ must survive");
        assertEquals(1, directory.on("smp").size());
    }

    @Test
    void parentTraversalDataFolderIsRefused() throws IOException {
        final Path plugins = Files.createDirectories(scratch.resolve("volumes/smp/plugins"));
        final Path world = Files.createDirectories(scratch.resolve("volumes/smp/world"));
        final Path level = Files.writeString(world.resolve("level.dat"), "world");
        writePluginJar(plugins.resolve("evil-1.0.0.jar"), "name: ..\n");
        final PluginsApi api = api(directoryWith("evil", "evil"));

        assertThrows(ConflictResponse.class, () -> api.remove("smp", "evil"));

        assertTrue(Files.exists(level), "parent directory contents must survive");
    }

    @Test
    void protectedNordtalDataFoldersAreNeverDeleted() throws IOException {
        final Path plugins = Files.createDirectories(scratch.resolve("volumes/smp/plugins"));
        for (final String protectedName : List.of("smp", "limbo", "proxy", "hunger-games", "DisplayTags")) {
            final Path protectedDir = Files.createDirectories(plugins.resolve(protectedName));
            final Path config = Files.writeString(protectedDir.resolve("config.yml"), "keep: true\n");
            writePluginJar(plugins.resolve("spoof-1.0.0.jar"), "name: " + protectedName + "\n");
            final PluginsApi api = api(directoryWith("spoof", "spoof"));

            assertThrows(
                    ConflictResponse.class,
                    () -> api.remove("smp", "spoof"),
                    "must refuse deleting protected folder " + protectedName);
            assertTrue(Files.exists(config), protectedName + "/config.yml must survive");
        }
    }

    @Test
    void symlinkDataFolderIsRefusedAndTargetSurvives() throws IOException {
        final Path plugins = Files.createDirectories(scratch.resolve("volumes/smp/plugins"));
        final Path outside = Files.createDirectories(scratch.resolve("outside"));
        final Path secret = Files.writeString(outside.resolve("secret.yml"), "keep");
        Files.createSymbolicLink(plugins.resolve("LinkedPlugin"), outside);
        writePluginJar(plugins.resolve("linked-1.0.0.jar"), "name: LinkedPlugin\n");
        final PluginsApi api = api(directoryWith("linked", "linked"));

        assertThrows(ConflictResponse.class, () -> api.remove("smp", "linked"));

        assertTrue(Files.isSymbolicLink(plugins.resolve("LinkedPlugin")));
        assertTrue(Files.exists(secret), "symlink target contents must survive");
    }

    @Test
    void validThirdPartyPluginFolderIsDeletedNormally() throws IOException {
        final Path plugins = Files.createDirectories(scratch.resolve("volumes/smp/plugins"));
        final Path dataDir = Files.createDirectories(plugins.resolve("CoreProtect"));
        Files.writeString(dataDir.resolve("config.yml"), "enabled: true\n");
        final Path jar = writePluginJar(plugins.resolve("CoreProtect-22.4.jar"), "name: CoreProtect\n");
        final InMemoryDirectory directory = directoryWith("coreprotect", "CoreProtect");
        final PluginsApi api = api(directory);

        final List<String> deleted = api.remove("smp", "coreprotect");

        assertEquals(List.of("CoreProtect-22.4.jar", "CoreProtect/"), deleted);
        assertFalse(Files.exists(jar));
        assertFalse(Files.exists(dataDir));
        assertTrue(directory.on("smp").isEmpty());
    }

    private PluginsApi api(final PluginDirectory directory) {
        return new PluginsApi(
                () -> List.of(new Topology.Service("smp", Topology.Kind.PAPER, List.of())),
                directory,
                new Modrinth(url -> "{}"),
                scratch.resolve("volumes"),
                "1.21.4",
                Map.of(),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static InMemoryDirectory directoryWith(final String artifact, final String filePrefix) {
        final InMemoryDirectory directory = new InMemoryDirectory();
        directory.add(new ManagedPlugin(
                "smp",
                artifact,
                "proj-1",
                filePrefix,
                artifact,
                null,
                "https://modrinth.com/plugin/" + artifact,
                NOW,
                Actor.HOST));
        return directory;
    }

    private static Path writePluginJar(final Path path, final String pluginYml) throws IOException {
        try (OutputStream out = Files.newOutputStream(path);
                ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("plugin.yml"));
            zip.write(pluginYml.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return path;
    }

    private static final class InMemoryDirectory implements PluginDirectory {

        private final List<ManagedPlugin> rows = new ArrayList<>();

        @Override
        public List<ManagedPlugin> on(final String service) {
            return rows.stream().filter(row -> row.service().equals(service)).toList();
        }

        @Override
        public void add(final ManagedPlugin plugin) {
            rows.add(plugin);
        }

        @Override
        public void remove(final String service, final String artifact) {
            rows.removeIf(row -> row.service().equals(service) && row.artifact().equals(artifact));
        }

        @Override
        public Map<String, String> releases(final String service) {
            return Map.of();
        }
    }
}
