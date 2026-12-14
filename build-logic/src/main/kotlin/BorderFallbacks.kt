package eu.nordtal.season.build

import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Generates shader-pack border wall fallback textures, animations, models and item definitions deterministically.
 * Veil opacity varies continuously, and every sampled UV corner carries a marker for core/item.vsh.
 */
object BorderFallbacks {
    /** Constant item tint shared by all body, top, bottom and sky fallback faces. */
    const val FALLBACK_TINT = 0xFEFFFD

    /** Marker RGB stamped at UV corners of animated particle sheets (alpha 0). */
    const val PARTICLE_MARKER_RGB = 0xF0F5FE

    /** Constant item tint of the Overworld flight snowfall overlay. */
    const val SKY_SNOW_TINT = 0xB8DCFF

    /** Widths in blocks supported by fallback strip models. */
    val WIDTHS = listOf(1, 2, 4, 8)

    /** Number of horizontal distance alpha tiers baked into fallback textures. */
    const val TIER_COUNT = 8

    /** Body depth classes in blocks for Overworld grounded fallbacks. */
    val GROUND_DEPTHS = listOf(10, 16, 24, 30)

    /** Body depth classes in blocks for End grounded fallbacks. */
    val END_GROUND_DEPTHS = listOf(8, 12, 16)

    /** Below-foot bridging depth extensions in blocks for Nether grounded fallbacks. */
    val NETHER_EXTENSIONS = listOf(0, 4, 8, 16, 24, 28)

