package eu.nordtal.season.bridgemod.area;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.Command;
import eu.nordtal.season.areaprotocol.AreaProtocol;
import eu.nordtal.season.areaprotocol.AreaProtocol.OverlayCategory;
import eu.nordtal.season.areaprotocol.AreaProtocol.SessionMode;
import eu.nordtal.season.areaprotocol.Corner;
import eu.nordtal.season.bridgemod.area.AreaEditor.Hint;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ServerboundPlayChannelEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.fabric.api.event.client.player.ClientHotbarScrollEvents;
import net.fabricmc.fabric.api.event.client.player.ClientPreAttackCallback;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Wires the {@code nordtal:areas} protocol, click-first editor input, rendering and crosshair hints into the client.
 * Active sessions are driven by the server; while editing, normal block and entity interactions are suppressed.
 */
public final class EditorClient {

    private static final Logger LOG = LoggerFactory.getLogger("nordtal-bridge");
    private static final int HINT_TEXT = 0xFFF2F5F8;
    private static final int HINT_KEY = 0xFFFFD60A;
    private static final int HINT_BACKDROP = 0xB0101820;
    private static final int HINT_RULE = 0x40FFFFFF;
    private static final int HINT_BELOW_CROSSHAIR = 14;
    private static final int HINT_PAD_X = 5;
    private static final int HINT_PAD_Y = 3;
    private static final int HINT_COLUMN_GAP = 8;
    private static final int PAUSE_BUTTON_WIDTH = 204;
    private static final int PAUSE_BUTTON_HEIGHT = 20;

    private static final Path OVERLAY_PREFS =
            FabricLoader.getInstance().getConfigDir().resolve(OverlayPreferences.FILE);
    private static final ServerLink LINK =
            new ServerLink(EditorClient::send, OverlayPreferences.read(OVERLAY_PREFS), EditorClient::saveOverlayPrefs);
    private static @Nullable KeyMapping overlayKey;
    private static @Nullable ResourceKey<Level> lastDimension;
    private static @Nullable BlockPos aimedExceptionBlock;

    private EditorClient() {}

