package eu.nordtal.season.database.inbox;

import eu.nordtal.season.database.DatabaseMessages;
import eu.nordtal.season.database.setting.SettingRule;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.Refusal;
import eu.nordtal.season.messages.RefusalReason;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Why a server refused a request in its inbox or the same action typed on its console. */
public enum ServerRefusal implements RefusalReason {

    /** No milestone is active. */
    NO_ACTIVE_MILESTONE,

    /** The key names no open objective of the active milestone. */
    NO_SUCH_OBJECTIVE,

    /** The key names a milestone that is not active. */
    MILESTONE_NOT_ACTIVE,

    /** No game is open for registration. */
    NO_GAME,

    /** The game is past registration. */
    WRONG_STATE,

    /** Too few participants for the border calculation. */
    BELOW_HARD_MINIMUM,

    /** Fewer participants than recommended, and the asker did not confirm. */
    BELOW_SOFT_MINIMUM,

    /** The player of a preview, or the admin of an editor, is not on this server. */
    NOT_HERE,

    /** Discord did not deliver a preview as a direct message. */
    NOT_DELIVERED,

    /** The server would not start with a change to its settings: a setting broke a rule of the server's check. */
    SETTINGS_REFUSED,

    /** The player holds the other mode, or the slot holds another stack than the one shown. */
    STACK_CHANGED,

    /** Live stack removal requires a verified holder cutover. */
    LIVE_REMOVAL_UNAVAILABLE,

    /** This server has no Survival state of the player to edit now, or an editor of it is already open. */
    NOT_EDITABLE,

    /** The admin's player looks at no block within reach, for a position taken from a block. */
    NO_BLOCK_IN_SIGHT,

    /** The admin's player holds no draft of areas, for a step of the area editor. */
    NO_AREA_DRAFT,

    /** The admin's player has no free hotbar slot for the area editor's tool. */
    HOTBAR_FULL,

    /** The admin's player stands in another world than the open area draft. */
    WRONG_WORLD,

    /**
     * The server of the admin's player has no example state for the drafted menu, so it cannot open it as a preview.
     */
    NO_EXAMPLE,

    /** The admin's player already has another in-game capture session running. */
    CAPTURE_ACTIVE,

    /** The admin's player holds no spawn exception capture draft. */
    NO_SPAWN_EXCEPTION_DRAFT,

    /** The pack offer expired or targeted an earlier SMP process generation before any player received it. */
    PACK_OFFER_STALE,

    /** An unresolved earlier pack offer pauses new offers to affected players or the SMP path. */
    PACK_OFFER_GUARDED,

    /** The objective's parent milestone is no longer the active milestone. */
    OBJECTIVE_PARENT_NOT_ACTIVE,

    /** The objective is already complete. */
    OBJECTIVE_ALREADY_COMPLETE,

    /** The track reset generation changed since the caller read the track. */
    TRACK_RESET_CHANGED,

    /** The queued objective request is missing its milestone key or track generation. */
    UNBOUND_OBJECTIVE_REQUEST;

    /** Returns the names of the values that {@link #with} takes, in order: the message's arguments and columns. */
    public List<String> arguments() {
        return switch (this) {
            case NO_ACTIVE_MILESTONE,
                    NO_GAME,
                    NOT_HERE,
                    NOT_DELIVERED,
                    STACK_CHANGED,
                    LIVE_REMOVAL_UNAVAILABLE,
                    NOT_EDITABLE,
                    NO_BLOCK_IN_SIGHT,
                    NO_AREA_DRAFT,
                    HOTBAR_FULL,
                    WRONG_WORLD,
                    NO_EXAMPLE,
                    CAPTURE_ACTIVE,
                    NO_SPAWN_EXCEPTION_DRAFT,
                    PACK_OFFER_STALE,
                    PACK_OFFER_GUARDED,
                    OBJECTIVE_PARENT_NOT_ACTIVE,
                    OBJECTIVE_ALREADY_COMPLETE,
                    TRACK_RESET_CHANGED,
                    UNBOUND_OBJECTIVE_REQUEST -> List.of();
            case NO_SUCH_OBJECTIVE -> List.of("key");
            case MILESTONE_NOT_ACTIVE -> List.of("key", "active");
            case WRONG_STATE -> List.of("state");
            case BELOW_HARD_MINIMUM -> List.of("minimum", "count");
            case BELOW_SOFT_MINIMUM -> List.of("count", "minimum");
            case SETTINGS_REFUSED -> List.of("service", "setting", "rule", "value");
        };
    }

