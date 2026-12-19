package eu.nordtal.season.database.access;

import eu.nordtal.season.common.id.DiscordId;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Compact identity for rendering a person by Discord id or Minecraft UUID without loading the full roster. */
public record PersonIdentity(
        DiscordId discordId,
        @Nullable String discordUsername,
        @Nullable String discordDisplayName,
        @Nullable String discordAvatarUrl,
        @Nullable UUID minecraftUuid,
        @Nullable String mcName) {}
