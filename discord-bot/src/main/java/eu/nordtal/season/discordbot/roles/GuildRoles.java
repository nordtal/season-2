package eu.nordtal.season.discordbot.roles;

import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.JournalDetail;
import eu.nordtal.season.database.JournalDetail.RoleNamed;
import eu.nordtal.season.database.alert.Alert;
import eu.nordtal.season.database.alert.DiscordRole;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.discordbot.AlertOnce;
import eu.nordtal.season.settings.DiscordSettingRules;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Role;
import org.jdbi.v3.core.Jdbi;

/**
 * Resolves configured role IDs and finds or creates roles configured by name.
 * Named roles retain their adopted IDs across renames and restarts.
 */
@Slf4j
public final class GuildRoles {

    public static final String ACCESS = "access";

    public static final String DONOR = "donor";

    public static final String ADMIN = "admin";

    /** The role of a member who has not chosen a country. */
    public static final String LOCK = "lock";

    /** A role the bot uses, keyed independently from its Discord name or ID. */
    public record Wanted(String key, String value, boolean byId) {

        /** A managed language or region role always uses a name. */
        public Wanted(final String key, final String name) {
            this(key, name, false);
        }

        /** An access, donor, admin or lock setting can hold a selected ID or a legacy name. */
        public static Wanted configured(final String key, final String value) {
            final String trimmed = value.strip();
            return new Wanted(key, trimmed, DiscordSettingRules.isRoleId(trimmed));
        }
    }

    /** The roles of the guild. The bot uses JDA's guild and a test uses a map. */
    interface RoleList {

        boolean has(String roleId);

        boolean assignable(String roleId);

        /** Returns the ids of the roles with exactly this name that a member can be given, in the guild's order. */
        List<String> named(String name);

        /** Creates a role without permissions and returns its id. */
        String create(String name);
    }

    private final DiscordRoleDao dao;
    private final AlertOnce alerts;
    private final Map<String, String> adopted;
    private volatile Map<String, String> active;

    GuildRoles(final DiscordRoleDao dao, final Consumer<Alert> alerts) {
        this.dao = dao;
        this.alerts = new AlertOnce(alerts);
        adopted = new HashMap<>(dao.all());
        active = Map.copyOf(adopted);
    }

    public static GuildRoles stored(final Jdbi jdbi, final Consumer<Alert> alerts) {
        return new GuildRoles(jdbi.onDemand(DiscordRoleDao.class), alerts);
    }

    public static String language(final String tag) {
        return "language/" + tag;
    }

    /** Returns the stable key of a country role. */
    public static String country(final String key) {
        return "country/" + key;
    }

    /**
     * Finds, adopts or creates every wanted role that the guild does not have.
     *
     * It waits for Discord, so it must not run on a gateway thread.
     */
    public void resolve(final Guild guild, final Collection<Wanted> wanted) {
        resolve(new JdaRoles(guild), wanted);
    }

    synchronized void resolve(final RoleList guild, final Collection<Wanted> wanted) {
        final List<Wanted> byId = wanted.stream().filter(Wanted::byId).toList();
        final Map<String, String> resolved = new HashMap<>(adopted);
        byId.forEach(role -> resolved.remove(role.key()));
        final Set<String> reserved = new HashSet<>();
        final Set<String> duplicates = new HashSet<>();
        for (final Wanted role : byId) {
            if (!reserved.add(role.value())) {
                duplicates.add(role.value());
            }
        }
        final Set<String> namedIds = new HashSet<>(resolved.values());
        for (final Wanted role : byId) {
            resolveId(guild, role, duplicates, namedIds, resolved);
        }
        for (final Wanted role : wanted) {
            if (!role.byId()) {
                resolveName(guild, role, reserved, resolved);
            }
        }
        active = Map.copyOf(resolved);
    }

    private void resolveId(
            final RoleList guild,
            final Wanted wanted,
            final Set<String> duplicates,
            final Set<String> namedIds,
            final Map<String, String> resolved) {
        final String id = wanted.value();
        if (duplicates.contains(id) || namedIds.contains(id)) {
            unavailable(wanted, "Another configured role uses this ID");
        } else if (!guild.has(id)) {
            unavailable(wanted, "The configured role ID is missing from the server");
        } else if (!guild.assignable(id)) {
            unavailable(wanted, "The bot cannot assign the configured role");
        } else {
            resolved.put(wanted.key(), id);
            alerts.clear(wanted.key());
        }
    }

