package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import eu.nordtal.season.common.id.PlayerId;
import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.Outcome;
import eu.nordtal.season.database.inbox.Request;
import eu.nordtal.season.database.inbox.SmpRequest;
import eu.nordtal.season.database.mode.ModeStateStore;
import eu.nordtal.season.database.mode.ModeStateStore.Mode;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Tests the inventories of a player as Steward shows them and removes stacks from them. */
class InventoriesApiTest extends WebTestSupport {

    private static final String PERSON = "700000000000000051";
    private static final String PLAYER = "00000000-0000-0000-0000-0000000000b1";

    @Test
    void aStackIsRemovedFromAStoredStateOnceAndAHeldOneIsTheServers() throws Exception {
        sql("INSERT INTO discord_user (discord_id) VALUES ('" + PERSON + "')");
        try {
            final JsonObject unlinked = GSON.fromJson(get(inventories()).body(), JsonObject.class);
            assertFalse(unlinked.get("linked").getAsBoolean());
            link();
            state("smp", "SURVIVAL", "STORED");
            state("limbo", "SURVIVAL", "AWAY");

            final HttpResponse<String> read = get(inventories());
            assertEquals(200, read.statusCode(), read.body());
            final JsonObject shown = GSON.fromJson(read.body(), JsonObject.class);
            assertTrue(shown.get("linked").getAsBoolean());
            assertFalse(shown.has("online"), "the player is on no server");
            assertEquals(2, shown.getAsJsonArray("states").size());
            final JsonObject smp = shown.getAsJsonArray("states").get(1).getAsJsonObject();
            assertEquals("smp", smp.get("server").getAsString());
            assertEquals("STORED", smp.get("status").getAsString());
            assertEquals(7, smp.get("level").getAsInt());
            assertEquals(
                    List.of("INVENTORY 36 minecraft:iron_helmet 1", "ENDER_CHEST 3 minecraft:oak_log 12"),
                    smp.getAsJsonArray("stacks").asList().stream()
                            .map(stack -> stack.getAsJsonObject())
                            .map(stack -> stack.get("container").getAsString() + " "
                                    + stack.get("slot").getAsInt() + " "
                                    + stack.get("item").getAsString() + " "
                                    + stack.get("amount").getAsInt())
                            .sorted(java.util.Comparator.reverseOrder())
                            .toList());

            final JsonObject target = target(shown, smp, 3);
            final HttpResponse<String> removed = remove(target);
            assertEquals(200, removed.statusCode(), removed.body());
            final String entry = object(removed).get("entry").getAsString();
            assertEquals(removed.body(), remove(target).body());
            assertEquals(removed.body(), get("/api/inventory-removals/" + entry).body());
            assertEquals(
                    0,
                    count("SELECT count(*) FROM game_mode_state_item WHERE player_uuid = '" + PLAYER
                            + "' AND server = 'smp' AND container = 'ENDER_CHEST'"));
            assertEquals(
                    1,
                    count("SELECT count(*) FROM journal_entry e JOIN inventory_removal r ON r.entry = e.id"
                            + " WHERE e.subject = '" + PERSON + "' AND e.action = 'REMOVE_STACK'"
                            + " AND r.item = 'minecraft:oak_log' AND r.amount = 12"));

            assertRefillSurvivesRetry(target, removed.body());
        } finally {
            forget();
        }
    }

    private void assertRefillSurvivesRetry(final JsonObject target, final String receipt) throws Exception {
        final var modes = ModeStateStore.using(WebFixture.postgres.dataSource());
        final PlayerId player = PlayerId.of(UUID.fromString(PLAYER));
        modes.edit(
                "smp",
                player,
                Mode.SURVIVAL,
                ModeStateStore.Container.ENDER_CHEST,
                List.of(new ModeStateStore.SlotChange(
                        3,
                        null,
                        new ModeStateStore.Stack(
                                ModeStateStore.Container.ENDER_CHEST, 3, "minecraft:oak_log", 12, new byte[] {0}))));
        assertEquals(receipt, remove(target).body(), "a lost reply followed by a refill replays the receipt");
        assertEquals(
                1,
                count("SELECT count(*) FROM game_mode_state_item WHERE player_uuid = '" + PLAYER
                        + "' AND server = 'smp' AND container = 'ENDER_CHEST'"));
        target.addProperty("operation", UUID.randomUUID().toString());
        assertEquals(409, remove(target).statusCode(), "a different operation cannot use the old snapshot");
        assertEquals(1, count("SELECT count(*) FROM journal_entry WHERE subject = '" + PERSON + "'"));
    }

