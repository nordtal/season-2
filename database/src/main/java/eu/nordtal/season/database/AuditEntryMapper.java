package eu.nordtal.season.database;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.season.SeasonMode;
import eu.nordtal.season.database.AnnouncementDetail.Announced;
import eu.nordtal.season.database.AnnouncementDetail.Removed;
import eu.nordtal.season.database.AnnouncementDetail.StrayDeleted;
import eu.nordtal.season.database.JournalDetail.AccessGranted;
import eu.nordtal.season.database.JournalDetail.AccessRevoked;
import eu.nordtal.season.database.JournalDetail.AdminRevoked;
import eu.nordtal.season.database.JournalDetail.AlertPreferenceSet;
import eu.nordtal.season.database.JournalDetail.AuraSet;
import eu.nordtal.season.database.JournalDetail.AuthenticatorRemoved;
import eu.nordtal.season.database.JournalDetail.AuthenticatorUsed;
import eu.nordtal.season.database.JournalDetail.BackupAccountChosen;
import eu.nordtal.season.database.JournalDetail.BackupAccountConnected;
import eu.nordtal.season.database.JournalDetail.BackupAccountDisconnected;
import eu.nordtal.season.database.JournalDetail.BackupDownloaded;
import eu.nordtal.season.database.JournalDetail.ConsoleTyped;
import eu.nordtal.season.database.JournalDetail.FactorsForgotten;
import eu.nordtal.season.database.JournalDetail.KeyHeld;
import eu.nordtal.season.database.JournalDetail.KeyRegistered;
import eu.nordtal.season.database.JournalDetail.KeyRemoved;
import eu.nordtal.season.database.JournalDetail.KeyRenamed;
import eu.nordtal.season.database.JournalDetail.MessagesSaved;
import eu.nordtal.season.database.JournalDetail.MilestoneUnlocked;
import eu.nordtal.season.database.JournalDetail.ObjectiveCompleted;
import eu.nordtal.season.database.JournalDetail.PaymentCancelled;
import eu.nordtal.season.database.JournalDetail.PlaytimeSet;
import eu.nordtal.season.database.JournalDetail.PluginAdded;
import eu.nordtal.season.database.JournalDetail.PluginRemoved;
import eu.nordtal.season.database.JournalDetail.PushTested;
import eu.nordtal.season.database.JournalDetail.RecoveryFileDownloaded;
import eu.nordtal.season.database.JournalDetail.RestoreAsked;
import eu.nordtal.season.database.JournalDetail.RunAsked;
import eu.nordtal.season.database.JournalDetail.RunCancelled;
import eu.nordtal.season.database.JournalDetail.SettingsSaved;
import eu.nordtal.season.database.JournalDetail.Settled;
import eu.nordtal.season.database.JournalDetail.SpinsSet;
import eu.nordtal.season.database.JournalDetail.StackRemoved;
import eu.nordtal.season.database.JournalDetail.TrackReset;
import eu.nordtal.season.database.JournalDetail.Unlinked;
import eu.nordtal.season.database.alert.AlertChannel;
import eu.nordtal.season.database.alert.AlertType;
import eu.nordtal.season.database.audit.AuditEntry;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.payment.PaymentMatch;
import eu.nordtal.season.database.update.UpdateKind;
import eu.nordtal.season.messages.value.Money;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jdbi.v3.core.mapper.RowMapper;
import org.jdbi.v3.core.statement.StatementContext;
import org.jspecify.annotations.Nullable;

/** Maps a row of the journal read query to the entry and the detail its action reads from its family's columns. */
public final class AuditEntryMapper implements RowMapper<AuditEntry> {

    @Override
    public AuditEntry map(final ResultSet rs, final StatementContext ctx) throws SQLException {
        final JournalAction action = JournalAction.valueOf(Objects.requireNonNull(rs.getString("action"), "action"));
        return new AuditEntry(
                Objects.requireNonNull(rs.getObject("id", UUID.class), "id"),
                Objects.requireNonNull(instant(rs, "occurred"), "occurred"),
                action,
                Actor.of(Objects.requireNonNull(rs.getString("actor_kind"), "actor_kind"), rs.getString("actor_id")),
                DiscordId.ofNullable(rs.getString("subject")),
                rs.getObject("mc_uuid", UUID.class),
                JournalDetail.line(action, detail(action, rs)),
                rs.getObject("inventory_removal", UUID.class),
                rs.getObject("announcement", Long.class));
    }

