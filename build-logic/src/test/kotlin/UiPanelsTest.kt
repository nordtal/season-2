package eu.nordtal.season.build

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import java.io.File

class UiPanelsTest {
    @Test
    fun glyphsJsonDeclaresAllEighteenDialogPanelsAtTheSizesTheBuildDraws() {
        val root = File(System.getProperty("nordtal.resourcePack"))
        val dialog = GlyphAllocation.read(root.resolve("glyphs.json")).fonts.single { it.id == "nordtal:ui_dialog_{shift}" }
        val glyphs = dialog.blocks.flatMap { it.glyphs }
        val expectedTiles =
            UiPanelGeometry.DIALOGS
                .flatMap { spec ->
                    val count = (spec.width + UiPanelGeometry.DIALOG_TILE - 1) / UiPanelGeometry.DIALOG_TILE
                    (0 until count).map { index -> "nordtal:ui/kit/dialog_${spec.name}_$index.png" to spec.height }
                }.toMap()
        assertEquals(expectedTiles.size, glyphs.size)
        for (glyph in glyphs) {
            assertEquals(expectedTiles[glyph.texture], glyph.height, glyph.texture)
            assertEquals(UiPanelGeometry.DIALOG_ASCENT, glyph.ascent, glyph.texture)
        }
    }

    @Test
    fun glyphsJsonDeclaresGuiPanelsAtVanillaChestHeights() {
        val root = File(System.getProperty("nordtal.resourcePack"))
        val gui = GlyphAllocation.read(root.resolve("glyphs.json")).fonts.single { it.id == "nordtal:gui" }
        val panels = gui.blocks.flatMap { it.glyphs }.filter { it.texture.startsWith("nordtal:ui/gui/panel_") }
        assertEquals(12, panels.size)
        for (glyph in panels) {
            val rows = Regex("panel_([1-6])(_plain)?\\.png").find(glyph.texture)!!.groupValues[1].toInt()
            assertEquals(UiPanelGeometry.guiHeight(rows), glyph.height, glyph.texture)
            assertEquals(UiPanelGeometry.GUI_ASCENT, glyph.ascent, glyph.texture)
        }
    }

    @Test
    fun dialogTilesMatchGeneric54CornersEdgesAndFillPixelForPixel() {
        val vanilla = syntheticGeneric54()
        for (spec in UiPanelGeometry.DIALOGS) {
            val tiles = DrawUiPanels.dialogTiles(vanilla, spec.width, spec.height)
            assertEquals(spec.width, tiles.sumOf { it.width }, spec.name)
            tiles.forEach { tile ->
                assertEquals(spec.height, tile.height, spec.name)
                assertTrue(tile.width <= UiPanelGeometry.DIALOG_TILE, spec.name)
            }
            val first = tiles.first()
            val last = tiles.last()
            for (y in 0 until VanillaWindow.EDGE) {
                for (x in 0 until VanillaWindow.EDGE) {
                    assertEquals(vanilla.getRGB(x, y), first.getRGB(x, y), "${spec.name} TL ($x,$y)")
                    assertEquals(
                        vanilla.getRGB(VanillaWindow.WIDTH - VanillaWindow.EDGE + x, y),
                        last.getRGB(last.width - VanillaWindow.EDGE + x, y),
                        "${spec.name} TR ($x,$y)",
                    )
                    assertEquals(
                        vanilla.getRGB(x, VanillaWindow.HEIGHT - VanillaWindow.EDGE + y),
                        first.getRGB(x, spec.height - VanillaWindow.EDGE + y),
                        "${spec.name} BL ($x,$y)",
                    )
                    assertEquals(
                        vanilla.getRGB(VanillaWindow.WIDTH - VanillaWindow.EDGE + x, VanillaWindow.HEIGHT - VanillaWindow.EDGE + y),
                        last.getRGB(last.width - VanillaWindow.EDGE + x, spec.height - VanillaWindow.EDGE + y),
                        "${spec.name} BR ($x,$y)",
                    )
                }
            }
        }
    }

