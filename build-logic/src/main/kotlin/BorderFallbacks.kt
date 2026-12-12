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
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Generates shader-pack border wall fallback textures, animations, models and item definitions deterministically.
 * Veil opacity varies continuously, and every sampled UV corner carries a marker for core/item.vsh.
 */
object BorderFallbacks {
    /** Constant item tint shared by all body, top, bottom, float and sky fallback faces. */
    const val FALLBACK_TINT = 0xFEFFFD

    /** Marker RGB stamped at UV corners of animated particle sheets (alpha 1/255). */
    const val PARTICLE_MARKER_RGB = 0xF0F5FE

    /** Constant item tint of the Overworld flight snowfall overlay. */
    const val SKY_SNOW_TINT = 0xB8DCFF

    /** Widths in blocks supported by fallback strip models. */
    val WIDTHS = listOf(1, 2, 4, 8)

    /** Number of horizontal distance alpha tiers baked into fallback textures. */
    const val TIER_COUNT = 8

    /** Body depth classes in blocks for Overworld and End grounded fallbacks. */
    val GROUND_DEPTHS = listOf(6, 12, 18, 24)

    /** Below-foot bridging depth extensions in blocks for Nether grounded fallbacks. */
    val NETHER_EXTENSIONS = listOf(0, 2, 4, 8, 16)

    private const val BOTTOM_FADE_BLOCKS = 4
    private const val CREST_WIDTH = 128
    private const val FLOAT_HEIGHT = 128
    private const val END_CREST_MIST = 0xA08CCF
    private const val SNOW_W = 128
    private const val SNOW_H = 128
    private const val SNOW_FRAMES = 64
    private const val EMBER_W = 128
    private const val EMBER_H = 128
    private const val SMALL_PARTICLE_W = 64
    private const val SMALL_PARTICLE_H = 64
    private const val EMBER_FRAMES = 32
    private const val MOTE_FRAMES = 24

    /** Distance of particle faces in front of each side of the body, in model units. */
    private const val PARTICLE_Z = 0.64

    private val LARGE_PARTICLE_MARKER_X = intArrayOf(0, 15, 16, 31, 32, 47, 48, 63, 64, 79, 80, 95, 96, 111, 112, 127)
    private val SNOW_MARKER_Y = intArrayOf(0, SNOW_H - 1)
    private val EMBER_MARKER_Y = intArrayOf(0, EMBER_H - 1)
    private val SMALL_PARTICLE_MARKER_X = intArrayOf(0, 7, 8, 15, 16, 23, 24, 31, 32, 39, 40, 47, 48, 55, 56, 63)
    private val SMALL_PARTICLE_MARKER_Y = intArrayOf(0, SMALL_PARTICLE_H - 1)

    private fun bodyWidth(look: LookSpec): Int = if (look.jaggedTop) 64 else 128