    private const val BOTTOM_FADE_BLOCKS = 14
    private const val CREST_WIDTH = 128
    private const val END_CREST_MIST = 0xAA92EE
    private const val END_BOTTOM_MIST = 0x5E4CB8
    private const val END_DISSOLVE_BAND = 50.0
    private val BAYER4 = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)
    private const val SNOW_W = 128
    private const val SNOW_H = 128
    private const val SNOW_FRAMES = 64
    private const val EMBER_W = 128
    private const val EMBER_H = 128
    private const val SMALL_PARTICLE_W = 64
    private const val SMALL_PARTICLE_H = 64
    private const val EMBER_FRAMES = 32
    private const val MOTE_FRAMES = 24

    /** Distance of particle faces in front of each side of the body, in model units (inside shader shadow bias). */
    private const val PARTICLE_Z = 0.015

    private val LARGE_PARTICLE_MARKER_X = intArrayOf(0, 15, 16, 31, 32, 47, 48, 63, 64, 79, 80, 95, 96, 111, 112, 127)
    private val SNOW_MARKER_Y = intArrayOf(0, SNOW_H - 1)
    private val EMBER_MARKER_Y = intArrayOf(0, EMBER_H - 1)
    private val SMALL_PARTICLE_MARKER_X = intArrayOf(0, 7, 8, 15, 16, 23, 24, 31, 32, 39, 40, 47, 48, 55, 56, 63)
    private val SMALL_PARTICLE_MARKER_Y = intArrayOf(0, SMALL_PARTICLE_H - 1)

    private fun bodyWidth(look: LookSpec): Int = 128

    private fun bodyTileHeight(): Int = 128

    private fun bodyMarkerX(w: Int): IntArray {
        val step = w / 8
        return IntArray(16) { idx -> if (idx % 2 == 0) (idx / 2) * step else ((idx / 2) + 1) * step - 1 }
    }

    private data class LookSpec(
        val name: String,
        val shades: IntArray,
        val light: Int,
        val mist: Int,
        val markerRgb: Int,
        val particleTint: Int,
        val particleSheet: String?,
        val tiers: IntArray,
        val topBlocks: Int,
        val jaggedTop: Boolean,
        val hasBottomFade: Boolean,
        val starRgb: Int?,
        val seed: Int,
    )

    private val LOOKS =
        listOf(
            LookSpec(
                name = "field",
                shades = intArrayOf(0x4688FA, 0x62A4FF, 0x90C4FF),
                light = 0xD8ECFF,
                mist = 0x80BAFF,
                markerRgb = 0x62A4FE,
                particleTint = SKY_SNOW_TINT,
                particleSheet = null,
                tiers = intArrayOf(132, 142, 154, 170, 190, 204, 166, 92),
                topBlocks = 7,
                jaggedTop = true,
                hasBottomFade = false,
                starRgb = null,
                seed = 101,
            ),
            LookSpec(
                name = "nether",
                shades = intArrayOf(0xDC4C18, 0xF86E22, 0xFF9838),
                light = 0xFFC668,
                mist = 0xF0782C,
                markerRgb = 0xF86E23,
                particleTint = 0xFFD8A0,
                particleSheet = "nether_embers",
                tiers = intArrayOf(218, 222, 226, 228, 224, 212, 160, 82),
                topBlocks = 7,
                jaggedTop = false,
                hasBottomFade = false,
                starRgb = null,
                seed = 202,
            ),
            LookSpec(
                name = "end",
                shades = intArrayOf(0x5E4CC4, 0x7662DC, 0x927EF0),
                light = 0xB8A6FF,
                mist = 0x826EE0,
                markerRgb = 0x7662DD,
                particleTint = 0xE8E2FF,
                particleSheet = "end_motes",
                tiers = intArrayOf(154, 144, 134, 122, 108, 92, 72, 48),
                topBlocks = 10,
                jaggedTop = false,
                hasBottomFade = true,
                starRgb = 0xF4F0FF,
                seed = 303,
            ),
        )

    /** Body-palette marker RGB of every look, which core/item.vsh matches on faces with [FALLBACK_TINT]. */
    val BODY_MARKER_RGBS: List<Int> = LOOKS.map { it.markerRgb }

    /** Particle tint of every look's ground and sky items, which core/item.vsh matches with particle markers. */
    val PARTICLE_TINTS: List<Int> = LOOKS.map { it.particleTint } + SKY_SNOW_TINT

    /** Writes all generated border fallback textures, animations, models and item definitions under [root]. */
    fun generate(root: File) {
        val texDir = root.resolve("assets/nordtal/textures/item/border").apply { mkdirs() }
        val modelDir = root.resolve("assets/nordtal/models/item/border").apply { mkdirs() }
        val itemDir = root.resolve("assets/nordtal/items/border").apply { mkdirs() }

        generateParticleTextures(texDir)
        for (look in LOOKS) {
            generateLookTextures(look, texDir)
            generateLookModelsAndItems(look, modelDir, itemDir)
        }
        generateSkySnowModelsAndItems(modelDir, itemDir)
    }

    private fun generateParticleTextures(texDir: File) {
        writeSheet(texDir, "snow", drawSnow(fadeTop = false, far = false), SNOW_W, SNOW_H, SNOW_FRAMES, frametime = 1, interpolate = false)
        writeSheet(
            texDir,
            "snow_fade",
            drawSnow(fadeTop = true, far = false),
            SNOW_W,
            SNOW_H,
            SNOW_FRAMES,
            frametime = 1,
            interpolate = false,
        )
        writeSheet(
            texDir,
            "snow_far",
            drawSnow(fadeTop = false, far = true),
            SNOW_W,
            SNOW_H,
            SNOW_FRAMES,
            frametime = 1,
            interpolate = false,
        )
        writeSheet(
            texDir,
            "snow_far_fade",
            drawSnow(fadeTop = true, far = true),
            SNOW_W,
            SNOW_H,
            SNOW_FRAMES,
            frametime = 1,
            interpolate = false,
        )
        writeSheet(texDir, "nether_embers", drawEmbers(), EMBER_W, EMBER_H, EMBER_FRAMES, frametime = 3, interpolate = true)
        writeSheet(texDir, "end_motes", drawEndMotes(), SMALL_PARTICLE_W, SMALL_PARTICLE_H, MOTE_FRAMES, frametime = 4, interpolate = true)
    }

    private fun writeSheet(
        texDir: File,
        name: String,
        sheet: BufferedImage,
        frameW: Int,
        frameH: Int,
        frames: Int,
        frametime: Int,
        interpolate: Boolean,
    ) {
        check(sheet.width == frameW && sheet.height == frameH * frames)
        writePng(sheet, File(texDir, "$name.png"))
        writeMcmeta(File(texDir, "$name.png.mcmeta"), frametime, frameW, frameH, interpolate)
    }

    private fun generateLookTextures(
        look: LookSpec,
        texDir: File,
    ) {
        for (tier in 0 until TIER_COUNT) {
            val alpha = look.tiers[tier]
            writeVeilTextures(look, texDir, "t$tier", alpha, alpha)
        }
        for ((near, far) in rampTiers()) {
            writeVeilTextures(look, texDir, "r${near}_$far", look.tiers[near], look.tiers.getOrElse(far) { 0 })
        }
    }

    private fun rampTiers(): List<Pair<Int, Int>> = (0 until TIER_COUNT).map { near -> near to (near + 1) }

    private fun writeVeilTextures(
        look: LookSpec,
        texDir: File,
        suffix: String,
        near: Int,
        far: Int,
    ) {
        val columns = columnAlphas(bodyWidth(look), near, far)
        val nether = look.name == "nether"
        val body = drawBody(look, columns, groundFeather = nether)
        writeVeilPng(body, File(texDir, "${look.name}_body_$suffix.png"))
        writeVeilPng(drawTopFade(look, columnAlphas(CREST_WIDTH, near, far), body), File(texDir, "${look.name}_top_$suffix.png"))
        val skyColumns = if (nether) columnAlphas(32, near, far) else columnAlphas(64, near, far)
        val sky = if (nether) drawBody(look, skyColumns, groundFeather = false) else body
        if (nether) writeVeilPng(sky, File(texDir, "nether_sky_$suffix.png"))
        writeVeilPng(drawSkyFade(look, skyColumns, sky), File(texDir, "${look.name}_fade_$suffix.png"))
        if (look.hasBottomFade) {
            writeVeilPng(drawBottomFade(look, columnAlphas(64, near, far), body), File(texDir, "${look.name}_bottom_$suffix.png"))
        }
    }

    private fun columnAlphas(
        w: Int,
        near: Int,
        far: Int,
    ): DoubleArray =
        DoubleArray(w) { x ->
            val t = joinedColumn(x, w / 8).toDouble() / (w - 1)
            val fraction = if (far == 0) smoothstep(0.0, 1.0, t) else t
            near + (far - near) * fraction
        }

    /** Makes both texels straddling a UV split share the same sample. */
    private fun joinedColumn(
        x: Int,
        step: Int,
    ): Int = if (x != 0 && x % step == 0) x - 1 else x

    private fun tileColumn(
        x: Int,
        w: Int,
        step: Int,
    ): Int = if (x == w - 1) 0 else joinedColumn(x, step)

    private fun outerWispFactor(
        look: LookSpec,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        step: Int,
    ): Double {
        if (x !in 1 until (w - 1)) return 1.0
        val jx = joinedColumn(x, step)
        val t = jx.toDouble() / (w - 1)
        val env = smoothstep(0.0, 0.16, t) * smoothstep(1.0, 0.16, t)
        val wave = periodicValueNoise2D(jx / (w / 2.0), y / (h / 2.0).coerceAtLeast(1.0), 2, 2, look.seed + 131) - 0.5
        val fine = periodicValueNoise2D(jx / (w / 4.0), y / (h / 4.0).coerceAtLeast(1.0), 4, 4, look.seed + 157) - 0.5
        return (1.0 + (wave * 0.45 + fine * 0.22) * env).coerceIn(0.65, 1.35)
    }

    private fun drawBody(
        look: LookSpec,
        columns: DoubleArray,
        groundFeather: Boolean,
    ): BufferedImage {
        val w = columns.size
        val h = if (w == 32) 64 else bodyTileHeight()
        val step = w / 8
        val outerFade = columns.last() < 1.0
        val tile = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until h) {
            val envelope = if (groundFeather) smoothstep(2.0, h * 0.16, (h - 1 - y).toDouble()) else 1.0
            for (x in 0 until w) {
                val u = tileColumn(x, w, step)
                val wisp = if (outerFade) outerWispFactor(look, x, y, w, h, step) else 1.0
                val opacity = (columns[x] * wisp).coerceAtLeast(0.0) * envelope
                val a =
                    if (look.hasBottomFade) {
                        endDissolveAlpha(opacity, envelope, u, y, w, h, look.seed + 307)
                    } else {
                        smoothAlpha(opacity, envelope)
                    }
                val base = bodyShade(look, u, y, w, h)
                val rgb = applyFadeMist(base, look.mist, opacity, envelope)
                tile.setRGB(x, y, if (a == 0) 0 else argb(a, rgb))
            }
        }
        if (groundFeather) {
            stampBodyRow(tile, 0, look)
            stampBodyRow(tile, h - 1, look)
            return tile
        }

        bakeStars(tile, look, 0, h, 5, 5)
        val img = BufferedImage(w, h * 2, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until img.height) {
            val row = if (y % h == h - 1) 0 else y % h
            for (x in 0 until w) img.setRGB(x, y, tile.getRGB(x, row))
        }
        stampBodyRow(img, 0, look)
        stampBodyRow(img, img.height - 1, look)
        if (look.name != "nether") {
            val depths = if (look.name == "end") END_GROUND_DEPTHS else GROUND_DEPTHS
            for (depth in depths) stampBodyRow(img, depth * h / 16 - 1, look)
        }
        return img
    }

    private fun stampBodyRow(
        img: BufferedImage,
        y: Int,
        look: LookSpec,
    ) {
        for (mx in bodyMarkerX(img.width)) {
            val alpha = img.getRGB(mx, y) ushr 24
            img.setRGB(mx, y, argb(alpha, look.markerRgb))
        }
    }

    /** Bakes crisp symmetric stars (1px points and 5px pluses) into safe non-marker texels of rows [y0]..[y1]. */
    private fun bakeStars(
        img: BufferedImage,
        look: LookSpec,
        y0: Int,
        y1: Int,
        cols: Int,
        rows: Int,
    ) {
        val star = look.starRgb ?: return
        val step = img.width / 8
        val cellW = img.width.toDouble() / cols
        val cellH = (y1 - y0).toDouble() / rows
        for (cy in 0 until rows) {
            for (cx in 0 until cols) {
                val i = cy * cols + cx
                var sx = floor((cx + 0.18 + 0.64 * hash2D(i, 1, look.seed + 211)) * cellW).toInt().coerceIn(2, img.width - 3)
                var sy = y0 + floor((cy + 0.18 + 0.64 * hash2D(i, 2, look.seed + 211)) * cellH).toInt().coerceIn(2, y1 - y0 - 3)
                if (isNearMarker(sx, step)) sx = (sx / step) * step + 3
                if (isNearMarker(sy, step)) sy = (sy / step) * step + 3
                if (sx !in 2 until img.width - 2 || sy !in (y0 + 2) until (y1 - 2)) continue
                val under = img.getRGB(sx, sy)
                if ((under ushr 24) < 48) continue
                plotStarPixel(img, sx, sy, star, fullAlpha = true)
                if (hash2D(i, 3, look.seed + 211) < 0.30 && !isNearMarker(sx - 1, step) && !isNearMarker(sx + 1, step) &&
                    !isNearMarker(sy - 1, step) &&
                    !isNearMarker(sy + 1, step)
                ) {
                    plotStarPixel(img, sx - 1, sy, star, fullAlpha = false)
                    plotStarPixel(img, sx + 1, sy, star, fullAlpha = false)
                    plotStarPixel(img, sx, sy - 1, star, fullAlpha = false)
                    plotStarPixel(img, sx, sy + 1, star, fullAlpha = false)
                }
            }
        }
    }

    private fun isNearMarker(
        coord: Int,
        step: Int,
    ): Boolean {
        val m = Math.floorMod(coord, step)
        return m == 0 || m == step - 1
    }

    private fun plotStarPixel(
        img: BufferedImage,
        x: Int,
        y: Int,
        star: Int,
        fullAlpha: Boolean,
    ) {
        val under = img.getRGB(x, y)
        val a = (under ushr 24) and 255
        if (a < 32) return
        if (fullAlpha) {
            img.setRGB(x, y, argb(255, star))
        } else {
            img.setRGB(x, y, argb(min(255, max(a, 195)), blendRgb(under and 0xFFFFFF, star, 0.78)))
        }
    }

    private fun drawTopFade(
        look: LookSpec,
        columns: DoubleArray,
        body: BufferedImage,
    ): BufferedImage {
        val w = columns.size
        val bodyH = bodyTileHeight()
        val step = w / 8
        val h = look.topBlocks * step
        val outerFade = columns.last() < 1.0
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val rays = rayReach(look, w)
        val rayGlow = if (look.jaggedTop) rayShimmer(look, w) else DoubleArray(w)
        val endReach = if (look.hasBottomFade) endNebulaReach(look, w, look.seed + 17) else DoubleArray(0)
        val wave = edgeWave(w, look.seed + 17)
        val mist = if (look.hasBottomFade) END_CREST_MIST else look.mist
        for (y in 0 until h - 1) {
            val fromBottom = (h - 1 - y).toDouble() / (h - 1)
            for (x in 0 until w) {
                val u = tileColumn(x, w, step)
                val eased =
                    when {
                        look.jaggedTop -> {
                            val progress = (fromBottom / rays[u]).coerceIn(0.0, 1.0)
                            val profile = (1.0 - progress * progress).coerceIn(0.0, 1.0).pow(1.15)
                            val shimmer = 1.0 + 0.05 * (rayGlow[u] - 0.5) * smoothstep(0.0, 0.25, fromBottom)
                            (profile * shimmer).coerceIn(0.0, 1.0)
                        }

                        look.hasBottomFade -> {
                            val progress = (fromBottom / endReach[u]).coerceIn(0.0, 1.0)
                            quintic(1.0 - progress).pow(1.15)
                        }

                        else -> {
                            val reach = (0.82 + 0.030 * wave[u]).coerceIn(0.68, 0.94)
                            val progress = (fromBottom / reach).coerceIn(0.0, 1.0)
                            quintic(1.0 - progress)
                        }
                    }
                val wisp = if (outerFade) outerWispFactor(look, x, y, w, h, step) else 1.0
                val opacity = (columns[x] * wisp).coerceAtLeast(0.0) * eased
                val a =
                    if (look.hasBottomFade) {
                        endDissolveAlpha(opacity, eased, u, y, w, h, look.seed + 311)
                    } else {
                        smoothAlpha(opacity, eased)
                    }
                if (a == 0) {
                    img.setRGB(x, y, 0)
                } else {
                    val baseShade = bodyShade(look, u, 0, w, bodyH)
                    val riseLift = smoothstep(0.06, 0.78, fromBottom)
                    val lit =
                        when {
                            look.hasBottomFade -> blendRgb(baseShade, look.light, riseLift * 0.42)
                            look.jaggedTop -> blendRgb(baseShade, look.light, (0.20 + 0.28 * rayGlow[u]) * riseLift)
                            else -> blendRgb(baseShade, look.light, riseLift * 0.32)
                        }
                    val mistCap =
                        if (look.hasBottomFade) {
                            0.80
                        } else if (look.jaggedTop) {
                            0.40
                        } else {
                            0.55
                        }
                    img.setRGB(x, y, argb(a, applyFadeMist(lit, mist, opacity, eased, mistCap)))
                }
            }
        }
        for (x in 0 until w) {
            img.setRGB(x, h - 1, body.getRGB(x, 0))
        }
        stampBodyRow(img, 0, look)
        stampBodyRow(img, h - 1, look)
        return img
    }

    private fun drawBottomFade(
        look: LookSpec,
        columns: DoubleArray,
        body: BufferedImage,
    ): BufferedImage {
        val w = columns.size
        val bodyH = bodyTileHeight()
        val step = w / 8
        val h = BOTTOM_FADE_BLOCKS * step
        val outerFade = columns.last() < 1.0
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val endReach = endNebulaReach(look, w, look.seed + 53)
        for (y in 1 until h) {
            val fromTop = y.toDouble() / (h - 1).coerceAtLeast(1)
            for (x in 0 until w) {
                val u = tileColumn(x, w, step)
                val progress = (fromTop / endReach[u]).coerceIn(0.0, 1.0)
                val eased = quintic(1.0 - progress).pow(1.20)
                val wisp = if (outerFade) outerWispFactor(look, x, y, w, h, step) else 1.0
                val opacity = (columns[x] * wisp).coerceAtLeast(0.0) * eased
                val a = endDissolveAlpha(opacity, eased, u, y, w, h, look.seed + 317)
                if (a == 0) {
                    img.setRGB(x, y, 0)
                } else {
                    val base = bodyShade(look, u, 0, w, bodyH)
                    val mistMix = smoothstep(76.0, 26.0, opacity) * 0.55
                    img.setRGB(x, y, argb(a, blendRgb(base, END_BOTTOM_MIST, mistMix)))
                }
            }
        }
        for (x in 0 until w) img.setRGB(x, 0, body.getRGB(wideColumn(x, w), 0))
        stampBodyRow(img, 0, look)
        stampBodyRow(img, h - 1, look)
        return img
    }

    /** Per-column flowing cosmic nebula reach so End crests and undersides dissolve organically past shader alpha cutouts. */
    private fun endNebulaReach(
        look: LookSpec,
        w: Int,
        seed: Int,
    ): DoubleArray =
        DoubleArray(w) { x ->
            val n1 = periodicValueNoise1D(x * 2.0 / w, 2, seed)
            val n2 = periodicValueNoise1D(x * 3.0 / w, 3, seed + 29)
            val n3 = periodicValueNoise1D(x * 5.0 / w, 5, seed + 61)
            (0.46 + 0.22 * n1 + 0.16 * n2 + 0.10 * n3).coerceIn(0.44, 0.94)
        }

    /** Per-column reach of curtain rays, using gentle flowing waves so the upper crest never forms jagged teeth or a flat box. */
    private fun rayReach(
        look: LookSpec,
        w: Int,
    ): DoubleArray =
        DoubleArray(w) { x ->
            val n1 = periodicValueNoise1D(x * 2.0 / w, 2, look.seed + 17)
            val n2 = periodicValueNoise1D(x * 3.0 / w, 3, look.seed + 41)
            val n3 = periodicValueNoise1D(x * 5.0 / w, 5, look.seed + 73)
            (0.68 + 0.12 * n1 + 0.09 * n2 + 0.05 * n3).coerceIn(0.66, 0.94)
        }

    /** Per-column vertical curtain shimmer for Overworld aurora rays. */
    private fun rayShimmer(
        look: LookSpec,
        w: Int,
    ): DoubleArray =
        DoubleArray(w) { x ->
            val s1 = periodicValueNoise1D(x * 5.0 / w, 5, look.seed + 149)
            val s2 = periodicValueNoise1D(x * 11.0 / w, 11, look.seed + 173)
            val s3 = periodicValueNoise1D(x * 17.0 / w, 17, look.seed + 197)
            (0.45 * s1 + 0.35 * s2 + 0.20 * s3).coerceIn(0.0, 1.0)
        }

    /** A broad gentle wavy edge offset, periodic over the tile width. */
    private fun edgeWave(
        w: Int,
        seed: Int,
    ): DoubleArray {
        val scale = w / 64.0
        return DoubleArray(w) { x ->
            val n1 = periodicValueNoise1D(x / (w / 2.0), 2, seed)
            val n2 = periodicValueNoise1D(x / (w / 4.0), 4, seed + 23)
            (1.6 * (2.0 * n1 - 1.0) + 0.6 * (2.0 * n2 - 1.0)) * scale
        }
    }

    /** Preserves both sides of each UV split when sampling a tile at half width. */
    private fun wideColumn(
        x: Int,
        compactWidth: Int,
    ): Int = 2 * x + if ((x + 1) % (compactWidth / 8) == 0) 1 else 0

    private fun drawSkyFade(
        look: LookSpec,
        columns: DoubleArray,
        body: BufferedImage,
    ): BufferedImage {
        val w = columns.size
        val h = 64
        val step = w / 8
        val outerFade = columns.last() < 1.0
        val img = BufferedImage(w, h * 2, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until h) {
            val progress = (1.0 - y / (h * 0.85)).coerceIn(0.0, 1.0)
            val envelope = (1.0 - progress * progress).coerceIn(0.0, 1.0).pow(1.15)
            for (x in 0 until w) {
                val u = tileColumn(x, w, step)
                val bx = if (body.width > w) wideColumn(x, w) else x
                val wisp = if (outerFade) outerWispFactor(look, x, y, w, h, step) else 1.0
                val opacity = (columns[x] * wisp).coerceAtLeast(0.0) * envelope
                val a =
                    if (look.hasBottomFade) {
                        endDissolveAlpha(opacity, envelope, u, y, w, h, look.seed + 307)
                    } else {
                        smoothAlpha(opacity, envelope)
                    }
                val base = bodyShade(look, u, y, w, h)
                val topPixel =
                    when {
                        y == h - 1 -> body.getRGB(bx, 0)
                        a == 0 -> 0
                        else -> argb(a, applyFadeMist(base, look.mist, opacity, envelope, 0.55))
                    }
                img.setRGB(x, y, topPixel)
                val bodyRow = y * (body.height / 2 - 1) / (h - 1)
                img.setRGB(x, y + h, body.getRGB(bx, bodyRow))
            }
        }
        stampBodyRow(img, 0, look)
        stampBodyRow(img, img.height - 1, look)
        return img
    }

    /**
     * Preserves continuous smooth translucency all the way to alpha 2 without checkerboard dithering or a hard
     * cutout cliff, paired with a steep-ending fade profile so the low-alpha tail stays only a few texels wide.
     */
    private fun smoothAlpha(
        opacity: Double,
        eased: Double,
    ): Int {
        if (eased <= 0.005 || opacity < 2.0) return 0
        return opacity.roundToInt().coerceIn(2, 255)
    }

    /**
     * Dissolves low-opacity End nebula edges into wispy tendrils above shader alphaTestRef (0.1, about 26/255)
     * so cutout entity shaders feather the top, underside and ends instead of slicing a hard box.
     */
    private fun endDissolveAlpha(
        opacity: Double,
        eased: Double,
        u: Int,
        y: Int,
        w: Int,
        h: Int,
        seed: Int,
    ): Int {
        if (eased <= 0.005 || opacity < 2.0) return 0
        if (opacity >= END_DISSOLVE_BAND) return opacity.roundToInt().coerceIn(2, 255)
        val n1 = periodicValueNoise2D(u * 4.0 / w, y * 4.0 / h.coerceAtLeast(1), 4, 4, seed)
        val n2 = periodicValueNoise2D(u * 8.0 / w, y * 8.0 / h.coerceAtLeast(1), 8, 8, seed + 47)
        val nebula = 0.65 * n1 + 0.35 * n2
        val bayer = (BAYER4[(y and 3) * 4 + (u and 3)] + 0.5) / 16.0
        val cutoff = 0.60 * nebula + 0.40 * bayer
        val density = (opacity / END_DISSOLVE_BAND).pow(1.10)
        return if (density > cutoff) max(28, opacity.roundToInt()) else 0
    }

    /** Blends RGB smoothly toward [mist] as opacity approaches the low-alpha cutoff so both smooth and cutout shaders dissolve cleanly. */
    private fun applyFadeMist(
        rgb: Int,
        mist: Int,
        opacity: Double,
        envelope: Double,
        maxMix: Double = 0.90,
    ): Int {
        val alphaMix = smoothstep(76.0, 14.0, opacity) * 0.85
        val envMix = smoothstep(0.45, 0.02, envelope) * 0.70
        val mix = max(alphaMix, envMix).coerceIn(0.0, maxMix)
        return if (mix <= 0.0) rgb else blendRgb(rgb, mist, mix)
    }

    /**
     * Places one point per cell of a [cols] by [rows] grid over [w] by [h] texels, jittered inside its cell,
     * so particles cover the whole sheet evenly without a visible lattice.
     */
    private fun stratified(
        w: Int,
        h: Int,
        cols: Int,
        rows: Int,
        seed: Int,
    ): List<Pair<Int, Int>> {
        val cellW = w.toDouble() / cols
        val cellH = h.toDouble() / rows
        return (0 until cols * rows).map { i ->
            val cx = i % cols
            val cy = i / cols
            val x = floor((cx + 0.1 + 0.8 * hash2D(i, 1, seed)) * cellW).toInt()
            val y = floor((cy + 0.1 + 0.8 * hash2D(i, 2, seed)) * cellH).toInt()
            Math.floorMod(x, w) to Math.floorMod(y, h)
        }
    }

    /**
     * Draws a 64-frame 128x128 dual-speed snowfall sheet with delicate pure-white 1px dots and sparse 2px flecks.
     * Transparent pixels keep white RGB so bilinear filtering and mipmaps never introduce dark grey halos against clouds.
     * Near flakes fall 1 texel per tick (20 Hz) and far flakes fall 1 texel every 2 ticks on per-flake lifecycles.
     * When [fadeTop] is true, the upper 4 blocks thin probabilistically; when [far] is true, density softens cleanly.
     */
    private fun drawSnow(
        fadeTop: Boolean,
        far: Boolean,
    ): BufferedImage {
        val w = SNOW_W
        val h = SNOW_H
        val nearPoints = stratified(w, h, if (far) 6 else 9, if (far) 5 else 7, 401)
        val farPoints = stratified(w, h, if (far) 6 else 9, if (far) 5 else 7, 501)
        val frames = Array(SNOW_FRAMES) { IntArray(w * h) }
        val nearCore = if (far) 92 else 132
        val nearWisp = if (far) 62 else 86
        val farAlpha = if (far) 54 else 76
        val fadeRows = h / 2

        fun put(
            buf: IntArray,
            x: Int,
            y: Int,
            a: Int,
        ) {
            if (fadeTop && (y < 0 || y >= h)) return
            val wy = Math.floorMod(y, h)
            val wx = Math.floorMod(x, w)
            val idx = wy * w + wx
            buf[idx] = max(buf[idx], a)
        }

        fun keepFlake(
            fy: Int,
            prob: Double,
        ): Boolean {
            if (!fadeTop || fy >= fadeRows) return true
            val density = smoothstep(0.0, 1.0, (fy + 0.5) / fadeRows.toDouble())
            return prob < density
        }

        for (frame in 0 until SNOW_FRAMES) {
            val buf = frames[frame]
            nearPoints.forEachIndexed { i, (bx, by) ->
                val phase = floor(hash2D(i, 5, 401) * SNOW_FRAMES).toInt()
                val step = Math.floorMod(frame + phase, SNOW_FRAMES)
                // Drop below the translucent darkening threshold cleanly instead of fading through grey.
                if (step < 2 || step > SNOW_FRAMES - 3) return@forEachIndexed
                val fy = Math.floorMod(by + step, h)
                if (!keepFlake(fy, hash2D(i, 9, 401))) return@forEachIndexed
                val swayPhase = hash2D(i, 7, 401) * 2.0 * Math.PI
                val sway = (1.25 * sin(2.0 * Math.PI * frame / SNOW_FRAMES + swayPhase)).roundToInt()
                val fx = Math.floorMod(bx + sway, w)
                val edgeScale = if (step < 4 || step > SNOW_FRAMES - 5) 0.80 else 1.0
                val a = (nearCore * edgeScale).roundToInt()
                put(buf, fx, fy, a)
                val shape = hash2D(i, 3, 401)
                if (shape < 0.16) {
                    put(buf, fx + if (shape < 0.08) 1 else -1, fy, (nearWisp * edgeScale).roundToInt())
                }
            }
            farPoints.forEachIndexed { i, (bx, by) ->
                val phase = floor(hash2D(i, 5, 501) * SNOW_FRAMES).toInt()
                val step = Math.floorMod(frame + phase, SNOW_FRAMES)
                if (step < 3 || step > SNOW_FRAMES - 4) return@forEachIndexed
                val edgeScale = if (step < 5 || step > SNOW_FRAMES - 6) 0.82 else 1.0
                val a = (farAlpha * edgeScale).roundToInt()
                val fy = Math.floorMod(by + step / 2, h)
                if (!keepFlake(fy, hash2D(i, 9, 501))) return@forEachIndexed
                put(buf, bx, fy, a)
            }
        }
        return animate(w, h, SNOW_FRAMES, LARGE_PARTICLE_MARKER_X, SNOW_MARKER_Y, keepRgb = true) { frame, x, y ->
            argb(frames[frame][y * w + x], 0xFFFFFF)
        }
    }

    /** Draws a sparse 32-frame 128x128 sheet of warm embers rising 4 texels/frame near and 2 texels/frame far. */
    private fun drawEmbers(): BufferedImage {
        val w = EMBER_W
        val h = EMBER_H
        val nearPoints = stratified(w, h, 5, 6, 701)
        val farPoints = stratified(w, h, 6, 4, 801)
        val frames = Array(EMBER_FRAMES) { IntArray(w * h) }

        fun put(
            buf: IntArray,
            x: Int,
            y: Int,
            a: Int,
        ) {
            val idx = Math.floorMod(y, h) * w + Math.floorMod(x, w)
            buf[idx] = max(buf[idx], a)
        }

        for (frame in 0 until EMBER_FRAMES) {
            val buf = frames[frame]
            val sway = (1.5 * sin(2.0 * Math.PI * frame / EMBER_FRAMES)).roundToInt()
            nearPoints.forEachIndexed { i, (bx, by) ->
                val fx = Math.floorMod(bx + sway, w)
                val fy = Math.floorMod(by - 4 * frame, h)
                put(buf, fx, fy, 220)
                if (hash2D(i, 3, 701) < 0.45) {
                    put(buf, fx - 1, fy, 135)
                    put(buf, fx + 1, fy, 135)
                    put(buf, fx, fy - 1, 135)
                    put(buf, fx, fy + 1, 135)
                }
            }
            farPoints.forEachIndexed { i, (bx, by) ->
                val phase = floor(hash2D(i, 5, 801) * EMBER_FRAMES).toInt()
                val step = Math.floorMod(frame + phase, EMBER_FRAMES)
                if (step < 2 || step > EMBER_FRAMES - 3) return@forEachIndexed
                put(buf, bx, Math.floorMod(by - 2 * step, h), 115)
            }
        }
        return animate(w, h, EMBER_FRAMES, LARGE_PARTICLE_MARKER_X, EMBER_MARKER_Y, keepRgb = true) { frame, x, y ->
            argb(frames[frame][y * w + x], 0xFFFFFF)
        }
    }

    /**
     * Draws a 24-frame 64x64 sheet of motes that twinkle in and out while drifting slowly up and sideways.
     * Each mote moves on its own phase and is invisible where its phase wraps, so the loop closes without a jump.
     */
    private fun drawEndMotes(): BufferedImage {
        val w = SMALL_PARTICLE_W
        val h = SMALL_PARTICLE_H
        val seed = 601
        val motes = stratified(w, h, 7, 7, seed)
        val frames = Array(MOTE_FRAMES) { IntArray(w * h) }
        for (frame in 0 until MOTE_FRAMES) {
            val layer = frames[frame]
            motes.forEachIndexed { i, (bx, by) ->
                val step = Math.floorMod(frame + floor(hash2D(i, 3, seed) * MOTE_FRAMES).toInt(), MOTE_FRAMES)
                val alpha =
                    when (step) {
                        in 4..7, in 16..19 -> 140
                        in 8..15 -> 255
                        else -> 0
                    }
                if (alpha == 0) return@forEachIndexed
                val mx = Math.floorMod(bx + step / 8, w)
                val my = Math.floorMod(by - step / 3, h)
                layer[my * w + mx] = max(layer[my * w + mx], alpha)
                if (alpha == 255 && hash2D(i, 4, seed) < 0.28) {
                    val lx = Math.floorMod(mx - 1, w)
                    val rx = Math.floorMod(mx + 1, w)
                    val uy = Math.floorMod(my - 1, h)
                    val dy = Math.floorMod(my + 1, h)
                    layer[my * w + lx] = max(layer[my * w + lx], 125)
                    layer[my * w + rx] = max(layer[my * w + rx], 125)
                    layer[uy * w + mx] = max(layer[uy * w + mx], 125)
                    layer[dy * w + mx] = max(layer[dy * w + mx], 125)
                }
            }
        }
        return animate(w, h, MOTE_FRAMES, SMALL_PARTICLE_MARKER_X, SMALL_PARTICLE_MARKER_Y, keepRgb = true) { frame, x, y ->
            argb(frames[frame][y * w + x], 0xFFFFFF)
        }
    }

    /** Builds a vertical strip of [frames] frames of size [w] by [h] and stamps the particle drop markers. */
    private fun animate(
        w: Int,
        h: Int,
        frames: Int,
        markerX: IntArray,
        markerY: IntArray,
        keepRgb: Boolean = false,
        texel: (frame: Int, x: Int, y: Int) -> Int,
    ): BufferedImage {
        val sheet = BufferedImage(w, h * frames, BufferedImage.TYPE_INT_ARGB)
        val marker = argb(0, PARTICLE_MARKER_RGB)
        for (frame in 0 until frames) {
            val yOff = frame * h
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val c = texel(frame, x, y)
                    sheet.setRGB(x, yOff + y, if (!keepRgb && (c ushr 24) == 0) 0 else c)
                }
            }
            for (my in markerY) {
                for (mx in markerX) {
                    sheet.setRGB(mx, yOff + my, marker)
                }
            }
        }
        return sheet
    }

    /** All 15 aligned (width, phase) combinations within an 8-slot chunk: w8x1, w4x2, w2x4, w1x8. */
    private fun alignedVariants(): List<Pair<Int, Int>> = WIDTHS.flatMap { w -> (0 until 8 step w).map { phase -> w to phase } }

    private fun variantSuffix(
        w: Int,
        phase: Int,
        mirror: Boolean,
    ): String = "_$w" + (if (phase > 0) "_p$phase" else "") + (if (mirror) "_m" else "")

    private fun uvRange(
        w: Int,
        phase: Int,
        mirror: Boolean,
    ): Pair<Int, Int> {
        val u0 = phase * 2
        val u1 = (phase + w) * 2
        return if (mirror) (16 - u0) to (16 - u1) else u0 to u1
    }

    private fun generateLookModelsAndItems(
        look: LookSpec,
        modelDir: File,
        itemDir: File,
    ) {
        fun write(
            name: String,
            model: String,
            particles: Boolean,
        ) {
            File(modelDir, "$name.json").writeText(model)
            File(itemDir, "$name.json").writeText(buildItemJson(name, look.particleTint, particles))
        }

        val depths =
            when (look.name) {
                "nether" -> NETHER_EXTENSIONS
                "end" -> END_GROUND_DEPTHS
                else -> GROUND_DEPTHS
            }

        fun emit(
            suffix: String,
            tier: Int,
            w: Int,
            phase: Int,
            mirror: Boolean,
        ) {
            val variant = variantSuffix(w, phase, mirror)
            for (depth in depths) {
                val particles = tier <= 4
                val model =
                    if (look.name == "nether") {
                        buildNetherGroundModel(look, depth, suffix, w, phase, mirror, particles)
                    } else {
                        buildOpenGroundModel(look, depth, suffix, tier, w, phase, mirror, particles)
                    }
                write("${look.name}_fb_ground_d${depth}_$suffix$variant", model, particles)
            }
            for (top in listOf(false, true)) {
                val layer = if (top) "sky_top" else "sky"
                write("${look.name}_fb_${layer}_$suffix$variant", buildSkyModel(look, suffix, w, phase, mirror, top), false)
            }
        }

        for ((w, phase) in alignedVariants()) {
            for (tier in 0 until TIER_COUNT) {
                emit("t$tier", tier, w, phase, false)
            }
            for ((near, far) in rampTiers()) {
                for (mirror in listOf(false, true)) {
                    emit("r${near}_$far", far, w, phase, mirror)
                }
            }
        }
        writeFieldStubSubModels(look, modelDir, itemDir)
    }

    private fun writeFieldStubSubModels(
        look: LookSpec,
        modelDir: File,
        itemDir: File,
    ) {
        val tex = "nordtal:item/border/${look.name}"
        for (sub in 0..8) {
            if (sub == 4) continue
            val uFrac = (sub + 1) / 10.0
            val u0 = "%.4f".format(java.util.Locale.ROOT, uFrac / 8.0)
            val u1 = "%.4f".format(java.util.Locale.ROOT, (127.0 + uFrac) / 8.0)
            val name = "${look.name}_strip_1_s$sub"
            val model =
                "{\"textures\":{\"layer0\":\"$tex\",\"particle\":\"$tex\"},\"elements\":[{" +
                    "\"from\":[7.9995,0,8],\"to\":[8.0005,16,8],\"shade\":false,\"faces\":{" +
                    "\"north\":{\"uv\":[$u0,0.0625,$u1,15.9375],\"texture\":\"#layer0\",\"tintindex\":0}," +
                    "\"south\":{\"uv\":[$u0,0.0625,$u1,15.9375],\"texture\":\"#layer0\",\"tintindex\":0}}}]}\n"
            val item =
                "{\"model\":{\"type\":\"minecraft:model\",\"model\":\"nordtal:item/border/$name\"," +
                    "\"tints\":[{\"type\":\"minecraft:custom_model_data\",\"index\":0,\"default\":16777215}]}}\n"
            File(modelDir, "$name.json").writeText(model)
            File(itemDir, "$name.json").writeText(item)
        }
    }

    private fun generateSkySnowModelsAndItems(
        modelDir: File,
        itemDir: File,
    ) {
        for (far in listOf(false, true)) {
            val snowTex = if (far) "snow_far" else "snow"
            val fadeTex = if (far) "snow_far_fade" else "snow_fade"
            val basePrefix = if (far) "field_fb_sky_snow_far" else "field_fb_sky_snow"
            for (top in listOf(false, true)) {
                val textures = linkedMapOf("particle" to "nordtal:item/border/$snowTex", "snow" to "nordtal:item/border/$snowTex")
                if (top) textures["snow_fade"] = "nordtal:item/border/$fadeTex"
                val prefix = if (top) "${basePrefix}_top" else basePrefix
                for ((w, phase) in alignedVariants()) {
                    val name = "$prefix${variantSuffix(w, phase, mirror = false)}"
                    val x0 = 8.0 - w / 2.0
                    val x1 = 8.0 + w / 2.0
                    val (ua, ub) = uvRange(w, phase, mirror = false)
                    val elements = mutableListOf<String>()
                    appendParticleFacePair(elements, x0, -8, x1, 0, ua, 0, ub, 16, "#snow", 0)
                    appendParticleFacePair(elements, x0, 0, x1, 8, ua, 0, ub, 16, "#snow", 0)
                    appendParticleFacePair(elements, x0, 8, x1, 16, ua, 0, ub, 16, "#snow", 0)
                    appendParticleFacePair(elements, x0, 16, x1, 24, ua, 0, ub, 16, if (top) "#snow_fade" else "#snow", 0)
                    File(modelDir, "$name.json").writeText(modelJson(textures, elements))
                    File(itemDir, "$name.json").writeText(skySnowItemJson(name))
                }
            }
        }
    }

    private fun skySnowItemJson(name: String): String =
        "{\"model\":{\"type\":\"minecraft:model\",\"model\":\"nordtal:item/border/$name\",\"tints\":[{\"type\":\"minecraft:constant\",\"value\":$SKY_SNOW_TINT}]}}\n"

    private fun buildOpenGroundModel(
        look: LookSpec,
        depth: Int,
        texSuffix: String,
        tier: Int,
        w: Int,
        phase: Int,
        mirror: Boolean,
        hasParticles: Boolean,
    ): String {
        val textures =
            linkedMapOf(
                "particle" to "nordtal:item/border/${look.name}_body_$texSuffix",
                "body" to "nordtal:item/border/${look.name}_body_$texSuffix",
                "top" to "nordtal:item/border/${look.name}_top_$texSuffix",
            )
        val elements = mutableListOf<String>()
        val x0 = 8.0 - w / 2.0
        val x1 = 8.0 + w / 2.0
        val (ua, ub) = uvRange(w, phase, mirror)
        val bodyTop = if (look.hasBottomFade) 10 else 15
        val bodyBottom = bodyTop - depth
        elements += doubleSidedFace(x0, bodyBottom, x1, bodyTop, 8.0, ua, 0, ub, depth / 2.0, "#body", 0)
        elements += doubleSidedFace(x0, bodyTop, x1, bodyTop + look.topBlocks, 8.0, ua, 0, ub, 16, "#top", 0)
        if (look.hasBottomFade) {
            textures["bottom"] = "nordtal:item/border/${look.name}_bottom_$texSuffix"
            val fadeBottom = max(-15.9375, (bodyBottom - BOTTOM_FADE_BLOCKS).toDouble())
            elements += doubleSidedFace(x0, fadeBottom, x1, bodyBottom, 8.0, ua, 0, ub, 16, "#bottom", 0)
        }
        if (hasParticles) {
            val (pua, pub) = uvRange(w, phase, mirror = false)
            if (look.particleSheet == null) {
                val snowTex = if (tier >= 3) "snow_far" else "snow"
                val fadeTex = if (tier >= 3) "snow_far_fade" else "snow_fade"
                textures["snow"] = "nordtal:item/border/$snowTex"
                textures["snow_fade"] = "nordtal:item/border/$fadeTex"
                appendParticleFacePair(elements, x0, 11, x1, 19, pua, 0, pub, 16, "#snow", 1)
                appendParticleFacePair(elements, x0, 19, x1, 27, pua, 0, pub, 16, "#snow_fade", 1)
            } else {
                textures["motes"] = "nordtal:item/border/${look.particleSheet}"
                appendParticleFacePair(elements, x0, 6, x1, 14, pua, 0, pub, 16, "#motes", 1)
            }
        }
        return modelJson(textures, elements)
    }

    private fun buildNetherGroundModel(
        look: LookSpec,
        ext: Int,
        texSuffix: String,
        w: Int,
        phase: Int,
        mirror: Boolean,
        hasParticles: Boolean,
    ): String {
        val textures =
            linkedMapOf(
                "particle" to "nordtal:item/border/nether_body_$texSuffix",
                "body" to "nordtal:item/border/nether_body_$texSuffix",
                "top" to "nordtal:item/border/nether_top_$texSuffix",
            )
        val elements = mutableListOf<String>()
        val x0 = 8.0 - w / 2.0
        val x1 = 8.0 + w / 2.0
        val (ua, ub) = uvRange(w, phase, mirror)
        // Model height 19 is the panel's ground: body rises 3 blocks above it and fades out 7 blocks higher.
        val bodyTop = 22
        val depth = 8 + ext
        elements += doubleSidedFace(x0, bodyTop - depth, x1, bodyTop, 8.0, ua, 0, ub, 16, "#body", 0)
        elements += doubleSidedFace(x0, bodyTop, x1, bodyTop + look.topBlocks, 8.0, ua, 0, ub, 16, "#top", 0)
        if (hasParticles) {
            val (pua, pub) = uvRange(w, phase, mirror = false)
            textures["embers"] = "nordtal:item/border/${look.particleSheet}"
            appendParticleFacePair(elements, x0, 18, x1, 26, pua, 0, pub, 16, "#embers", 1)
        }
        return modelJson(textures, elements)
    }

    private fun buildSkyModel(
        look: LookSpec,
        texSuffix: String,
        w: Int,
        phase: Int,
        mirror: Boolean,
        top: Boolean,
    ): String {
        val x0 = 8.0 - w / 4.0
        val x1 = 8.0 + w / 4.0
        val (ua, ub) = uvRange(w, phase, mirror)
        val body = if (look.name == "nether") "sky" else "body"
        val textures =
            linkedMapOf(
                "particle" to "nordtal:item/border/${look.name}_${body}_$texSuffix",
                "body" to "nordtal:item/border/${look.name}_${body}_$texSuffix",
            )
        if (top) {
            textures["fade"] = "nordtal:item/border/${look.name}_fade_$texSuffix"
        }
        // A 32-block pair of tiles spans 8 model units at Y scale 64.
        val elements =
            listOf(
                doubleSidedFace(x0, -4, x1, 4, 8.0, ua, 0, ub, 16, "#body", 0),
                doubleSidedFace(x0, 4, x1, 12, 8.0, ua, 0, ub, 16, "#body", 0),
                doubleSidedFace(x0, 12, x1, 20, 8.0, ua, 0, ub, 16, if (top) "#fade" else "#body", 0),
            )
        return modelJson(textures, elements)
    }

    private fun appendParticleFacePair(
        elements: MutableList<String>,
        x0: Double,
        y0: Int,
        x1: Double,
        y1: Int,
        u0: Int,
        v0: Int,
        u1: Int,
        v1: Int,
        texture: String,
        tintIdx: Int,
    ) {
        elements += singleSidedFace("north", x0, y0, x1, y1, 8.0 - PARTICLE_Z, u1, v0, u0, v1, texture, tintIdx)
        elements += singleSidedFace("south", x0, y0, x1, y1, 8.0 + PARTICLE_Z, u0, v0, u1, v1, texture, tintIdx)
    }

    private fun buildItemJson(
        name: String,
        particleTint: Int,
        hasParticles: Boolean,
    ): String {
        val tints =
            if (hasParticles) {
                "[{\"type\":\"minecraft:constant\",\"value\":$FALLBACK_TINT},{\"type\":\"minecraft:constant\",\"value\":$particleTint}]"
            } else {
                "[{\"type\":\"minecraft:constant\",\"value\":$FALLBACK_TINT}]"
            }
        return "{\"model\":{\"type\":\"minecraft:model\",\"model\":\"nordtal:item/border/$name\",\"tints\":$tints}}\n"
    }

    private fun modelJson(
        textures: Map<String, String>,
        elements: List<String>,
    ): String {
        val texBody = textures.entries.joinToString(",") { (k, v) -> "\"$k\":\"$v\"" }
        val elemBody = elements.joinToString(",")
        return "{\"textures\":{$texBody},\"elements\":[$elemBody]}\n"
    }

    private fun doubleSidedFace(
        x0: Double,
        y0: Number,
        x1: Double,
        y1: Int,
        z: Double,
        u0: Int,
        v0: Int,
        u1: Int,
        v1: Number,
        texture: String,
        tintIdx: Int,
    ): String =
        "{\"from\":[${fmt(x0)},$y0,${fmt(z)}],\"to\":[${fmt(x1)},$y1,${fmt(z)}],\"shade\":false," +
            "\"faces\":{\"north\":{\"uv\":[$u1,$v0,$u0,$v1],\"texture\":\"$texture\",\"tintindex\":$tintIdx}," +
            "\"south\":{\"uv\":[$u0,$v0,$u1,$v1],\"texture\":\"$texture\",\"tintindex\":$tintIdx}}}"

    private fun singleSidedFace(
        face: String,
        x0: Double,
        y0: Int,
        x1: Double,
        y1: Int,
        z: Double,
        u0: Int,
        v0: Int,
        u1: Int,
        v1: Int,
        texture: String,
        tintIdx: Int,
    ): String =
        "{\"from\":[${fmt(x0)},$y0,${fmt(z)}],\"to\":[${fmt(x1)},$y1,${fmt(z)}],\"shade\":false," +
            "\"faces\":{\"$face\":{\"uv\":[$u0,$v0,$u1,$v1],\"texture\":\"$texture\",\"tintindex\":$tintIdx}}}"

    private fun fmt(v: Double): String = if (v == floor(v)) v.toInt().toString() else "%.2f".format(java.util.Locale.ROOT, v)

    private fun bodyShade(
        look: LookSpec,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
    ): Int {
        // Keep vertical contrast subtle so depth cuts and slope offsets join without visible horizontal bands.
        val n1 = periodicValueNoise2D(x / (w / 4.0), y / (h / 2.0).coerceAtLeast(1.0), 4, if (look.hasBottomFade) 1 else 2, look.seed)
        val n2 = periodicValueNoise2D(x / (w / 8.0), y / (h / 4.0).coerceAtLeast(1.0), 8, if (look.hasBottomFade) 1 else 4, look.seed + 31)
        val ribbon = periodicValueNoise1D(x * 8.0 / w, 8, look.seed + 71)
        val soft =
            if (look.hasBottomFade) {
                (0.58 * n1 + 0.36 * n2 + 0.06 * ribbon).coerceIn(0.0, 1.0)
            } else {
                (0.50 * n1 + 0.30 * n2 + (if (look.jaggedTop) 0.20 * ribbon else 0.10)).coerceIn(0.0, 1.0)
            }
        return if (soft < 0.5) {
            blendRgb(look.shades[0], look.shades[1], soft * 2.0)
        } else {
            blendRgb(look.shades[1], look.shades[2], (soft - 0.5) * 2.0)
        }
    }

    private fun periodicValueNoise1D(
        x: Double,
        period: Int,
        seed: Int,
    ): Double {
        val p = max(1, period)
        val x0 = floor(x).toInt()
        val fx = quintic(x - x0)
        val a = hash2D(Math.floorMod(x0, p), 0, seed)
        val b = hash2D(Math.floorMod(x0 + 1, p), 0, seed)
        return a + (b - a) * fx
    }

    private fun periodicValueNoise2D(
        x: Double,
        y: Double,
        px: Int,
        py: Int,
        seed: Int,
    ): Double {
        val perX = max(1, px)
        val perY = max(1, py)
        val x0 = floor(x).toInt()
        val y0 = floor(y).toInt()
        val fx = quintic(x - x0)
        val fy = quintic(y - y0)
        val x1 = Math.floorMod(x0 + 1, perX)
        val y1 = Math.floorMod(y0 + 1, perY)
        val mx0 = Math.floorMod(x0, perX)
        val my0 = Math.floorMod(y0, perY)
        val v00 = hash2D(mx0, my0, seed)
        val v10 = hash2D(x1, my0, seed)
        val v01 = hash2D(mx0, y1, seed)
        val v11 = hash2D(x1, y1, seed)
        val top = v00 + (v10 - v00) * fx
        val bot = v01 + (v11 - v01) * fx
        return top + (bot - top) * fy
    }

    private fun quintic(t: Double): Double = t * t * t * (t * (t * 6.0 - 15.0) + 10.0)

    private fun smoothstep(
        a: Double,
        b: Double,
        x: Double,
    ): Double {
        val t = ((x - a) / (b - a)).coerceIn(0.0, 1.0)
        return t * t * (3.0 - 2.0 * t)
    }

    private fun hash2D(
        x: Int,
        y: Int,
        seed: Int,
    ): Double {
        var h = x * 374761393L + y * 668265263L + seed * 1442695041L
        h = (h xor (h ushr 13)) * 1274126177L
        h = h xor (h ushr 16)
        return (h and 0xFFFFFFL).toDouble() / 0x1000000L.toDouble()
    }

    private fun blendRgb(
        a: Int,
        b: Int,
        t: Double,
    ): Int {
        val r = (((a shr 16) and 255) * (1.0 - t) + ((b shr 16) and 255) * t).roundToInt().coerceIn(0, 255)
        val g = (((a shr 8) and 255) * (1.0 - t) + ((b shr 8) and 255) * t).roundToInt().coerceIn(0, 255)
        val bl = ((a and 255) * (1.0 - t) + (b and 255) * t).roundToInt().coerceIn(0, 255)
        return (r shl 16) or (g shl 8) or bl
    }

    private fun argb(
        alpha: Int,
        rgb: Int,
    ): Int = ((alpha and 255) shl 24) or (rgb and 0xFFFFFF)

    private fun writePng(
        image: BufferedImage,
        file: File,
    ) {
        ImageIO.write(image, "png", file)
    }

    private fun writeMcmeta(
        file: File,
        frametime: Int,
        width: Int,
        height: Int,
        interpolate: Boolean,
    ) {
        file.writeText(
            "{\n    \"animation\": {\n        \"frametime\": $frametime,\n        \"interpolate\": $interpolate,\n" +
                "        \"width\": $width,\n        \"height\": $height\n    }\n}\n",
        )
    }
}

/** Draws all procedural shader-pack border wall fallback textures, models and item definitions into [output]. */
@CacheableTask
abstract class DrawBorderFallbacks : DefaultTask() {
    @get:OutputDirectory
    abstract val output: DirectoryProperty

    init {
        description = "Generates shader-pack border wall fallback textures, animations, models and items."
    }

    @TaskAction
    fun draw() {
        val root = output.get().asFile
        root.deleteRecursively()
        BorderFallbacks.generate(root)
    }
}
