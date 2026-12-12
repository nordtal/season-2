package eu.nordtal.season.build

import groovy.json.JsonSlurper
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class BorderFallbackMarkersTest {
    @TempDir
    lateinit var tempDir: File

    @Test
    fun everyGeneratedFallbackFaceCarriesValidDropMarkersAndSafeAlphaAcrossEveryFrame() {
        val out = tempDir.resolve("gen")
        BorderFallbacks.generate(out)

        val itemDir = out.resolve("assets/nordtal/items/border")
        val modelDir = out.resolve("assets/nordtal/models/item/border")
        val texDir = out.resolve("assets/nordtal/textures/item/border")
        val items = itemDir.listFiles { f -> f.isFile && f.name.contains("_fb_") && f.extension == "json" }.orEmpty().sorted()
        assertTrue(items.isNotEmpty(), "expected generated fallback items")

        val images = mutableMapOf<String, BufferedImage>()
        val frameSizes = mutableMapOf<String, Pair<Int, Int>>()

        val mcmetaFiles = texDir.listFiles { f -> f.isFile && f.name.endsWith(".png.mcmeta") }.orEmpty().sorted()
        assertEquals(
            listOf(
                "end_motes.png.mcmeta",
                "nether_embers.png.mcmeta",
                "snow.png.mcmeta",
                "snow_fade.png.mcmeta",
                "snow_far.png.mcmeta",
                "snow_far_fade.png.mcmeta",
            ),
            mcmetaFiles.map { it.name },
            "expected six animated particle sheets",
        )
        for (mcmeta in mcmetaFiles) {
            val parsed = JsonSlurper().parse(mcmeta) as Map<*, *>
            val anim = parsed["animation"] as Map<*, *>
            assertTrue(anim["width"] is Number && anim["height"] is Number, "${mcmeta.name} must state width and height")
            val expectInterpolate = mcmeta.name == "nether_embers.png.mcmeta" || mcmeta.name == "end_motes.png.mcmeta"
            assertEquals(expectInterpolate, anim["interpolate"], "${mcmeta.name} must set interpolate to $expectInterpolate")
            if (mcmeta.name.startsWith("snow")) {
                assertEquals(128, anim["width"])
                assertEquals(128, anim["height"])
                assertEquals(1, (anim["frametime"] as Number).toInt())
            }
        }

        for (itemFile in items) {
            val model = JsonSlurper().parse(modelDir.resolve(itemFile.name)) as Map<*, *>
            val elements = model["elements"] as List<*>
            val quads = elements.sumOf { ((it as Map<*, *>)["faces"] as Map<*, *>).size }
            val limit =
                when {
                    "_float" in itemFile.name -> 4
                    itemFile.name.startsWith("nether_") -> 6
                    else -> 8
                }
            assertTrue(quads <= limit, "${itemFile.name} has $quads faces, limit $limit")
        }

        val embersAnim = (JsonSlurper().parse(texDir.resolve("nether_embers.png.mcmeta")) as Map<*, *>)["animation"] as Map<*, *>
        assertEquals(128, (embersAnim["width"] as Number).toInt(), "nether_embers width must be 128")
        assertEquals(128, (embersAnim["height"] as Number).toInt(), "nether_embers height must be 128")

        val checkedTextures = mutableSetOf<String>()
        for (itemFile in items) {
            val itemJson = JsonSlurper().parse(itemFile) as Map<*, *>
            val modelObj = itemJson["model"] as Map<*, *>
            val modelId = (modelObj["model"] as String).removePrefix("nordtal:item/border/")
            val tints = (modelObj["tints"] as List<*>).map { ((it as Map<*, *>)["value"] as Number).toInt() }
            val modelFile = modelDir.resolve("$modelId.json")
            assertTrue(modelFile.isFile, "missing model for ${itemFile.name}: $modelFile")
            val modelJson = JsonSlurper().parse(modelFile) as Map<*, *>
            val textures = modelJson["textures"] as Map<*, *>
            val elements = modelJson["elements"] as List<*>

            for (elemAny in elements) {
                val elem = elemAny as Map<*, *>
                assertEquals(false, elem["shade"], "${modelFile.name} element must set shade to false")
                val faces = elem["faces"] as Map<*, *>
                for ((faceName, faceAny) in faces) {
                    val face = faceAny as Map<*, *>
                    val texKey = (face["texture"] as String).removePrefix("#")
                    val texId = (textures[texKey] as String).removePrefix("nordtal:item/border/")
                    val tintIdx = (face["tintindex"] as Number).toInt()
                    val tintRgb = tints[tintIdx]
                    val uv = (face["uv"] as List<*>).map { (it as Number).toDouble() }
                    val img = images.getOrPut(texId) { ImageIO.read(texDir.resolve("$texId.png")) }
                    val (frameW, frameH) = frameSizes.getOrPut(texId) { frameSize(texDir.resolve("$texId.png.mcmeta"), img) }
                    assertEquals(img.width, frameW, "$texId frame width")
                    assertTrue(frameH >= 1 && img.height % frameH == 0, "$texId height ${img.height} is no multiple of $frameH")
                    val frames = img.height / frameH

                    val uMin = (min(uv[0], uv[2]) / 16.0 * frameW).roundToInt()
                    val uMax = (max(uv[0], uv[2]) / 16.0 * frameW).roundToInt()
                    val vMin = (min(uv[1], uv[3]) / 16.0 * frameH).roundToInt()
                    val vMax = (max(uv[1], uv[3]) / 16.0 * frameH).roundToInt()
                    val corners =
                        listOf(
                            uMin to vMin,
                            (uMax - 1) to vMin,
                            uMin to (vMax - 1),
                            (uMax - 1) to (vMax - 1),
                        )

                    for (frame in 0 until frames) {
                        val yOff = frame * frameH
                        for ((cx, cy) in corners) {
                            val argb = img.getRGB(cx, yOff + cy)
                            assertTrue(
                                isFallbackMarker(tintRgb, argb),
                                "${itemFile.name} $faceName ($texId frame $frame) corner ($cx,$cy) lacks valid drop marker: " +
                                    "argb=0x%08X tint=0x%06X".format(argb, tintRgb),
                            )
                        }
                    }

                    if (checkedTextures.add(texId)) {
                        for (y in 0 until img.height) {
                            for (x in 0 until img.width) {
                                val argb = img.getRGB(x, y)
                                val a = (argb ushr 24) and 255
                                if (a == 0) continue
                                if (a == 1) {
                                    assertTrue(
                                        isAnyMarkerRgb(argb and 0xFFFFFF),
                                        "$texId ($x,$y) has alpha 1 on a non-marker pixel",
                                    )
                                    continue
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun everyGeneratedModelElementStaysWithinMinecraftCoordinateBounds() {
        val out = tempDir.resolve("bounds")
        BorderFallbacks.generate(out)

        val modelDir = out.resolve("assets/nordtal/models/item/border")
        val models = modelDir.listFiles { f -> f.isFile && f.extension == "json" }.orEmpty().sorted()
        assertTrue(models.isNotEmpty(), "expected generated border models")

        for (modelFile in models) {
            val modelJson = JsonSlurper().parse(modelFile) as Map<*, *>
            val elements = modelJson["elements"] as List<*>
            assertTrue(elements.isNotEmpty(), "${modelFile.name} must define at least one element")
            for ((idx, elemAny) in elements.withIndex()) {
                val elem = elemAny as Map<*, *>
                for (key in listOf("from", "to")) {
                    val coords = (elem[key] as List<*>).map { (it as Number).toDouble() }
                    assertEquals(3, coords.size, "${modelFile.name} element $idx $key must have 3 coordinates")
                    for ((axis, value) in coords.withIndex()) {
                        assertTrue(
                            value > -16.0 && value < 32.0,
                            "${modelFile.name} element $idx $key[$axis]=$value violates [-16.0, 32.0]",
                        )
                    }
                }
            }
        }
        for (look in listOf("field", "nether", "end")) {
            for (sub in listOf(0, 1, 2, 3, 5, 6, 7, 8)) {
                assertTrue(modelDir.resolve("${look}_strip_1_s$sub.json").isFile, "missing sub-step model ${look}_strip_1_s$sub")
                assertTrue(out.resolve("assets/nordtal/items/border/${look}_strip_1_s$sub.json").isFile)
            }
        }
    }

    @Test
    fun crestAndFloatTexturesKeepFineSamplingWhileTapersFitTheAtlasBudget() {
        val textures = generateTextures()
        for (tier in 0 until BorderFallbacks.TIER_COUNT) {
            for (look in listOf("field", "end", "nether")) {
                assertEquals(128, texture(textures, "${look}_top_t$tier").width)
            }
            for (look in listOf("field", "end")) {
                val float = texture(textures, "${look}_float_t$tier")
                assertEquals(128, float.width)
                assertEquals(128, float.height)
                val ramp = texture(textures, "${look}_fade_r${tier}_${tier + 1}")
                assertEquals(if (look == "field") 256 else 128, ramp.height)
            }
            val fieldBody = texture(textures, "field_body_t$tier")
            assertEquals(64, fieldBody.width)
            assertEquals(256, fieldBody.height)
            assertEquals(128, texture(textures, "end_body_t$tier").width)
            assertEquals(128, texture(textures, "nether_body_t$tier").width)
        }

        val spritePixels =
            textures.listFiles { f -> f.extension == "png" }.orEmpty().sumOf { f ->
                val image = ImageIO.read(f)
                val (frameWidth, frameHeight) = frameSize(textures.resolve("${f.name}.mcmeta"), image)
                frameWidth * frameHeight
            }
        assertTrue(spritePixels < 3_000_000, "border sprites occupy $spritePixels atlas pixels")
    }

    @Test
    fun endCrestCrossesTheAlphaCutoffInALavenderWave() {
        val textures = generateTextures()
        val top = texture(textures, "end_top_t0")
        val body = texture(textures, "end_body_t0")
        assertTrue(top.height >= 96)
        assertTrue((0 until top.width).all { top.getRGB(it, 0) ushr 24 <= 1 })
        assertTrue((0 until top.width).all { top.getRGB(it, top.height - 1) == body.getRGB(it, 0) })

        val contour =
            (0 until top.width).map { x ->
                val alphas = (1 until top.height - 1).map { y -> top.getRGB(x, y) ushr 24 }
                assertTrue(alphas.zipWithNext().all { (above, below) -> above <= below }, "alpha reversal at column $x")
                assertTrue(alphas.count { it in 2..25 } >= 6, "missing low-alpha steps at column $x")
                val y = alphas.indexOfFirst { it >= 26 } + 1
                assertTrue(y > 1, "missing cutoff at column $x")
                val rgb = top.getRGB(x, y)
                val red = (rgb ushr 16) and 255
                val green = (rgb ushr 8) and 255
                val blue = rgb and 255
                assertTrue(green >= 120 && red > green && blue > red, "dark or non-violet cutoff at ($x,$y)")
                y
            }
        assertEquals(contour.first(), contour.last(), "the wave must wrap seamlessly")
        assertTrue(contour.max() - contour.min() >= 12, "the wave varies by less than three quarters of a block")
        assertTrue(contour.zipWithNext().all { (left, right) -> abs(left - right) <= 2 }, "abrupt crest step")
    }

    @Test
    fun bodyMarkersKeepLocalOpacityAndNetherGroundFeathersToTransparent() {
        val textures = generateTextures()
        val end = texture(textures, "end_body_t0")
        val nether = texture(textures, "nether_body_t0")
        val netherTop = texture(textures, "nether_top_t0")
        for ((body, alpha) in listOf(end to 176, nether to 165)) {
            val marker = BorderFallbacks.BODY_MARKER_RGBS[if (body == end) 2 else 1]
            val laneCorners = (0 until 8).flatMap { lane -> listOf(lane * 16, lane * 16 + 15) }
            val interiorRows =
                (1 until body.height - 1)
                    .filter { y ->
                        laneCorners.all { x -> body.getRGB(x, y) == ((alpha shl 24) or marker) }
                    }.toSet()
            for (y in 1 until body.height - 1) {
                for (x in 0 until body.width) {
                    assertTrue(body.getRGB(x, y) ushr 24 != 1, "transparent stamp at ($x,$y)")
                }
            }
            val expectedRows = if (body == end) BorderFallbacks.GROUND_DEPTHS.map { it * 8 - 1 }.toSet() else emptySet()
            assertEquals(expectedRows, interiorRows)
        }
        for (x in 0 until nether.width) {
            assertEquals(nether.getRGB(x, 0), netherTop.getRGB(x, netherTop.height - 1))
            val alphas = (nether.height - 13 until nether.height - 1).map { y -> nether.getRGB(x, y) ushr 24 }
            assertTrue(alphas.zipWithNext().all { (above, below) -> above >= below })
            assertTrue(alphas.count { it in 2..150 } >= 6)
            assertTrue(nether.getRGB(x, nether.height - 1) ushr 24 <= 1)
        }

        val motes = texture(textures, "end_motes")
        val pixels = motes.getRGB(0, 0, motes.width, motes.height, null, 0, motes.width)
        assertTrue(pixels.any { it == 0xFFFFFFFF.toInt() })
        assertTrue(pixels.all { it ushr 24 == 1 || it and 0xFFFFFF == 0xFFFFFF })

        for (snowName in listOf("snow", "snow_fade", "snow_far", "snow_far_fade")) {
            val snow = texture(textures, snowName)
            val snowPixels = snow.getRGB(0, 0, snow.width, snow.height, null, 0, snow.width)
            assertTrue(
                snowPixels.all { it ushr 24 == 1 || it and 0xFFFFFF == 0xFFFFFF },
                "$snowName must keep white RGB on transparent pixels",
            )
        }
    }

    @Test
    fun floatTapersMeetTheBodyAtFullOpacityOnEveryAlignedSubstrip() {
        val textures = generateTextures()
        for (tier in 0 until BorderFallbacks.TIER_COUNT) {
            val body = texture(textures, "field_float_t$tier")
            val cap = texture(textures, "field_float_cap_t$tier")
            val texelsPerBlock = body.width / 8
            for (width in BorderFallbacks.WIDTHS) {
                val edge = texture(textures, "field_float_edge_t${tier}_w$width")
                val span = width * texelsPerBlock
                val edgeSpan = width * (edge.width / 8)
                for (start in 0 until body.width step span) {
                    val end = start + span - 1
                    for (y in 0 until body.height) {
                        assertEquals(body.getRGB(end, y), edge.getRGB(((end + 1) % body.width) / 2, y))
                        assertEquals(body.getRGB(start, y), edge.getRGB(start / 2, y))
                        assertTrue(edge.getRGB(start / 2 + edgeSpan - 1, y) ushr 24 <= 1)
                        assertTrue(cap.getRGB(0, y) ushr 24 <= 1 && cap.getRGB(cap.width - 1, y) ushr 24 <= 1)
                    }
                }
            }
        }
    }

    @Test
    fun rampEndpointsMatchNeighboringFlatTiersAndSnowNeverMirrorsHorizontally() {
        val textures = generateTextures()
        for (look in listOf("field", "end")) {
            val layers = if (look == "end") listOf("body", "top", "fade", "bottom") else listOf("body", "top", "fade")
            for (layer in layers) {
                for (near in 0 until BorderFallbacks.TIER_COUNT) {
                    val flat = texture(textures, "${look}_${layer}_t$near")
                    val far = near + 1
                    val ramp = texture(textures, "${look}_${layer}_r${near}_$far")
                    val farFlat = if (far < BorderFallbacks.TIER_COUNT) texture(textures, "${look}_${layer}_t$far") else null
                    val texelsPerBlock = ramp.width / 8
                    for (y in 0 until ramp.height) {
                        assertEquals(flat.getRGB(flat.width - 1, y), ramp.getRGB(0, y))
                        val end = ramp.getRGB(ramp.width - 1, y)
                        if (farFlat == null) {
                            assertTrue(end ushr 24 <= 1, "${look}_${layer}_r${near}_$far row $y must fade to 0")
                        } else {
                            assertEquals(farFlat.getRGB(0, y), end)
                        }
                        for (x in texelsPerBlock until ramp.width step texelsPerBlock) {
                            assertEquals(ramp.getRGB(x - 1, y), ramp.getRGB(x, y))
                        }
                    }
                }
            }
        }
        val models = textures.resolve("../../../models/item/border")
        for (name in listOf("ground_d6", "sky_top")) {
            for (mirror in listOf(false, true)) {
                val suffix = if (mirror) "_m" else ""
                val model = JsonSlurper().parse(models.resolve("field_fb_${name}_r0_1_8$suffix.json")) as Map<*, *>
                val elements = model["elements"] as List<*>
                for (element in elements.take(2)) {
                    val faces = (element as Map<*, *>)["faces"] as Map<*, *>
                    val north = (faces["north"] as Map<*, *>)["uv"] as List<*>
                    val south = (faces["south"] as Map<*, *>)["uv"] as List<*>
                    assertEquals(if (mirror) 16 else 0, south[0])
                    assertEquals(if (mirror) 0 else 16, south[2])
                    assertEquals(north[0], south[2])
                    assertEquals(north[2], south[0])
                }
            }
        }

        // Particle faces keep their horizontal orientation when the ramp is mirrored.
        for (mirror in listOf(false, true)) {
            val suffix = if (mirror) "_m" else ""
            val model = JsonSlurper().parse(models.resolve("field_fb_ground_d6_r0_1_8$suffix.json")) as Map<*, *>
            val elements = model["elements"] as List<*>
            val particleFaces =
                elements.flatMap { elem ->
                    ((elem as Map<*, *>)["faces"] as Map<*, *>).entries.mapNotNull { (faceName, f) ->
                        val fm = f as Map<*, *>
                        val tex = fm["texture"] as String
                        if (tex == "#snow" || tex == "#snow_fade") faceName as String to (fm["uv"] as List<*>) else null
                    }
                }
            assertTrue(particleFaces.isNotEmpty())
            for ((faceName, uv) in particleFaces) {
                val u0 = (uv[0] as Number).toInt()
                val u1 = (uv[2] as Number).toInt()
                if (faceName == "south") {
                    assertTrue(u0 < u1, "south snow UV mirrored on mirror=$mirror: $uv")
                } else {
                    assertTrue(u0 > u1, "north snow UV mirrored on mirror=$mirror: $uv")
                }
            }
        }

        // Sky-snow model must also never mirror horizontally across its vertical snow tiles.
        val skySnow = JsonSlurper().parse(models.resolve("field_fb_sky_snow_8.json")) as Map<*, *>
        for (elem in skySnow["elements"] as List<*>) {
            val faces = (elem as Map<*, *>)["faces"] as Map<*, *>
            for ((faceName, f) in faces) {
                val uv = ((f as Map<*, *>)["uv"] as List<*>).map { (it as Number).toInt() }
                if (faceName == "south") {
                    assertTrue(uv[0] < uv[2], "sky_snow south face mirrored: $uv")
                } else {
                    assertTrue(uv[0] > uv[2], "sky_snow north face mirrored: $uv")
                }
            }
        }
    }

    private fun generateTextures(): File {
        BorderFallbacks.generate(tempDir)
        return tempDir.resolve("assets/nordtal/textures/item/border")
    }

    private fun texture(
        directory: File,
        name: String,
    ): BufferedImage = ImageIO.read(directory.resolve("$name.png"))

    @Test
    fun veilPngPreservesEveryRgbaChannel() {
        val corner = 0x018E7AE1
        val colors =
            intArrayOf(
                corner,
                0x00FFFFFF,
                0x1AA08CCF,
                0x1BA08CCF,
                0xFF000000.toInt(),
                corner,
                0x1CA08CCE,
                0x1DA18CD0,
                0xFF000000.toInt(),
                corner,
                0x1CA08CCE,
                0x1DA18CD0,
                0,
                0x80112233.toInt(),
                0x807E2FDD.toInt(),
                -1,
            )
        val input = BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB)
        input.setRGB(0, 0, 4, 4, colors, 0, 4)
        val file = tempDir.resolve("veil.png")
        writeVeilPng(input, file)
        assertArrayEquals(colors, ImageIO.read(file).getRGB(0, 0, 4, 4, null, 0, 4))
    }

    @Test
    fun generatorOutputIsByteDeterministicAcrossRuns() {
        val run1 = tempDir.resolve("run1")
        val run2 = tempDir.resolve("run2")
        BorderFallbacks.generate(run1)
        BorderFallbacks.generate(run2)

        val files1 =
            run1
                .walkTopDown()
                .filter { it.isFile }
                .map { it.relativeTo(run1).invariantSeparatorsPath }
                .sorted()
                .toList()
        val files2 =
            run2
                .walkTopDown()
                .filter { it.isFile }
                .map { it.relativeTo(run2).invariantSeparatorsPath }
                .sorted()
                .toList()
        assertEquals(files1, files2)
        for (rel in files1) {
            assertTrue(
                run1.resolve(rel).readBytes().contentEquals(run2.resolve(rel).readBytes()),
                "non-deterministic output for $rel",
            )
        }
    }

    /** Frame size as Minecraft's AnimationMetadataSection reads it: width defaults to the image, height to width. */
    private fun frameSize(
        mcmeta: File,
        img: BufferedImage,
    ): Pair<Int, Int> {
        if (!mcmeta.isFile) {
            return img.width to img.height
        }
        val anim = (JsonSlurper().parse(mcmeta) as Map<*, *>)["animation"] as Map<*, *>
        val w = (anim["width"] as Number?)?.toInt() ?: img.width
        val h = (anim["height"] as Number?)?.toInt() ?: w
        return w to h
    }

    private fun isFallbackMarker(
        tintRgb: Int,
        argb: Int,
    ): Boolean {
        val a = ((argb ushr 24) and 255) / 255.0
        val r = ((argb ushr 16) and 255) / 255.0
        val g = ((argb ushr 8) and 255) / 255.0
        val b = (argb and 255) / 255.0
        if (tintRgb == BorderFallbacks.FALLBACK_TINT) {
            return a > 0.002 && BorderFallbacks.BODY_MARKER_RGBS.any { rgbMatches(r, g, b, it) }
        }
        return tintRgb in BorderFallbacks.PARTICLE_TINTS &&
            a > 0.002 &&
            a < 1.5 / 255.0 &&
            rgbMatches(r, g, b, BorderFallbacks.PARTICLE_MARKER_RGB)
    }

    private fun isAnyMarkerRgb(rgb: Int): Boolean = rgb in BorderFallbacks.BODY_MARKER_RGBS || rgb == BorderFallbacks.PARTICLE_MARKER_RGB

    private fun rgbMatches(
        r: Double,
        g: Double,
        b: Double,
        rgb: Int,
    ): Boolean =
        abs(r - ((rgb shr 16) and 255) / 255.0) < 0.0019 &&
            abs(g - ((rgb shr 8) and 255) / 255.0) < 0.0019 &&
            abs(b - (rgb and 255) / 255.0) < 0.0019
}
