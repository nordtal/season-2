package eu.nordtal.season.steward.settings;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.inbox.SettingsChange;
import eu.nordtal.season.messages.MessageRef;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Asks the running server of a service whether it would start with a settings change, before Steward saves it. */
@FunctionalInterface
public interface ServerTrial {

    /** Asks no server, as without a database. */
    ServerTrial NONE = (service, change, actor) -> Verdict.UNASKED;

    Verdict ask(String service, SettingsChange change, Actor actor);

    /** Asks the server about {@code change} together with companion {@code paired} group changes. */
    default Verdict askPaired(
            final String service, final SettingsChange change, final List<SettingsChange> paired, final Actor actor) {
        return ask(service, change, actor);
    }

    /**
     * @param refusal the server's reason as a message of the database bundle, set only for {@link Kind#REFUSED}
     * @param registryIdentity live server registry fingerprint returned with {@link Kind#TAKEN}, when supported
     */
    record Verdict(
            Kind kind,
            @Nullable MessageRef refusal,
            @Nullable String registryIdentity) {

        static final Verdict UNASKED = new Verdict(Kind.UNASKED, null, null);

        public Verdict(final Kind kind, final @Nullable MessageRef refusal) {
            this(kind, refusal, null);
        }

        /** {@code UNASKED} is a service without a server to ask; {@code UNANSWERED} one whose server did not answer. */
        public enum Kind {
            TAKEN,
            REFUSED,
            UNANSWERED,
            UNASKED
        }
    }
}
