package eu.nordtal.season.database.journal;

import eu.nordtal.season.database.audit.JournalAction;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** Categories that {@link JournalStream} filters by alongside free-text search. */
public enum JournalKind {
    ALERTS,
    RUNS,
    ACCESS,
    SETTINGS;

    private static final Map<JournalKind, Set<JournalAction>> ACTIONS = buildActions();

    private static Map<JournalKind, Set<JournalAction>> buildActions() {
        final Map<JournalKind, Set<JournalAction>> map = new EnumMap<>(JournalKind.class);
        map.put(
                ALERTS,
                Set.copyOf(EnumSet.of(
                        JournalAction.SERVICE_DOWN,
                        JournalAction.BACKUP_STALE,
                        JournalAction.DISK_FULL,
                        JournalAction.MEMORY_FULL,
                        JournalAction.IMAGE_DRIFT,
                        JournalAction.PACK_DEAD,
                        JournalAction.RUN_FAILED,
                        JournalAction.PAYMENT_NEEDS_LOOK,
                        JournalAction.LINK_REFUSED,
                        JournalAction.LINK_FAILED,
                        JournalAction.PURCHASE_FAILED,
                        JournalAction.DM_NOT_DELIVERED,
                        JournalAction.ROLE_NOT_CHANGED,
                        JournalAction.ROLE_AMBIGUOUS,
                        JournalAction.ROLE_NOT_CREATED,
                        JournalAction.LOCK_NOT_KEPT,
                        JournalAction.LOCK_WITHOUT_CHANNEL,
                        JournalAction.START_CHANNEL_HIDDEN,
                        JournalAction.LANGUAGE_NOT_KEPT,
                        JournalAction.CHANNEL_SEEN)));
        map.put(
                RUNS,
                Set.copyOf(EnumSet.of(
                        JournalAction.REQUEST_RUN,
                        JournalAction.CANCEL_RUN,
                        JournalAction.RESOLVE_PACK_OFFER,
                        JournalAction.DOWNLOAD_BACKUP,
                        JournalAction.CONNECT_BACKUP_ACCOUNT,
                        JournalAction.DISCONNECT_BACKUP_ACCOUNT,
                        JournalAction.CHOOSE_BACKUP_ACCOUNT,
                        JournalAction.DOWNLOAD_RECOVERY_FILE)));
        map.put(ACCESS, accessActions());
        map.put(SETTINGS, settingsActions());
        return Map.copyOf(map);
    }

    private static Set<JournalAction> accessActions() {
        return Set.copyOf(EnumSet.of(
                JournalAction.ADMIN_ROOT,
                JournalAction.GRANT_ADMIN,
                JournalAction.REVOKE_ADMIN,
                JournalAction.ENFORCE_PACK,
                JournalAction.EXEMPT_PACK,
                JournalAction.GRANT_ACCESS,
                JournalAction.REVOKE_ACCESS,
                JournalAction.SET_PLAYTIME,
                JournalAction.LINK,
                JournalAction.UNLINK,
                JournalAction.SETTLE,
                JournalAction.CANCEL_PAYMENT,
                JournalAction.REGISTER_KEY,
                JournalAction.HELD_KEY,
                JournalAction.RENAME_KEY,
                JournalAction.REMOVE_KEY,
                JournalAction.ADD_AUTHENTICATOR,
                JournalAction.USED_AUTHENTICATOR,
                JournalAction.REMOVE_AUTHENTICATOR,
                JournalAction.FORGET_FACTORS,
                JournalAction.WEB_PUSH_SUBSCRIBE,
                JournalAction.WEB_PUSH_UNSUBSCRIBE,
                JournalAction.WEB_PUSH_TEST,
                JournalAction.LINK_CODES_EXHAUSTED,
                JournalAction.SET_AURA,
                JournalAction.SET_SPINS,
                JournalAction.REMOVE_STACK,
                JournalAction.OPEN_INVENTORY));
    }

    private static Set<JournalAction> settingsActions() {
        return Set.copyOf(EnumSet.of(
                JournalAction.SET_ALERT_PREFERENCE,
                JournalAction.CONSOLE,
                JournalAction.SAVE_SETTINGS,
                JournalAction.SAVE_MESSAGES,
                JournalAction.SAVE_NPC,
                JournalAction.REMOVE_NPC,
                JournalAction.ADD_PLUGIN,
                JournalAction.REMOVE_PLUGIN,
                JournalAction.ANNOUNCE,
                JournalAction.REMOVE_ANNOUNCEMENT,
                JournalAction.DELETE_STRAY_ANNOUNCEMENT,
                JournalAction.COMPLETE_OBJECTIVE,
                JournalAction.UNLOCK_MILESTONE,
                JournalAction.START_GAME,
                JournalAction.RESET_TRACK,
                JournalAction.SET_LAUNCH_DATE,
                JournalAction.LAUNCH_NOW,
                JournalAction.CLOSE_SEASON,
                JournalAction.SET_MAINTENANCE,
                JournalAction.SWITCH_MODE));
    }

    /** Returns the category that {@code action} belongs to. */
    public static JournalKind of(final JournalAction action) {
        for (final JournalKind kind : values()) {
            if (kind.actions().contains(action)) {
                return kind;
            }
        }
        throw new IllegalArgumentException("unclassified journal action: " + action);
    }

    /** Returns every {@link JournalAction} classified under this category. */
    public Set<JournalAction> actions() {
        return ACTIONS.getOrDefault(this, Set.of());
    }
}
