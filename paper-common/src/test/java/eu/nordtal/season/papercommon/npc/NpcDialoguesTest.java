package eu.nordtal.season.papercommon.npc;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.npc.Dialogue;
import eu.nordtal.season.database.npc.Dialogue.Step;
import eu.nordtal.season.database.npc.Dialogue.Words;
import eu.nordtal.season.database.npc.Npc;
import eu.nordtal.season.database.npc.NpcStore;
import eu.nordtal.season.papercommon.hud.Hud;
import eu.nordtal.season.papercommon.player.Identities;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

/** Proves {@link NpcDialogues} never leaves packet guard or preview state active when session creation fails. */
class NpcDialoguesTest {

    private static final UUID ALEX = UUID.fromString("00000000-0000-4000-8000-00000000000a");
    private static final UUID NPC_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Test
    void failedSessionConstructionInBeginLeavesPacketGuardInactive() {
        final NpcDialogues dialogues = dialogues();
        final Player player = player(ALEX);
        final Mannequin brokenFigure = failingFigure();

        assertThrows(IllegalStateException.class, () -> dialogues.beginWithFigure(player, npc(), brokenFigure));

        assertFalse(dialogues.isPacketGuardActive(ALEX));
        assertFalse(dialogues.hasSession(ALEX));
    }

    @Test
    void failedSessionConstructionInPreviewLeavesGuardInactiveAndRemovesPreviewFigure() {
        final NpcDialogues dialogues = dialogues();
        final Player player = player(ALEX);
        final Mannequin brokenFigure = failingFigure();
        final AtomicBoolean removed = new AtomicBoolean(false);

        assertThrows(
                IllegalStateException.class,
                () -> dialogues.previewWithFigure(
                        player, npc(), Locale.ENGLISH, () -> brokenFigure, ignored -> removed.set(true)));

        assertFalse(dialogues.isPacketGuardActive(ALEX));
        assertFalse(dialogues.hasSession(ALEX));
        assertFalse(dialogues.hasPreview(ALEX));
        assertTrue(removed.get(), "spawned preview figure must be removed on failure");
    }

    @Test
    void successfulBeginAndPreviewActivateGuardAndTrackSession() {
        final NpcDialogues dialogues = dialogues();
        final Player player = player(ALEX);
        final Mannequin figure = validFigure();

        dialogues.beginWithFigure(player, npc(), figure);
        assertTrue(dialogues.isPacketGuardActive(ALEX));
        assertTrue(dialogues.hasSession(ALEX));

        final NpcDialogues previewDialogues = dialogues();
        final boolean started =
                previewDialogues.previewWithFigure(player, npc(), Locale.ENGLISH, () -> figure, ignored -> {});
        assertTrue(started);
        assertTrue(previewDialogues.isPacketGuardActive(ALEX));
        assertTrue(previewDialogues.hasSession(ALEX));
        assertTrue(previewDialogues.hasPreview(ALEX));
    }

    private static NpcDialogues dialogues() {
        final Plugin plugin = plugin();
        final NpcStore store = (NpcStore) Proxy.newProxyInstance(
                NpcStore.class.getClassLoader(), new Class<?>[] {NpcStore.class}, (proxy, method, args) -> {
                    throw new UnsupportedOperationException(method.getName());
                });
        final Hud hud = new Hud(plugin, new Identities(players -> List.of()));
        final Labels labels = new Labels("Next", "More", "Choose", "Answer", "Skip", Map.of());
        final NpcDialogues.Parts parts = new NpcDialogues.Parts(
                hud,
                id -> Locale.ENGLISH,
                locale -> labels,
                (locale, name) -> Component.empty(),
                new NpcMenus(),
                NamePlates.NONE,
                () -> new Feel(20, 1.0, 0.85, 6.0, 90.0));
        return new NpcDialogues(plugin, store, parts, () -> null);
    }

    private static Npc npc() {
        final Dialogue dialogue = new Dialogue(
                "start", List.of(new Step("start", 0, 0, List.of(new Words("Hello", "Hallo")), List.of(), null, null)));
        return new Npc(
                NPC_ID,
                new Words("Guide", "Guide"),
                new Npc.Place("world", 0.0, 64.0, 0.0, 0f),
                Npc.Pose.STAND,
                1.0f,
                Map.of(),
                dialogue);
    }

    private static Plugin plugin() {
        final Server server = (Server) Proxy.newProxyInstance(
                Server.class.getClassLoader(), new Class<?>[] {Server.class}, (proxy, method, args) -> {
                    if ("getPlayer".equals(method.getName())) {
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        return (Plugin) Proxy.newProxyInstance(
                Plugin.class.getClassLoader(),
                new Class<?>[] {Plugin.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "namespace", "getName" -> "smp";
                    case "getServer" -> server;
                    case "isEnabled" -> true;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static Player player(final UUID id) {
        final PlayerInventory inventory = (PlayerInventory) Proxy.newProxyInstance(
                PlayerInventory.class.getClassLoader(),
                new Class<?>[] {PlayerInventory.class},
                (proxy, method, args) -> {
                    if ("getHeldItemSlot".equals(method.getName())) {
                        return 0;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[] {Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> id;
                    case "isSneaking" -> false;
                    case "getInventory" -> inventory;
                    case "getEyeLocation" -> new Location(null, 0.0, 65.62, 2.0);
                    case "getYaw" -> 0f;
                    case "getPitch" -> 0f;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static Mannequin failingFigure() {
        return (Mannequin) Proxy.newProxyInstance(
                Mannequin.class.getClassLoader(), new Class<?>[] {Mannequin.class}, (proxy, method, args) -> {
                    if ("getLocation".equals(method.getName())) {
                        throw new IllegalStateException("figure removed");
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static Mannequin validFigure() {
        return (Mannequin) Proxy.newProxyInstance(
                Mannequin.class.getClassLoader(), new Class<?>[] {Mannequin.class}, (proxy, method, args) -> {
                    if ("getLocation".equals(method.getName())) {
                        return new Location(null, 0.0, 64.0, 0.0);
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }
}
