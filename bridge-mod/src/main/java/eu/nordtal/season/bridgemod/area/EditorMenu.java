package eu.nordtal.season.bridgemod.area;

import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** The editor's small click menu: undo, redo, snapping and cancelling, which asks once more before it drops changes. */
final class EditorMenu extends Screen {

    private static final int WIDTH = 150;
    private static final int ROW = 22;
    private static final int PADDING = 8;
    private static final int PANEL = 0xC0101418;
    private static final int TEXT = 0xFFFFFFFF;

    private final AreaEditor editor;
    private final Runnable onCancel;
    private boolean confirming;

    EditorMenu(final AreaEditor editor, final Runnable onCancel) {
        super(Component.translatable("nordtal-bridge.editor.menu.title"));
        this.editor = editor;
        this.onCancel = onCancel;
    }

    @Override
    protected void init() {
        final int x = (width - WIDTH) / 2;
        final int rows = confirming ? 2 : 4;
        int y = (height - rows * ROW) / 2 + PADDING;
        if (confirming) {
            addRenderableWidget(Button.builder(Component.translatable("nordtal-bridge.editor.menu.discard"), b -> {
                        editor.cancel();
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
        final Button undo =
                addRenderableWidget(Button.builder(Component.translatable("nordtal-bridge.editor.menu.undo"), b -> {
                            editor.undo();
                            rebuildWidgets();
                        })
                        .bounds(x, y, WIDTH, 20)
                        .build());
        undo.active = editor.canUndo();
        y += ROW;
        final Button redo =
                addRenderableWidget(Button.builder(Component.translatable("nordtal-bridge.editor.menu.redo"), b -> {
                            editor.redo();
                            rebuildWidgets();
                        })
                        .bounds(x, y, WIDTH, 20)
                        .build());
        redo.active = editor.canRedo();
        y += ROW;
        addRenderableWidget(Button.builder(snappingLabel(), b -> {
                    editor.cycleSnapping();
                    rebuildWidgets();
                })
                .bounds(x, y, WIDTH, 20)
                .build());
        y += ROW;
        addRenderableWidget(Button.builder(Component.translatable("nordtal-bridge.editor.menu.cancel"), b -> {
                    confirming = true;
                    rebuildWidgets();
                })
                .bounds(x, y, WIDTH, 20)
                .build());
    }

    private Component snappingLabel() {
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
        final int rows = confirming ? 2 : 4;
        final int panelWidth = panelWidth();
        final int x = (width - panelWidth) / 2;
        final int top = (height - rows * ROW) / 2 - font.lineHeight - PADDING;
        final int bottom = (height + rows * ROW) / 2 + PADDING;
        graphics.fill(x, top - (confirming ? font.lineHeight + 2 : 0), x + panelWidth, bottom, PANEL);
    }

    @Override
    public void extractRenderState(
            final GuiGraphicsExtractor graphics, final int mouseX, final int mouseY, final float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        final int rows = confirming ? 2 : 4;
        final int y = (height - rows * ROW) / 2 - font.lineHeight + 2;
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
