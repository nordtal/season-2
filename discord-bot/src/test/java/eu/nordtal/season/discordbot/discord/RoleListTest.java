package eu.nordtal.season.discordbot.discord;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import eu.nordtal.season.database.guild.GuildRole;
import eu.nordtal.season.database.guild.GuildRoles;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.SelfMember;
import net.dv8tion.jda.api.events.role.RoleCreateEvent;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class RoleListTest {

    private static final String GUILD = "100000000000000001";

    private final List<List<GuildRole>> published = new ArrayList<>();

    private final GuildRoles store = new GuildRoles() {
        @Override
        public void publish(final String guildId, final List<GuildRole> roles) {
            assertEquals(GUILD, guildId);
            published.add(roles);
        }

        @Override
        public Optional<Catalogue> catalogue(final String guildId) {
            throw new UnsupportedOperationException("the bot never reads the list back");
        }
    };

    @Test
    void theWholeListIsPublishedInTheGuildsOrderExcludingEveryone() {
        final Guild guild = guild(GUILD);
        roles(
                guild,
                List.of(
                        role(guild, "1", "Admin", 0xE74C3C, false),
                        role(guild, "2", "Access", 0x2ECC71, false),
                        role(guild, "3", "@everyone", 0, true),
                        role(guild, "4", "Integration", 0, false),
                        role(guild, "5", "Above the bot", 0, false)));

        list(guild).publish();

        assertEquals(
                List.of(List.of(
                        new GuildRole("1", "Admin", 0xE74C3C, true),
                        new GuildRole("2", "Access", 0x2ECC71, true),
                        new GuildRole("4", "Integration", 0, false),
                        new GuildRole("5", "Above the bot", 0, false))),
                published);
    }

    @Test
    void aRoleOfTheGuildChangingPublishesAgainAndAnotherGuildDoesNot() {
        final Guild guild = guild(GUILD);
        final Guild other = guild("100000000000000002");
        roles(guild, List.of());
        final RoleList list = list(guild);
        final JDA jda = jda(guild);

        list.onGenericRole(new RoleCreateEvent(jda, 0, role(other, "4", "Elsewhere", 0, false)));
        assertEquals(List.of(), published);

        list.onGenericRole(new RoleCreateEvent(jda, 0, role(guild, "5", "Donor", 0xF1C40F, false)));
        assertEquals(1, published.size());
    }

    @Test
    void aGuildTheBotCannotSeeOrAFailedWriteLeavesTheLastListAndThrowsNothing() {
        final RoleList unseen = new RoleList(jda(null), GUILD, store, Runnable::run);
        unseen.publish();
        assertEquals(List.of(), published);

        final Guild guild = guild(GUILD);
        roles(guild, List.of());
        final GuildRoles failing = new GuildRoles() {
            @Override
            public void publish(final String guildId, final List<GuildRole> roles) {
                throw new IllegalStateException("the database is down");
            }

            @Override
            public Optional<Catalogue> catalogue(final String guildId) {
                return Optional.empty();
            }
        };
        assertDoesNotThrow(() -> new RoleList(jda(guild), GUILD, failing, Runnable::run).publish());
    }

    private RoleList list(final Guild guild) {
        return new RoleList(jda(guild), GUILD, store, Runnable::run);
    }

    private final IdentityHashMap<Guild, List<Role>> rolesOf = new IdentityHashMap<>();

    private void roles(final Guild guild, final List<Role> roles) {
        rolesOf.put(guild, roles);
    }

    private Guild guild(final String id) {
        return (Guild) Proxy.newProxyInstance(
                Guild.class.getClassLoader(),
                new Class<?>[] {Guild.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getId" -> id;
                    case "getRoles" -> rolesOf.get((Guild) proxy);
                    case "getSelfMember" -> bot();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static Role role(
            final Guild guild, final String id, final String name, final int color, final boolean publicRole) {
        return (Role) Proxy.newProxyInstance(
                Role.class.getClassLoader(),
                new Class<?>[] {Role.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getId" -> id;
                    case "getName" -> name;
                    case "getColorRaw" -> color;
                    case "isPublicRole" -> publicRole;
                    case "isManaged" -> name.equals("Integration");
                    case "getGuild" -> guild;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static SelfMember bot() {
        return (SelfMember) Proxy.newProxyInstance(
                SelfMember.class.getClassLoader(),
                new Class<?>[] {SelfMember.class},
                (_, method, args) -> switch (method.getName()) {
                    case "hasPermission" -> true;
                    case "canInteract" -> !((Role) args[0]).getName().equals("Above the bot");
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static JDA jda(final @Nullable Guild guild) {
        return (JDA) Proxy.newProxyInstance(
                JDA.class.getClassLoader(),
                new Class<?>[] {JDA.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getGuildById" -> guild;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
