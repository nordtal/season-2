package eu.nordtal.season.database;

import static eu.nordtal.season.database.AdminTexts.TEXTS;
import static eu.nordtal.season.database.JournalRows.row;

import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.alert.AlertChannel;
import eu.nordtal.season.database.alert.AlertType;
import eu.nordtal.season.database.alert.DiscordRole;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.payment.PaymentMatch;
import eu.nordtal.season.database.payment.PaymentRequestStatus;
import eu.nordtal.season.database.payment.TabRefusal;
import eu.nordtal.season.database.update.ByteSize;
import eu.nordtal.season.database.update.RunStep;
import eu.nordtal.season.database.update.UpdateKind;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.value.Mention;
import eu.nordtal.season.messages.value.Money;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.jdbi.v3.core.Handle;
import org.jspecify.annotations.Nullable;

/** The values of one journal entry, one record per line. It is rendered when shown and never stored. */
public sealed interface JournalDetail {

    /** Returns the line this detail reads as. */
    MessageRef line();

    /** Writes the rows of this detail for {@code entry} in the transaction of the caller. */
    void insert(Handle handle, UUID entry);

    default @Nullable String service() {
        return null;
    }

    default @Nullable Long run() {
        return null;
    }

    default @Nullable UUID payment() {
        return null;
    }

    /** Returns the member the entry is about, for an alert whose detail names one. */
    default @Nullable DiscordId member() {
        return null;
    }

    /** Returns the lines an alert shows below its title. */
    default List<MessageRef> lines() {
        return List.of(line());
    }

    /** Returns the line of an entry, which is its action's when it has no detail. */
    static MessageRef line(final JournalAction action, final @Nullable JournalDetail detail) {
        if (detail != null) {
            return detail.line();
        }
        return switch (action) {
            case ADMIN_ROOT -> TEXTS.journal().adminRoot();
            case GRANT_ADMIN -> TEXTS.journal().grantAdmin();
            case ENFORCE_PACK -> TEXTS.journal().enforcePack();
            case EXEMPT_PACK -> TEXTS.journal().exemptPack();
            case LINK -> TEXTS.journal().link();
            case ADD_AUTHENTICATOR -> TEXTS.journal().addAuthenticator();
            case WEB_PUSH_SUBSCRIBE -> TEXTS.journal().webPushSubscribe();
            case WEB_PUSH_UNSUBSCRIBE -> TEXTS.journal().webPushUnsubscribe();
            case START_GAME -> TEXTS.journal().startGame();
            case LINK_CODES_EXHAUSTED -> TEXTS.journal().linkCodesExhausted();
            default -> TEXTS.journal().action(action);
        };
    }

