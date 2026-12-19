package eu.nordtal.season.stewardagent.source;

import eu.nordtal.season.common.http.HttpFailure;
import eu.nordtal.season.common.http.Reply;
import eu.nordtal.season.common.http.WebClient;
import eu.nordtal.season.common.time.Backoff;
import eu.nordtal.season.common.time.Waiting;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/** The client for GitHub, Modrinth and the Fill API, with explanations of their usual failures. */
public final class SourceHttp {

    public static final String USER_AGENT = "nordtal-season-2/steward (+https://github.com/nordtal/season-2)";

    private static final String GITHUB_API_HOST = "api.github.com";

    /** A failed connection is tried again for half a minute, so a short network loss does not fail a run. */
    private static final int ATTEMPTS = 6;

    private static final int MAX_REDIRECTS = 5;

    private static final Backoff BACKOFF = new Backoff(Duration.ofSeconds(1), Duration.ofSeconds(16));

    private SourceHttp() {}

    /** Returns an unauthenticated client for public sources and downloads, following redirects. */
    public static WebClient client(final Duration timeout, final Waiting waiting) {
        return WebClient.create(timeout)
                .followingRedirects()
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .retrying(ATTEMPTS, BACKOFF, waiting);
    }

    /**
     * Returns an {@link Http} for GitHub that sends {@code token} only to {@code https://api.github.com}.
     *
     * @param token a GitHub token, blank for unauthenticated requests
     */
    public static Http github(final Duration timeout, final @Nullable String token, final Waiting waiting) {
        return scoped(timeout, token, waiting, SourceHttp::isGitHubApi);
    }

    /** Returns an {@link Http} that sends {@code token} only to URIs accepted by {@code mayAuthenticate}. */
    static Http scoped(
            final Duration timeout,
            final @Nullable String token,
            final Waiting waiting,
            final Predicate<URI> mayAuthenticate) {
        final WebClient anonymous = WebClient.create(timeout)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .retrying(ATTEMPTS, BACKOFF, waiting);
        final WebClient authenticated = anonymous.bearer(token == null ? "" : token.strip());
        return initial -> getWithScopedAuth(anonymous, authenticated, mayAuthenticate, initial);
    }

    /** Returns the resolver's seam over {@code web}, explaining a 404 and a rate limit in the failure. */
    public static Http over(final WebClient web) {
        return uri -> {
            try {
                return web.text(uri);
            } catch (final HttpFailure failure) {
                throw explained(failure);
            }
        };
    }

    /** Returns whether {@code uri} targets GitHub's REST API over HTTPS on its default port. */
    static boolean isGitHubApi(final URI uri) {
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            return false;
        }
        if (uri.getRawUserInfo() != null) {
            return false;
        }
        final String host = uri.getHost();
        if (host == null || !GITHUB_API_HOST.equalsIgnoreCase(host)) {
            return false;
        }
        final int port = uri.getPort();
        return port == -1 || port == 443;
    }

    private static String getWithScopedAuth(
            final WebClient anonymous,
            final WebClient authenticated,
            final Predicate<URI> mayAuthenticate,
            final URI initial)
            throws IOException {
        URI current = initial;
        boolean allowAuth = mayAuthenticate.test(initial);
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            final WebClient chosen = allowAuth ? authenticated : anonymous;
            final Reply reply = chosen.get(current);
            if (!isRedirect(reply.status())) {
                return okBody(reply);
            }
            final String location = reply.header("Location").orElse(null);
            if (location == null || location.isBlank()) {
                return okBody(reply);
            }
            if (hop == MAX_REDIRECTS) {
                throw new IOException("Too many redirects fetching " + initial);
            }
            current = redirectTarget(current, location.strip());
            allowAuth = allowAuth && mayAuthenticate.test(current);
        }
        throw new IOException("Too many redirects fetching " + initial);
    }

    private static boolean isRedirect(final int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    static URI redirectTarget(final URI current, final String location) throws IOException {
        final URI next;
        try {
            next = current.resolve(location);
        } catch (final IllegalArgumentException malformed) {
            throw new IOException("Invalid redirect target from " + current + ": " + location, malformed);
        }
        final String scheme = next.getScheme();
        if (scheme == null
                || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))
                || next.getHost() == null) {
            throw new IOException("Refusing redirect from " + current + " to unsupported URI " + next);
        }
        if ("https".equalsIgnoreCase(current.getScheme()) && !"https".equalsIgnoreCase(scheme)) {
            throw new IOException("Refusing insecure redirect from " + current + " to " + next);
        }
        return next;
    }

    private static String okBody(final Reply reply) throws HttpFailure {
        try {
            return reply.okBody();
        } catch (final HttpFailure failure) {
            throw explained(failure);
        }
    }

    private static HttpFailure explained(final HttpFailure failure) {
        return switch (failure.status()) {
            case 404 ->
                failure.withHint(" - the resource does not exist. For a GitHub release this"
                        + " usually means the tag is not published (a draft is invisible to the API),"
                        + " and for Modrinth it means the project id is wrong.");
            case 403, 429 ->
                failure.withHint(" - rate limited. GitHub allows 60 unauthenticated"
                        + " requests per hour per IP; set STEWARD_GITHUB_TOKEN in the environment file"
                        + " if this host shares its address.");
            default -> failure;
        };
    }
}