    private void resolveName(
            final RoleList guild, final Wanted wanted, final Set<String> reserved, final Map<String, String> resolved) {
        final String current = resolved.get(wanted.key());
        if (current != null && guild.has(current)) {
            alerts.clear(wanted.key());
            return;
        }
        // A role that another key stores or explicitly selects belongs to that key.
        final Set<String> taken = new HashSet<>(resolved.values());
        taken.addAll(reserved);
        final List<String> named = guild.named(wanted.value()).stream()
                .filter(id -> !taken.contains(id))
                .toList();
        if (named.size() > 1) {
            alertOnce(
                    wanted.key(),
                    new Alert(JournalAction.ROLE_AMBIGUOUS, Alert.Level.WARN, new RoleNamed(wanted.value(), null)));
            return;
        }
        if (named.size() == 1) {
            store(wanted.key(), named.getFirst(), resolved);
            log.info(
                    "existing role adopted: role=\"{}\" role_id={} key={}",
                    wanted.value(),
                    named.getFirst(),
                    wanted.key());
            return;
        }
        final String created;
        try {
            created = guild.create(wanted.value());
        } catch (final RuntimeException failure) {
            unavailable(wanted, String.valueOf(failure.getMessage()));
            return;
        }
        store(wanted.key(), created, resolved);
        log.info("role created: role=\"{}\" role_id={} key={}", wanted.value(), created, wanted.key());
    }

    private void unavailable(final Wanted wanted, final String reason) {
        alertOnce(
                wanted.key(),
                new Alert(JournalAction.ROLE_NOT_CREATED, Alert.Level.WARN, new RoleNamed(wanted.value(), reason)));
    }

    private void store(final String key, final String roleId, final Map<String, String> resolved) {
        dao.store(key, roleId);
        adopted.put(key, roleId);
        resolved.put(key, roleId);
        alerts.clear(key);
    }

    /** Whether the bot can give this role to a member. */
    public static boolean assignable(final Role role) {
        final var bot = role.getGuild().getSelfMember();
        return !role.isManaged()
                && !role.isPublicRole()
                && bot.hasPermission(Permission.MANAGE_ROLES)
                && bot.canInteract(role);
    }

    /** Returns the role stored for {@code key} if the guild has it. It reads only the cache. */
    public Optional<Role> role(final Guild guild, final String key) {
        final String id = active.get(key);
        return id == null ? Optional.empty() : Optional.ofNullable(guild.getRoleById(id));
    }

    /** Returns the last resolved role id of {@code key}. */
    public Optional<String> id(final String key) {
        return Optional.ofNullable(active.get(key));
    }

    public boolean isStored(final String roleId) {
        return active.containsValue(roleId);
    }

    /** Returns the alert for a role that Discord did not give to a member or take from a member. */
    public static Alert notChanged(
            final DiscordRole role, final boolean given, final DiscordId member, final Throwable failure) {
        return new Alert(
                JournalAction.ROLE_NOT_CHANGED,
                Alert.Level.WARN,
                new JournalDetail.RoleNotChanged(role, given, member, String.valueOf(failure.getMessage())));
    }

    private void alertOnce(final String key, final Alert alert) {
        if (!alerts.raise(key, alert)) {
            log.debug("role still missing: key={}", key);
        }
    }

    private record JdaRoles(Guild guild) implements RoleList {

        @Override
        public boolean has(final String roleId) {
            return guild.getRoleById(roleId) != null;
        }

        @Override
        public boolean assignable(final String roleId) {
            final Role role = guild.getRoleById(roleId);
            return role != null && GuildRoles.assignable(role);
        }

        @Override
        public List<String> named(final String name) {
            return guild.getRolesByName(name, false).stream()
                    .filter(role -> !role.isManaged() && !role.isPublicRole())
                    .map(Role::getId)
                    .toList();
        }

        @Override
        public String create(final String name) {
            return guild.createRole()
                    .setName(name)
                    .setPermissions(0L)
                    .setMentionable(false)
                    .complete()
                    .getId();
        }
    }
}
