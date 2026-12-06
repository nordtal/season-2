package eu.nordtal.season.stewardagent.descriptor;

import eu.nordtal.season.stewardagent.plan.Installation;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The jars in a service's volume that were built outside a release, as their {@code nordtal-plugin.json} says.
 *
 * Only our own jars carry a descriptor, read the way {@link PluginDescriptors} reads it and again only when it changes.
 */
public final class LocalJars {

    private static final Logger LOG = LoggerFactory.getLogger(LocalJars.class);

    private static final int BUFFER_BYTES = 8192;

    private final @Nullable Path volumesRoot;
    private final StampCache<Boolean> descriptors = new StampCache<>(jar -> {
        final PluginDescriptors.Raw raw = PluginDescriptors.readJar(jar);
        return raw != null && raw.local();
    });
    private final StampCache<String> digests = new StampCache<>(LocalJars::sha256OrNull);

    public LocalJars(final @Nullable Path volumesRoot) {
        this.volumesRoot = volumesRoot;
    }

    /**
     * Returns the sorted file names of the local jars in {@code plugins/} and {@code .server/}, none on doubt.
     */
    public List<String> of(final String service) {
        return List.copyOf(digestsOf(service).keySet());
    }

    /** Returns the sorted local jar file names mapped to their cached SHA-256 hex digests, empty on doubt. */
    public Map<String, String> digestsOf(final String service) {
        return scanLocal(service, false);
    }

    /**
     * Returns the sorted local jar file names mapped to freshly hashed SHA-256 hex digests from disk bytes.
     * Bypasses timestamp caching so an in-place replacement under the same filename is always detected.
     */
    public Map<String, String> freshDigestsOf(final String service) {
        return scanLocal(service, true);
    }

    /** Computes the lowercase hex SHA-256 digest of {@code file} by reading its bytes directly. */
    public static String sha256(final Path file) throws IOException {
        final MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (final NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
        final byte[] buffer = new byte[BUFFER_BYTES];
        try (InputStream in = Files.newInputStream(file)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private Map<String, String> scanLocal(final String service, final boolean bypassCache) {
        if (volumesRoot == null) {
            return Map.of();
        }
        final Installation installation;
        try {
            installation = Installation.scan(service, volumesRoot.resolve(service));
        } catch (final IOException e) {
            LOG.debug("volume not listed for local jars: service={} cause={}", service, e.getMessage());
            return Map.of();
        }
        final List<Installation.Jar> local = new ArrayList<>();
        for (final List<Installation.Jar> group : List.of(installation.plugins(), installation.serverJars())) {
            for (final Installation.Jar jar : group) {
                if (isLocal(jar.path(), bypassCache)) {
                    local.add(jar);
                }
            }
        }
        local.sort(java.util.Comparator.comparing(Installation.Jar::fileName));
        final Map<String, String> result = new LinkedHashMap<>();
        for (final Installation.Jar jar : local) {
            final String hash = bypassCache ? sha256OrNull(jar.path()) : digests.of(jar.path());
            result.put(jar.fileName(), hash == null ? "" : hash);
        }
        return Map.copyOf(result);
    }

    private boolean isLocal(final Path jar, final boolean bypassCache) {
        if (bypassCache) {
            final PluginDescriptors.Raw raw = PluginDescriptors.readJar(jar);
            return raw != null && raw.local();
        }
        return Boolean.TRUE.equals(descriptors.of(jar));
    }

    private static @Nullable String sha256OrNull(final Path jar) {
        try {
            return sha256(jar);
        } catch (final IOException unreadable) {
            LOG.debug("local jar unreadable for digest: path={} cause={}", jar, unreadable.getMessage());
            return null;
        }
    }
}
