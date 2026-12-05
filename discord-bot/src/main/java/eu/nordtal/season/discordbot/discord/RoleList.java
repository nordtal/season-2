package eu.nordtal.season.discordbot.discord;

import static eu.nordtal.season.discordbot.roles.GuildRoles.assignable;

import eu.nordtal.season.database.guild.GuildRole;
import eu.nordtal.season.database.guild.GuildRoles;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;
import lombok.extern.slf4j.Slf4j;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.events.guild.member.GuildMemberRoleAddEvent;
import net.dv8tion.jda.api.events.guild.member.GuildMemberRoleRemoveEvent;
import net.dv8tion.jda.api.events.role.GenericRoleEvent;
import net.dv8tion.jda.api.events.session.SessionRecreateEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;

/**
 * Writes the guild's roles to {@code guild_roles}, which Steward's pickers read.
 *
 * The list is written at start, on every role change and after a new session. The writes run one at a time.
 */
@Slf4j
public final class RoleList extends ListenerAdapter {

    private final JDA jda;
    private final String guildId;
    private final GuildRoles store;
    private final Executor lane;

    public RoleList(final JDA jda, final String guildId, final GuildRoles store, final Executor lane) {
        this.jda = Objects.requireNonNull(jda, "jda");
        this.guildId = Objects.requireNonNull(guildId, "guildId");
        this.store = Objects.requireNonNull(store, "store");
        this.lane = Objects.requireNonNull(lane, "lane");
    }

    public void publish() {
        lane.execute(this::write);
    }

    @Override
    public void onGenericRole(final GenericRoleEvent event) {
        if (event.getGuild().getId().equals(guildId)) {
            publish();
        }
    }

    @Override
    public void onGuildMemberRoleAdd(final GuildMemberRoleAddEvent event) {
        publishIfSelf(event.getGuild(), event.getMember().getId());
    }

    @Override
    public void onGuildMemberRoleRemove(final GuildMemberRoleRemoveEvent event) {
        publishIfSelf(event.getGuild(), event.getMember().getId());
    }

    private void publishIfSelf(final Guild guild, final String memberId) {
        if (guild.getId().equals(guildId) && guild.getSelfMember().getId().equals(memberId)) {
            publish();
        }
    }

    @Override
    public void onSessionRecreate(final SessionRecreateEvent event) {
        // A new session rebuilds the cache without events for earlier changes.
        publish();
    }

    private void write() {
        final Guild guild = jda.getGuildById(guildId);
        if (guild == null) {
            log.warn("discord server unavailable, roles not published: guild={}", guildId);
            return;
        }
        final List<GuildRole> roles = guild.getRoles().stream()
                .filter(role -> !role.isPublicRole())
                .map(role -> new GuildRole(role.getId(), role.getName(), role.getColorRaw(), assignable(role)))
                .toList();
        try {
            store.publish(guildId, roles);
        } catch (final RuntimeException failed) {
            log.warn("discord roles not published: count={} cause={}", roles.size(), failed.getMessage());
        }
    }
}
