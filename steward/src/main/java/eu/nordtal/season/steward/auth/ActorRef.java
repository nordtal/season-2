package eu.nordtal.season.steward.auth;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.access.AccessReader;
import eu.nordtal.season.database.access.Person;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/** An actor with the latest display name Steward knows. */
public record ActorRef(
        Actor.Kind kind,
        @Nullable DiscordId person,
        @Nullable String name) {

    public static ActorRef unnamed(final Actor actor) {
        return new ActorRef(actor.kind(), actor.person(), null);
    }

    /** Resolves Steward sign-in names before the Discord cache. */
    public record Resolver(Sessions sessions, AccessReader access) {

        public ActorRef resolve(final Actor actor) {
            final DiscordId person = actor.person();
            return person == null
                    ? unnamed(actor)
                    : new ActorRef(actor.kind(), person, name(person).orElse(null));
        }

        public Optional<String> name(final DiscordId id) {
            return sessions.nameOf(id).or(() -> access.personOf(id).flatMap(Resolver::cachedName));
        }

        /** Reuses an actor lookup across the rows of one response. */
        public Function<Actor, ActorRef> forPage() {
            final Map<Actor, ActorRef> resolved = new HashMap<>();
            return actor -> resolved.computeIfAbsent(actor, this::resolve);
        }

        private static Optional<String> cachedName(final Person person) {
            return Optional.ofNullable(person.discordDisplayName())
                    .filter(name -> !name.isBlank())
                    .or(() -> Optional.ofNullable(person.discordUsername()).filter(name -> !name.isBlank()));
        }
    }
}
