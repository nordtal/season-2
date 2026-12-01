package eu.nordtal.season.stewardagent.run;

import eu.nordtal.season.stewardagent.source.Versions;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Which release a run is for, against the release this agent is: an agent carries out runs of its own release only.
 *
 * A newer release goes to a one-shot steward-agent at that release, which also renews this agent last.
 */
public final class Release {

    private Release() {}

    enum Standing {

        /** This agent's release, or one that cannot be compared. */
        OWN,

        /** A later release. */
        NEWER,

        /** An earlier release, which no schema goes back to. */
        OLDER
    }

    /**
     * Places the release a plan resolved against this agent's own.
     *
     * @param tag the release tag, with or without its leading {@code v}; {@code null} when it did not resolve
     * @param own this process's version; {@code null} from a test, which runs everything as its own
     */
    static Standing of(final @Nullable String tag, final @Nullable String own) {
        if (tag == null || own == null) {
            return Standing.OWN;
        }
        final String release = version(tag);
        if (release.equals(own)) {
            return Standing.OWN;
        }
        try {
            final int order = Versions.compare(release, own);
            return order == 0 ? Standing.OWN : order > 0 ? Standing.NEWER : Standing.OLDER;
        } catch (final NumberFormatException unordered) {
            // The newest published release runs, whatever its name says about order.
            return Standing.NEWER;
        }
    }

    /** Returns the release a resolve step names as a change: the tag's version unless it is this agent's own. */
    static Optional<String> changed(final @Nullable String tag, final @Nullable String own) {
        return Optional.ofNullable(tag).map(Release::version).filter(version -> !version.equals(own));
    }

    public static String version(final String tag) {
        return tag.replaceFirst("^v+", "");
    }

    /**
     * The release this process runs as, or {@code null} from a test.
     *
     * That is the {@code NORDTAL_RELEASE} its container was made with, its image's tag, or else its manifest version.
     */
    static @Nullable String ownVersion() {
        final String release = System.getenv("NORDTAL_RELEASE");
        if (release != null && !release.isBlank()) {
            return version(release.strip());
        }
        final String manifest = Release.class.getPackage().getImplementationVersion();
        return manifest == null ? null : version(manifest.strip());
    }
}