    @Test
    fun dialogPanelsFillTheTwoCornersAFullWidthBoxReachesAndKeepEveryOtherPixel() {
        val vanilla = syntheticGeneric54()
        vanilla.setRGB(VanillaWindow.WIDTH - 3, 0, 0)
        vanilla.setRGB(2, VanillaWindow.HEIGHT - 1, 0)
        for (spec in UiPanelGeometry.DIALOGS) {
            val window = DrawUiPanels.dialogTiles(vanilla, spec.width, spec.height)
            val panel = DrawUiPanels.dialogPanelTiles(vanilla, spec.width, spec.height)
            val border = window.first().getRGB(2, 0)
            assertEquals(0, window.last().getRGB(window.last().width - 3, 0), "${spec.name} open top right")
            assertEquals(0, window.first().getRGB(2, spec.height - 1), "${spec.name} open bottom left")
            var offset = 0
            for ((index, tile) in panel.withIndex()) {
                for (y in 0 until spec.height) {
                    for (x in 0 until tile.width) {
                        val column = offset + x
                        val corner = (column == spec.width - 3 && y == 0) || (column == 2 && y == spec.height - 1)
                        val expected = if (corner) border else window[index].getRGB(x, y)
                        assertEquals(expected, tile.getRGB(x, y), "${spec.name} ($column,$y)")
                    }
                }
                offset += tile.width
            }
        }
    }

    @Test
    fun guiPanelsUseVanillaCornersAndPlaceContentSlotsOnlyOnNonPlainVariants() {
        val vanilla = syntheticGeneric54()
        val fill = vanilla.getRGB(10, 10)
        val slotBorder = vanilla.getRGB(VanillaWindow.SLOT_X, VanillaWindow.SLOT_Y)
        for (rows in 1..6) {
            val framed = DrawUiPanels.guiPanel(vanilla, rows, plain = false)
            val plain = DrawUiPanels.guiPanel(vanilla, rows, plain = true)
            assertEquals(UiPanelGeometry.GUI_WIDTH, framed.width)
            assertEquals(UiPanelGeometry.guiHeight(rows), framed.height)
            assertEquals(slotBorder, framed.getRGB(7, 17), "panel_$rows content slot")
            assertEquals(fill, plain.getRGB(7, 17), "panel_${rows}_plain has no content slot")
            assertEquals(slotBorder, plain.getRGB(7, 30 + 18 * rows), "panel_${rows}_plain keeps inventory slot")
            assertEquals(slotBorder, plain.getRGB(7, 88 + 18 * rows), "panel_${rows}_plain keeps hotbar slot")
        }
    }

    @Test
    fun npcPanelsAndPortraitMatchGeneric54CornersEdgesAndSlotWell() {
        val vanilla = syntheticGeneric54()
        for (height in UiPanelGeometry.NPC_PANEL_HEIGHTS) {
            val tiles = DrawUiPanels.dialogTiles(vanilla, UiPanelGeometry.NPC_PANEL_WIDTH, height)
            assertEquals(2, tiles.size, "height $height splits into two tiles")
            assertEquals(256, tiles[0].width)
            assertEquals(44, tiles[1].width)
            for (y in 0 until VanillaWindow.EDGE) {
                for (x in 0 until VanillaWindow.EDGE) {
                    assertEquals(vanilla.getRGB(x, y), tiles[0].getRGB(x, y), "panel_$height TL ($x,$y)")
                    assertEquals(
                        vanilla.getRGB(VanillaWindow.WIDTH - VanillaWindow.EDGE + x, y),
                        tiles[1].getRGB(tiles[1].width - VanillaWindow.EDGE + x, y),
                        "panel_$height TR ($x,$y)",
                    )
                    assertEquals(
                        vanilla.getRGB(x, VanillaWindow.HEIGHT - VanillaWindow.EDGE + y),
                        tiles[0].getRGB(x, height - VanillaWindow.EDGE + y),
                        "panel_$height BL ($x,$y)",
                    )
                    assertEquals(
                        vanilla.getRGB(VanillaWindow.WIDTH - VanillaWindow.EDGE + x, VanillaWindow.HEIGHT - VanillaWindow.EDGE + y),
                        tiles[1].getRGB(tiles[1].width - VanillaWindow.EDGE + x, height - VanillaWindow.EDGE + y),
                        "panel_$height BR ($x,$y)",
                    )
                }
            }
        }
        val portrait = DrawUiPanels.npcPortrait(vanilla)
        assertEquals(UiPanelGeometry.NPC_PORTRAIT_FRAME, portrait.width)
        assertEquals(UiPanelGeometry.NPC_PORTRAIT_HEIGHT, portrait.height)
        for (y in 0 until VanillaWindow.EDGE) {
            for (x in 0 until VanillaWindow.EDGE) {
                assertEquals(vanilla.getRGB(x, y), portrait.getRGB(x, y), "portrait TL ($x,$y)")
                assertEquals(
                    vanilla.getRGB(VanillaWindow.WIDTH - VanillaWindow.EDGE + x, y),
                    portrait.getRGB(UiPanelGeometry.NPC_PORTRAIT_FRAME - VanillaWindow.EDGE + x, y),
                    "portrait TR ($x,$y)",
                )
                assertEquals(
                    vanilla.getRGB(x, VanillaWindow.HEIGHT - VanillaWindow.EDGE + y),
                    portrait.getRGB(x, UiPanelGeometry.NPC_PORTRAIT_FRAME - VanillaWindow.EDGE + y),
                    "portrait BL ($x,$y)",
                )
                assertEquals(
                    vanilla.getRGB(VanillaWindow.WIDTH - VanillaWindow.EDGE + x, VanillaWindow.HEIGHT - VanillaWindow.EDGE + y),
                    portrait.getRGB(
                        UiPanelGeometry.NPC_PORTRAIT_FRAME - VanillaWindow.EDGE + x,
                        UiPanelGeometry.NPC_PORTRAIT_FRAME - VanillaWindow.EDGE + y,
                    ),
                    "portrait BR ($x,$y)",
                )
            }
        }
        val rim = UiPanelGeometry.NPC_PORTRAIT_RIM
        val wellEnd = rim + UiPanelGeometry.NPC_PORTRAIT_WELL - 1
        assertEquals(vanilla.getRGB(VanillaWindow.SLOT_X, VanillaWindow.SLOT_Y), portrait.getRGB(rim, rim))
        assertEquals(vanilla.getRGB(VanillaWindow.SLOT_X + 1, VanillaWindow.SLOT_Y + 1), portrait.getRGB(24, 24))
        assertEquals(
            vanilla.getRGB(VanillaWindow.SLOT_X + VanillaWindow.SLOT_SIZE - 1, VanillaWindow.SLOT_Y + VanillaWindow.SLOT_SIZE - 1),
            portrait.getRGB(wellEnd, wellEnd),
        )
        val solid = BufferedImage(UiPanelGeometry.NPC_PORTRAIT_PICTURE, UiPanelGeometry.NPC_PORTRAIT_PICTURE, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until solid.height) for (x in 0 until solid.width) solid.setRGB(x, y, 0xFF112233.toInt())
        val filled = DrawUiPanels.npcPortrait(vanilla, solid)
        assertEquals(vanilla.getRGB(VanillaWindow.SLOT_X, VanillaWindow.SLOT_Y), filled.getRGB(rim, rim), "slot top-left bevel stays clear")
        assertEquals(
            vanilla.getRGB(VanillaWindow.SLOT_X + VanillaWindow.SLOT_SIZE - 1, VanillaWindow.SLOT_Y + VanillaWindow.SLOT_SIZE - 1),
            filled.getRGB(wellEnd, wellEnd),
            "slot bottom-right bevel stays clear",
        )
        assertEquals(0xFF112233.toInt(), filled.getRGB(rim + 1, rim + 1))
        assertEquals(0, portrait.getRGB(24, 52), "padding below portrait frame stays clear")
    }

