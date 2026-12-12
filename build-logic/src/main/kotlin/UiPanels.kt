package eu.nordtal.season.build

import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/** Dimensions of in-game UI and NPC panels drawn from vanilla's `generic_54.png`. */
object UiPanelGeometry {
    /** One dialog panel size matching `DialogPanel` in `:pack-rendering`. */
    data class DialogSpec(
        val name: String,
        val width: Int,
        val height: Int,
    )

    /** Widest tile a dialog panel texture holds. */
    const val DIALOG_TILE = 256

    /** Ascent of every dialog panel glyph in `nordtal:ui_dialog_{shift}`. */
    const val DIALOG_ASCENT = 20

    /** Ascent of every chest panel glyph in `nordtal:gui`. */
    const val GUI_ASCENT = 13

    /** Width of every chest panel glyph in `nordtal:gui`. */
    const val GUI_WIDTH = VanillaWindow.WIDTH

    /** Height of a `nordtal:gui` chest panel for [rows] content rows. */
    fun guiHeight(rows: Int) = 114 + 18 * rows

    /** Width of every NPC dialogue panel, matching `DialogueScreen.WIDTH`. */
    const val NPC_PANEL_WIDTH = 300

    /** All 16 NPC dialogue panel heights declared in `glyphs.json` and `DialogueScreen.HEIGHTS`. */
    val NPC_PANEL_HEIGHTS = listOf(48, 51, 56, 58, 61, 66, 68, 70, 71, 76, 78, 80, 81, 88, 90, 100)

    /** Picture side, outer rim, recessed slot well side, frame side and padded texture height of `npc/portrait.png`. */
    const val NPC_PORTRAIT_PICTURE = 36
    const val NPC_PORTRAIT_RIM = 5
    const val NPC_PORTRAIT_WELL = NPC_PORTRAIT_PICTURE + 2
    const val NPC_PORTRAIT_FRAME = NPC_PORTRAIT_WELL + 2 * NPC_PORTRAIT_RIM
    const val NPC_PORTRAIT_HEIGHT = 64

    /** All 18 dialog panel sizes declared in `glyphs.json`. */
    val DIALOGS =
        listOf(
            DialogSpec("ride_list_42", 280, 42),
            DialogSpec("ride_list_62", 280, 62),
            DialogSpec("ride_list_82", 280, 82),
            DialogSpec("ride_list_102", 280, 102),
            DialogSpec("ride_list_122", 280, 122),
            DialogSpec("ride_list_33", 280, 33),
            DialogSpec("wide_161", 280, 161),
            DialogSpec("ride_161", 296, 161),
            DialogSpec("compact_116", 200, 116),
            DialogSpec("station_48", 200, 48),
            DialogSpec("station_57", 200, 57),
            DialogSpec("station_66", 200, 66),
            DialogSpec("station_78", 200, 78),
            DialogSpec("station_92", 200, 92),
            DialogSpec("objectives_124", 262, 124),
            DialogSpec("objectives_33", 262, 33),
            DialogSpec("duel_124", 206, 124),
            DialogSpec("wheel_158", 224, 158),
        )
}

/**
 * Draws every vanilla UI and NPC panel texture into [textures] from Minecraft's `generic_54.png`.
 * Produces all 17 dialog panels, the 18 x 18 slot sprite, `ui/gui/panel_1..6` and plain variants,
 * the 16 NPC dialogue panels and `npc/portrait.png`.
 */
