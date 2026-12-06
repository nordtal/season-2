package eu.nordtal.season.stewardagent.gamedata;

import eu.nordtal.season.database.game.GameDataStore;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;

/** Every item's icon in one PNG, {@value #COLUMNS} to a row, with the slot of each. */
final class IconSheet {

    /** Icons to a row: 1024 pixels wide. */
    static final int COLUMNS = 32;

    private IconSheet() {}

    /**
     * Draws {@code items} from {@code assets}, then each of {@code advancements} whose icon carries banner patterns.
     */
    static GameDataStore.Icons draw(
            final AssetSource assets, final List<String> items, final List<String> advancements) {
        return draw(assets, items, List.of(), advancements);
    }

    /** Draws {@code items}, vanilla {@code blocks} under {@code block:} slots, and patterned {@code advancements}. */
    static GameDataStore.Icons draw(
            final AssetSource assets,
            final List<String> items,
            final List<String> blocks,
            final List<String> advancements) {
        final IconPainter painter = new IconPainter(assets);
        final List<BufferedImage> icons = new ArrayList<>();
        final Map<String, Integer> slots = new LinkedHashMap<>();
        for (final String item : items) {
            final BufferedImage icon = painter.paint(item);
            if (icon != null) {
                slots.put(item, icons.size());
                icons.add(icon);
            }
        }
        for (final String block : blocks) {
            final BufferedImage icon = painter.paintBlock(block);
            if (icon == null) {
                continue;
            }
            final Integer itemSlot = slots.get(block);
            if (itemSlot != null && sameImage(icons.get(itemSlot), icon)) {
                continue;
            }
            slots.put("block:" + block, icons.size());
            icons.add(icon);
        }
        for (final String advancement : advancements) {
            final AdvancementIcon shown = AdvancementIcon.of(assets, advancement);
            final BufferedImage icon = shown == null ? null : painter.paint(shown.item(), shown.patterns());
            if (icon != null) {
                slots.put(advancement, icons.size());
                icons.add(icon);
            }
        }
        final int rows = Math.max(1, (icons.size() + COLUMNS - 1) / COLUMNS);
        final BufferedImage sheet =
                new BufferedImage(COLUMNS * Raster.ICON, rows * Raster.ICON, BufferedImage.TYPE_INT_ARGB);
        for (int slot = 0; slot < icons.size(); slot++) {
            sheet.getGraphics()
                    .drawImage(icons.get(slot), (slot % COLUMNS) * Raster.ICON, (slot / COLUMNS) * Raster.ICON, null);
        }
        final ByteArrayOutputStream png = new ByteArrayOutputStream();
        try {
            ImageIO.write(sheet, "png", png);
        } catch (final IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return new GameDataStore.Icons(png.toByteArray(), COLUMNS, slots, Painter.id());
    }

    private static boolean sameImage(final BufferedImage first, final BufferedImage second) {
        if (first.getWidth() != second.getWidth() || first.getHeight() != second.getHeight()) {
            return false;
        }
        for (int y = 0; y < first.getHeight(); y++) {
            for (int x = 0; x < first.getWidth(); x++) {
                if (first.getRGB(x, y) != second.getRGB(x, y)) {
                    return false;
                }
            }
        }
        return true;
    }
}