    @Test
    void twoOperationsOnOneSlotAtOnceRemoveItOnce() throws Exception {
        sql("INSERT INTO discord_user (discord_id) VALUES ('" + PERSON + "')");
        try {
            link();
            state("smp", "SURVIVAL", "STORED");
            final JsonObject shown = object(get(inventories()));
            final JsonObject row = shown.getAsJsonArray("states").get(0).getAsJsonObject();
            final List<CompletableFuture<HttpResponse<String>>> racing =
                    List.of(target(shown, row, 36), target(shown, row, 36)).stream()
                            .map(target -> CompletableFuture.supplyAsync(
                                    () -> postCall(inventories() + "/remove", target.toString())))
                            .toList();
            assertEquals(
                    List.of(200, 409),
                    racing.stream()
                            .map(CompletableFuture::join)
                            .map(HttpResponse::statusCode)
                            .sorted()
                            .toList());
            assertEquals(1, count("SELECT count(*) FROM inventory_removal WHERE person = '" + PERSON + "'"));
            assertEquals(1, count("SELECT count(*) FROM journal_entry WHERE subject = '" + PERSON + "'"));
            assertEquals(1, count("SELECT count(*) FROM game_mode_state_item WHERE player_uuid = '" + PLAYER + "'"));
        } finally {
            forget();
        }
    }