    /** Returns this refusal from its values by name, as a stored refusal holds them. */
    public Refusal with(final Map<String, ?> named) {
        return with(arguments().stream().map(named::get).toArray());
    }

    /** Returns this refusal with its message from the database bundle. */
    public Refusal with(final @Nullable Object... args) {
        final DatabaseMessages.ServerRefusals words = DatabaseMessages.MESSAGES.server();
        return new Refusal(
                this,
                switch (this) {
                    case NO_ACTIVE_MILESTONE -> words.noActiveMilestone();
                    case NO_SUCH_OBJECTIVE -> words.noSuchObjective(String.valueOf(args[0]));
                    case MILESTONE_NOT_ACTIVE ->
                        words.milestoneNotActive(String.valueOf(args[0]), String.valueOf(args[1]));
                    case NO_GAME -> words.noGame();
                    case WRONG_STATE -> words.wrongState(String.valueOf(args[0]));
                    case BELOW_HARD_MINIMUM -> words.belowHardMinimum(count(args[0]), count(args[1]));
                    case BELOW_SOFT_MINIMUM -> words.belowSoftMinimum(count(args[0]), count(args[1]));
                    case NOT_HERE -> words.notHere();
                    case NOT_DELIVERED -> words.notDelivered();
                    case SETTINGS_REFUSED -> settingsRefused(words, args);
                    case STACK_CHANGED -> words.stackChanged();
                    case LIVE_REMOVAL_UNAVAILABLE -> words.liveRemovalUnavailable();
                    case NOT_EDITABLE -> words.notEditable();
                    case NO_BLOCK_IN_SIGHT -> words.noBlockInSight();
                    case NO_AREA_DRAFT -> words.noAreaDraft();
                    case HOTBAR_FULL -> words.hotbarFull();
                    case WRONG_WORLD -> words.wrongWorld();
                    case NO_EXAMPLE -> words.noExample();
                    case CAPTURE_ACTIVE -> words.captureActive();
                    case NO_SPAWN_EXCEPTION_DRAFT -> words.noSpawnExceptionDraft();
                    case PACK_OFFER_STALE -> words.packOfferStale();
                    case PACK_OFFER_GUARDED -> words.packOfferGuarded();
                    case OBJECTIVE_PARENT_NOT_ACTIVE -> words.objectiveParentNotActive();
                    case OBJECTIVE_ALREADY_COMPLETE -> words.objectiveAlreadyComplete();
                    case TRACK_RESET_CHANGED -> words.trackResetChanged();
                    case UNBOUND_OBJECTIVE_REQUEST -> words.unboundObjectiveRequest();
                });
    }

    /** Words a settings refusal from its setting and rule. */
    private static MessageRef settingsRefused(
            final DatabaseMessages.ServerRefusals words, final @Nullable Object... args) {
        return words.settingsRefused(
                String.valueOf(args[0]),
                String.valueOf(Objects.requireNonNull(args[1], "setting")),
                rule(args[2]),
                args[3] == null ? null : String.valueOf(args[3]));
    }

    /** Returns the rule as the server named it or its column holds it. */
    private static SettingRule rule(final @Nullable Object value) {
        return value instanceof final SettingRule rule
                ? rule
                : SettingRule.valueOf(String.valueOf(Objects.requireNonNull(value, "rule")));
    }

    private static long count(final @Nullable Object value) {
        return ((Number) Objects.requireNonNull(value, "count")).longValue();
    }
}
