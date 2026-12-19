package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.nordtal.season.steward.auth.Sessions;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifies that {@link StewardPreview} seeds all six operational fixture categories and serves them over HTTP. */
class StewardPreviewFixturesTest {

    @TempDir
    Path scratch;

    @Test
    void previewServesSeededUsersInventoriesPaymentsRunsNpcsGameDataAndSettings() throws Exception {
        final Path state = scratch.resolve("state.json");
        try (StewardPreview.Running preview =
                StewardPreview.start(new StewardPreview.Options(freePort(), null, state, null))) {
            final HttpClient http = HttpClient.newHttpClient();
            assertUsersAndInventories(http, preview);
            assertJournal(http, preview);
            assertPayments(http, preview);
            assertRunsAndUpdates(http, preview);
            assertNpcsAndContent(http, preview);
            assertSettings(http, preview);
        }
    }

    private static void assertUsersAndInventories(final HttpClient http, final StewardPreview.Running preview)
            throws Exception {
        final JsonObject people = get(http, preview, "/api/people?limit=50").getAsJsonObject();
        assertTrue(people.getAsJsonArray("items").size() >= 7);

        final JsonObject inv = get(
                        http, preview, "/api/people/" + StewardPreviewPeople.ROOT_ADMIN.value() + "/inventories")
                .getAsJsonObject();
        assertTrue(inv.get("linked").getAsBoolean());
        final JsonArray states = inv.getAsJsonArray("states");
        assertTrue(states.size() >= 2);
        final JsonObject survival = states.asList().stream()
                .map(JsonElement::getAsJsonObject)
                .filter(s -> "SURVIVAL".equals(s.get("mode").getAsString()))
                .findFirst()
                .orElseThrow();
        final JsonArray stacks = survival.getAsJsonArray("stacks");
        boolean hasInventoryEnchant = false;
        int shulkerBoxes = 0;
        for (final JsonElement element : stacks) {
            final JsonObject stack = element.getAsJsonObject();
            if ("INVENTORY".equals(stack.get("container").getAsString())
                    && !stack.getAsJsonArray("enchantments").isEmpty()) {
                hasInventoryEnchant = true;
            }
            if ("ENDER_CHEST".equals(stack.get("container").getAsString())
                    && "minecraft:shulker_box".equals(stack.get("item").getAsString())) {
                shulkerBoxes++;
                final JsonArray contents = stack.getAsJsonArray("contents");
                assertFalse(contents.isEmpty(), "expected items inside the Shulker Box");
                assertEquals(stack.get("contentsCount").getAsInt(), contents.size());
            }
        }
        assertTrue(hasInventoryEnchant, "expected enchanted item in Survival inventory");
        assertEquals(2, shulkerBoxes, "expected two seeded boxes in the Ender Chest");
    }

    private static void assertJournal(final HttpClient http, final StewardPreview.Running preview) throws Exception {
        final JsonArray items =
                get(http, preview, "/api/journal?kind=ALERTS").getAsJsonObject().getAsJsonArray("items");
        final JsonObject person = items.asList().stream()
                .map(JsonElement::getAsJsonObject)
                .filter(item -> item.has("alert"))
                .map(item -> item.getAsJsonObject("alert"))
                .flatMap(alert -> alert.getAsJsonArray("detail").asList().stream())
                .map(JsonElement::getAsJsonObject)
                .filter(line -> "alert.failed-for".equals(line.get("key").getAsString()))
                .findFirst()
                .orElseThrow()
                .getAsJsonObject("args")
                .getAsJsonObject("person")
                .getAsJsonObject("value");
        assertEquals("Lars", person.get("name").getAsString());
    }

    private static void assertPayments(final HttpClient http, final StewardPreview.Running preview) throws Exception {
        final JsonObject page = get(http, preview, "/api/payments").getAsJsonObject();
        final JsonArray items = page.getAsJsonArray("items");
        final Instant now = Instant.now();
        boolean hasOpen = false;
        boolean hasOverdue = false;
        boolean hasPaid = false;
        for (final JsonElement element : items) {
            final JsonObject payment = element.getAsJsonObject();
            final String status = payment.get("status").getAsString();
            if ("PAID".equals(status)) {
                hasPaid = true;
            } else if ("OPEN".equals(status)) {
                if (Instant.parse(payment.get("expires").getAsString()).isBefore(now)) {
                    hasOverdue = true;
                } else {
                    hasOpen = true;
                }
            }
        }
        assertTrue(hasOpen && hasOverdue && hasPaid, "expected open, overdue and paid payment requests");
    }

