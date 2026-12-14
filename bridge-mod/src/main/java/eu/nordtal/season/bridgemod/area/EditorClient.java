package eu.nordtal.season.bridgemod.area;

import eu.nordtal.season.bridgemod.area.AreaEditor.Hint;
import eu.nordtal.season.bridgemod.area.AreaPolygon.Corner;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.event.client.player.ClientHotbarScrollEvents;
import net.fabricmc.fabric.api.event.client.player.ClientPreAttackCallback;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Wires the area editor into the client.
 * It registers the command that starts it, the clicks of the breeze rod, the drawing and the crosshair's hint.
 * While the rod is held, no click breaks, places or uses anything.
 */
public final class EditorClient {

    /** The client command that starts the editor on two sample polygons around the player. */
    public static final String COMMAND = "nordtal-editor-poc";

    private static final int HINT_TEXT = 0xFFFFFFFF;
    private static final int HINT_KEY = 0xFFFFD60A;
    private static final int HINT_BACKDROP = 0x90000000;

    private static @Nullable AreaEditor editor;

    private EditorClient() {}

    /** Registers the command, the input, the drawing and the hint. */
    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) ->
                dispatcher.register(ClientCommands.literal(COMMAND).executes(command -> {
                    start(command.getSource().getClient());
                    return 1;
                })));
        ClientTickEvents.START_CLIENT_TICK.register(EditorClient::clicks);
        ClientPreAttackCallback.EVENT.register((client, player, clicks) -> holdsTool(player));
        AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) -> refuse(player, level));
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) -> refuse(player, level));
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> refuse(player, level));
        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> refuse(player, level));
        UseItemCallback.EVENT.register((player, level, hand) -> refuse(player, level));
        ClientHotbarScrollEvents.ALLOW.register((inventory, from, to, horizontal, vertical) -> {
            final AreaEditor current = editor;
            return current == null || !holdsTool(inventory.player) || !current.scroll(vertical);
        });
        LevelRenderEvents.COLLECT_SUBMITS.register(context -> {
            final AreaEditor current = editor;
            if (current == null) {
                return;
            }
            final Minecraft client = Minecraft.getInstance();
            if (client.gui.screen() == null && client.player != null && holdsTool(client.player)) {
                look(client, client.player, current);
            }
            AreaRenderer.submit(
                    current,
                    context.submitNodeCollector(),
                    context.poseStack(),
                    context.levelState().cameraRenderState);
        });
        HudElementRegistry.attachElementAfter(
                VanillaHudElements.CROSSHAIR,
                Identifier.fromNamespaceAndPath("nordtal-bridge", "editor_hint"),
                EditorClient::hint);
    }

    private static void start(final Minecraft client) {
        final LocalPlayer player = client.player;
        if (player == null) {
            return;
        }
        final BlockPos at = player.blockPosition();
        editor = new AreaEditor(samples(
                at.getX(),
                at.getY(),
                at.getZ(),
                Component.translatable("nordtal-bridge.editor.sample.area").getString(),
                Component.translatable("nordtal-bridge.editor.sample.flat").getString()));
        if (player.hasInfiniteMaterials()
                && client.gameMode != null
                && !player.getMainHandItem().is(Items.BREEZE_ROD)) {
            final int slot = player.getInventory().getSelectedSlot();
            final ItemStack rod = new ItemStack(Items.BREEZE_ROD);
            player.getInventory().setItem(slot, rod);
            client.gameMode.handleCreativeModeItemAdd(rod, InventoryMenu.USE_ROW_SLOT_START + slot);
        }
        player.sendSystemMessage(Component.translatable(
                "nordtal-bridge.editor.started", new ItemStack(Items.BREEZE_ROD).getHoverName()));
    }

    /** Returns the sample polygons around {@code x}, {@code y}, {@code z}: a concave area with heights, a flat one. */
    static List<AreaPolygon> samples(
            final int x, final int y, final int z, final String areaLabel, final String flatLabel) {
        final AreaPolygon area = new AreaPolygon(
                areaLabel,
                List.of(
                        new Corner(x + 4, z - 6),
                        new Corner(x + 16, z - 6),
                        new Corner(x + 16, z),
                        new Corner(x + 10, z),
                        new Corner(x + 10, z + 6),
                        new Corner(x + 4, z + 6)),
                true,
                y,
                y + 5);
        final AreaPolygon flat = new AreaPolygon(
                flatLabel,
                List.of(
                        new Corner(x - 6, z + 12),
                        new Corner(x + 6, z + 14),
                        new Corner(x + 8, z + 24),
                        new Corner(x, z + 28),
                        new Corner(x - 8, z + 22)),
                false,
                y - 6,
                y + 24);
        return List.of(area, flat);
    }

    private static boolean holdsTool(final Player player) {
        return editor != null && player.getMainHandItem().is(Items.BREEZE_ROD);
    }

    private static InteractionResult refuse(final Player player, final Level level) {
        return level.isClientSide() && holdsTool(player) ? InteractionResult.FAIL : InteractionResult.PASS;
    }

    private static void clicks(final Minecraft client) {
        final AreaEditor current = editor;
        final LocalPlayer player = client.player;
        if (current == null || player == null || client.gui.screen() != null || !holdsTool(player)) {
            return;
        }
        // Taken before the game reads them, so no click reaches a block while the rod is held.
        while (client.options.keyUse.consumeClick()) {
            look(client, player, current);
            if (current.rightClick() == AreaEditor.Outcome.OPEN_MENU) {
                client.gui.setScreen(new EditorMenu(current, () -> stop(player)));
                return;
            }
        }
        while (client.options.keyAttack.consumeClick()) {
            look(client, player, current);
            if (current.leftClick() == AreaEditor.Outcome.TOO_FEW_CORNERS) {
                player.sendOverlayMessage(
                        Component.translatable("nordtal-bridge.editor.too_few_corners", AreaEditor.MIN_CORNERS));
            }
        }
    }

    private static void stop(final LocalPlayer player) {
        editor = null;
        player.sendSystemMessage(Component.translatable("nordtal-bridge.editor.cancelled"));
    }

    private static void look(final Minecraft client, final LocalPlayer player, final AreaEditor current) {
        final float partial = client.getDeltaTracker().getGameTimeDeltaPartialTick(true);
        final Vec3 eye = player.getEyePosition(partial);
        final Vec3 direction = player.getViewVector(partial);
        final HitResult hit = player.pick(AreaTargeting.REACH, partial, false);
        Corner aimed = null;
        if (hit.getType() == HitResult.Type.BLOCK && hit instanceof BlockHitResult block) {
            aimed = new Corner(block.getBlockPos().getX(), block.getBlockPos().getZ());
        }
        current.look(eye, direction, aimed);
    }

    private static void hint(final GuiGraphicsExtractor graphics, final DeltaTracker delta) {
        final Minecraft client = Minecraft.getInstance();
        final AreaEditor current = editor;
        if (current == null || client.player == null || client.gui.screen() != null || !holdsTool(client.player)) {
            return;
        }
        final List<Hint> hints = current.hints();
        final int centreX = graphics.guiWidth() / 2;
        int y = graphics.guiHeight() / 2 + 10;
        for (final Hint hint : hints) {
            final Component key = Component.translatable(
                    "nordtal-bridge.editor.button." + hint.button().name().toLowerCase(Locale.ROOT));
            final Component action = Component.translatable(
                    "nordtal-bridge.editor.action." + hint.action().name().toLowerCase(Locale.ROOT));
            final int keyWidth = client.font.width(key);
            final int width = keyWidth + 6 + client.font.width(action);
            final int x = centreX - width / 2;
            graphics.fill(x - 3, y - 2, x + width + 3, y + client.font.lineHeight, HINT_BACKDROP);
            graphics.text(client.font, key, x, y, HINT_KEY, false);
            graphics.text(client.font, action, x + keyWidth + 6, y, HINT_TEXT, false);
            y += client.font.lineHeight + 4;
        }
    }
}
