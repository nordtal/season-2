package eu.nordtal.season.stewardagent.source;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The GitHub releases API, for the season repository.
 *
 * Every asset carries GitHub's sha256 digest; the pack's SHA-1 is its own 41-byte asset, read rather than computed.
 */
public final class GitHubReleases {

    private static final String API = "https://api.github.com/repos/";

    private static final String LATEST = "latest";

    private final Http http;

    public GitHubReleases(final Http http) {
        this.http = http;
    }

    /**
     * One published release.
     *
     * @param tag the tag as GitHub reports it, with a leading {@code v} only for season-2
     * @param prerelease the flag of the payload, expected {@code false} for {@code /releases/latest}
     */
    public record Release(String tag, boolean prerelease, List<Asset> assets) {

        public @Nullable Asset asset(final String name) {
            return assets.stream()
                    .filter(candidate -> candidate.name().equals(name))
                    .findFirst()
                    .orElse(null);
        }
    }

    /**
     * One file of a release.
     *
     * @param digest what GitHub computed on upload, {@code null} only where the payload names none
     */
    public record Asset(
            String name, URI url, long size, @Nullable Checksum digest) {}

    /**
     * The newest published release of a repository.
     *
     * @param repo {@code owner/name}. A draft or pre-release is invisible.
     */
    public Release latest(final String repo) throws IOException {
        return release(repo, LATEST, LATEST);
    }

    /** Fetches the published season release that supplied a recorded version. */
    public Release version(final String repo, final String version) throws IOException {
        if (!version.matches("[0-9][0-9A-Za-z.+-]*")) {
            throw new IOException("Invalid published version: " + version);
        }
        final String tag = "v" + version;
        return release(repo, "tags/" + tag, tag);
    }

    private Release release(final String repo, final String path, final String tag) throws IOException {
        final URI uri = URI.create(API + repo + "/releases/" + path);
        final String what = "GitHub release " + repo + "@" + tag;
        final JsonObject payload = ApiFields.object(http.get(uri), what);

        final List<Asset> assets = new ArrayList<>();
        final JsonElement raw = payload.get("assets");
        if (raw != null && raw.isJsonArray()) {
            for (final JsonElement element : raw.getAsJsonArray()) {
                final JsonObject asset = element.getAsJsonObject();
                assets.add(new Asset(
                        ApiFields.string(asset, "name", what),
                        URI.create(ApiFields.string(asset, "browser_download_url", what)),
                        ApiFields.number(asset, "size", -1),
                        digest(ApiFields.optionalString(asset, "digest"))));
            }
        }

        return new Release(
                ApiFields.string(payload, "tag_name", what),
                ApiFields.bool(payload, "prerelease", false),
                List.copyOf(assets));
    }

    private static @Nullable Checksum digest(final @Nullable String written) {
        if (written == null) {
            return null;
        }
        final int colon = written.indexOf(':');
        return colon <= 0 ? null : new Checksum(written.substring(0, colon), written.substring(colon + 1));
    }

    /**
     * Reads a small text asset, the pack's {@code .sha1}, following GitHub's redirect without keeping the signed URL.
     */
    public String readText(final Asset asset) throws IOException {
        return http.get(asset.url()).strip();
    }
}
