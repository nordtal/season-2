package eu.nordtal.season.database.alert;

import static eu.nordtal.season.database.AdminTexts.TEXTS;

import eu.nordtal.season.database.JournalDetail;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.update.RunStage;
import eu.nordtal.season.messages.MessageRef;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * One thing an admin should hear of: a journal entry with a level.
 * Its title and lines are rendered from what it measured and from its detail, never stored.
 *
 * @param action the alert's action, which decides its {@link AlertType}
 * @param measured what it measured, one fact each, empty for an event and for a clear
 * @param detail the values of an event, null for a measured alert
 */
public record Alert(
        JournalAction action,
        Level level,
        List<Measure> measured,
        @Nullable JournalDetail detail) {

    /** The subject of the measure for every backup at once. */
    public static final String BACKUPS = "backups";

    /** The subject of the measure for the database dumps. */
    public static final String DUMP = "database dump";

    /** The subject of the measure for the copies off this host. */
    public static final String OFFSITE = "offsite copy";

    /** How bad an alert is. {@link #OK} clears an earlier alert of the same type. */
    public enum Level {
        OK,
        WARN,
        DOWN;

        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** The structured Steward destination of an alert, shared by deep links and sidebar cues. */
    public record Target(Kind kind, @Nullable String id) {

        public enum Kind {
            SERVICE,
            SYSTEM,
            BACKUPS,
            UPDATES,
            NETWORK,
            PAYMENTS,
            USERS,
            OVERVIEW;

            public String key() {
                return name().toLowerCase(Locale.ROOT);
            }
        }
    }

    public Alert {
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(level, "level");
        if (AlertType.of(action) == null) {
            throw new IllegalArgumentException(action + " is no alert");
        }
        measured = List.copyOf(measured);
    }

    /** Creates an alert of what was measured. */
    public Alert(final JournalAction action, final Level level, final List<Measure> measured) {
        this(action, level, measured, null);
    }

    /** Creates an event at {@code level}. */
    public Alert(final JournalAction action, final Level level, final JournalDetail detail) {
        this(action, level, List.of(), detail);
    }

    public AlertType type() {
        return Objects.requireNonNull(AlertType.of(action));
    }

    /** Returns what it is about: the subjects it measured, else what the action names. */
    public String subject() {
        final List<String> subjects = subjects();
        if (!subjects.isEmpty()) {
            return String.join(", ", subjects);
        }
        if (detail instanceof JournalDetail.RunFailed failed) {
            return failed.kind().name().toLowerCase(Locale.ROOT);
        }
        return action == JournalAction.SERVICE_DOWN ? "services" : action.name().toLowerCase(Locale.ROOT);
    }

    /** Returns one line without numbers, for the lock screen and the admin channel. */
    public MessageRef title() {
        if (level == Level.OK) {
            return TEXTS.alert().clear(type());
        }
        final List<String> subjects = subjects();
        if (measured.stream().allMatch(measure -> measure.gauge() == Measure.Gauge.OLDER_IMAGE)
                && !measured.isEmpty()) {
            return TEXTS.alert().olderImage(subjects.size());
        }
        if (subjects.size() > 1) {
            return TEXTS.alert().several();
        }
        if (!measured.isEmpty()) {
            return title(measured.getFirst());
        }
        return switch (action) {
            case SERVICE_DOWN -> TEXTS.alert().noServices();
            case RUN_FAILED ->
                TEXTS.run().title(((JournalDetail.RunFailed) Objects.requireNonNull(detail)).kind(), RunStage.FAILED);
            case PAYMENT_NEEDS_LOOK -> TEXTS.alert().payment();
            case LINK_REFUSED -> TEXTS.alert().linkRefused();
            case LINK_FAILED -> TEXTS.alert().linkFailed();
            case PURCHASE_FAILED -> TEXTS.alert().purchaseFailed();
            case DM_NOT_DELIVERED -> TEXTS.alert().dm();
            case ROLE_NOT_CHANGED -> {
                final JournalDetail.RoleNotChanged role = (JournalDetail.RoleNotChanged) Objects.requireNonNull(detail);
                yield TEXTS.alert().roleNotChanged(role.role(), role.given());
            }
            case ROLE_AMBIGUOUS -> TEXTS.alert().roleAmbiguous(named());
            case ROLE_NOT_CREATED -> TEXTS.alert().roleNotCreated(named());
            case LOCK_NOT_KEPT -> TEXTS.alert().lockNotKept();
            case LOCK_WITHOUT_CHANNEL -> TEXTS.alert().lockWithoutChannel();
            case START_CHANNEL_HIDDEN -> TEXTS.alert().startChannelHidden();
            case LANGUAGE_NOT_KEPT -> TEXTS.alert().languageNotKept();
            case CHANNEL_SEEN ->
                TEXTS.alert().channelSeen(((JournalDetail.ChannelSeen) Objects.requireNonNull(detail)).channel());
            default -> throw new IllegalStateException(action + " needs a measure for its title");
        };
    }

    /** Returns the lines below the title: one per measure, older images on one line, then the detail's. */
    public List<MessageRef> lines() {
        final List<MessageRef> lines = new ArrayList<>();
        measured.stream()
                .filter(measure -> measure.gauge() != Measure.Gauge.OLDER_IMAGE)
                .map(Alert::line)
                .forEach(lines::add);
        final List<String> older = measured.stream()
                .filter(measure -> measure.gauge() == Measure.Gauge.OLDER_IMAGE)
                .map(Measure::subject)
                .distinct()
                .toList();
        if (!older.isEmpty()) {
            lines.add(TEXTS.alert().olderOn(older, older.size()));
        }
        if (detail != null) {
            lines.addAll(detail.lines());
        } else if (action == JournalAction.LOCK_WITHOUT_CHANNEL) {
            lines.add(TEXTS.alert().nobodyLocked());
        } else if (action == JournalAction.START_CHANNEL_HIDDEN) {
            lines.add(TEXTS.alert().showStartChannel());
        }
        return List.copyOf(lines);
    }

    /** Returns the Steward page that can act on it. */
    public String path() {
        return switch (action) {
            case SERVICE_DOWN -> {
                final List<String> subjects = subjects();
                if (subjects.isEmpty()) {
                    yield "/updates";
                }
                if (subjects.size() > 1) {
                    yield "/overview";
                }
                final String single = subjects.getFirst();
                yield single.equals("proxy") ? "/network" : "/services/" + single;
            }
            case DISK_FULL, MEMORY_FULL -> "/system";
            case BACKUP_STALE -> "/backups";
            case IMAGE_DRIFT -> "/updates";
            case PACK_DEAD -> "/network";
            case RUN_FAILED -> {
                final JournalDetail.RunFailed failed = (JournalDetail.RunFailed) Objects.requireNonNull(detail);
                yield failed.kind().page(failed.run());
            }
            case PAYMENT_NEEDS_LOOK, LINK_REFUSED, PURCHASE_FAILED -> "/payments";
            case LINK_FAILED, DM_NOT_DELIVERED, ROLE_NOT_CHANGED, ROLE_AMBIGUOUS, ROLE_NOT_CREATED -> "/users";
            case LOCK_NOT_KEPT, LOCK_WITHOUT_CHANNEL, START_CHANNEL_HIDDEN, LANGUAGE_NOT_KEPT, CHANNEL_SEEN ->
                "/services/discord-bot";
            default -> "/";
        };
    }

    /** Returns the structured target for sidebar attribution and deep links. */
    public Target target() {
        return switch (action) {
            case SERVICE_DOWN -> {
                final List<String> subjects = subjects();
                if (subjects.isEmpty()) {
                    yield new Target(Target.Kind.UPDATES, null);
                }
                if (subjects.size() > 1) {
                    yield new Target(Target.Kind.OVERVIEW, null);
                }
                yield new Target(Target.Kind.SERVICE, subjects.getFirst());
            }
            case DISK_FULL -> new Target(Target.Kind.SYSTEM, "disk");
            case MEMORY_FULL -> new Target(Target.Kind.SYSTEM, "memory");
            case BACKUP_STALE -> {
                final List<String> subjects = subjects();
                yield new Target(Target.Kind.BACKUPS, subjects.size() == 1 ? subjects.getFirst() : null);
            }
            case IMAGE_DRIFT -> new Target(Target.Kind.UPDATES, null);
            case PACK_DEAD -> new Target(Target.Kind.NETWORK, "pack");
            case RUN_FAILED -> {
                final JournalDetail.RunFailed failed = (JournalDetail.RunFailed) Objects.requireNonNull(detail);
                final Target.Kind kind = failed.kind().page(failed.run()).startsWith("/backups")
                        ? Target.Kind.BACKUPS
                        : Target.Kind.UPDATES;
                yield new Target(kind, String.valueOf(failed.run()));
            }
            case PAYMENT_NEEDS_LOOK, LINK_REFUSED, PURCHASE_FAILED -> new Target(Target.Kind.PAYMENTS, null);
            case LINK_FAILED, DM_NOT_DELIVERED, ROLE_NOT_CHANGED, ROLE_AMBIGUOUS, ROLE_NOT_CREATED ->
                new Target(Target.Kind.USERS, null);
            case LOCK_NOT_KEPT, LOCK_WITHOUT_CHANNEL, START_CHANNEL_HIDDEN, LANGUAGE_NOT_KEPT, CHANNEL_SEEN ->
                new Target(Target.Kind.SERVICE, "discord-bot");
            default -> new Target(Target.Kind.OVERVIEW, null);
        };
    }

    private List<String> subjects() {
        return measured.stream().map(Measure::subject).distinct().toList();
    }

    private String named() {
        return ((JournalDetail.RoleNamed) Objects.requireNonNull(detail)).name();
    }

    private static MessageRef title(final Measure measure) {
        final String subject = measure.subject();
        return switch (measure.gauge()) {
            case CONTAINER_STATE -> TEXTS.alert().notRunning(subject);
            case HEALTH -> TEXTS.alert().unhealthy(subject);
            case EXIT_CODE -> TEXTS.alert().failedOnce(subject);
            case RESTARTS -> TEXTS.alert().restarting(subject);
            case BACKUP_AGE_HOURS -> backupTitle(subject, measure.value() == null);
            case DISK_PERCENT -> TEXTS.alert().disk();
            case MEMORY_PERCENT -> TEXTS.alert().memory();
            case OLDER_IMAGE -> TEXTS.alert().olderImage(1);
            case REGISTRY -> TEXTS.alert().notCompared();
            case PACK -> TEXTS.alert().deadPack();
        };
    }

    private static MessageRef backupTitle(final String subject, final boolean missing) {
        return switch (subject) {
            case BACKUPS -> TEXTS.alert().noBackup();
            case DUMP -> missing ? TEXTS.alert().noDump() : TEXTS.alert().oldDump();
            case OFFSITE -> missing ? TEXTS.alert().noOffsite() : TEXTS.alert().oldOffsite();
            default -> missing ? TEXTS.alert().noArchive() : TEXTS.alert().oldArchive();
        };
    }

    private static MessageRef line(final Measure measure) {
        final String subject = measure.subject();
        final long value = measure.value() == null ? 0 : Math.round(measure.value());
        final long limit = measure.limit() == null ? 0 : Math.round(measure.limit());
        final String state = String.valueOf(measure.state());
        return switch (measure.gauge()) {
            case CONTAINER_STATE -> TEXTS.alert().dockerState(subject, state);
            case HEALTH -> TEXTS.alert().healthFails(subject);
            case EXIT_CODE -> TEXTS.alert().exitCode(subject, value);
            case RESTARTS -> TEXTS.alert().restartedByDocker(subject, value);
            case BACKUP_AGE_HOURS ->
                measure.value() == null
                        ? TEXTS.alert().missing(subject)
                        : TEXTS.alert().age(subject, value, limit);
            case DISK_PERCENT -> TEXTS.alert().diskUse(value, limit);
            case MEMORY_PERCENT -> TEXTS.alert().memoryUse(value, limit);
            case OLDER_IMAGE -> throw new IllegalArgumentException("older images share one line");
            case REGISTRY -> TEXTS.alert().words(state);
            case PACK -> TEXTS.alert().offeredPack(state);
        };
    }
}
