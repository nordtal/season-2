package eu.nordtal.season.database.guild;

import java.util.Objects;

/**
 * One role of the guild, excluding {@code @everyone}.
 *
 * @param color the role's RGB colour integer, or {@code 0} when default
 */
public record GuildRole(String id, String name, int color) {

    public GuildRole {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
    }
}