    @Test
    fun slotSpriteMatchesGeneric54SlotPixelForPixel() {
        val vanilla = syntheticGeneric54()
        val slot = DrawUiPanels.slotSprite(vanilla)
        assertEquals(18, slot.width)
        assertEquals(18, slot.height)
        for (y in 0 until 18) {
            for (x in 0 until 18) {
                assertEquals(vanilla.getRGB(VanillaWindow.SLOT_X + x, VanillaWindow.SLOT_Y + y), slot.getRGB(x, y))
            }
        }
    }

    private fun syntheticGeneric54(): BufferedImage {
        val image = BufferedImage(VanillaWindow.WIDTH, VanillaWindow.HEIGHT, BufferedImage.TYPE_INT_ARGB)
        val black = 0xFF000000.toInt()
        val white = 0xFFFFFFFF.toInt()
        val fill = 0xFFC6C6C6.toInt()
        val shade = 0xFF555555.toInt()
        val slotDark = 0xFF373737.toInt()
        val slotMid = 0xFF8B8B8B.toInt()
        for (y in 0 until VanillaWindow.HEIGHT) {
            for (x in 0 until VanillaWindow.WIDTH) {
                val color =
                    when {
                        x == 0 || y == 0 || x == VanillaWindow.WIDTH - 1 || y == VanillaWindow.HEIGHT - 1 -> black
                        x <= 2 || y <= 2 -> white
                        x >= VanillaWindow.WIDTH - 3 || y >= VanillaWindow.HEIGHT - 3 -> shade
                        else -> fill
                    }
                image.setRGB(x, y, color)
            }
        }
        for (dy in 0 until 18) {
            for (dx in 0 until 18) {
                val color =
                    when {
                        dx == 0 || dy == 0 -> slotDark
                        dx == 17 || dy == 17 -> white
                        else -> slotMid
                    }
                image.setRGB(VanillaWindow.SLOT_X + dx, VanillaWindow.SLOT_Y + dy, color)
            }
        }
        return image
    }
}