@CacheableTask
abstract class DrawUiPanels : VanillaClientTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val npcDefaultBust: RegularFileProperty

    @get:OutputDirectory
    abstract val textures: DirectoryProperty

    init {
        description = "Draws dialog panels, NPC panels and portrait frame, slot sprite and gui panels."
    }

    @TaskAction
    fun draw() {
        val root = textures.get().asFile
        root.deleteRecursively()
        val vanilla = VanillaWindow.read(jar())
        writeDialogs(vanilla, root.resolve("assets/nordtal/textures/ui/kit").apply { mkdirs() })
        writeGuiPanels(vanilla, root.resolve("assets/nordtal/textures/ui/gui").apply { mkdirs() })
        writeNpcPanels(vanilla, root.resolve("assets/nordtal/textures/npc").apply { mkdirs() })
    }

    private fun writeNpcPanels(
        vanilla: BufferedImage,
        directory: File,
    ) {
        for (height in UiPanelGeometry.NPC_PANEL_HEIGHTS) {
            dialogTiles(vanilla, UiPanelGeometry.NPC_PANEL_WIDTH, height).forEachIndexed { index, tile ->
                ImageIO.write(tile, "png", File(directory, "panel_${height}_$index.png"))
            }
        }
        val bust = ImageIO.read(npcDefaultBust.get().asFile)
        ImageIO.write(npcPortrait(vanilla, bust), "png", File(directory, "portrait.png"))
    }

    private fun writeDialogs(
        vanilla: BufferedImage,
        directory: File,
    ) {
        for (spec in UiPanelGeometry.DIALOGS) {
            dialogPanelTiles(vanilla, spec.width, spec.height).forEachIndexed { index, tile ->
                ImageIO.write(tile, "png", File(directory, "dialog_${spec.name}_$index.png"))
            }
        }
        ImageIO.write(slotSprite(vanilla), "png", File(directory, "slot.png"))
    }

    private fun writeGuiPanels(
        vanilla: BufferedImage,
        directory: File,
    ) {
        for (rows in 1..6) {
            ImageIO.write(guiPanel(vanilla, rows, plain = false), "png", File(directory, "panel_$rows.png"))
            ImageIO.write(guiPanel(vanilla, rows, plain = true), "png", File(directory, "panel_${rows}_plain.png"))
        }
    }

    companion object {
        /** Slices a [width] by [height] vanilla window into tiles of at most [UiPanelGeometry.DIALOG_TILE] columns. */
        fun dialogTiles(
            vanilla: BufferedImage,
            width: Int,
            height: Int,
        ): List<BufferedImage> {
            val full = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
            VanillaWindow.window(vanilla, full, 0, width, height)
            return tiles(full)
        }

        /**
         * Slices a dialog panel as [dialogTiles] does, with the two rounded corners filled in the border's black where
         * a full-width body line's box reaches them: the box spans the panel from 2 inside its left edge to 3 inside its
         * right, and the panel drawn over the client's focus outline hides it only where it is opaque.
         */
        fun dialogPanelTiles(
            vanilla: BufferedImage,
            width: Int,
            height: Int,
        ): List<BufferedImage> {
            val full = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
            VanillaWindow.window(vanilla, full, 0, width, height)
            val border = full.getRGB(2, 0)
            full.setRGB(width - 3, 0, border)
            full.setRGB(2, height - 1, border)
            return tiles(full)
        }

        private fun tiles(full: BufferedImage): List<BufferedImage> {
            val width = full.width
            val height = full.height
            val tiles = mutableListOf<BufferedImage>()
            var offset = 0
            while (offset < width) {
                val tileWidth = minOf(UiPanelGeometry.DIALOG_TILE, width - offset)
                val tile = BufferedImage(tileWidth, height, BufferedImage.TYPE_INT_ARGB)
                VanillaWindow.copy(full, offset, 0, tile, 0, 0, tileWidth, height)
                tiles += tile
                offset += tileWidth
            }
            return tiles
        }

        /** Draws the 48 x 64 NPC avatar frame from [vanilla] with a 5 px rim, 38 x 38 slot well and 36 x 36 [picture]. */
        fun npcPortrait(
            vanilla: BufferedImage,
            picture: BufferedImage? = null,
        ): BufferedImage {
            val frame =
                BufferedImage(
                    UiPanelGeometry.NPC_PORTRAIT_FRAME,
                    UiPanelGeometry.NPC_PORTRAIT_HEIGHT,
                    BufferedImage.TYPE_INT_ARGB,
                )
            val rim = UiPanelGeometry.NPC_PORTRAIT_RIM
            val well = UiPanelGeometry.NPC_PORTRAIT_WELL
            val pictureOffset = rim + 1
            VanillaWindow.window(vanilla, frame, 0, UiPanelGeometry.NPC_PORTRAIT_FRAME, UiPanelGeometry.NPC_PORTRAIT_FRAME)
            VanillaWindow.slotWell(vanilla, frame, rim, rim, well, well)
            if (picture != null) {
                for (y in 0 until minOf(picture.height, UiPanelGeometry.NPC_PORTRAIT_PICTURE)) {
                    for (x in 0 until minOf(picture.width, UiPanelGeometry.NPC_PORTRAIT_PICTURE)) {
                        val argb = picture.getRGB(x, y)
                        val alpha = argb ushr 24
                        if (alpha == 255) {
                            frame.setRGB(pictureOffset + x, pictureOffset + y, argb)
                        } else if (alpha > 0) {
                            frame.setRGB(
                                pictureOffset + x,
                                pictureOffset + y,
                                sourceOver(frame.getRGB(pictureOffset + x, pictureOffset + y), argb),
                            )
                        }
                    }
                }
            }
            return frame
        }

        private fun sourceOver(
            below: Int,
            top: Int,
        ): Int {
            val a = (top ushr 24) / 255.0
            val b = (below ushr 24) / 255.0 * (1.0 - a)
            val out = a + b
            if (out == 0.0) return 0
            var argb = Math.round(out * 255.0).toInt() shl 24
            for (shift in intArrayOf(0, 8, 16)) {
                val c = ((top ushr shift and 0xFF) * a + (below ushr shift and 0xFF) * b) / out
                argb = argb or (Math.round(c).toInt() shl shift)
            }
            return argb
        }

        /** Extracts vanilla's 18 x 18 slot frame from [vanilla]. */
        fun slotSprite(vanilla: BufferedImage): BufferedImage {
            val image = BufferedImage(VanillaWindow.SLOT_SIZE, VanillaWindow.SLOT_SIZE, BufferedImage.TYPE_INT_ARGB)
            VanillaWindow.slot(vanilla, image, 0, 0)
            return image
        }

        /** Draws a `nordtal:gui` chest panel for [rows] content rows, with content slots unless [plain]. */
        fun guiPanel(
            vanilla: BufferedImage,
            rows: Int,
            plain: Boolean,
        ): BufferedImage {
            val height = UiPanelGeometry.guiHeight(rows)
            val image = BufferedImage(UiPanelGeometry.GUI_WIDTH, height, BufferedImage.TYPE_INT_ARGB)
            VanillaWindow.window(vanilla, image, 0, UiPanelGeometry.GUI_WIDTH, height)
            for (column in 0 until 9) {
                for (row in 0 until 3) VanillaWindow.slot(vanilla, image, 7 + 18 * column, 30 + 18 * rows + 18 * row)
                VanillaWindow.slot(vanilla, image, 7 + 18 * column, 88 + 18 * rows)
                if (!plain) for (row in 0 until rows) VanillaWindow.slot(vanilla, image, 7 + 18 * column, 17 + 18 * row)
            }
            return image
        }
    }
}
