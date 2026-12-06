package eu.nordtal.season.steward.update;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.access.Person;
import eu.nordtal.season.database.update.RunQuery;
import eu.nordtal.season.database.update.RunSearchVocabulary;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.steward.auth.ActorRef;
import eu.nordtal.season.steward.texts.StewardTexts;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** Builds pre-pagination {@link RunQuery.Search} predicates from a Runs search string. */
final class RunSearchResolver {

    private static final Pattern RUN_NUMBER = Pattern.compile("^#?(\\d+)$");
    private static final Messages STEWARD_TEXTS = Messages.load("messages/steward");
    private static final Map<String, String> KNOWN_SERVICE_TITLES = loadServiceTitles();

    private RunSearchResolver() {}

    static RunQuery.Search resolve(final String rawQuery, final ActorRef.Resolver actors) {
        final String trimmed = rawQuery.trim();
        if (trimmed.isEmpty()) {
            return RunQuery.Search.NONE;
        }
        final String lower = trimmed.toLowerCase(Locale.ROOT);
        return new RunQuery.Search(
                true,
                parseRunId(trimmed),
                RunSearchVocabulary.matchingKinds(trimmed),
                RunSearchVocabulary.matchingStatuses(trimmed),
                matchingActorKinds(lower),
                ids -> matchingPersons(ids, lower, actors),
                matchingServiceKeys(lower),
                "%" + escapeLike(trimmed) + "%");
    }

    private static @Nullable Long parseRunId(final String trimmed) {
        final Matcher matcher = RUN_NUMBER.matcher(trimmed);
        if (!matcher.matches()) {
            return null;
        }
        try {
            return Long.parseLong(matcher.group(1));
        } catch (final NumberFormatException overflow) {
            return null;
        }
    }

    private static Set<Actor.Kind> matchingActorKinds(final String lower) {
        final Set<Actor.Kind> kinds = EnumSet.noneOf(Actor.Kind.class);
        if ("host".contains(lower)) {
            kinds.add(Actor.Kind.HOST);
        }
        if ("steward".contains(lower) || "schedule".contains(lower)) {
            kinds.add(Actor.Kind.STEWARD);
        }
        if ("discord bot".contains(lower)) {
            kinds.add(Actor.Kind.BOT);
        }
        return kinds;
    }

    private static Set<String> matchingPersons(
            final Set<String> ids, final String lower, final ActorRef.Resolver actors) {
        final Set<String> matched = new LinkedHashSet<>();
        for (final String id : ids) {
            if (matchesPerson(id, lower, actors)) {
                matched.add(id);
            }
        }
        return matched;
    }

    private static boolean matchesPerson(final String rawId, final String lower, final ActorRef.Resolver actors) {
        if (rawId.toLowerCase(Locale.ROOT).contains(lower)) {
            return true;
        }
        final DiscordId discordId;
        try {
            discordId = DiscordId.of(rawId);
        } catch (final IllegalArgumentException malformed) {
            return false;
        }
        final Optional<String> sessionName = actors.sessions().nameOf(discordId).filter(name -> !name.isBlank());
        final Optional<Person> person = actors.access().personOf(discordId);
        final @Nullable String username = person.map(Person::discordUsername).orElse(null);
        final String effective = effectiveName(sessionName, person, rawId);
        if (effective.toLowerCase(Locale.ROOT).contains(lower)) {
            return true;
        }
        return username != null && username.toLowerCase(Locale.ROOT).contains(lower);
    }

    private static String effectiveName(
            final Optional<String> sessionName, final Optional<Person> person, final String fallbackId) {
        if (sessionName.isPresent()) {
            return sessionName.get();
        }
        if (person.isPresent()) {
            final String display = person.get().discordDisplayName();
            if (display != null && !display.isBlank()) {
                return display;
            }
            final String username = person.get().discordUsername();
            if (username != null && !username.isBlank()) {
                return username;
            }
        }
        return fallbackId;
    }

    private static Set<String> matchingServiceKeys(final String lower) {
        final Set<String> matched = new LinkedHashSet<>();
        KNOWN_SERVICE_TITLES.forEach((key, title) -> {
            if (title.contains(lower)) {
                matched.add(key);
            }
        });
        return matched;
    }

    private static Map<String, String> loadServiceTitles() {
        final Map<String, String> titles = new LinkedHashMap<>();
        for (final StewardTexts.ServiceKnown known : StewardTexts.ServiceKnown.values()) {
            final String key = known.name().toLowerCase(Locale.ROOT).replace('_', '-');
            final String title = STEWARD_TEXTS.format(
                    Locale.ENGLISH, StewardTexts.TEXTS.steward().service().name(known));
            titles.put(key, title.toLowerCase(Locale.ROOT));
        }
        return Map.copyOf(titles);
    }

    private static String escapeLike(final String raw) {
        return raw.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }
}