    /** Registers the {@code nordtal:areas} channel, input hooks, world rendering and crosshair hint HUD. */
    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(AreaPayload.TYPE, AreaPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(AreaPayload.TYPE, AreaPayload.CODEC);
        ClientPlayNetworking.registerGlobalReceiver(
                AreaPayload.TYPE,
                (payload, context) -> context.client()
                        .execute(() -> AreaProtocol.decode(payload.data()).ifPresent(LINK::onMessage)));
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            LINK.onJoin();
            AreaRenderer.clearCache();
            aimedExceptionBlock = null;
            lastDimension = client.level == null ? null : client.level.dimension();
            if (ClientPlayNetworking.canSend(AreaPayload.TYPE)) {
                LINK.announce();
            }
        });
        ServerboundPlayChannelEvents.REGISTER.register((handler, sender, client, channels) -> {
            if (channels.contains(AreaPayload.TYPE.id())) {
                LINK.announce();
            }
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            LINK.onDisconnect();
            AreaRenderer.clearCache();
            aimedExceptionBlock = null;
            lastDimension = null;
        });
        registerInputAndRendering();
        registerOverlayEntryPoints();
    }

    private static void registerOverlayEntryPoints() {
        final KeyMapping.Category category =
                KeyMapping.Category.register(Identifier.fromNamespaceAndPath("nordtal-bridge", "nordtal"));
        overlayKey = KeyMappingHelper.registerKeyMapping(
                new KeyMapping("key.nordtal-bridge.area_overlay", InputConstants.UNKNOWN.getValue(), category));
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommands.literal("areas").executes(context -> {
                    if (!LINK.overlayAllowed()) {
                        context.getSource().sendError(Component.translatable("nordtal-bridge.overlay.unavailable"));
                        return 0;
                    }
                    final Minecraft client = context.getSource().getClient();
                    client.schedule(() -> client.gui.setScreen(new OverlayMenu(LINK, null)));
                    return Command.SINGLE_SUCCESS;
                })));
        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            if (!(screen instanceof final PauseScreen pause) || !pause.showsPauseMenu() || !LINK.overlayAllowed()) {
                return;
            }
            final List<AbstractWidget> widgets = Screens.getWidgets(screen);
            final int maxBottom = widgets.stream()
                    .mapToInt(widget -> widget.getY() + widget.getHeight())
                    .max()
                    .orElse(scaledHeight / 2 + 80);
            final boolean fitsBelow = maxBottom + 4 + PAUSE_BUTTON_HEIGHT <= scaledHeight - 4;
            final int x = fitsBelow ? (scaledWidth - PAUSE_BUTTON_WIDTH) / 2 : scaledWidth - PAUSE_BUTTON_WIDTH - 6;
            final int y = fitsBelow ? maxBottom + 4 : 6;
            widgets.add(net.minecraft.client.gui.components.Button.builder(
                            Component.translatable("nordtal-bridge.overlay.pause_button"),
                            b -> client.gui.setScreen(new OverlayMenu(LINK, screen)))
                    .bounds(x, y, PAUSE_BUTTON_WIDTH, PAUSE_BUTTON_HEIGHT)
                    .build());
        });
    }

    private static void saveOverlayPrefs(final Set<OverlayCategory> enabled) {
        try {
            OverlayPreferences.write(OVERLAY_PREFS, enabled);
        } catch (final IOException failure) {
            LOG.warn("area overlay preferences not saved: file={}", OVERLAY_PREFS, failure);
        }
    }

    private static void registerInputAndRendering() {
        ClientTickEvents.START_CLIENT_TICK.register(EditorClient::tick);
        ClientPreAttackCallback.EVENT.register(
                (client, player, clicks) -> EditorInput.blocksAttack(LINK.mode(), holdsBreezeRod(player)));
        AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) -> refuseAttack(player, level));
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) -> refuseAttack(player, level));
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> refuseUse(player, level));
        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> refuseUse(player, level));
        UseItemCallback.EVENT.register((player, level, hand) -> refuseUse(player, level));
        ClientHotbarScrollEvents.ALLOW.register((inventory, from, to, horizontal, vertical) -> {
            final AreaEditor editor = LINK.editor();
            return editor == null || !holdsPolygonTool(inventory.player) || !editor.scroll(vertical);
        });
        LevelRenderEvents.COLLECT_SUBMITS.register(context -> {
            if (!LINK.hasVisuals()) {
                return;
            }
            final Minecraft client = Minecraft.getInstance();
            if (LINK.mode() != SessionMode.NONE && client.gui.screen() == null && client.player != null) {
                updateHover(client, client.player);
            }
            AreaRenderer.submit(
                    LINK, context.submitNodeCollector(), context.poseStack(), context.levelState().cameraRenderState);
        });
        HudElementRegistry.attachElementAfter(
                VanillaHudElements.CROSSHAIR,
                Identifier.fromNamespaceAndPath("nordtal-bridge", "editor_hint"),
                EditorClient::hint);
    }

    private static void send(final AreaProtocol.Message message) {
        if (ClientPlayNetworking.canSend(AreaPayload.TYPE)) {
            ClientPlayNetworking.send(new AreaPayload(AreaProtocol.encode(message)));
        }
    }

    private static boolean holdsBreezeRod(final Player player) {
        return player.getMainHandItem().is(Items.BREEZE_ROD);
    }

    private static boolean holdsPolygonTool(final Player player) {
        return LINK.mode() == SessionMode.POLYGON_EDITOR && holdsBreezeRod(player);
    }

    private static InteractionResult refuseAttack(final Player player, final Level level) {
        return level.isClientSide() && EditorInput.blocksAttack(LINK.mode(), holdsBreezeRod(player))
                ? InteractionResult.FAIL
                : InteractionResult.PASS;
    }

    private static InteractionResult refuseUse(final Player player, final Level level) {
        return level.isClientSide() && EditorInput.blocksUse(LINK.mode(), holdsBreezeRod(player))
                ? InteractionResult.FAIL
                : InteractionResult.PASS;
    }

    private static void tick(final Minecraft client) {
        final ResourceKey<Level> currentDimension = client.level == null ? null : client.level.dimension();
        if (lastDimension != null && !lastDimension.equals(currentDimension)) {
            LINK.onDimensionChanged();
            aimedExceptionBlock = null;
        }
        lastDimension = currentDimension;
        final LocalPlayer player = client.player;
        if (player == null || client.gui.screen() != null) {
            aimedExceptionBlock = null;
            return;
        }
        if (overlayKey != null) {
            while (overlayKey.consumeClick()) {
                if (LINK.overlayAllowed()) {
                    client.gui.setScreen(new OverlayMenu(LINK, null));
                    return;
                }
            }
        }
        if (LINK.mode() == SessionMode.NONE) {
            aimedExceptionBlock = null;
            return;
        }
        if (LINK.mode() == SessionMode.POLYGON_EDITOR) {
            aimedExceptionBlock = null;
            tickPolygonEditor(client, player);
        } else if (LINK.mode() == SessionMode.SPAWN_EXCEPTIONS) {
            tickSpawnExceptions(client, player);
        }
    }

    private static void tickPolygonEditor(final Minecraft client, final LocalPlayer player) {
        final AreaEditor editor = LINK.editor();
        if (editor == null || !holdsPolygonTool(player)) {
            return;
        }
        // Taken before the game reads them, so no click reaches a block while the rod is held.
        while (client.options.keyUse.consumeClick()) {
            lookPolygon(client, player, editor);
            if (editor.rightClick() == AreaEditor.Outcome.OPEN_MENU) {
                client.gui.setScreen(new EditorMenu(LINK, () -> notifyCancelled(player)));
                return;
            }
        }
        while (client.options.keyAttack.consumeClick()) {
            lookPolygon(client, player, editor);
            if (editor.leftClick() == AreaEditor.Outcome.TOO_FEW_CORNERS) {
                player.sendOverlayMessage(
                        Component.translatable("nordtal-bridge.editor.too_few_corners", AreaEditor.MIN_CORNERS));
            }
        }
    }

    private static void tickSpawnExceptions(final Minecraft client, final LocalPlayer player) {
        final HitResult hit = player.pick(5.0, 1.0f, false);
        aimedExceptionBlock = hit.getType() == HitResult.Type.BLOCK && hit instanceof BlockHitResult block
                ? block.getBlockPos()
                : null;
        while (client.options.keyUse.consumeClick()) {
            final int hovered = LINK.hoveredBox();
            if (hovered >= 0 && hovered < LINK.boxes().size()) {
                final var box = LINK.boxes().get(hovered);
                LINK.toggleBlock(box.minX(), box.minY(), box.minZ());
                continue;
            }
            if (aimedExceptionBlock != null) {
                LINK.toggleBlock(aimedExceptionBlock.getX(), aimedExceptionBlock.getY(), aimedExceptionBlock.getZ());
            } else {
                client.gui.setScreen(new EditorMenu(LINK, () -> notifyCancelled(player)));
                return;
            }
        }
    }

    private static void notifyCancelled(final LocalPlayer player) {
        player.sendSystemMessage(Component.translatable("nordtal-bridge.editor.cancelled"));
    }

    private static void updateHover(final Minecraft client, final LocalPlayer player) {
        if (LINK.mode() == SessionMode.POLYGON_EDITOR && LINK.editor() != null && holdsPolygonTool(player)) {
            lookPolygon(client, player, LINK.editor());
        } else if (LINK.mode() == SessionMode.SPAWN_EXCEPTIONS) {
            final float partial = client.getDeltaTracker().getGameTimeDeltaPartialTick(true);
            final int hovered = AreaTargeting.boxTarget(
                            LINK.boxes(), player.getEyePosition(partial), player.getViewVector(partial))
                    .orElse(-1);
            LINK.setHoveredBox(hovered);
        }
    }

    private static void lookPolygon(final Minecraft client, final LocalPlayer player, final AreaEditor editor) {
        final float partial = client.getDeltaTracker().getGameTimeDeltaPartialTick(true);
        final Vec3 eye = player.getEyePosition(partial);
        final Vec3 direction = player.getViewVector(partial);
        final HitResult hit = player.pick(AreaTargeting.REACH, partial, false);
        Corner aimed = null;
        if (hit.getType() == HitResult.Type.BLOCK && hit instanceof BlockHitResult block) {
            aimed = new Corner(block.getBlockPos().getX(), block.getBlockPos().getZ());
        }
        editor.look(eye, direction, aimed);
    }

    private static List<Hint> activeHints(final LocalPlayer player) {
        if (LINK.mode() == SessionMode.POLYGON_EDITOR && LINK.editor() != null && holdsPolygonTool(player)) {
            return LINK.editor().hints();
        }
        if (LINK.mode() == SessionMode.SPAWN_EXCEPTIONS) {
            final boolean hasHoveredBox =
                    LINK.hoveredBox() >= 0 && LINK.hoveredBox() < LINK.boxes().size();
            return EditorInput.spawnExceptionHints(hasHoveredBox, aimedExceptionBlock != null);
        }
        return List.of();
    }

    private static void hint(final GuiGraphicsExtractor graphics, final DeltaTracker delta) {
        final Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.gui.screen() != null || LINK.mode() == SessionMode.NONE) {
            return;
        }
        final List<Hint> hints = activeHints(client.player);
        if (hints.isEmpty()) {
            return;
        }
        // One panel with the keys in a right-aligned column, so the actions start on one line under the crosshair.
        final List<Component> keys = hints.stream()
                .map(hint -> (Component) Component.translatable(
                        "nordtal-bridge.editor.button." + hint.button().name().toLowerCase(Locale.ROOT)))
                .toList();
        final List<Component> actions = hints.stream()
                .map(hint -> (Component) Component.translatable(
                        "nordtal-bridge.editor.action." + hint.action().name().toLowerCase(Locale.ROOT)))
                .toList();
        final int keyColumn = keys.stream().mapToInt(client.font::width).max().orElse(0);
        final int actionColumn =
                actions.stream().mapToInt(client.font::width).max().orElse(0);
        final int line = client.font.lineHeight + 3;
        final int width = keyColumn + HINT_COLUMN_GAP + actionColumn;
        final int left = graphics.guiWidth() / 2 - width / 2;
        final int top = graphics.guiHeight() / 2 + HINT_BELOW_CROSSHAIR;
        final int bottom = top + hints.size() * line - 3;
        graphics.fill(
                left - HINT_PAD_X, top - HINT_PAD_Y, left + width + HINT_PAD_X, bottom + HINT_PAD_Y, HINT_BACKDROP);
        final int rule = left + keyColumn + HINT_COLUMN_GAP / 2;
        graphics.fill(rule, top - 1, rule + 1, bottom + 1, HINT_RULE);
        for (int i = 0; i < hints.size(); i++) {
            final int y = top + i * line;
            graphics.text(
                    client.font, keys.get(i), left + keyColumn - client.font.width(keys.get(i)), y, HINT_KEY, true);
            graphics.text(client.font, actions.get(i), left + keyColumn + HINT_COLUMN_GAP, y, HINT_TEXT, true);
        }
    }
}
