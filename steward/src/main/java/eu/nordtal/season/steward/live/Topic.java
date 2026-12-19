package eu.nordtal.season.steward.live;

import eu.nordtal.season.database.notify.Channel;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** The topics the browser is told about. A timed topic is read on every timer tick; others on matching signals. */
public enum Topic {

    /** The run inbox with the list, the open run and every report. */
    RUNS(false),

    /** The requests that Steward writes for the servers and the bot, with their status. */
    REQUESTS(false),

    /** The newest journal line. */
    JOURNAL(false),

    /** The roster, the access periods and the payments. */
    PEOPLE(false),

    /** The launch date, maintenance, the game mode and the last mode switch. */
    SEASON(false),

    /** The proxy-applied effective gate and scoped presence counts. */
    GATE(true),

    /** The SMP track and the Hunger Games round. */
    GAMES(false),

    /** Every published group of settings and the stored overrides. */
    SETTINGS(false),

    /** The service table from the last sample of steward-agent. */
    SERVICES(true),

    /** The host numbers. */
    HOST(true),

    /** The newest sampler round in {@code metric_sample}. */
    METRICS(true),

    /** The current alerts and the recently raised alerts. */
    ALERTS(true),

    /** The labels of compose.yml. */
    TOPOLOGY(false),

    /** The game exports of the servers and their icons. */
    GAME_DATA(false),

    /** The command tree that each server published last. */
    COMMANDS(false),

    /** The newest build of the resource pack and the active one. */
    PACK(false),

    /** The dialogue NPCs. */
    NPCS(false),

    /** The text, documents and rendering dependencies used by content previews. */
    CONTENT(false),

    /** The announcements and their delivery state. */
    ANNOUNCEMENTS(false),

    /** The remote backup accounts, series choices and repositories. */
    BACKUP_DESTINATIONS(false),

    /** The shared update planner preview and manual check attempts. */
    UPDATES(false);

    private final boolean timed;

    Topic(final boolean timed) {
        this.timed = timed;
    }

    boolean timed() {
        return timed;
    }

    /** Returns the channels whose notifications mark this topic dirty. */
    public Set<Channel> channels() {
        return switch (this) {
            case RUNS -> Set.of(Channel.UPDATE, Channel.RUN_STEP);
            case REQUESTS -> Set.of(Channel.SERVER, Channel.BOT);
            case JOURNAL ->
                Set.of(
                        Channel.UPDATE,
                        Channel.SERVER,
                        Channel.BOT,
                        Channel.PAYMENT,
                        Channel.ADMIN,
                        Channel.SEASON,
                        Channel.SETTINGS,
                        Channel.ALERT,
                        Channel.NPC,
                        Channel.IDENTITY);
            case PEOPLE -> Set.of(Channel.ADMIN, Channel.PAYMENT, Channel.IDENTITY, Channel.BOT, Channel.SEASON);
            case SEASON, GATE -> Set.of(Channel.SEASON, Channel.UPDATE);
            case SERVICES -> Set.of(Channel.SEASON, Channel.UPDATE, Channel.SETTINGS);
            case GAMES ->
                Set.of(
                        Channel.SMP,
                        Channel.HUNGER_GAMES,
                        Channel.SERVER,
                        Channel.SETTINGS,
                        Channel.SETTING_META,
                        Channel.MESSAGES);
            case SETTINGS -> Set.of(Channel.SETTINGS, Channel.SETTING_META);
            case HOST, METRICS, BACKUP_DESTINATIONS -> Set.of();
            case ALERTS -> Set.of(Channel.ALERT, Channel.UPDATE);
            case TOPOLOGY -> Set.of(Channel.UPDATE);
            case GAME_DATA -> Set.of(Channel.GAME_DATA);
            case COMMANDS -> Set.of(Channel.COMMAND_TREE);
            case PACK -> Set.of(Channel.PACK, Channel.PACK_BUILD, Channel.UPDATE);
            case NPCS -> Set.of(Channel.NPC);
            case CONTENT -> Set.of(Channel.MESSAGES, Channel.SETTINGS);
            case ANNOUNCEMENTS -> Set.of(Channel.BOT, Channel.ANNOUNCE);
            case UPDATES -> Set.of(Channel.UPDATE);
        };
    }

    /** Returns the topics triggered by each listened channel. */
    public static Map<Channel, Set<Topic>> byChannel() {
        final Map<Channel, Set<Topic>> grouped = new EnumMap<>(Channel.class);
        for (final Topic topic : values()) {
            for (final Channel channel : topic.channels()) {
                grouped.computeIfAbsent(channel, ignored -> EnumSet.noneOf(Topic.class))
                        .add(topic);
            }
        }
        return grouped;
    }
}
