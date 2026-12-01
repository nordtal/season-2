package eu.nordtal.season.database.journal;

import eu.nordtal.season.database.audit.JournalAction;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/** Categories that {@link JournalStream} filters by alongside free-text search. */
public enum JournalKind {
    ALERTS,
    RUNS,
    ACCESS,
    SETTINGS;

    /** Returns the category that {@code action} belongs to. */
    public static JournalKind of(final JournalAction action) {
        return switch (action) {
            case ADMIN_ROOT,
                    GRANT_ADMIN,
                    REVOKE_ADMIN,
                    ENFORCE_PACK,
                    EXEMPT_PACK,
                    GRANT_ACCESS,
                    REVOKE_ACCESS,
                    SET_PLAYTIME,
                    LINK,
                    UNLINK,
                    SETTLE,
                    REGISTER_KEY,
                    HELD_KEY,
                    RENAME_KEY,
                    REMOVE_KEY,
                    ADD_AUTHENTICATOR,
                    USED_AUTHENTICATOR,
                    REMOVE_AUTHENTICATOR,
                    FORGET_FACTORS,
                    WEB_PUSH_SUBSCRIBE,
                    WEB_PUSH_UNSUBSCRIBE,
                    WEB_PUSH_TEST,
                    LINK_CODES_EXHAUSTED,
                    SET_AURA,
                    SET_SPINS,
                    REMOVE_STACK,
                    OPEN_INVENTORY -> ACCESS;
            case REQUEST_RUN,
                    CANCEL_RUN,
                    DOWNLOAD_BACKUP,
                    CONNECT_BACKUP_ACCOUNT,
                    DISCONNECT_BACKUP_ACCOUNT,
                    CHOOSE_BACKUP_ACCOUNT,
                    DOWNLOAD_RECOVERY_FILE -> RUNS;
            case SET_ALERT_PREFERENCE,
                    CONSOLE,
                    SAVE_SETTINGS,
                    SAVE_MESSAGES,
                    SAVE_NPC,
                    REMOVE_NPC,
                    ADD_PLUGIN,
                    REMOVE_PLUGIN,
                    ANNOUNCE,
                    COMPLETE_OBJECTIVE,
                    UNLOCK_MILESTONE,
                    START_GAME,
                    RESET_TRACK,
                    SET_LAUNCH_DATE,
                    LAUNCH_NOW,
                    CLOSE_SEASON,
                    SET_MAINTENANCE,
                    SWITCH_MODE -> SETTINGS;
            case SERVICE_DOWN,
                    BACKUP_STALE,
                    DISK_FULL,
                    MEMORY_FULL,
                    IMAGE_DRIFT,
                    PACK_DEAD,
                    RUN_FAILED,
                    PAYMENT_NEEDS_LOOK,
                    LINK_REFUSED,
                    LINK_FAILED,
                    PURCHASE_FAILED,
                    DM_NOT_DELIVERED,
                    ROLE_NOT_CHANGED,
                    ROLE_AMBIGUOUS,
                    ROLE_NOT_CREATED,
                    LOCK_NOT_KEPT,
                    LOCK_WITHOUT_CHANNEL,
                    START_CHANNEL_HIDDEN,
                    LANGUAGE_NOT_KEPT,
                    CHANNEL_SEEN -> ALERTS;
        };
    }

    /** Returns every {@link JournalAction} classified under this category. */
    public Set<JournalAction> actions() {
        return Arrays.stream(JournalAction.values())
                .filter(action -> of(action) == this)
                .collect(Collectors.toUnmodifiableSet());
    }
}
