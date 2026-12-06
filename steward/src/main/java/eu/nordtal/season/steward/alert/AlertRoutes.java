package eu.nordtal.season.steward.alert;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.AdminTexts;
import eu.nordtal.season.database.JournalDetail;
import eu.nordtal.season.database.alert.Alert;
import eu.nordtal.season.database.alert.AlertChannel;
import eu.nordtal.season.database.alert.AlertType;
import eu.nordtal.season.database.alert.Measure;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.value.Mention;
import eu.nordtal.season.steward.auth.ActorRef;
import eu.nordtal.season.steward.auth.Gate;
import eu.nordtal.season.steward.auth.Sessions;
import eu.nordtal.season.steward.journal.Journaled;
import eu.nordtal.season.steward.journal.Journaling;
import io.javalin.config.JavalinConfig;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/** Serves {@code /api/alerts}: the current alerts and the channel preferences of the admin. */
public final class AlertRoutes {

    private final Function<Context, Sessions.Session> sessions;
    private final AlertMonitor monitor;
    private final AlertPreferences preferences;
    private final ActorRef.Resolver actors;
    private final Supplier<Optional<String>> failedMapRender;

    public AlertRoutes(
            final Function<Context, Sessions.Session> sessions,
            final AlertMonitor monitor,
            final AlertPreferences preferences,
            final ActorRef.Resolver actors) {
        this(sessions, monitor, preferences, actors, Optional::empty);
    }

    public AlertRoutes(
            final Function<Context, Sessions.Session> sessions,
            final AlertMonitor monitor,
            final AlertPreferences preferences,
            final ActorRef.Resolver actors,
            final Supplier<Optional<String>> failedMapRender) {
        this.sessions = sessions;
        this.monitor = monitor;
        this.preferences = preferences;
        this.actors = actors;
        this.failedMapRender = failedMapRender;
    }

    public void current(final Context ctx) {
        ctx.json(read());
    }

    /** Holds the body of {@code GET /api/alerts}. {@code checkedAt} is null before the first reading. */
    public record Alerts(
            @Nullable Instant checkedAt, @Nullable String unreadable, Alert.Level level, List<CurrentAlert> alerts) {}

    /** Holds an alert as the page shows it, its title and lines rendered from its rows. */
    public record CurrentAlert(
            AlertType type,
            Alert.Level level,
            String subject,
            MessageRef title,
            List<MessageRef> detail,
            List<Measure> measured,
            String path,
            Alert.Target target,
            ActorRef actor) {

        public static CurrentAlert of(
                final Alert alert, final ActorRef actor, final Function<Actor, ActorRef> resolve) {
            return new CurrentAlert(
                    alert.type(),
                    alert.level(),
                    alert.subject(),
                    alert.title(),
                    alert.lines().stream()
                            .map(line -> resolveMentions(line, resolve))
                            .toList(),
                    alert.measured(),
                    alert.path(),
                    alert.target(),
                    actor);
        }
    }

    private static MessageRef resolveMentions(final MessageRef line, final Function<Actor, ActorRef> resolve) {
        final Map<String, Object> args = new LinkedHashMap<>(line.args());
        args.replaceAll((key, value) -> {
            if (value instanceof Mention mention
                    && !mention.role()
                    && mention.name().equals(mention.member().value())) {
                final @Nullable String name =
                        resolve.apply(Actor.person(mention.member())).name();
                if (name != null) {
                    return new Mention(mention.member(), name);
                }
            }
            return value;
        });
        return new MessageRef(line.key(), args);
    }

    public Alerts read() {
        final AlertMonitor.Snapshot now = monitor.snapshot();
        final Function<Actor, ActorRef> resolve = actors.forPage();
        final List<CurrentAlert> current = new ArrayList<>(now.alerts().stream()
                .map(alert -> CurrentAlert.of(alert, ActorRef.unnamed(Actor.STEWARD), resolve))
                .toList());
        Alert.Level level = now.level();
        final Optional<String> mapFailure = failedMapRender.get();
        if (mapFailure.isPresent()) {
            current.add(new CurrentAlert(
                    AlertType.SERVICE,
                    Alert.Level.WARN,
                    "steward-agent",
                    AdminTexts.TEXTS.alert().mapRenderFailed(),
                    List.of(AdminTexts.TEXTS.alert().mapRenderFailedDetail(mapFailure.get())),
                    List.of(),
                    "/services/steward-agent",
                    new Alert.Target(Alert.Target.Kind.SERVICE, "steward-agent"),
                    ActorRef.unnamed(Actor.STEWARD)));
            if (level == Alert.Level.OK) {
                level = Alert.Level.WARN;
            }
        }
        return new Alerts(now.checkedAt(), now.unreadable(), level, List.copyOf(current));
    }

    public void preferences(final Context ctx) {
        final Sessions.Session who = sessions.apply(ctx);
        final Map<String, Map<String, Boolean>> answer = new LinkedHashMap<>();
        preferences.of(who.signedInDiscordId()).forEach((type, channels) -> {
            final Map<String, Boolean> shown = new LinkedHashMap<>();
            channels.forEach((channel, wanted) -> shown.put(channel.key(), wanted));
            answer.put(type.key(), shown);
        });
        ctx.json(answer);
    }

    public record AlertPreference(AlertType type, AlertChannel channel, boolean enabled) {}

    public void setPreference(final Context ctx) {
        final Sessions.Session who = sessions.apply(ctx);
        final PreferenceBody body = ctx.bodyAsClass(PreferenceBody.class);
        final AlertType type = body == null ? null : AlertType.of(body.type());
        final AlertChannel channel = body == null ? null : AlertChannel.of(body.channel());
        if (type == null || channel == null || body.enabled() == null) {
            throw new BadRequestResponse("a notification preference is a known type, a channel and an enabled flag");
        }
        preferences.set(who.signedInDiscordId(), type, channel, body.enabled());
        Journaling.line(
                ctx, who.signedInDiscordId(), new JournalDetail.AlertPreferenceSet(type, channel, body.enabled()));
        ctx.json(new AlertPreference(type, channel, body.enabled()));
    }

    /** The body of {@code PUT /api/alerts/preferences}. */
    public record PreferenceBody(
            @Nullable String type,
            @Nullable String channel,
            @Nullable Boolean enabled) {}

    /** Registers the alerts, an admin's preferences and the web push routes of {@code push}. */
    public void register(final JavalinConfig cfg, final PushEndpoints push) {
        cfg.routes.get("/api/web-push/public-key", push::publicKey, Gate.KEY_HELD);
        cfg.routes.post(
                "/api/web-push/subscribe",
                push::subscribe,
                Gate.KEY_HELD,
                Journaled.as(JournalAction.WEB_PUSH_SUBSCRIBE));
        cfg.routes.delete(
                "/api/web-push/subscribe",
                push::unsubscribe,
                Gate.KEY_HELD,
                Journaled.as(JournalAction.WEB_PUSH_UNSUBSCRIBE));
        cfg.routes.get("/api/web-push/devices", push::devices, Gate.KEY_HELD);
        cfg.routes.post("/api/web-push/test", push::test, Gate.KEY_HELD, Journaled.as(JournalAction.WEB_PUSH_TEST));

        cfg.routes.get("/api/alerts", this::current, Gate.KEY_HELD);
        cfg.routes.get("/api/alerts/preferences", this::preferences, Gate.KEY_HELD);
        cfg.routes.put(
                "/api/alerts/preferences",
                this::setPreference,
                Gate.KEY_HELD,
                Journaled.as(JournalAction.SET_ALERT_PREFERENCE));
    }
}