    // An alert throws: the journal's queries leave alerts out, which the alert book reads.
    private static @Nullable JournalDetail detail(final JournalAction action, final ResultSet rs) throws SQLException {
        return switch (action) {
            case GRANT_ACCESS,
                    REVOKE_ACCESS,
                    SET_PLAYTIME,
                    SET_AURA,
                    SET_SPINS,
                    REMOVE_STACK,
                    UNLINK,
                    SETTLE,
                    CANCEL_PAYMENT,
                    REVOKE_ADMIN -> person(action, rs);
            case ANNOUNCE,
                    REMOVE_ANNOUNCEMENT,
                    DELETE_STRAY_ANNOUNCEMENT,
                    COMPLETE_OBJECTIVE,
                    UNLOCK_MILESTONE,
                    RESET_TRACK -> season(action, rs);
            case SET_LAUNCH_DATE, LAUNCH_NOW, CLOSE_SEASON, SET_MAINTENANCE, SWITCH_MODE -> launch(action, rs);
            case REGISTER_KEY,
                    RENAME_KEY,
                    HELD_KEY,
                    REMOVE_KEY,
                    USED_AUTHENTICATOR,
                    REMOVE_AUTHENTICATOR,
                    FORGET_FACTORS,
                    WEB_PUSH_TEST,
                    SET_ALERT_PREFERENCE -> security(action, rs);
            case CONSOLE,
                    SAVE_SETTINGS,
                    SAVE_MESSAGES,
                    ADD_PLUGIN,
                    REMOVE_PLUGIN,
                    REQUEST_RUN,
                    CANCEL_RUN,
                    DOWNLOAD_BACKUP -> stack(action, rs);
            case ADMIN_ROOT,
                    GRANT_ADMIN,
                    ENFORCE_PACK,
                    EXEMPT_PACK,
                    RESOLVE_PACK_OFFER,
                    LINK,
                    ADD_AUTHENTICATOR,
                    WEB_PUSH_SUBSCRIBE -> null;
            case WEB_PUSH_UNSUBSCRIBE, START_GAME, OPEN_INVENTORY, LINK_CODES_EXHAUSTED, SAVE_NPC, REMOVE_NPC -> null;
            case CONNECT_BACKUP_ACCOUNT, DISCONNECT_BACKUP_ACCOUNT, CHOOSE_BACKUP_ACCOUNT, DOWNLOAD_RECOVERY_FILE ->
                backupDestination(action, rs);
            default -> throw new IllegalArgumentException(action + " is an alert");
        };
    }

    private static @Nullable JournalDetail person(final JournalAction action, final ResultSet rs) throws SQLException {
        return switch (action) {
            case GRANT_ACCESS -> {
                final Integer days = rs.getObject("grant_days", Integer.class);
                yield days == null ? null : new AccessGranted(days, Objects.requireNonNull(instant(rs, "grant_until")));
            }
            case REVOKE_ACCESS -> {
                final Integer grants = rs.getObject("grants", Integer.class);
                yield grants == null ? null : new AccessRevoked(grants);
            }
            case SET_PLAYTIME -> {
                final Long seconds = rs.getObject("playtime_seconds", Long.class);
                yield seconds == null ? null : new PlaytimeSet(Duration.ofSeconds(seconds));
            }
            case SET_AURA -> {
                final Integer aura = rs.getObject("aura", Integer.class);
                yield aura == null ? null : new AuraSet(aura);
            }
            case SET_SPINS -> {
                final Integer spins = rs.getObject("spins", Integer.class);
                yield spins == null ? null : new SpinsSet(spins);
            }
            case REMOVE_STACK -> {
                final String item = rs.getString("removed_item");
                yield item == null ? null : new StackRemoved(item, rs.getInt("removed_amount"));
            }
            case UNLINK -> {
                final Boolean selfService = rs.getObject("self_service", Boolean.class);
                yield selfService == null ? null : new Unlinked(selfService);
            }
            case SETTLE -> {
                final Integer days = rs.getObject("booked_days", Integer.class);
                final Integer received = rs.getObject("matched_cents", Integer.class);
                yield days == null
                        ? null
                        : new Settled(
                                Objects.requireNonNull(rs.getObject("payment", UUID.class), "payment"),
                                Objects.requireNonNull(rs.getString("reference"), "reference"),
                                PaymentMatch.valueOf(Objects.requireNonNull(rs.getString("matched_by"), "matched_by")),
                                days,
                                rs.getInt("ordered"),
                                received == null ? null : Money.euroCents(received),
                                Money.euroCents(rs.getInt("donation_cents")),
                                rs.getString("operator_note"));
            }
            case CANCEL_PAYMENT ->
                new PaymentCancelled(
                        Objects.requireNonNull(rs.getObject("payment", UUID.class), "payment"),
                        Objects.requireNonNull(rs.getString("reference"), "reference"));
            case REVOKE_ADMIN -> new AdminRevoked(strings(rs.getArray("below")));
            default -> throw new IllegalArgumentException(action + " is not a person action");
        };
    }

