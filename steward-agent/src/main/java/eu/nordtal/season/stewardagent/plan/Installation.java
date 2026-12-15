package eu.nordtal.season.stewardagent.plan;

import eu.nordtal.season.internalapi.agent.JarName;
import eu.nordtal.season.internalapi.agent.Topology;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * The jars in {@code plugins/} and {@code .server/} of the volume of one service.
 *
 * A missing mount is reported as {@link #absent}, never created or read as empty.
 */
public record Installation(String service, Path directory, boolean mounted, List<Jar> plugins, List<Jar> serverJars) {

    public static final String PLUGINS = "plugins";

    /** Where {@code entrypoint.sh} caches the server jar. */
    public static final String SERVER_CACHE = ".server";

    private static final Pattern SERVER_JAR =
            Pattern.compile("^(paper|velocity)-(?<version>[0-9]+(?:\\.[0-9]+)*)-(?<build>[0-9]+)\\.jar$");

    public record Jar(Path path, String fileName) {

        public @Nullable String prefix() {
            return JarName.prefixOf(fileName);
        }

        public @Nullable String version() {
            return JarName.versionOf(fileName);
        }
    }

    public static Installation absent(final String service, final Path directory) {
        return new Installation(service, directory, false, List.of(), List.of());
    }

    /** Reads one service directory, only its regular files, and never writes. */
    public static Installation scan(final String service, final Path directory) throws IOException {
        if (!Files.isDirectory(directory)) {
            return absent(service, directory);
        }
        return new Installation(
                service, directory, true, jarsIn(directory.resolve(PLUGINS)), jarsIn(directory.resolve(SERVER_CACHE)));
    }

    /** Returns the server kind ({@code paper} or {@code velocity}) for a server jar filename, or {@code null}. */
    public static @Nullable String serverKindOf(final String fileName) {
        if (!JarName.isJar(fileName)) {
            return null;
        }
        if (fileName.startsWith(Topology.PAPER + "-")) {
            return Topology.PAPER;
        }
        if (fileName.startsWith(Topology.VELOCITY + "-")) {
            return Topology.VELOCITY;
        }
        return null;
    }

    /** Returns whether {@code fileName} has the versioned {@code <kind>-<version>-<build>.jar} shape. */
    public static boolean isVersionedServerJar(final String fileName) {
        return SERVER_JAR.matcher(fileName).matches();
    }

    /** Returns whether {@code candidate} is another server jar of the same kind as {@code wanted}. */
    public static boolean looksSupersededServerJar(final String candidate, final String wanted) {
        if (candidate.equals(wanted)) {
            return false;
        }
        final @Nullable String kind = serverKindOf(candidate);
        return kind != null && kind.equals(serverKindOf(wanted));
    }

    /** Compares two server jar filenames numerically by version and build, matching {@code entrypoint.sh}. */
    public static int compareServerJars(final String left, final String right) {
        final Matcher leftMatch = SERVER_JAR.matcher(left);
        final Matcher rightMatch = SERVER_JAR.matcher(right);
        if (!leftMatch.matches() || !rightMatch.matches()) {
            return left.compareTo(right);
        }
        final String[] leftParts = leftMatch.group("version").split("\\.", -1);
        final String[] rightParts = rightMatch.group("version").split("\\.", -1);
        final int max = Math.max(leftParts.length, rightParts.length);
        for (int i = 0; i < max; i++) {
            final long l = i < leftParts.length ? Long.parseLong(leftParts[i]) : 0L;
            final long r = i < rightParts.length ? Long.parseLong(rightParts[i]) : 0L;
            if (l != r) {
                return Long.compare(l, r);
            }
        }
        return Long.compare(Long.parseLong(leftMatch.group("build")), Long.parseLong(rightMatch.group("build")));
    }

    /** Returns whether {@code .server/} holds at least one jar of {@code kind}. */
    public boolean hasServerJar(final String kind) {
        for (final Jar jar : serverJars) {
            if (kind.equals(serverKindOf(jar.fileName()))) {
                return true;
            }
        }
        return false;
    }

    /** The installed jar matching {@code fileName} by prefix (or server kind in {@code .server/}), or {@code null}. */
    public @Nullable Jar matching(final String fileName) {
        final @Nullable String prefix = JarName.prefixOf(fileName);
        if (prefix != null) {
            for (final Jar jar : plugins) {
                if (prefix.equals(jar.prefix())) {
                    return jar;
                }
            }
        }
        final @Nullable String kind = serverKindOf(fileName);
        if (kind != null) {
            return matchingServerJar(kind);
        }
        if (prefix != null) {
            for (final Jar jar : serverJars) {
                if (prefix.equals(jar.prefix())) {
                    return jar;
                }
            }
        }
        return null;
    }

    private @Nullable Jar matchingServerJar(final String kind) {
        Jar best = null;
        for (final Jar jar : serverJars) {
            if (!kind.equals(serverKindOf(jar.fileName()))) {
                continue;
            }
            if (best == null || compareServerJars(jar.fileName(), best.fileName()) > 0) {
                best = jar;
            }
        }
        return best;
    }

    public @Nullable Jar withPrefix(final String prefix) {
        for (final Jar jar : plugins) {
            if (prefix.equals(jar.prefix())) {
                return jar;
            }
        }
        for (final Jar jar : serverJars) {
            if (prefix.equals(jar.prefix())) {
                return jar;
            }
        }
        return null;
    }

    private static List<Jar> jarsIn(final Path directory) throws IOException {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        final List<Jar> jars = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(directory)) {
            for (final Path entry : entries) {
                final String name = entry.getFileName().toString();
                // .partial files are an interrupted download.
                if (JarName.isJar(name) && Files.isRegularFile(entry)) {
                    jars.add(new Jar(entry, name));
                }
            }
        }
        jars.sort(Comparator.comparing(Jar::fileName));
        return List.copyOf(jars);
    }
}
