package eu.nordtal.season.database;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.Test;

/** Holds that retired tables, groups and overrides leave while kept rows and custom invite values stay. */
class PostReleaseContractionsUpgradeIntegrationTest {

    @Test
    void retiredTablesAndSettingsLeaveWhileKeptRowsStayAndDiscordInviteCopiesWhenAbsent() {
        final TestDatabase upgraded = TestDatabase.empty();
        upgraded.migrate(DatabaseRole.placeholders(DatabaseRole.PREFIX), "179");
        final Jdbi jdbi = Jdbi.create(upgraded.dataSource());
        jdbi.useHandle(this::seedGroupsAndOverrides);

        upgraded.migrate(DatabaseRole.placeholders(DatabaseRole.PREFIX), "180");

        assertEquals(
                List.of(),
                jdbi.withHandle(
                        handle -> handle.createQuery("""
                        SELECT table_name FROM information_schema.tables
                        WHERE table_schema = 'public'
                          AND table_name IN ('shared_part', 'bot_announce', 'bot_announce_line')
                        ORDER BY 1""").mapTo(String.class).list()),
                "retired tables are dropped");
        assertEquals(
                List.of("network/colours", "network/sounds", "proxy/gate", "proxy/pack", "steward/web"),
                jdbi.withHandle(
                        handle -> handle.createQuery("SELECT service || '/' || name FROM setting_group ORDER BY 1")
                                .mapTo(String.class)
                                .list()),
                "only retired per-service colour and sound groups leave");
        assertEquals(
                List.of("steward/web/public-url"),
                jdbi.withHandle(handle -> handle.createQuery(
                                "SELECT service || '/' || name || '/' || path FROM setting_group_env ORDER BY 1")
                        .mapTo(String.class)
                        .list()),
                "retired environment lock rows leave while active ones stay");
        final List<String> kept = List.of(
                "network/season/discord-invite",
                "proxy/pack/enabled",
                "steward/steward/live-flag",
                "steward/web/public-url");
        assertEquals(
                kept,
                jdbi.withHandle(handle -> handle.createQuery(
                                "SELECT service || '/' || name || '/' || path FROM setting_override ORDER BY 1")
                        .mapTo(String.class)
                        .list()),
                "retired overrides leave and proxy/gate#discord-invite-url copies to network/season#discord-invite");
        assertEquals(
                "\"https://discord.gg/custom\"",
                jdbi.withHandle(handle -> handle.createQuery(
                                "SELECT setting_override_value('network', 'season', 'discord-invite')::text")
                        .mapTo(String.class)
                        .one()));
    }

    @Test
    void anExistingNetworkDiscordInviteIsNotOverwrittenWhenProxyGateInviteLeaves() {
        final TestDatabase upgraded = TestDatabase.empty();
        upgraded.migrate(DatabaseRole.placeholders(DatabaseRole.PREFIX), "179");
        final Jdbi jdbi = Jdbi.create(upgraded.dataSource());
        jdbi.useHandle(handle -> {
            insertOverride(handle, "network", "season", "discord-invite", "\"https://discord.gg/existing\"");
            insertOverride(handle, "proxy", "gate", "discord-invite-url", "\"https://discord.gg/old\"");
        });

        upgraded.migrate(DatabaseRole.placeholders(DatabaseRole.PREFIX), "180");

        assertEquals(
                List.of("network/season/discord-invite"),
                jdbi.withHandle(handle -> handle.createQuery(
                                "SELECT service || '/' || name || '/' || path FROM setting_override ORDER BY 1")
                        .mapTo(String.class)
                        .list()));
        assertEquals(
                "\"https://discord.gg/existing\"",
                jdbi.withHandle(handle -> handle.createQuery(
                                "SELECT setting_override_value('network', 'season', 'discord-invite')::text")
                        .mapTo(String.class)
                        .one()));
    }

    private void seedGroupsAndOverrides(final Handle handle) {
        handle.execute("""
                INSERT INTO setting_group (service, name, schema, defaults, environment, live, published) VALUES
                    ('smp', 'colours', '{}', '{}', '{}', true, now()),
                    ('proxy', 'colours', '{}', '{}', '{}', true, now()),
                    ('hunger-games', 'colours', '{}', '{}', '{}', true, now()),
                    ('limbo', 'colours', '{}', '{}', '{}', true, now()),
                    ('smp', 'sounds', '{}', '{}', '{}', true, now()),
                    ('hunger-games', 'sounds', '{}', '{}', '{}', true, now()),
                    ('network', 'colours', '{}', '{}', '{}', true, now()),
                    ('network', 'sounds', '{}', '{}', '{}', true, now()),
                    ('proxy', 'pack', '{}', '{}', '{}', true, now()),
                    ('proxy', 'gate', '{}', '{}', '{}', true, now()),
                    ('steward', 'web', '{}', '{}', '{}', true, now())
                """);
        handle.execute("""
                INSERT INTO setting_group_env (service, name, path, variable, value) VALUES
                    ('steward', 'web', 'port', 'STEWARD_PORT', '8080'),
                    ('steward', 'web', 'public-url', 'STEWARD_PUBLIC_URL', '"https://steward.nordtal.eu"')
                """);
        insertOverride(handle, "proxy", "pack", "url", "\"https://old\"");
        insertOverride(handle, "proxy", "pack", "map-sha1", "\"abc\"");
        insertOverride(handle, "proxy", "pack", "enabled", "true");
        insertOverride(handle, "smp", "colours", "brand", "\"#123456\"");
        insertOverride(handle, "hunger-games", "sounds", "gong", "\"block.note_block.bell\"");
        insertOverride(handle, "steward", "steward", "backup.enabled", "true");
        insertOverride(handle, "steward-agent", "runs", "backup.retention", "7");
        insertOverride(handle, "discord-bot", "access", "guild-id", "\"123\"");
        insertOverride(handle, "discord-bot", "bot", "token", "\"secret\"");
        insertOverride(handle, "proxy", "gate", "server-smp", "\"smp\"");
        insertOverride(handle, "proxy", "gate", "discord-invite-url", "\"https://discord.gg/custom\"");
        insertOverride(handle, "steward-agent", "runs", "volumes-root", "\"/srv\"");
        insertOverride(handle, "steward", "steward", "bunq.token", "\"tok\"");
        insertOverride(handle, "steward", "steward", "live-flag", "true");
        insertOverride(handle, "steward", "web", "port", "8080");
        insertOverride(handle, "steward", "web", "discord.client-secret", "\"sec\"");
        insertOverride(handle, "steward", "web", "public-url", "\"https://steward.nordtal.eu\"");
    }

    private static void insertOverride(
            final Handle handle, final String service, final String name, final String path, final String jsonValue) {
        handle.execute(
                "INSERT INTO setting_override (service, name, path, actor_kind, changed)"
                        + " VALUES (?, ?, ?, 'STEWARD', now())",
                service,
                name,
                path);
        handle.execute(
                "INSERT INTO setting_override_node"
                        + " (service, name, path, node, parent, field, ordinal, kind, string, number, flag)"
                        + " SELECT ?, ?, ?, n.node, n.parent, n.field, n.ordinal, n.kind, n.string, n.number, n.flag"
                        + " FROM setting_override_nodes(?::jsonb) AS n",
                service,
                name,
                path,
                jsonValue);
    }
}