    private static @Nullable JournalDetail season(final JournalAction action, final ResultSet rs) throws SQLException {
        return switch (action) {
            case ANNOUNCE -> new Announced(rs.getObject("announcement", Long.class), strings(rs.getArray("languages")));
            case REMOVE_ANNOUNCEMENT ->
                new Removed(rs.getObject("announcement", Long.class), strings(rs.getArray("languages")));
            case DELETE_STRAY_ANNOUNCEMENT -> {
                final String channel = rs.getString("stray_channel");
                final String messageId = rs.getString("stray_message_id");
                if (channel == null || messageId == null) {
                    yield null;
                }
                final @Nullable String rawDocument = rs.getString("announcement_document");
                final String title = rawDocument == null
                        ? AnnouncementDetail.UNTITLED
                        : AnnouncementDetail.titleOf(eu.nordtal.season.messages.document.Document.decode(rawDocument));
                yield new StrayDeleted(
                        rs.getObject("announcement", Long.class),
                        title,
                        channel,
                        rs.getString("stray_channel_name"),
                        messageId);
            }
            case COMPLETE_OBJECTIVE -> {
                final String objective = rs.getString("objective");
                yield objective == null ? null : new ObjectiveCompleted(rs.getString("objective_milestone"), objective);
            }
            case UNLOCK_MILESTONE -> {
                final String milestone = rs.getString("milestone");
                yield milestone == null ? null : new MilestoneUnlocked(milestone);
            }
            case RESET_TRACK -> new TrackReset(rs.getString("reset_reason"));
            default -> throw new IllegalArgumentException(action + " is not a season action");
        };
    }

    private static @Nullable JournalDetail launch(final JournalAction action, final ResultSet rs) throws SQLException {
        return switch (action) {
            case SET_LAUNCH_DATE, LAUNCH_NOW, CLOSE_SEASON -> {
                final Instant from = instant(rs, "from_launch");
                final Instant to = instant(rs, "to_launch");
                final String reason = rs.getString("launch_reason");
                final long moved = rs.getLong("launch_moved_grants");
                if (action == JournalAction.CLOSE_SEASON) {
                    yield from == null ? null : new SeasonDetail.SeasonClosed(from, reason);
                }
                if (to == null) {
                    yield null;
                }
                yield action == JournalAction.LAUNCH_NOW
                        ? new SeasonDetail.LaunchedNow(from, to, moved, reason)
                        : new SeasonDetail.LaunchDateSet(from, to, moved, reason);
            }
            case SET_MAINTENANCE -> {
                final Boolean on = rs.getObject("maintenance", Boolean.class);
                yield on == null ? null : new SeasonDetail.MaintenanceSet(on, rs.getString("maintenance_reason"));
            }
            case SWITCH_MODE -> {
                final String from = rs.getString("from_mode");
                final String to = rs.getString("to_mode");
                yield from == null || to == null
                        ? null
                        : new SeasonDetail.ModeSwitched(
                                SeasonMode.fromDatabase(from),
                                SeasonMode.fromDatabase(to),
                                rs.getString("mode_reason"));
            }
            default -> throw new IllegalArgumentException(action + " is not a launch, maintenance or mode action");
        };
    }