    record AccessGranted(int days, Instant until) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().grantAccess(days, until);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_grant", entry, "days", days, "until", until);
        }
    }

    record AccessRevoked(int grants) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().revokeAccess(grants);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_revoke", entry, "grants", grants);
        }
    }

    record PlaytimeSet(Duration playtime) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().setPlaytime(playtime);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_playtime", entry, "seconds", playtime.toSeconds());
        }
    }

    record AuraSet(int aura) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().setAura(aura);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_aura", entry, "aura", aura);
        }
    }

    record SpinsSet(int spins) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().setSpins(spins);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_spins", entry, "spins", spins);
        }
    }

    record StackRemoved(String item, int amount) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().removeStack(item, amount);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_removed_stack", entry, "item", item, "amount", amount);
        }
    }

    /** An admin started the SMP's track over, the reason null when none was given. */
    record TrackReset(@Nullable String reason) implements JournalDetail {
        public TrackReset {
            reason = reason == null || reason.isBlank() ? null : reason.trim();
        }

        @Override
        public MessageRef line() {
            return reason == null
                    ? TEXTS.journal().resetTrack()
                    : TEXTS.journal().resetTrackBecause(reason);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            if (reason != null) {
                row(handle, "journal_track_reset", entry, "reason", reason);
            }
        }
    }

    record Unlinked(boolean selfService) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().unlink(selfService);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_unlink", entry, "self_service", selfService);
        }
    }

    /** A booking. Only the days and the donation are its own. */
    record Settled(
            UUID payment,
            String reference,
            PaymentMatch matched,
            int days,
            int ordered,
            @Nullable Money received,
            Money donation)
            implements JournalDetail {
        @Override
        public MessageRef line() {
            return received == null
                    ? TEXTS.journal().settleByHand(reference, days, ordered, donation)
                    : TEXTS.journal().settle(reference, matched, days, ordered, received, donation);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_booking", entry, "days", days, "donation_cents", donation.minor());
        }
    }

    /** The values of a change of the launch date, maintenance or the game mode, in {@link SeasonDetail}. */
    sealed interface Season extends JournalDetail
            permits SeasonDetail.LaunchDateSet,
                    SeasonDetail.LaunchedNow,
                    SeasonDetail.SeasonClosed,
                    SeasonDetail.MaintenanceSet,
                    SeasonDetail.ModeSwitched {}

    record KeyRegistered(String label) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().registerKey(label);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_key", entry, "label", label);
        }
    }

    record KeyHeld(String label, boolean unlocked, Duration hold) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().heldKeyFor(label, unlocked, hold);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_key", entry, "label", label, "unlocked", unlocked, "hold_seconds", hold.toSeconds());
        }
    }

    record KeyRenamed(String label) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().renameKey(label);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_key", entry, "label", label);
        }
    }

    record KeyRemoved(String label, int left) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().removeKey(label, left);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_key", entry, "label", label, "keys_left", left);
        }
    }

    record AuthenticatorUsed(Duration hold) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().usedAuthenticator(hold);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_factor", entry, "hold_seconds", hold.toSeconds());
        }
    }

    record AuthenticatorRemoved(int keys) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().removeAuthenticator(keys);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_factor", entry, "keys", keys);
        }
    }

    record FactorsForgotten(int keys, boolean authenticator, int sessions) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().forgetEveryFactor(keys, authenticator, sessions);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_factor", entry, "keys", keys, "authenticator", authenticator, "sessions", sessions);
        }
    }

    record PushTested(AlertType alert) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().webPushTest(alert);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_push", entry, "alert", alert.name());
        }
    }

    record AlertPreferenceSet(AlertType alert, AlertChannel channel, boolean enabled) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().setAlertPreference(alert, channel, enabled);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_push", entry, "alert", alert.name(), "channel", channel.name(), "enabled", enabled);
        }
    }

    record ConsoleTyped(String service, String command) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().console(service, command);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_console", entry, "command", command);
        }
    }

    record SettingsSaved(String service, String group) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().saveSettings(service, group);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_setting", entry, "setting_group", group);
        }
    }

    record MessagesSaved(String bundle) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().saveMessages(bundle);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_bundle", entry, "bundle", bundle);
        }
    }

    record PluginAdded(String service, String artifact) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().addPlugin(service, artifact);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_plugin", entry, "artifact", artifact);
        }
    }

    /** A plugin removal. */
    record PluginRemoved(Long run, String service, String artifact) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().removePlugin(run, service, artifact);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {}
    }

    /** A run asked for. */
    record RunAsked(Long run, UpdateKind kind, List<String> services) implements JournalDetail {
        public RunAsked {
            services = List.copyOf(services);
        }

        @Override
        public MessageRef line() {
            return TEXTS.journal().requestRun(run, kind, services, services.size());
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {}
    }

    /** A restore asked for. */
    record RestoreAsked(Long run, String archive) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().requestRestore(run, archive);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {}
    }

    /** A countdown cancelled. */
    record RunCancelled(Long run, UpdateKind kind) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().cancelRun(run, kind);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {}
    }

    record BackupDownloaded(String archive, @Nullable Long bytes) implements JournalDetail {
        @Override
        public MessageRef line() {
            return bytes == null
                    ? TEXTS.journal().downloadBackupUnsized(archive)
                    : TEXTS.journal().downloadBackup(archive, ByteSize.of(bytes).message());
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_backup", entry, "archive", archive, "size_bytes", bytes);
        }
    }

    record BackupAccountConnected(String email, String folderName) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().connectBackupAccount(email, folderName);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_backup_destination", entry, "email", email, "folder_name", folderName);
        }
    }

    record BackupAccountDisconnected(String email) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().disconnectBackupAccount(email);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_backup_destination", entry, "email", email);
        }
    }

    record BackupAccountChosen(String series, @Nullable String email) implements JournalDetail {
        @Override
        public MessageRef line() {
            final var known = AdminTexts.Journal.BackupSeries.from(series);
            if (known != null) {
                return email == null
                        ? TEXTS.journal().clearBackupAccount(known)
                        : TEXTS.journal().chooseBackupAccount(known, email);
            }
            return email == null
                    ? new MessageRef("journal.clear-backup-account", Map.of("series", series))
                    : new MessageRef("journal.choose-backup-account", Map.of("series", series, "email", email));
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_backup_destination", entry, "series", series, "email", email);
        }
    }

    record RecoveryFileDownloaded(String series, String email) implements JournalDetail {
        @Override
        public MessageRef line() {
            final var known = AdminTexts.Journal.BackupSeries.from(series);
            return known != null
                    ? TEXTS.journal().downloadRecoveryFile(known, email)
                    : new MessageRef("journal.download-recovery-file", Map.of("series", series, "email", email));
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_backup_destination", entry, "series", series, "email", email);
        }
    }

    record Announced(List<String> languages) implements JournalDetail {
        public Announced {
            languages = List.copyOf(languages);
        }

        @Override
        public MessageRef line() {
            return TEXTS.journal().announce(languages);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            for (int position = 0; position < languages.size(); position++) {
                row(handle, "journal_language", entry, "position", position, "language", languages.get(position));
            }
        }
    }

    record ObjectiveCompleted(String objective) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().completeObjective(objective);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_objective", entry, "objective", objective);
        }
    }

    record MilestoneUnlocked(String milestone) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.journal().unlockMilestone(milestone);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_milestone", entry, "milestone", milestone);
        }
    }

    record AdminRevoked(List<String> below) implements JournalDetail {
        public AdminRevoked {
            below = List.copyOf(below);
        }

        @Override
        public MessageRef line() {
            return TEXTS.journal().revokeAdmin(below, below.size());
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            for (int position = 0; position < below.size(); position++) {
                row(handle, "journal_admin_below", entry, "position", position, "discord_id", below.get(position));
            }
        }
    }

    /** A failed run. Its kind and the steps that failed or warned are read from the run. */
    record RunFailed(Long run, UpdateKind kind, List<FailedStep> steps) implements JournalDetail {
        public RunFailed {
            steps = List.copyOf(steps);
        }

        @Override
        public MessageRef line() {
            return TEXTS.alert().run(run);
        }

        @Override
        public List<MessageRef> lines() {
            return Stream.concat(Stream.of(line()), steps.stream().map(FailedStep::line))
                    .toList();
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {}
    }

    /** A step of a failed run that failed or warned, with the reason it ended with. */
    record FailedStep(
            RunStep.Kind kind, @Nullable String service, RunStep.Outcome outcome, RunStep.@Nullable Reason reason) {
        public MessageRef line() {
            final MessageRef why =
                    reason == null ? TEXTS.run().outcome(outcome) : TEXTS.run().reason(reason);
            return service == null
                    ? TEXTS.alert().step(TEXTS.run().stepKind(kind), why)
                    : TEXTS.alert().stepOn(TEXTS.run().stepKind(kind), service, why);
        }

        /** Returns the steps of each of {@code runs} that failed or warned, by run, in the order of the steps. */
        public static Map<Long, List<FailedStep>> of(final Handle handle, final List<Long> runs) {
            final Map<Long, List<FailedStep>> steps = new HashMap<>();
            handle.createQuery("""
                            SELECT run, step, service, outcome, reason FROM run_step
                            WHERE run = ANY(:runs) AND outcome IN ('FAILED', 'WARNING') ORDER BY run, seq""")
                    .bindArray("runs", Long.class, runs)
                    .map((step, context) -> steps.computeIfAbsent(step.getLong("run"), run -> new ArrayList<>())
                            .add(new FailedStep(
                                    RunStep.Kind.valueOf(step.getString("step")),
                                    step.getString("service"),
                                    RunStep.Outcome.valueOf(step.getString("outcome")),
                                    step.getString("reason") == null
                                            ? null
                                            : RunStep.Reason.valueOf(step.getString("reason")))))
                    .list();
            return steps;
        }
    }

    /**
     * A bunq payment that was not booked. The reference is its own only when no request has it.
     *
     * @param status the request's status as it is now, null without a request
     */
    record PaymentFlagged(
            Problem problem,
            long bankPayment,
            Money amount,
            String reference,
            @Nullable UUID payment,
            @Nullable PaymentRequestStatus status)
            implements JournalDetail {

        /** Why a payment was not booked. */
        public enum Problem {
            UNKNOWN_REFERENCE,
            NOT_OPEN,
            CLAIMED,
            BELOW_TIER
        }

        @Override
        public MessageRef line() {
            final String id = String.valueOf(bankPayment);
            return switch (problem) {
                case UNKNOWN_REFERENCE -> TEXTS.alert().unknownReference(id, amount, reference);
                case NOT_OPEN ->
                    TEXTS.alert()
                            .notOpen(
                                    id,
                                    amount,
                                    reference,
                                    Objects.requireNonNullElse(status, PaymentRequestStatus.OPEN));
                case CLAIMED -> TEXTS.alert().claimed(id, amount, reference);
                case BELOW_TIER -> TEXTS.alert().noTier(id, amount, reference);
            };
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(
                    handle,
                    "journal_bank_payment",
                    entry,
                    "bank_payment",
                    bankPayment,
                    "problem",
                    problem.name(),
                    "cents",
                    amount.minor(),
                    "reference",
                    payment == null ? reference : null);
        }
    }

    /** bunq refused the payment link of a request, whose reference and refusal it shows. */
    record LinkRefused(UUID payment, String reference, TabRefusal refusal) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.alert().refused(reference, refusal);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {}
    }

    /** Something the bot did for a member failed. A direct message that Discord refused has no error. */
    record MemberFailed(DiscordId member, @Nullable String error) implements JournalDetail {
        @Override
        public MessageRef line() {
            return error == null
                    ? TEXTS.alert().to(Mention.of(member))
                    : TEXTS.alert().failedFor(Mention.of(member), error);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            if (error != null) {
                row(handle, "journal_error", entry, "error", error);
            }
        }
    }

    /** A role that Discord did not give to a member or take from one. */
    record RoleNotChanged(DiscordRole role, boolean given, DiscordId member, String error) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.alert().failedFor(Mention.of(member), error);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_role", entry, "role", role.name(), "given", given);
            row(handle, "journal_error", entry, "error", error);
        }
    }

    /** A role the bot finds by its name: several of that name have no error, one not created has one. */
    record RoleNamed(String name, @Nullable String error) implements JournalDetail {
        @Override
        public MessageRef line() {
            return error == null ? TEXTS.alert().noneAdopted() : TEXTS.alert().words(error);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(handle, "journal_role", entry, "name", name);
            if (error != null) {
                row(handle, "journal_error", entry, "error", error);
            }
        }
    }

    /** The channels the lock role could not be closed out of. */
    record ChannelsNotClosed(List<ChannelFailure> channels) implements JournalDetail {
        public ChannelsNotClosed {
            channels = List.copyOf(channels);
        }

        @Override
        public MessageRef line() {
            return TEXTS.alert().lockNotKept();
        }

        @Override
        public List<MessageRef> lines() {
            return channels.stream()
                    .map(failed -> TEXTS.alert().failedIn(failed.channel(), failed.error()))
                    .toList();
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            for (int position = 0; position < channels.size(); position++) {
                final ChannelFailure failed = channels.get(position);
                row(
                        handle,
                        "journal_channel_failure",
                        entry,
                        "position",
                        position,
                        "channel",
                        failed.channel(),
                        "error",
                        failed.error());
            }
        }
    }

    /** The channels of a language's category that the roles of the other languages could not be closed out of. */
    record ChannelsNotDenied(List<ChannelFailure> channels) implements JournalDetail {
        public ChannelsNotDenied {
            channels = List.copyOf(channels);
        }

        @Override
        public MessageRef line() {
            return TEXTS.alert().languageNotKept();
        }

        @Override
        public List<MessageRef> lines() {
            return new ChannelsNotClosed(channels).lines();
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            new ChannelsNotClosed(channels).insert(handle, entry);
        }
    }

    /**
     * A channel that an allow opens to members the bot keeps out of it.
     *
     * @param holder the role or the member whose allow it is, as Discord names them
     */
    record ChannelSeen(String channel, String holder) implements JournalDetail {
        @Override
        public MessageRef line() {
            return TEXTS.alert().seenThrough(holder);
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            new ChannelsNotClosed(List.of(new ChannelFailure(channel, holder))).insert(handle, entry);
        }
    }

    /** A channel and what Discord answered when the bot set its overwrites. */
    record ChannelFailure(String channel, String error) {}
}
