package eu.nordtal.season.steward.discord;

import eu.nordtal.season.database.guild.GuildChannel;
import eu.nordtal.season.database.guild.GuildChannels;
import eu.nordtal.season.database.guild.GuildRoles;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.steward.auth.Gate;
import eu.nordtal.season.steward.config.WebSpec;
import eu.nordtal.season.steward.texts.StewardTexts;
import io.javalin.config.JavalinConfig;
import io.javalin.http.Context;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Serves the channels and roles that discord-bot published.
 * A failure answers 200 with {@code available: false}.
 */
public final class DiscordApi {

    private static final StewardTexts.Steward.Said SAID =
            StewardTexts.TEXTS.steward().said();

    private final WebSpec.DiscordSpec config;
    private final GuildChannels channels;
    private final @Nullable GuildRoles roles;

    /** @param channels the list that discord-bot publishes */
    public DiscordApi(final WebSpec.DiscordSpec config, final GuildChannels channels) {
        this(config, channels, null);
    }

    /**
     * @param channels the channel list that discord-bot publishes
     * @param roles the role list that discord-bot publishes
     */
    public DiscordApi(
            final WebSpec.DiscordSpec config, final GuildChannels channels, final @Nullable GuildRoles roles) {
        this.config = config;
        this.channels = channels;
        this.roles = roles;
    }

    public void channels(final Context ctx) {
        ctx.json(guild());
    }

    public void roles(final Context ctx) {
        ctx.json(guildRoles());
    }

    Guild guild() {
        final String guildId = config.guildId();
        if (guildId.isBlank()) {
            return new Guild(false, SAID.noGuildId(), List.of());
        }
        final Optional<List<GuildChannel>> published = channels.channels(guildId);
        return published
                .map(list -> new Guild(
                        true,
                        null,
                        list.stream()
                                .map(channel -> new Pick(channel.id(), channel.name(), channel.type()))
                                .toList()))
                .orElseGet(() -> new Guild(false, SAID.channelsNotPublished(), List.of()));
    }

    RoleList guildRoles() {
        final String guildId = config.guildId();
        if (guildId.isBlank()) {
            return new RoleList(false, SAID.noGuildId(), guildId, null, List.of());
        }
        if (roles == null) {
            return new RoleList(false, SAID.rolesNotPublished(), guildId, null, List.of());
        }
        return roles.catalogue(guildId)
                .map(list -> new RoleList(
                        true,
                        null,
                        guildId,
                        list.published(),
                        list.roles().stream()
                                .map(role -> new RolePick(role.id(), role.name(), role.color(), role.assignable()))
                                .toList()))
                .orElseGet(() -> new RoleList(false, SAID.rolesNotPublished(), guildId, null, List.of()));
    }

    /**
     * The channels of the guild.
     *
     * @param reason the reason for a missing list, absent while there is a list
     */
    public record Guild(boolean available, @Nullable MessageRef reason, List<Pick> entries) {}

    /**
     * One channel of the picker, in guild order.
     *
     * @param type the Discord channel type
     */
    public record Pick(String id, String name, int type) {}

    /**
     * The roles of the guild.
     *
     * @param reason the reason for a missing list, absent while there is a list
     */
    public record RoleList(
            boolean available,
            @Nullable MessageRef reason,
            String guildId,
            @Nullable Instant published,
            List<RolePick> entries) {}

    /**
     * One role of the picker, in guild order.
     *
     * @param color the role's RGB colour integer, or {@code 0} when default
     */
    public record RolePick(String id, String name, int color, boolean assignable) {}

    public void register(final JavalinConfig cfg) {
        // With Discord unreachable the routes answer available: false and a typed id, not a failure.
        cfg.routes.get("/api/discord/channels", this::channels, Gate.KEY_HELD);
        cfg.routes.get("/api/discord/roles", this::roles, Gate.KEY_HELD);
    }
}