    /** Returns the detail of a passkey, authenticator or Web Push action, or null where its row holds none. */
    private static @Nullable JournalDetail security(final JournalAction action, final ResultSet rs)
            throws SQLException {
        return switch (action) {
            case REGISTER_KEY, RENAME_KEY, HELD_KEY, REMOVE_KEY -> {
                final String label = rs.getString("label");
                if (label == null) {
                    yield null;
                }
                yield switch (action) {
                    case REGISTER_KEY -> new KeyRegistered(label);
                    case RENAME_KEY -> new KeyRenamed(label);
                    case HELD_KEY ->
                        new KeyHeld(
                                label, rs.getBoolean("unlocked"), Duration.ofSeconds(rs.getLong("key_hold_seconds")));
                    default -> new KeyRemoved(label, rs.getInt("keys_left"));
                };
            }
            case USED_AUTHENTICATOR -> {
                final Long hold = rs.getObject("factor_hold_seconds", Long.class);
                yield hold == null ? null : new AuthenticatorUsed(Duration.ofSeconds(hold));
            }
            case REMOVE_AUTHENTICATOR -> {
                final Integer keys = rs.getObject("keys", Integer.class);
                yield keys == null ? null : new AuthenticatorRemoved(keys);
            }
            case FORGET_FACTORS -> {
                final Integer keys = rs.getObject("keys", Integer.class);
                yield keys == null
                        ? null
                        : new FactorsForgotten(keys, rs.getBoolean("authenticator"), rs.getInt("sessions"));
            }
            case WEB_PUSH_TEST -> {
                final String alert = rs.getString("alert");
                yield alert == null ? null : new PushTested(AlertType.valueOf(alert));
            }
            case SET_ALERT_PREFERENCE -> {
                final String alert = rs.getString("alert");
                yield alert == null
                        ? null
                        : new AlertPreferenceSet(
                                AlertType.valueOf(alert),
                                AlertChannel.valueOf(Objects.requireNonNull(rs.getString("channel"))),
                                rs.getBoolean("enabled"));
            }
            default -> throw new IllegalArgumentException(action + " is not a security action");
        };
    }

    private static @Nullable JournalDetail stack(final JournalAction action, final ResultSet rs) throws SQLException {
        final String service = rs.getString("service");
        final Long run = rs.getObject("run", Long.class);
        final String runKind = rs.getString("run_kind");
        return switch (action) {
            case CONSOLE -> {
                final String command = rs.getString("command");
                yield service == null || command == null ? null : new ConsoleTyped(service, command);
            }
            case SAVE_SETTINGS -> {
                final String group = rs.getString("setting_group");
                yield service == null || group == null ? null : new SettingsSaved(service, group);
            }
            case SAVE_MESSAGES -> {
                final String bundle = rs.getString("bundle");
                yield bundle == null ? null : new MessagesSaved(bundle);
            }
            case ADD_PLUGIN -> {
                final String artifact = rs.getString("artifact");
                yield service == null || artifact == null ? null : new PluginAdded(service, artifact);
            }
            case REMOVE_PLUGIN -> {
                final String artifact = rs.getString("run_artifact");
                yield run == null || service == null || artifact == null
                        ? null
                        : new PluginRemoved(run, service, artifact);
            }
            case REQUEST_RUN -> {
                if (run == null || runKind == null) {
                    yield null;
                }
                final UpdateKind kind = UpdateKind.valueOf(runKind);
                final String archive = rs.getString("run_archive");
                yield kind == UpdateKind.RESTORE && archive != null
                        ? new RestoreAsked(run, archive)
                        : new RunAsked(run, kind, strings(rs.getArray("run_services")));
            }
            case CANCEL_RUN ->
                run == null || runKind == null ? null : new RunCancelled(run, UpdateKind.valueOf(runKind));
            case DOWNLOAD_BACKUP -> {
                final String archive = rs.getString("archive");
                yield archive == null ? null : new BackupDownloaded(archive, rs.getObject("size_bytes", Long.class));
            }
            default -> throw new IllegalArgumentException(action + " is not a stack action");
        };
    }

    private static @Nullable JournalDetail backupDestination(final JournalAction action, final ResultSet rs)
            throws SQLException {
        final String email = rs.getString("backup_email");
        final String folder = rs.getString("backup_folder");
        final String series = rs.getString("backup_series");
        return switch (action) {
            case CONNECT_BACKUP_ACCOUNT ->
                email == null || folder == null ? null : new BackupAccountConnected(email, folder);
            case DISCONNECT_BACKUP_ACCOUNT -> email == null ? null : new BackupAccountDisconnected(email);
            case CHOOSE_BACKUP_ACCOUNT -> series == null ? null : new BackupAccountChosen(series, email);
            case DOWNLOAD_RECOVERY_FILE ->
                series == null || email == null ? null : new RecoveryFileDownloaded(series, email);
            default -> throw new IllegalArgumentException(action + " is not a backup destination action");
        };
    }

    private static @Nullable Instant instant(final ResultSet rs, final String column) throws SQLException {
        final OffsetDateTime at = rs.getObject(column, OffsetDateTime.class);
        return at == null ? null : at.toInstant();
    }

    private static List<String> strings(final @Nullable Array array) throws SQLException {
        return array == null ? List.of() : List.of((String[]) array.getArray());
    }
}
