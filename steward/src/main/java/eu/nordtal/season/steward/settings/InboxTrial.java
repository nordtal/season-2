package eu.nordtal.season.steward.settings;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.common.time.Waiting;
import eu.nordtal.season.database.inbox.HungerGamesRequest;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.Request;
import eu.nordtal.season.database.inbox.SettingsChange;
import eu.nordtal.season.database.inbox.SmpRequest;
import eu.nordtal.season.internalapi.agent.Topology;
import eu.nordtal.season.messages.Refusal;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Asks the SMP or the Hunger Games server through its inbox, and withdraws the question it does not answer in time. */
public final class InboxTrial implements ServerTrial {

    /** Long enough for a running server to claim and answer, short enough for a save to wait on. */
    static final Duration PATIENCE = Duration.ofSeconds(5);

    private final Inbox<SmpRequest> smp;
    private final Inbox<HungerGamesRequest> hungerGames;
    private final Waiting clock;

    public InboxTrial(final Inbox<SmpRequest> smp, final Inbox<HungerGamesRequest> hungerGames, final Waiting clock) {
        this.smp = Objects.requireNonNull(smp, "smp");
        this.hungerGames = Objects.requireNonNull(hungerGames, "hungerGames");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public Verdict ask(final String service, final SettingsChange change, final Actor actor) {
        return askPaired(service, change, List.of(), actor);
    }

    @Override
    public Verdict askPaired(
            final String service, final SettingsChange change, final List<SettingsChange> paired, final Actor actor) {
        return switch (service) {
            case Topology.SMP -> ask(smp, new SmpRequest.CheckSettings(change, paired), actor);
            case Topology.HUNGER_GAMES -> ask(hungerGames, new HungerGamesRequest.CheckSettings(change), actor);
            default -> Verdict.UNASKED;
        };
    }

    private <P> Verdict ask(final Inbox<P> inbox, final P question, final Actor actor) {
        final Optional<Request<P>> answered = inbox.ask(question, actor, PATIENCE, clock);
        if (answered.isEmpty()) {
            return new Verdict(Verdict.Kind.UNANSWERED, null, null);
        }
        final Request<P> row = answered.get();
        return switch (row.status()) {
            case DONE -> new Verdict(Verdict.Kind.TAKEN, null, registryIdentityOf(row.outcome()));
            case REFUSED ->
                new Verdict(
                        Verdict.Kind.REFUSED,
                        row.refusal().map(Refusal::message).orElse(null),
                        null);
            default -> new Verdict(Verdict.Kind.UNANSWERED, null, null);
        };
    }

    private static @Nullable String registryIdentityOf(final @Nullable String outcome) {
        if (outcome == null || outcome.isBlank()) {
            return null;
        }
        try {
            final SmpRequest.CheckSettings.Answer parsed = Json.decode(outcome, SmpRequest.CheckSettings.Answer.class);
            return parsed == null
                            || parsed.registryIdentity() == null
                            || parsed.registryIdentity().isBlank()
                    ? null
                    : parsed.registryIdentity();
        } catch (final RuntimeException ignored) {
            return null;
        }
    }
}
