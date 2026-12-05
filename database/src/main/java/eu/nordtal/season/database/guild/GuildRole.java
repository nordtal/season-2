package eu.nordtal.season.database.guild;

import java.util.Objects;

/**
 * One role of the guild, excluding {@code @everyone}.
 *
 * @param color the role's RGB colour integer, or {@code 0} when default
 * @param assignable whether the bot could assign this role when it published the list
 */
public record GuildRole(String id, String name, int color, boolean assignable) {

    public GuildRole {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
    }
}