    @Test
    void refusesAStoredConfirmationAfterPresenceOrRelinkChanges() throws Exception {
        sql("INSERT INTO discord_user (discord_id) VALUES ('" + PERSON + "')");
        try {
            link();
            state("smp", "SURVIVAL", "AWAY");
            final JsonObject before = object(get(inventories()));
            final JsonObject row = before.getAsJsonArray("states").get(0).getAsJsonObject();
            JsonObject target = target(before, row, 36);
            sql("INSERT INTO online_player (mc_uuid, mc_name, subject, updated) VALUES ('" + PLAYER
                    + "', 'Bea', 'smp', now())");
            assertEquals(409, remove(target).statusCode(), "a live player cannot mutate a stored mirror");
            sql("DELETE FROM online_player WHERE mc_uuid = '" + PLAYER + "'");
            sql("UPDATE game_mode_state SET status = 'HELD' WHERE player_uuid = '" + PLAYER + "'");
            final HttpResponse<String> taken = remove(target);
            assertEquals(409, taken.statusCode());
            assertTrue(taken.body().contains("leaves"), "a holder taking the observed state refuses as held");
            sql("DELETE FROM game_mode_state WHERE player_uuid = '" + PLAYER + "'");
            state("smp", "SURVIVAL", "AWAY");
            final JsonObject again = object(get(inventories()));
            target = target(again, again.getAsJsonArray("states").get(0).getAsJsonObject(), 36);
            state("limbo", "SURVIVAL", "HELD");
            assertEquals(409, remove(target).statusCode(), "a held state blocks removal during uncertain presence");
            sql("DELETE FROM game_mode_state WHERE player_uuid = '" + PLAYER + "' AND server = 'limbo'");
            sql("DELETE FROM account_link WHERE discord_id = '" + PERSON + "'");
            link();
            assertEquals(409, remove(target).statusCode(), "relinking to the same UUID changes the binding");
            assertEquals(0, count("SELECT count(*) FROM smp_remove_stack WHERE player = '" + PLAYER + "'"));
            assertEquals(2, count("SELECT count(*) FROM game_mode_state_item WHERE player_uuid = '" + PLAYER + "'"));
            assertEquals(0, count("SELECT count(*) FROM inventory_removal WHERE person = '" + PERSON + "'"));
        } finally {
            sql("DELETE FROM online_player WHERE mc_uuid = '" + PLAYER + "'");
            forget();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void refreshReportsTheCurrentHeldSnapshotAfterTheServerCommitsIt(final boolean first) throws Exception {
        sql("INSERT INTO discord_user (discord_id) VALUES ('" + PERSON + "')");
        try {
            link();
            if (!first) {
                state("smp", "CREATIVE", "HELD");
            }
            sql("INSERT INTO online_player (mc_uuid, mc_name, subject, updated) VALUES ('" + PLAYER
                    + "', 'Bea', 'smp', now())");
            final JsonObject before = object(get(inventories()));
            final JsonObject selection = new JsonObject();
            selection.add("binding", before.get("binding"));
            selection.addProperty("server", "smp");
            if (!first) {
                selection.addProperty("mode", "CREATIVE");
            }
            final var server = WebFixture.postgres.dataSourceAs(DatabaseRole.SMP);
            final Inbox<SmpRequest> smp = Inbox.over(server, SmpRequest.TABLE);
            final CompletableFuture<HttpResponse<String>> refreshed =
                    CompletableFuture.supplyAsync(() -> postCall(inventories() + "/refresh", selection.toString()));
            final var modes = ModeStateStore.using(server);
            final AtomicReference<ModeStateStore.Captured> held = new AtomicReference<>();
            assertTrue(answer(smp, SmpRequest.StoreModeState.class, () -> {
                held.set(modes.capture(
                                "smp",
                                PlayerId.of(UUID.fromString(PLAYER)),
                                Mode.CREATIVE,
                                new ModeStateStore.State(3, 0, List.of()))
                        .orElseThrow());
                return Outcome.done(new SmpRequest.StoreModeState.Answer(held.get()));
            }));
            final ModeStateStore.Captured captured = held.get();
            final HttpResponse<String> response = refreshed.get();
            assertEquals(200, response.statusCode(), response.body());
            final JsonObject after =
                    object(response).getAsJsonArray("states").get(0).getAsJsonObject();
            assertEquals(captured.revision().toString(), after.get("revision").getAsString());
            assertEquals(captured.saved().toString(), after.get("saved").getAsString());
            assertEquals(0, after.getAsJsonArray("stacks").size());
        } finally {
            sql("DELETE FROM online_player WHERE mc_uuid = '" + PLAYER + "'");
            forget();
        }
    }

    @Test
    void anEditorOpensOnlyForAnAdminOnTheServerThatHoldsTheState() throws Exception {
        final String admin = "00000000-0000-0000-0000-0000000000b2";
        sql("INSERT INTO discord_user (discord_id) VALUES ('" + PERSON + "')");
        sql("INSERT INTO discord_user (discord_id) VALUES ('1') ON CONFLICT DO NOTHING");
        try {
            assertEquals(409, open("smp").statusCode(), "the player is not linked");
            link();
            state("smp", "SURVIVAL", "STORED");
            assertEquals(409, open("smp").statusCode(), "the admin is not linked");
            sql("INSERT INTO account_link (discord_id, mc_uuid, mc_name) VALUES ('1', '" + admin + "', 'Ada')");
            final HttpResponse<String> away = open("smp");
            assertEquals(409, away.statusCode(), away.body());
            assertTrue(away.body().contains("smp"), away.body());
            sql("INSERT INTO online_player (mc_uuid, mc_name, subject, updated) VALUES ('" + admin
                    + "', 'Ada', 'smp', now())");
            assertEquals(409, open("limbo").statusCode(), "limbo takes no request");
            assertEquals(
                    0,
                    count("SELECT count(*) FROM journal_entry WHERE subject = '" + PERSON + "'"),
                    "a refused opening is not journaled");

            final Inbox<SmpRequest> smp = Inbox.over(WebFixture.postgres.dataSource(), SmpRequest.TABLE);
            final CompletableFuture<HttpResponse<String>> opened = CompletableFuture.supplyAsync(() -> {
                try {
                    return open("smp");
                } catch (final Exception failed) {
                    throw new IllegalStateException(failed);
                }
            });
            assertTrue(answer(smp, SmpRequest.OpenInventory.class, Outcome.done(null)));
            assertEquals(204, opened.get().statusCode(), opened.get().body());
            assertEquals(
                    1,
                    count("SELECT count(*) FROM journal_entry WHERE subject = '" + PERSON + "'"
                            + " AND action = 'OPEN_INVENTORY'"));
        } finally {
            sql("DELETE FROM online_player WHERE mc_uuid = '" + admin + "'");
            sql("DELETE FROM smp_inbox WHERE id IN (SELECT request FROM smp_open_inventory WHERE player = '" + PLAYER
                    + "')");
            sql("DELETE FROM account_link WHERE discord_id = '1'");
            forget();
        }
    }

    private static HttpResponse<String> open(final String server) throws Exception {
        return post(inventories() + "/open", "{\"server\": \"" + server + "\", \"container\": \"ENDER_CHEST\"}");
    }

    /** Claims requests the way the server does and settles the first of {@code kind} with {@code outcome}. */
    private static boolean answer(final Inbox<SmpRequest> smp, final Class<?> kind, final Outcome outcome)
            throws Exception {
        return answer(smp, kind, () -> outcome);
    }

    /** Settles the next request of the given kind with an outcome made only once it is claimed. */
    private static boolean answer(final Inbox<SmpRequest> smp, final Class<?> kind, final Supplier<Outcome> outcome)
            throws Exception {
        for (int tries = 0; tries < 100; tries++) {
            final Optional<Request<SmpRequest>> claimed = smp.claim();
            if (claimed.isEmpty()) {
                Thread.sleep(20);
            } else if (kind.isInstance(claimed.get().payload())) {
                smp.settle(claimed.get().id(), outcome.get());
                return true;
            } else {
                // A request another test left pending; no server answers it.
                smp.settle(claimed.get().id(), Outcome.failed(null));
            }
        }
        return false;
    }

    private static HttpResponse<String> postCall(final String path, final String body) {
        try {
            return post(path, body);
        } catch (final Exception failed) {
            throw new IllegalStateException(failed);
        }
    }

    private static String inventories() {
        return "/api/people/" + PERSON + "/inventories";
    }

    private static HttpResponse<String> remove(final JsonObject target) throws Exception {
        return post(inventories() + "/remove", target.toString());
    }

    private static JsonObject object(final HttpResponse<String> answer) {
        return GSON.fromJson(answer.body(), JsonObject.class);
    }

    private static JsonObject target(final JsonObject shown, final JsonObject state, final int slot) {
        final JsonObject stack = state.getAsJsonArray("stacks").asList().stream()
                .map(item -> item.getAsJsonObject())
                .filter(item -> item.get("slot").getAsInt() == slot)
                .findFirst()
                .orElseThrow();
        final JsonObject target = new JsonObject();
        target.addProperty("operation", UUID.randomUUID().toString());
        target.add("binding", shown.get("binding"));
        for (final String key : List.of("revision", "server", "mode")) {
            target.add(key, state.get(key));
        }
        for (final String key : List.of("container", "slot", "fingerprint")) {
            target.add(key, stack.get(key));
        }
        return target;
    }

    private static void link() throws Exception {
        sql("INSERT INTO account_link (discord_id, mc_uuid, mc_name) VALUES ('" + PERSON + "', '" + PLAYER
                + "', 'Bea')");
    }

    private static void state(final String server, final String mode, final String status) throws Exception {
        sql("INSERT INTO game_mode_state (server, player_uuid, mode, level, experience, saved, status) VALUES ('"
                + server + "', '" + PLAYER + "', '" + mode + "', 7, 0.5, now(), '" + status + "')");
        sql("INSERT INTO game_mode_state_item (server, player_uuid, mode, container, slot, item, amount, data)"
                + " VALUES ('" + server + "', '" + PLAYER + "', '" + mode
                + "', 'INVENTORY', 36, 'minecraft:iron_helmet', 1, '\\x00'), ('" + server + "', '" + PLAYER
                + "', '" + mode + "', 'ENDER_CHEST', 3, 'minecraft:oak_log', 12, '\\x00')");
    }

    private static void forget() throws Exception {
        sql("DELETE FROM game_mode_state WHERE player_uuid = '" + PLAYER + "'");
        sql("DELETE FROM smp_inbox WHERE id IN (SELECT request FROM smp_store_mode_state WHERE player = '" + PLAYER
                + "' UNION SELECT request FROM smp_remove_stack WHERE player = '" + PLAYER + "')");
        sql("DELETE FROM inventory_removal WHERE person = '" + PERSON + "'");
        sql("DELETE FROM journal_entry WHERE subject = '" + PERSON + "'");
        sql("DELETE FROM account_link WHERE discord_id = '" + PERSON + "'");
        sql("DELETE FROM discord_user WHERE discord_id = '" + PERSON + "'");
    }
}
