package eu.nordtal.season.bridgemod.area;

import eu.nordtal.season.areaprotocol.AreaProtocol.OverlayCategory;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/** Compact bilingual checkbox dialog with color legend for toggling the four admin area overlay categories. */
final class OverlayMenu extends Screen {

    private static final int MIN_WIDTH = 176;
    private static final int ROW = 24;
    private static final int PADDING = 10;
    private static final int SWATCH_SIZE = 10;
    private static final int SWATCH_GAP = 6;
    private static final int DONE_GAP = 6;
    private static final int DONE_HEIGHT = 20;
    private static final int PANEL = 0xC8101418;
    private static final int SWATCH_BORDER = 0xFF0A0D10;
    private static final int TEXT = 0xFFFFFFFF;

    private final ServerLink link;
    private final @Nullable Screen parent;

    OverlayMenu(final ServerLink link, final @Nullable Screen parent) {
        super(Component.translatable("nordtal-bridge.overlay.title"));
        this.link = link;
        this.parent = parent;
    }

    @Override
    protected void init() {
        final int panelWidth = panelWidth();
        final int contentWidth = panelWidth - 2 * PADDING;
        final int left = (width - contentWidth) / 2;
        final int checkX = left + SWATCH_SIZE + SWATCH_GAP;
        final int top = rowsTop();
        final OverlayCategory[] categories = OverlayCategory.values();
        for (int i = 0; i < categories.length; i++) {
            final OverlayCategory category = categories[i];
            final int y = top + i * ROW;
            addRenderableWidget(Checkbox.builder(categoryLabel(category), font)
                    .pos(checkX, y)
                    .selected(link.isOverlayEnabled(category))
                    .onValueChange((box, selected) -> link.setOverlayCategory(category, selected))
                    .build());
        }
        final int doneY = top + categories.length * ROW + DONE_GAP;
        addRenderableWidget(Button.builder(Component.translatable("nordtal-bridge.overlay.done"), b -> onClose())
                .bounds(left, doneY, contentWidth, DONE_HEIGHT)
                .build());
    }

    @Override
    public void tick() {
        super.tick();
        if (!link.overlayAllowed()) {
            onClose();
        }
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.gui.setScreen(parent);
        }
    }

    private int rowsTop() {
        final int bodyHeight = OverlayCategory.values().length * ROW + DONE_GAP + DONE_HEIGHT;
        return (height - bodyHeight) / 2 + font.lineHeight / 2;
    }

    private int panelWidth() {
        int widest = Math.max(MIN_WIDTH, font.width(title));
        final int boxSize = Checkbox.getBoxSize(font);
        for (final OverlayCategory category : OverlayCategory.values()) {
            final int rowWidth = SWATCH_SIZE + SWATCH_GAP + boxSize + 6 + font.width(categoryLabel(category));
            widest = Math.max(widest, rowWidth);
        }
        return widest + 2 * PADDING;
    }

    private static Component categoryLabel(final OverlayCategory category) {
        return Component.translatable(
                "nordtal-bridge.overlay.category." + category.name().toLowerCase(Locale.ROOT));
    }

    @Override
    public void extractBackground(
            final GuiGraphicsExtractor graphics, final int mouseX, final int mouseY, final float partialTick) {
        // The world stays sharp behind the dialog so toggled areas appear and disappear immediately.
        final int panelWidth = panelWidth();
        final int x = (width - panelWidth) / 2;
        final int top = rowsTop() - font.lineHeight - PADDING - 4;
        final int bottom = rowsTop() + OverlayCategory.values().length * ROW + DONE_GAP + DONE_HEIGHT + PADDING;
        graphics.fill(x, top, x + panelWidth, bottom, PANEL);
    }

    @Override
    public void extractRenderState(
            final GuiGraphicsExtractor graphics, final int mouseX, final int mouseY, final float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        final int top = rowsTop();
        graphics.centeredText(font, title, width / 2, top - font.lineHeight - 6, TEXT);
        final int contentWidth = panelWidth() - 2 * PADDING;
        final int swatchX = (width - contentWidth) / 2;
        final int boxSize = Checkbox.getBoxSize(font);
        final OverlayCategory[] categories = OverlayCategory.values();
        for (int i = 0; i < categories.length; i++) {
            final int swatchY = top + i * ROW + (boxSize - SWATCH_SIZE) / 2;
            graphics.fill(
                    swatchX - 1, swatchY - 1, swatchX + SWATCH_SIZE + 1, swatchY + SWATCH_SIZE + 1, SWATCH_BORDER);
            graphics.fill(
                    swatchX, swatchY, swatchX + SWATCH_SIZE, swatchY + SWATCH_SIZE, 0xFF000000 | categories[i].color());
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