    private static void assertRunsAndUpdates(final HttpClient http, final StewardPreview.Running preview)
            throws Exception {
        final JsonObject updatePreview =
                get(http, preview, "/api/updates/preview").getAsJsonObject();
        assertTrue(
                updatePreview.getAsJsonArray("changes").asList().stream()
                        .anyMatch(c -> "OUTDATED"
                                .equals(c.getAsJsonObject().get("status").getAsString())),
                "expected at least one outdated artefact in update preview");

        final JsonArray updates = get(http, preview, "/api/updates?limit=20").getAsJsonArray();
        assertTrue(updates.size() >= 4, "expected completed and failed update and backup runs");
        final int completedBackupSaved = updates.asList().stream()
                .map(JsonElement::getAsJsonObject)
                .filter(run -> "BACKUP".equals(run.get("kind").getAsString())
                        && "DONE".equals(run.get("status").getAsString()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("expected completed backup run in /api/updates"))
                .getAsJsonArray("steps")
                .asList()
                .stream()
                .mapToInt(step -> step.getAsJsonObject().getAsJsonArray("saved").size())
                .sum();
        assertEquals(5, completedBackupSaved, "expected /api/updates list response to include saved archives");
        final JsonArray backups = get(http, preview, "/api/backups").getAsJsonArray();
        assertFalse(backups.isEmpty());
        final Set<String> cataloguedVolumes = new HashSet<>();
        for (final JsonElement element : backups) {
            final JsonObject backup = element.getAsJsonObject();
            if (backup.has("runId") && !backup.get("runId").isJsonNull()) {
                assertFalse(backup.get("volume").isJsonNull(), "expected non-null volume on catalogued archive");
                assertFalse(
                        backup.get("stopVerified").isJsonNull(),
                        "expected non-null stopVerified on catalogued archive");
                assertTrue(backup.get("stopVerified").getAsBoolean(), "expected verified stop on seeded archive");
                assertFalse(
                        backup.get("tookMillis").isJsonNull(), "expected non-null tookMillis on catalogued archive");
                cataloguedVolumes.add(backup.get("volume").getAsString());
            }
        }
        assertEquals(
                Set.of(
                        "database",
                        "s2_mc-smp",
                        "s2_mc-smp-plugins",
                        "s2_mc-hunger-games",
                        "s2_mc-hunger-games-plugins"),
                cataloguedVolumes,
                "expected /api/backups to join all seeded archive catalogue entries");
        assertFalse(get(http, preview, "/api/schedule").getAsJsonObject().isEmpty());
        final JsonObject hostCpu = get(http, preview, "/api/metrics?subject=host&metric=cpu_percent&minutes=360")
                .getAsJsonObject();
        assertFalse(hostCpu.getAsJsonArray("points").isEmpty(), "expected seeded metric_sample points for host");
        final JsonObject smpCpu = get(http, preview, "/api/metrics?subject=smp&metric=cpu_percent&minutes=360")
                .getAsJsonObject();
        assertFalse(smpCpu.getAsJsonArray("points").isEmpty(), "expected seeded metric_sample points for smp");
    }

    private static void assertNpcsAndContent(final HttpClient http, final StewardPreview.Running preview)
            throws Exception {
        final JsonArray npcs = get(http, preview, "/api/npcs").getAsJsonArray();
        assertTrue(npcs.size() >= 3);

        final JsonObject gameData = get(http, preview, "/api/game-data").getAsJsonObject();
        assertFalse(gameData.getAsJsonObject("registries")
                .getAsJsonArray("damage_type")
                .isEmpty());

        final JsonObject channels = get(http, preview, "/api/discord/channels").getAsJsonObject();
        assertTrue(channels.get("available").getAsBoolean());
        assertFalse(channels.getAsJsonArray("entries").isEmpty());

        final JsonObject blocks = get(http, preview, "/api/translation-blocks").getAsJsonObject();
        assertTrue(
                blocks.getAsJsonArray("blocks").asList().stream()
                        .anyMatch(b -> b.getAsJsonObject().get("custom").getAsBoolean()),
                "expected at least one custom admin building block");
    }

    private static void assertSettings(final HttpClient http, final StewardPreview.Running preview) throws Exception {
        final JsonObject distances =
                get(http, preview, "/api/setting-groups/smp/distances").getAsJsonObject();
        assertFalse(
                distances.getAsJsonArray("environment").isEmpty(), "expected env-overridden setting in smp/distances");
        assertFalse(
                distances.getAsJsonArray("overriddenPaths").isEmpty(), "expected modified setting in smp/distances");

        final JsonObject backup =
                get(http, preview, "/api/setting-groups/network/backup").getAsJsonObject();
        assertFalse(backup.getAsJsonArray("overriddenPaths").isEmpty(), "expected modified setting in network/backup");

        final JsonObject steward =
                get(http, preview, "/api/setting-groups/steward/steward").getAsJsonObject();
        assertTrue(
                containsString(steward.getAsJsonArray("environment"), "http-timeout-seconds"),
                "expected http-timeout-seconds environment lock in steward/steward");

        final JsonObject alerts =
                get(http, preview, "/api/setting-groups/steward/alerts").getAsJsonObject();
        assertTrue(
                containsString(alerts.getAsJsonArray("environment"), "disk-percent"),
                "expected disk-percent environment lock in steward/alerts");
    }

    private static boolean containsString(final JsonArray array, final String value) {
        return array.asList().stream().anyMatch(element -> value.equals(element.getAsString()));
    }

    private static JsonElement get(final HttpClient http, final StewardPreview.Running preview, final String path)
            throws Exception {
        final HttpRequest request = HttpRequest.newBuilder(URI.create(preview.base() + path))
                .header("Cookie", Sessions.COOKIE + "=" + preview.session())
                .GET()
                .build();
        final HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), path + " answered " + response.statusCode() + ": " + response.body());
        return JsonParser.parseString(response.body());
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 0, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }
}
