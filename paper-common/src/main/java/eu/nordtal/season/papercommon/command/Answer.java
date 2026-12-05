package eu.nordtal.season.papercommon.command;

import eu.nordtal.season.messages.Refusal;
import eu.nordtal.season.messages.document.Sent;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** The answer to an admin action, from the console or another process. A done or failed answer is a game document. */
public sealed interface Answer {

    /** The action was carried out. */
    record Done(Sent<?> message, @Nullable Object receipt) implements Answer {

        public Done {
            Objects.requireNonNull(message, "message");
        }
    }

    /** The action was refused. */
    record Refused(Refusal refusal) implements Answer {

        public Refused {
            Objects.requireNonNull(refusal, "refusal");
        }
    }

    /** The action failed. The log says why. */
    record Failed(Sent<?> message) implements Answer {

        public Failed {
            Objects.requireNonNull(message, "message");
        }
    }

    /** The action goes on after the answer, and the plugin settles its request itself once it ends. */
    record Open() implements Answer {}

    static Answer done(final Sent<?> message) {
        return new Done(message, null);
    }

    static Answer refused(final Refusal refusal) {
        return new Refused(refusal);
    }

    static Answer failed(final Sent<?> message) {
        return new Failed(message);
    }

    static Answer open() {
        return new Open();
    }
}
