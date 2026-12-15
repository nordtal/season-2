package eu.nordtal.season.bridgemod.area;

import eu.nordtal.season.areaprotocol.AreaProtocol.SessionMode;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/** The editor's small click menu: undo, redo, snapping and cancelling, which asks once more before it drops changes. */
final class EditorMenu extends Screen {

    private static final int WIDTH = 150;
    private static final int ROW = 22;
    private static final int PADDING = 8;
    private static final int PANEL = 0xC0101418;
    private static final int TEXT = 0xFFFFFFFF;

    private final ServerLink link;
    private final Runnable onCancel;
    private boolean confirming;
    private @Nullable Button undoButton;
    private @Nullable Button redoButton;

    EditorMenu(final ServerLink link, final Runnable onCancel) {
        super(Component.translatable("nordtal-bridge.editor.menu.title"));
        this.link = link;
        this.onCancel = onCancel;
    }

    private int rows() {
        if (confirming) {
            return 2;
        }
        return link.editor() != null ? 4 : 3;
    }

    @Override
    protected void init() {
        undoButton = null;
        redoButton = null;
        final int x = (width - WIDTH) / 2;
        int y = (height - rows() * ROW) / 2 + PADDING;
        if (confirming) {
            addRenderableWidget(Button.builder(Component.translatable("nordtal-bridge.editor.menu.discard"), b -> {
                        link.cancel();
                        onClose();
                        onCancel.run();
                    })
                    .bounds(x, y, WIDTH, 20)
                    .build());
            addRenderableWidget(Button.builder(Component.translatable("nordtal-bridge.editor.menu.keep"), b -> {
                        confirming = false;
                        rebuildWidgets();
                    })
                    .bounds(x, y + ROW, WIDTH, 20)
                    .build());
            return;
        }
        undoButton =
                addRenderableWidget(Button.builder(Component.translatable("nordtal-bridge.editor.menu.undo"), b -> {
                            link.undo();
                            refreshHistoryButtons();
                        })
                        .bounds(x, y, WIDTH, 20)
                        .build());
        y += ROW;
        redoButton =
                addRenderableWidget(Button.builder(Component.translatable("nordtal-bridge.editor.menu.redo"), b -> {
                            link.redo();
                            refreshHistoryButtons();
                        })
                        .bounds(x, y, WIDTH, 20)
                        .build());
        y += ROW;
        final AreaEditor editor = link.editor();
        if (editor != null) {
            addRenderableWidget(Button.builder(snappingLabel(editor), b -> {
                        editor.cycleSnapping();
                        rebuildWidgets();
                    })
                    .bounds(x, y, WIDTH, 20)
                    .build());
            y += ROW;
        }
        addRenderableWidget(Button.builder(Component.translatable("nordtal-bridge.editor.menu.cancel"), b -> {
                    confirming = true;
                    rebuildWidgets();
                })
                .bounds(x, y, WIDTH, 20)
                .build());
        refreshHistoryButtons();
    }

    @Override
    public void tick() {
        super.tick();
        if (link.mode() == SessionMode.NONE) {
            onClose();
            return;
        }
        refreshHistoryButtons();
    }

    private void refreshHistoryButtons() {
        if (undoButton != null) {
            undoButton.active = link.canUndo();
        }
        if (redoButton != null) {
            redoButton.active = link.canRedo();
        }
    }

    private static Component snappingLabel(final AreaEditor editor) {
        final String mode =
                "nordtal-bridge.editor.snapping." + editor.snapping().name().toLowerCase(Locale.ROOT);
        return Component.translatable("nordtal-bridge.editor.menu.snapping", Component.translatable(mode));
    }

    private int panelWidth() {
        int widest = WIDTH;
        if (confirming) {
            widest = Math.max(widest, font.width(Component.translatable("nordtal-bridge.editor.menu.confirm")));
            widest = Math.max(widest, font.width(Component.translatable("nordtal-bridge.editor.menu.confirm.detail")));
        } else {
            widest = Math.max(widest, font.width(title));
        }
        return widest + 2 * PADDING;
    }

    @Override
    public void extractBackground(
            final GuiGraphicsExtractor graphics, final int mouseX, final int mouseY, final float partialTick) {
        // The world stays sharp behind the menu, so the player sees what an undo changes.
        final int count = rows();
        final int panelWidth = panelWidth();
        final int x = (width - panelWidth) / 2;
        final int top = (height - count * ROW) / 2 - font.lineHeight - PADDING;
        final int bottom = (height + count * ROW) / 2 + PADDING;
        graphics.fill(x, top - (confirming ? font.lineHeight + 2 : 0), x + panelWidth, bottom, PANEL);
    }

    @Override
    public void extractRenderState(
            final GuiGraphicsExtractor graphics, final int mouseX, final int mouseY, final float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        final int count = rows();
        final int y = (height - count * ROW) / 2 - font.lineHeight + 2;
        if (confirming) {
            graphics.centeredText(
                    font,
                    Component.translatable("nordtal-bridge.editor.menu.confirm"),
                    width / 2,
                    y - font.lineHeight - 2,
                    TEXT);
            graphics.centeredText(
                    font, Component.translatable("nordtal-bridge.editor.menu.confirm.detail"), width / 2, y, TEXT);
        } else {
            graphics.centeredText(font, title, width / 2, y, TEXT);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