    private fun bodyTileHeight(look: LookSpec): Int = 128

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
        val hasFloat: Boolean,
        val smoothBody: Boolean,
        val starRgb: Int?,
        val seed: Int,
    )

    private val LOOKS =
        listOf(
            LookSpec(
                name = "field",
                shades = intArrayOf(0x3060D2, 0x4678EC, 0x6698FF),
                light = 0x8CB8FF,
                mist = 0x90BAF6,
                markerRgb = 0x5282E9,
                particleTint = SKY_SNOW_TINT,
                particleSheet = null,
                tiers = intArrayOf(134, 116, 98, 82, 66, 50, 36, 28),
                topBlocks = 6,
                jaggedTop = true,
                hasBottomFade = false,
                hasFloat = true,
                smoothBody = true,
                starRgb = null,
                seed = 101,
            ),
            LookSpec(
                name = "nether",
                shades = intArrayOf(0x8E4A3A, 0xB45E44, 0xD27A50),
                light = 0xF0A068,
                mist = 0x6A3026,
                markerRgb = 0xB45E45,
                particleTint = 0xFFD8A0,
                particleSheet = "nether_embers",
                tiers = intArrayOf(165, 144, 124, 104, 84, 65, 48, 32),
                topBlocks = 3,
                jaggedTop = false,
                hasBottomFade = false,
                hasFloat = false,
                smoothBody = true,
                starRgb = null,
                seed = 202,
            ),
            LookSpec(
                name = "end",
                shades = intArrayOf(0x7462C4, 0x8E7AE0, 0xAC98F6),
                light = 0xC6B8FA,
                mist = 0x261C3C,
                markerRgb = 0x8E7AE1,
                particleTint = 0xE8E2FF,
                particleSheet = "end_motes",
                tiers = intArrayOf(176, 152, 128, 104, 82, 60, 38, 18),
                topBlocks = 6,
                jaggedTop = false,
                hasBottomFade = true,
                hasFloat = true,
                smoothBody = true,
                starRgb = 0xF4F0FF,
                seed = 303,
            ),
        )

    /** Body-palette marker RGB of every look, which core/item.vsh matches on faces with [FALLBACK_TINT]. */
    val BODY_MARKER_RGBS: List<Int> = LOOKS.map { it.markerRgb }

    /** Particle tint of every look's ground and float items, which core/item.vsh matches with particle markers. */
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
            if (look.hasFloat) {
                val body = drawFloatBody(look, alpha)
                writeVeilPng(body, File(texDir, "${look.name}_float_t$tier.png"))
                val capName = "${look.name}_float_cap_t$tier"
                writeVeilPng(drawFloatEdge(look, body, 8, cap = true), File(texDir, "$capName.png"))
                for (width in WIDTHS) {
                    val name = "${look.name}_float_edge_t${tier}_w$width"
                    writeVeilPng(drawFloatEdge(look, body, width, cap = false), File(texDir, "$name.png"))
                }
            }
        }
        if (look.name != "nether") {
            for ((near, far) in rampTiers()) {
                writeVeilTextures(look, texDir, "r${near}_$far", look.tiers[near], look.tiers.getOrElse(far) { 0 })
            }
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
        val skyColumns = if (nether) columnAlphas(32, near, far) else columns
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

    private fun drawBody(
        look: LookSpec,
        columns: DoubleArray,
        groundFeather: Boolean,
    ): BufferedImage {
        val w = columns.size
        val h = if (w == 32) 64 else bodyTileHeight(look)
        val step = w / 8
        val outerFade = look.jaggedTop && columns.last() < 1.0
        val tile = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until h) {
            // The same footer feathers less than two blocks even on a full 21-block chasm strip.
            val envelope = if (groundFeather) smoothstep(0.0, h * 0.09, (h - 1 - y).toDouble()) else 1.0
            for (x in 0 until w) {
                val u = tileColumn(x, w, step)
                val baseCol = columns[x]
                val wisp =
                    if (outerFade && x in 1 until (w - 1)) {
                        val jx = joinedColumn(x, step)
                        val t = jx.toDouble() / (w - 1)
                        val env = smoothstep(0.0, 0.14, t) * smoothstep(1.0, 0.18, t)
                        val wave = periodicValueNoise2D(jx / (w / 2.0), y / (h / 4.0), 2, 4, look.seed + 131) - 0.5
                        val fine = periodicValueNoise2D(jx / (w / 4.0), y / (h / 8.0), 4, 8, look.seed + 157) - 0.5
                        (wave * 18.0 + fine * 10.0) * env
                    } else {
                        0.0
                    }
                val opacity = (baseCol + wisp).coerceAtLeast(0.0) * envelope
                val a = smoothAlpha(opacity)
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
            // Only ground strip depth cuts introduce interior V corners.
            for (depth in GROUND_DEPTHS) stampBodyRow(img, depth * h / 16 - 1, look)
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
            img.setRGB(mx, y, argb(max(1, alpha), look.markerRgb))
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
        val bodyH = bodyTileHeight(look)
        val step = w / 8
        val h = look.topBlocks * step
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val rays = rayReach(look, w)
        val rayGlow = if (look.jaggedTop) rayShimmer(look, w) else DoubleArray(w)
        val wave = edgeWave(w, look.seed + 17)
        val mist = if (look.hasBottomFade) END_CREST_MIST else look.mist
        for (y in 0 until h - 1) {
            val fromBottom = (h - 1 - y).toDouble() / (h - 1)
            for (x in 0 until w) {
                val u = tileColumn(x, w, step)
                val eased =
                    when {
                        look.jaggedTop -> {
                            // Keep the lower 18% near full strength so the body-to-top transition above grass is seamless.
                            val adjusted = ((fromBottom - 0.18) / 0.82).coerceAtLeast(0.0)
                            val rayProfile = smoothstep(0.0, 1.0, 1.0 - adjusted / rays[u])
                            (rayProfile * (0.92 + 0.14 * rayGlow[u])).coerceIn(0.0, 1.0)
                        }

                        look.hasBottomFade -> {
                            val shift = 0.17 + 4.0 * wave[u] / (h - 1)
                            smoothstep(0.0, 1.0, (1.0 - fromBottom - shift) / (1.0 - shift))
                        }

                        else -> {
                            smoothstep(0.0, 1.0, 1.0 - fromBottom * (1.0 + wave[u] / (h - 1)))
                        }
                    }
                val opacity = columns[x] * eased
                val a = smoothAlpha(opacity)
                if (a == 0) {
                    img.setRGB(x, y, 0)
                } else {
                    val baseShade = bodyShade(look, u, 0, w, bodyH)
                    val lit =
                        when {
                            look.hasBottomFade -> baseShade
                            look.jaggedTop -> blendRgb(baseShade, look.light, (0.20 + 0.35 * rayGlow[u]) * (1.0 - eased * 0.5))
                            else -> blendRgb(baseShade, look.light, (1.0 - eased) * 0.40)
                        }
                    val mistCap = if (look.jaggedTop) 0.45 else 0.90
                    img.setRGB(x, y, argb(a, applyFadeMist(lit, mist, opacity, eased, mistCap)))
                }
            }
        }
        val bodyStep = body.width / 8
        for (x in 0 until w) {
            val source = x * body.width / w
            // Expanding the compact field body must keep a marker one texel wide.
            val sample =
                if (w > body.width && isNearMarker(source, bodyStep) && !isNearMarker(x, step)) {
                    if (source % bodyStep == 0) source + 1 else source - 1
                } else {
                    source
                }
            img.setRGB(x, h - 1, body.getRGB(sample, 0))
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
        val bodyH = bodyTileHeight(look)
        val step = w / 8
        val h = BOTTOM_FADE_BLOCKS * step
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val wave = edgeWave(w, look.seed + 53)
        for (y in 1 until h) {
            val fromTop = y.toDouble() / (h - 1).coerceAtLeast(1)
            for (x in 0 until w) {
                val u = tileColumn(x, w, step)
                val eased = smoothstep(0.0, 1.0, 1.0 - fromTop * (1.0 + wave[u] / (h - 1)))
                val opacity = columns[x] * eased
                val a = smoothAlpha(opacity)
                if (a == 0) {
                    img.setRGB(x, y, 0)
                } else {
                    val base = bodyShade(look, u, y, w, bodyH)
                    img.setRGB(x, y, argb(a, applyFadeMist(base, look.mist, opacity, eased)))
                }
            }
        }
        for (x in 0 until w) img.setRGB(x, 0, body.getRGB(wideColumn(x, w), 0))
        stampBodyRow(img, 0, look)
        stampBodyRow(img, h - 1, look)
        return img
    }

    /** Per-column reach of curtain rays, using smooth non-repeating waves so cutout shaders never clip hard vertical bars. */
    private fun rayReach(
        look: LookSpec,
        w: Int,
    ): DoubleArray =
        DoubleArray(w) { x ->
            val n1 = periodicValueNoise1D(x * 2.0 / w, 2, look.seed + 17)
            val n2 = periodicValueNoise1D(x * 3.0 / w, 3, look.seed + 41)
            val n3 = periodicValueNoise1D(x * 5.0 / w, 5, look.seed + 73)
            val n4 = periodicValueNoise1D(x * 7.0 / w, 7, look.seed + 109)
            (0.70 + 0.08 * n1 + 0.08 * n2 + 0.07 * n3 + 0.05 * n4).coerceIn(0.68, 0.98)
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

    /** A gentle low-frequency wavy edge offset, periodic over the tile width. */
    private fun edgeWave(
        w: Int,
        seed: Int,
    ): DoubleArray {
        val scale = w / 64.0
        return DoubleArray(w) { x ->
            val n1 = periodicValueNoise1D(x / (w / 4.0), 4, seed)
            val n2 = periodicValueNoise1D(x / (w / 8.0), 8, seed + 23)
            (1.8 * (2.0 * n1 - 1.0) + 0.8 * (2.0 * n2 - 1.0)) * scale
        }
    }

    private fun drawFloatBody(
        look: LookSpec,
        tierAlpha: Int,
    ): BufferedImage {
        val w = CREST_WIDTH
        val h = FLOAT_HEIGHT
        val step = w / 8
        val topPx = if (look.jaggedTop) (h * 34) / 80 else (h * 24) / 80
        val bottomPx = if (look.jaggedTop) (h * 20) / 80 else (h * 16) / 80
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val rays = rayReach(look, w)
        val topWave = edgeWave(w, look.seed + 89)
        val bottomWave = edgeWave(w, look.seed + 97)
        for (y in 0 until h) {
            val intoTop = (y + 0.5) / topPx
            for (x in 0 until w) {
                val u = tileColumn(x, w, step)
                val top =
                    if (look.jaggedTop) {
                        smoothstep(0.0, 1.0, 1.0 - (1.0 - intoTop) / rays[u])
                    } else {
                        smoothstep(0.0, 1.0, intoTop + topWave[u] / topPx)
                    }
                val bottom = smoothstep(0.0, 1.0, (h - y - 0.5) / bottomPx + bottomWave[u] / bottomPx)
                val envelope = min(top, bottom)
                val opacity = tierAlpha * envelope
                val a = smoothAlpha(opacity)
                if (a == 0) {
                    img.setRGB(x, y, 0)
                } else {
                    val lift = if (y < topPx && !look.hasBottomFade) (1.0 - y.toDouble() / topPx) * 0.35 else 0.0
                    val lit = blendRgb(bodyShade(look, u, y, w, h), look.light, lift)
                    img.setRGB(x, y, argb(a, applyFadeMist(lit, look.mist, opacity, envelope)))
                }
            }
        }
        bakeStars(img, look, topPx, h - bottomPx / 2, 4, 2)
        for (y in 0 until h) img.setRGB(w - 1, y, img.getRGB(0, y))
        return markFloat(img, look)
    }

    private fun drawFloatEdge(
        look: LookSpec,
        body: BufferedImage,
        width: Int,
        cap: Boolean,
    ): BufferedImage {
        val w = body.width / 2
        val h = body.height
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val span = width * (w / 8)
        for (x in 0 until w) {
            val sourceX = wideColumn(x, w)
            val t = (x % span).toDouble() / (span - 1)
            val fade = if (cap) smoothstep(0.0, 1.0, 2.0 * min(t, 1.0 - t)) else smoothstep(1.0, 0.0, t)
            for (y in 0 until h) {
                val pixel = body.getRGB(sourceX, y)
                val a = pixel ushr 24
                if (fade == 1.0) {
                    img.setRGB(x, y, pixel)
                } else {
                    val opacity = a * fade
                    val faded = smoothAlpha(opacity)
                    if (faded == 0) {
                        img.setRGB(x, y, 0)
                    } else {
                        img.setRGB(x, y, argb(faded, applyFadeMist(pixel and 0xFFFFFF, look.mist, opacity, fade)))
                    }
                }
            }
        }
        return markFloat(img, look)
    }

    /** Preserves both sides of each UV split when sampling a tile at half width. */
    private fun wideColumn(
        x: Int,
        compactWidth: Int,
    ): Int = 2 * x + if ((x + 1) % (compactWidth / 8) == 0) 1 else 0

    private fun markFloat(
        img: BufferedImage,
        look: LookSpec,
    ): BufferedImage {
        for (mx in bodyMarkerX(img.width)) {
            img.setRGB(mx, 0, argb(1, look.markerRgb))
            img.setRGB(mx, img.height - 1, argb(1, look.markerRgb))
        }
        return img
    }

    private fun drawSkyFade(
        look: LookSpec,
        columns: DoubleArray,
        body: BufferedImage,
    ): BufferedImage {
        val w = body.width
        val h = if (look.jaggedTop) 128 else 64
        val step = w / 8
        val outerFade = look.jaggedTop && columns.last() < 1.0
        val img = BufferedImage(w, h * 2, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until h) {
            val envelope = smoothstep(0.0, 1.0, y / (h * 0.78))
            for (x in 0 until w) {
                val u = tileColumn(x, w, step)
                val wisp =
                    if (outerFade && x in 1 until (w - 1)) {
                        val jx = joinedColumn(x, step)
                        val t = jx.toDouble() / (w - 1)
                        val env = smoothstep(0.0, 0.14, t) * smoothstep(1.0, 0.18, t)
                        val wave = periodicValueNoise2D(jx / (w / 2.0), y / (h / 4.0), 2, 4, look.seed + 131) - 0.5
                        val fine = periodicValueNoise2D(jx / (w / 4.0), y / (h / 8.0), 4, 8, look.seed + 157) - 0.5
                        (wave * 18.0 + fine * 10.0) * env
                    } else {
                        0.0
                    }
                val opacity = (columns[x] + wisp).coerceAtLeast(0.0) * envelope
                val a = smoothAlpha(opacity)
                val base = bodyShade(look, u, y, w, h)
                val topPixel =
                    when {
                        y == h - 1 -> body.getRGB(x, 0)
                        a == 0 -> 0
                        else -> argb(a, applyFadeMist(base, look.mist, opacity, envelope))
                    }
                img.setRGB(x, y, topPixel)
                val bodyRow = y * (body.height / 2 - 1) / (h - 1)
                img.setRGB(x, y + h, body.getRGB(x, bodyRow))
            }
        }
        stampBodyRow(img, 0, look)
        stampBodyRow(img, img.height - 1, look)
        return img
    }

    /** Smooths opacity without dithering and reserves alpha 1 for drop markers. */
    private fun smoothAlpha(opacity: Double): Int {
        val a = opacity.roundToInt()
        return if (a < 2) 0 else min(255, a)
    }

    /** Blends RGB smoothly toward [mist] as opacity approaches the low-alpha cutoff so both smooth and cutout shaders dissolve cleanly. */
    private fun applyFadeMist(
        rgb: Int,
        mist: Int,
        opacity: Double,
        envelope: Double,
        maxMix: Double = 0.90,
    ): Int {
        val alphaMix = smoothstep(64.0, 20.0, opacity) * 0.85
        val envMix = smoothstep(0.40, 0.0, envelope) * 0.70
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
        val nearPoints = stratified(w, h, if (far) 6 else 10, if (far) 5 else 8, 401)
        val farPoints = stratified(w, h, if (far) 6 else 10, if (far) 5 else 8, 501)
        val frames = Array(SNOW_FRAMES) { IntArray(w * h) }
        val nearCore = if (far) 66 else 88
        val nearWisp = if (far) 46 else 60
        val farAlpha = if (far) 40 else 52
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
                if (shape < 0.18) {
                    put(buf, fx + if (shape < 0.09) 1 else -1, fy, (nearWisp * edgeScale).roundToInt())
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
        val marker = argb(1, PARTICLE_MARKER_RGB)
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

        val depths = if (look.name == "nether") NETHER_EXTENSIONS else GROUND_DEPTHS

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
                        buildNetherGroundModel(look, depth, tier, w, phase, mirror, particles)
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
                if (look.hasFloat) {
                    val particles = tier <= 4 && look.particleSheet != null
                    val variant = variantSuffix(w, phase, mirror = false)
                    for (edge in FloatEdge.entries) {
                        val shape = if (edge == FloatEdge.NONE) "" else "_${edge.name.lowercase()}"
                        val name = "${look.name}_fb_float${shape}_t$tier$variant"
                        write(name, buildFloatModel(look, tier, w, phase, particles, edge), particles)
                    }
                }
            }
            if (look.name != "nether") {
                for ((near, far) in rampTiers()) {
                    for (mirror in listOf(false, true)) {
                        emit("r${near}_$far", far, w, phase, mirror)
                    }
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
        for (top in listOf(false, true)) {
            val textures = linkedMapOf("particle" to "nordtal:item/border/snow", "snow" to "nordtal:item/border/snow")
            if (top) textures["snow_fade"] = "nordtal:item/border/snow_fade"
            val prefix = if (top) "field_fb_float_snow_top" else "field_fb_float_snow"
            for ((w, phase) in alignedVariants()) {
                val name = "$prefix${variantSuffix(w, phase, mirror = false)}"
                val x0 = 8.0 - w / 2.0
                val x1 = 8.0 + w / 2.0
                val (ua, ub) = uvRange(w, phase, mirror = false)
                val elements = mutableListOf<String>()
                appendParticleFacePair(elements, x0, 0, x1, 8, ua, 0, ub, 16, "#snow", 0)
                appendParticleFacePair(elements, x0, 8, x1, 16, ua, 0, ub, 16, if (top) "#snow_fade" else "#snow", 0)
                File(modelDir, "$name.json").writeText(modelJson(textures, elements))
                File(itemDir, "$name.json").writeText(skySnowItemJson(name))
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
        val bodyTop = 12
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
                // Model Y=10 is two blocks below bodyTop: snow covers foot..foot+8 and snow_fade covers foot+8..foot+16.
                val snowTex = if (tier >= 4) "snow_far" else "snow"
                val fadeTex = if (tier >= 4) "snow_far_fade" else "snow_fade"
                textures["snow"] = "nordtal:item/border/$snowTex"
                textures["snow_fade"] = "nordtal:item/border/$fadeTex"
                appendParticleFacePair(elements, x0, 10, x1, 18, pua, 0, pub, 16, "#snow", 1)
                appendParticleFacePair(elements, x0, 18, x1, 26, pua, 0, pub, 16, "#snow_fade", 1)
            } else {
                textures["motes"] = "nordtal:item/border/${look.particleSheet}"
                appendParticleFacePair(elements, x0, 9, x1, 17, pua, 0, pub, 16, "#motes", 1)
            }
        }
        return modelJson(textures, elements)
    }

    private fun buildNetherGroundModel(
        look: LookSpec,
        ext: Int,
        tier: Int,
        w: Int,
        phase: Int,
        mirror: Boolean,
        hasParticles: Boolean,
    ): String {
        val textures =
            linkedMapOf(
                "particle" to "nordtal:item/border/nether_body_t$tier",
                "body" to "nordtal:item/border/nether_body_t$tier",
                "top" to "nordtal:item/border/nether_top_t$tier",
            )
        val elements = mutableListOf<String>()
        val x0 = 8.0 - w / 2.0
        val x1 = 8.0 + w / 2.0
        val (ua, ub) = uvRange(w, phase, mirror)
        // Model height 19 is the panel's ground: the body rises 2 blocks above it and fades out 3 blocks higher.
        val bodyTop = 21
        val depth = 5 + ext
        elements += doubleSidedFace(x0, bodyTop - depth, x1, bodyTop, 8.0, ua, 0, ub, 16, "#body", 0)
        elements += doubleSidedFace(x0, bodyTop, x1, bodyTop + look.topBlocks, 8.0, ua, 0, ub, 16, "#top", 0)
        if (hasParticles) {
            textures["embers"] = "nordtal:item/border/${look.particleSheet}"
            appendParticleFacePair(elements, x0, 18, x1, 26, ua, 0, ub, 16, "#embers", 1)
        }
        return modelJson(textures, elements)
    }

    private enum class FloatEdge {
        NONE,
        LEFT,
        RIGHT,
        CAP,
    }

    private fun buildFloatModel(
        look: LookSpec,
        tier: Int,
        w: Int,
        phase: Int,
        hasParticles: Boolean,
        edge: FloatEdge,
    ): String {
        val texVariant =
            when (edge) {
                FloatEdge.NONE -> "float_t$tier"
                FloatEdge.CAP -> "float_cap_t$tier"
                else -> "float_edge_t${tier}_w$w"
            }
        val textures =
            linkedMapOf(
                "particle" to "nordtal:item/border/${look.name}_$texVariant",
                "body" to "nordtal:item/border/${look.name}_$texVariant",
            )
        val elements = mutableListOf<String>()
        val x0 = 8.0 - w / 2.0
        val x1 = 8.0 + w / 2.0
        val (ua, ub) = uvRange(w, phase, mirror = false)
        val (bodyU0, bodyU1) =
            when (edge) {
                FloatEdge.CAP -> {
                    0 to 16
                }

                FloatEdge.LEFT -> {
                    // Reverse the next slice so the inner end samples the texel shared with the adjoining slice.
                    val (nextU0, nextU1) = uvRange(w, (phase + w) % 8, mirror = false)
                    nextU1 to nextU0
                }

                else -> {
                    ua to ub
                }
            }
        // Model height 6 is the player's feet: the body covers 3 blocks below them to 7 above.
        elements += doubleSidedFace(x0, 3, x1, 13, 8.0, bodyU0, 0, bodyU1, 16, "#body", 0)
        if (hasParticles) {
            if (look.particleSheet == null) {
                textures["snow_fade"] = "nordtal:item/border/snow_fade"
                appendParticleFacePair(elements, x0, 7, x1, 15, ua, 0, ub, 16, "#snow_fade", 1)
            } else {
                textures["motes"] = "nordtal:item/border/${look.particleSheet}"
                appendParticleFacePair(elements, x0, 6, x1, 14, ua, 0, ub, 16, "#motes", 1)
            }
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
        val n1 = periodicValueNoise2D(x / (w / 4.0), y / (h / 8.0), 4, 8, look.seed)
        val n2 = periodicValueNoise2D(x / (w / 8.0), y / (h / 16.0), 8, 16, look.seed + 31)
        if (look.smoothBody) {
            val soft = (0.65 * n1 + 0.35 * n2).coerceIn(0.0, 1.0)
            return if (soft < 0.5) {
                blendRgb(look.shades[0], look.shades[1], soft * 2.0)
            } else {
                blendRgb(look.shades[1], look.shades[2], (soft - 0.5) * 2.0)
            }
        }
        val dither = (hash2D(x, y, look.seed + 59) - 0.5) * 0.14
        val tone = (0.55 * n1 + 0.45 * n2 + dither).coerceIn(0.0, 0.999)
        val idx =
            when {
                tone < 0.36 -> 0
                tone < 0.64 -> 1
                else -> 2
            }
        return look.shades[idx]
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
