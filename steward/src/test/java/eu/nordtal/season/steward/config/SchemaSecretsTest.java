package eu.nordtal.season.steward.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.settings.DatabaseSpec;
import eu.nordtal.season.spec.schema.SchemaNode;
import eu.nordtal.season.spec.schema.SchemaWriter;
import eu.nordtal.season.spec.schema.SettingKind;
import eu.nordtal.season.steward.SettingRoots;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Tests that {@code @Secret} marks every credential in Steward and across all published setting groups.
 * {@code ConfigEntry.isSecretKey} only guesses from the name.
 */
class SchemaSecretsTest {

    @Test
    void stewardYmlsBunqTokenIsDeclaredSecretInItsSchema() {
        final SchemaNode bunq = SchemaWriter.build(StewardSpec.class).children().get("bunq");
        assertNotNull(bunq, "StewardSpec's schema has no 'bunq' entry at all - this is where its guard lives");
        final SchemaNode token = bunq.children().get("token");
        assertNotNull(token, "BunqSpec's schema has no 'token' entry at all");
        assertTrue(token.secret(), "bunq.token opens steward-bunq, the bank's one door, and must be @Secret");
    }

    @Test
    void stewardYmlsAgentTokenIsDeclaredSecretInItsSchema() {
        final SchemaNode agent =
                SchemaWriter.build(StewardSpec.class).children().get("agent");
        assertNotNull(agent, "StewardSpec's schema has no 'agent' entry at all");
        final SchemaNode token = agent.children().get("token");
        assertNotNull(token, "AgentSpec's schema has no 'token' entry at all");
        assertTrue(
                token.secret(),
                "agent.token is the shared secret sent to steward-agent as"
                        + " X-Steward-Token and must be @Secret - without the annotation it is masked only"
                        + " by ConfigEntry.isSecretKey's 'token' substring heuristic, which a rename of this"
                        + " key would silently break");
    }

    @Test
    void webSpecsDiscordClientSecretIsDeclaredSecretInItsSchema() {
        final SchemaNode discord = SchemaWriter.build(WebSpec.class).children().get("discord");
        assertNotNull(discord, "WebSpec's schema has no 'discord' entry at all");
        final SchemaNode clientSecret = discord.children().get("client-secret");
        assertNotNull(clientSecret, "DiscordSpec's schema has no 'client-secret' entry at all");
        assertTrue(
                clientSecret.secret(), "discord.client-secret is the Discord OAuth client secret and must be @Secret");
    }

    @Test
    void everyCredentialSettingAcrossAllGroupsIsDeclaredSecret() {
        final List<String> unannotated = new ArrayList<>();
        for (final SettingRoots.Root root : SettingRoots.ROOTS) {
            collectUnannotatedSecrets(root.id(), SchemaWriter.build(root.group().spec()), "", unannotated);
        }
        collectUnannotatedSecrets("database", SchemaWriter.build(DatabaseSpec.class), "", unannotated);
        assertEquals(List.of(), unannotated, "credential settings must carry @Secret");
    }

    private static void collectUnannotatedSecrets(
            final String groupId, final SchemaNode node, final String path, final List<String> unannotated) {
        if (node.kind() == SettingKind.MAP) {
            for (final Map.Entry<String, SchemaNode> child : node.children().entrySet()) {
                final String childPath = path.isEmpty() ? child.getKey() : path + "." + child.getKey();
                collectUnannotatedSecrets(groupId, child.getValue(), childPath, unannotated);
            }
            return;
        }
        final String lower = path.toLowerCase(Locale.ROOT);
        final String leaf = lower.contains(".") ? lower.substring(lower.lastIndexOf('.') + 1) : lower;
        final boolean isSecretKey = (leaf.endsWith("-key") || leaf.endsWith("_key")) && !leaf.equals("public-key");
        final boolean looksSecret = lower.contains("secret")
                || lower.contains("token")
                || lower.contains("password")
                || lower.contains("passphrase")
                || lower.contains("credential")
                || isSecretKey;
        if (looksSecret && !node.secret()) {
            unannotated.add(groupId + ":" + path);
        }
    }
}
