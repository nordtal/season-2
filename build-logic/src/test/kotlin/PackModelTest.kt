package eu.nordtal.season.build

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

class PackModelTest {
    @TempDir
    lateinit var pack: File

    @Test
    fun aGlyphNamesItsFilesPixelSizeAndTheValuesThePanelEdits() {
        allocation(
            """
            {"fonts": [{"font": "minecraft:default", "blocks": [{"range": "FE000-FE00F", "title": "Badges", "glyphs": [
              {"code": "FE001", "title": "Glyph", "constant": "STAR", "name": "star", "texture": "nordtal:badges/star.png",
               "height": 8, "ascent": 7, "status": "keep", "about": "A star."}]}]}]}
            """,
        )
        png("src/assets/nordtal/textures/badges/star.png", 9, 7)
        file("art/assets/nordtal/textures/badges/star.aseprite").writeText("")

        val glyph = only(only(only(fonts()).list("blocks")).list("glyphs"))

        assertEquals("FE001", glyph["code"])
        assertEquals("STAR", glyph["constant"])
        assertEquals("star", glyph["name"])
        assertEquals("keep", glyph["status"])
        assertEquals(8, glyph["height"])
        assertEquals(7, glyph["ascent"])
        assertEquals("A star.", glyph["about"])
        val texture = glyph.map("texture")
        assertEquals("nordtal:badges/star.png", texture["id"])
        assertEquals("src/assets/nordtal/textures/badges/star.png", texture["png"])
        assertEquals("art/assets/nordtal/textures/badges/star.aseprite", texture["aseprite"])
        assertEquals(true, texture["asepriteExists"])
        assertEquals(9, texture["width"])
        assertEquals(7, texture["height"])
    }

    @Test
    fun aGlyphWhosePngTheBuildDrawsNamesTheDrawnFile() {
        allocation(
            """
            {"fonts": [{"font": "nordtal:ui_panel", "lists": [{"constant": "PANELS"}], "blocks": [{"range": "FE3A0-FE3AF", "title": "Chest panels", "glyphs": [
              {"code": "FE3A0", "list": "PANELS", "title": "1 row", "texture": "nordtal:ui/kit/chest_1.png", "height": 148, "ascent": 21},
              {"code": "FE3A1", "list": "PANELS", "title": "2 rows", "texture": "nordtal:ui/kit/chest_2.png", "height": 166, "ascent": 21}]}]}]}
            """,
        )
        png("build/generated/chest-panels/assets/nordtal/textures/ui/kit/chest_1.png", 176, 148)

        val model =
            PackModel.of(
                GlyphAllocation.read(pack.resolve("glyphs.json")),
                pack,
                generated = listOf(pack.resolve("build/generated/chest-panels")),
            )
        val (drawn, absent) = only(only(model.list("fonts")).list("blocks")).list("glyphs").map { it.map("texture") }

        assertEquals("build/generated/chest-panels/assets/nordtal/textures/ui/kit/chest_1.png", drawn["png"])
        assertEquals(listOf(true, true, 176, 148), listOf(drawn["pngExists"], drawn["generated"], drawn["width"], drawn["height"]))
        assertEquals("src/assets/nordtal/textures/ui/kit/chest_2.png", absent["png"])
        assertEquals(listOf(false, false), listOf(absent["pngExists"], absent["generated"]))
    }

    @Test
    fun aGlyphCarriesItsTitle() {
        allocation(
            """
            {"fonts": [{"font": "nordtal:ui_panel", "lists": [{"constant": "PANELS"}], "blocks": [{"range": "FE3A0-FE3AF", "title": "Chest panels", "glyphs": [
              {"code": "FE3A0", "list": "PANELS", "title": "1 row", "texture": "nordtal:ui/kit/chest_1.png", "height": 148, "ascent": 21}]}]}]}
            """,
        )

        assertEquals("1 row", only(only(only(fonts()).list("blocks")).list("glyphs"))["title"])
    }

    @Test
    fun aSheetIsOneEntryWithItsCells() {
        allocation(
            """
            {"fonts": [{"font": "nordtal:gui_r{row}", "rows": 2, "pitch": 18, "constant": "ROWS", "blocks": [
              {"range": "FE110-FE11F", "title": "Icons", "texture": "nordtal:icons.png", "height": 8, "ascent": -9,
               "glyphs": [{"code": "FE110", "title": "Glyph", "constant": "SPAWN"}, {"code": "FE111", "title": "Glyph", "constant": "DEATH", "status": "placeholder"}]},
              {"title": "Text", "texture": "nordtal:text.png", "height": 5, "ascent": -10, "chars": ["AB", "C\u0000"]}]}]}
            """,
        )
        png("src/assets/nordtal/textures/icons.png", 16, 8)
        png("src/assets/nordtal/textures/text.png", 10, 10)

        val font = only(fonts())
        assertEquals(2, font["rows"])
        val (icons, text) = font.list("blocks")

        assertEquals("sheet", icons["kind"])
        assertEquals(8, icons["height"])
        assertEquals(16, icons.map("texture")["width"])
        assertEquals(
            listOf(listOf(0, 0, "FE110", "SPAWN", null), listOf(0, 1, "FE111", "DEATH", "placeholder")),
            icons.list("cells").map { listOf(it["row"], it["column"], it["code"], it["constant"], it["status"]) },
        )
        assertEquals(
            listOf(listOf(0, 0, "41"), listOf(0, 1, "42"), listOf(1, 0, "43")),
            text.list("cells").map { listOf(it["row"], it["column"], it["code"]) },
        )
        assertFalse("glyphs" in icons)
        assertEquals(listOf(false, true), listOf(icons["characters"], text["characters"]))
    }

    @Test
    fun aGlyphHoldsOnlyTheStatusItSetsAndTheBlockHoldsItsOwn() {
        allocation(
            """
            {"fonts": [{"font": "minecraft:default", "blocks": [{"range": "FE000-FE00F", "title": "Badges", "status": "placeholder",
              "height": 8, "ascent": 7, "glyphs": [
              {"code": "FE001", "title": "Glyph", "constant": "STAR", "name": "star", "texture": "nordtal:star.png"},
              {"code": "FE002", "title": "Glyph", "constant": "MOON", "name": "moon", "texture": "nordtal:moon.png", "status": "keep"}]}]}]}
            """,
        )

        val block = only(only(fonts()).list("blocks"))

        assertEquals("placeholder", block["status"])
        assertEquals(listOf(8, 7), listOf(block["height"], block["ascent"]))
        assertEquals(listOf(null, "keep"), block.list("glyphs").map { it["status"] })
        assertEquals(listOf("placeholder", "keep"), block.list("glyphs").map { it["effectiveStatus"] })
    }

    @Test
    fun aCellNamesTheStatusItShowsAndTheHeightAndAscentOfItsBlock() {
        allocation(
            """
            {"fonts": [{"font": "nordtal:gui", "blocks": [
              {"range": "FE110-FE11F", "title": "Icons", "texture": "nordtal:icons.png", "height": 8, "ascent": -9,
               "status": "keep", "glyphs": [{"code": "FE110", "title": "Glyph", "constant": "SPAWN"}, {"code": "FE111", "title": "Glyph", "constant": "DEATH", "status": "placeholder"}]},
              {"title": "Text", "texture": "nordtal:text.png", "height": 5, "ascent": -10, "chars": ["A"]}]}]}
            """,
        )

        val (icons, text) = only(fonts()).list("blocks")

        assertEquals(
            listOf(listOf(null, "keep", 8, -9), listOf("placeholder", "placeholder", 8, -9)),
            icons.list("cells").map { listOf(it["status"], it["effectiveStatus"], it["height"], it["ascent"]) },
        )
        assertEquals(listOf(5, -10), only(text.list("cells")).let { listOf(it["height"], it["ascent"]) })
    }

    @Test
    fun overridesAreGroupedByFolderWithAnimationAndScaling() {
        allocation("""{"fonts": [{"font": "minecraft:default", "blocks": []}]}""")
        png("src/assets/minecraft/textures/item/apple.png", 16, 16)
        png("src/assets/minecraft/textures/gui/sprites/boss_bar/white_progress.png", 182, 5)
        png("src/assets/minecraft/textures/block/water_still.png", 16, 64)
        file("src/assets/minecraft/textures/block/water_still.png.mcmeta")
            .writeText("""{"animation": {"frametime": 2}}""")
        png("src/assets/minecraft/textures/gui/sprites/widget/button.png", 200, 20)
        file("src/assets/minecraft/textures/gui/sprites/widget/button.png.mcmeta")
            .writeText("""{"gui": {"scaling": {"type": "nine_slice", "width": 200, "height": 20, "border": 3}}}""")

        val overrides = model().list("overrides")

        assertEquals(listOf("block", "gui/sprites/boss_bar", "gui/sprites/widget", "item"), overrides.map { it["category"] })
        val water = only(overrides[0].list("entries"))
        assertEquals("minecraft:block/water_still.png", water.map("texture")["id"])
        assertEquals("src/assets/minecraft/textures/block/water_still.png.mcmeta", water["mcmeta"])
        assertEquals(mapOf("frametime" to 2), water["animation"])
        assertEquals(null, water["scaling"])
        assertEquals(false, water["guiSprite"])
        assertEquals(listOf("minecraft:water_still", null), listOf(water["block"], water["item"]))
        assertEquals(
            (0 until 4).map { mapOf("x" to 0, "y" to 16 * it, "width" to 16, "height" to 16, "duration" to 100) },
            water["frames"],
        )
        val bar = only(overrides[1].list("entries"))
        assertEquals(null, bar["mcmeta"])
        assertEquals(182, bar.map("texture")["width"])
        assertEquals(true, bar["guiSprite"])
        assertEquals(listOf(null, null), listOf(bar["block"], bar["item"]))
        assertEquals(null, bar["frames"])
        val button = only(overrides[2].list("entries"))
        assertEquals("nine_slice", button.map("scaling")["type"])
        assertEquals(listOf(null, "minecraft:apple"), only(overrides[3].list("entries")).let { listOf(it["block"], it["item"]) })
    }

    @Test
    fun texturesThatNoGlyphSheetOrItemShowsAreGroupedByNamespaceAndFolder() {
        allocation(
            """
            {"fonts": [{"font": "minecraft:default", "blocks": [
              {"range": "FE000-FE00F", "title": "Badges", "height": 7, "ascent": 7,
               "glyphs": [{"code": "FE000", "title": "Glyph", "constant": "STAR", "name": "star", "texture": "nordtal:badges/star.png"}]},
              {"range": "FE010-FE01F", "title": "Arrows", "height": 5, "ascent": 4, "texture": "nordtal:hud/arrows.png",
               "glyphs": [{"code": "FE010", "title": "Glyph", "constant": "LEFT", "name": "left"}]}
            ]}]}
            """,
        )
        png("src/assets/nordtal/textures/badges/star.png", 7, 7)
        png("src/assets/nordtal/textures/hud/arrows.png", 6, 5)
        png("src/assets/nordtal/textures/item/wand.png", 16, 16)
        file("src/assets/nordtal/items/wand.json").writeText("""{"model": {"type": "minecraft:model", "model": "nordtal:item/wand"}}""")
        file("src/assets/nordtal/models/item/wand.json").writeText("""{"textures": {"layer0": "nordtal:item/wand"}}""")
        png("src/assets/nordtal/textures/item/wand_glow.png", 16, 16)
        png("src/assets/nordtal/textures/gui/sprites/frame.png", 24, 12)
        file("src/assets/nordtal/textures/gui/sprites/frame.png.mcmeta")
            .writeText("""{"gui": {"scaling": {"type": "stretch"}}}""")
        png("src/assets/nordtal/textures/loose.png", 4, 4)
        png("src/assets/minecraft/textures/block/stone.png", 16, 16)

        val textures = model().list("textures")

        assertEquals(listOf("nordtal", "nordtal:gui/sprites", "nordtal:item"), textures.map { it["category"] })
        assertEquals(
            listOf("nordtal:loose.png", "nordtal:gui/sprites/frame.png", "nordtal:item/wand_glow.png"),
            textures.flatMap { it.list("entries") }.map { it.map("texture")["id"] },
        )
        val frame = only(textures[1].list("entries"))
        assertEquals(listOf(24, true, "stretch"), listOf(frame.map("texture")["width"], frame["guiSprite"], frame.map("scaling")["type"]))
        assertEquals("src/assets/nordtal/textures/gui/sprites/frame.png.mcmeta", frame["mcmeta"])
        assertEquals(listOf(null, null), listOf(frame["block"], frame["item"]))
    }

    @Test
    fun thePacksIconIsATextureWithItsSourceUnderArt() {
        allocation("""{"fonts": []}""")
        png("src/pack.png", 128, 128)

        val icon = model().map("icon").map("texture")

        assertEquals(
            listOf("src/pack.png", "src/pack.png", true, "art/pack.aseprite", false, false, 128, 128),
            listOf("id", "png", "pngExists", "aseprite", "asepriteExists", "generated", "width", "height").map { icon[it] },
        )
    }

    @Test
    fun theModelListsTheStatusesAGlyphCanHave() {
        allocation("""{"fonts": [{"font": "minecraft:default", "blocks": []}]}""")

        assertEquals(listOf("keep", "final candidate", "placeholder"), model()["statuses"])
    }

    @Test
    fun theModelListsTheScalingsAGuiSpriteCanHave() {
        allocation("""{"fonts": [{"font": "minecraft:default", "blocks": []}]}""")

        assertEquals(listOf("stretch", "tile", "nine_slice"), model()["scalings"])
    }

    @Test
    fun itemsAreGroupedByNamespaceAndTextsAreListedByKeyWithTheirAsset() {
        allocation("""{"fonts": [{"font": "minecraft:default", "blocks": []}]}""")
        file("src/assets/nordtal/items/blank.json").writeText("""{"model": {"type": "minecraft:empty"}}""")
        file("src/assets/minecraft/items/stick.json")
            .writeText("""{"model": {"type": "minecraft:model", "model": "nordtal:item/wand"}}""")
        file("src/assets/nordtal/models/item/wand.json")
            .writeText("""{"parent": "minecraft:item/handheld", "textures": {"layer0": "nordtal:item/wand"}}""")
        png("src/assets/nordtal/textures/item/wand.png", 16, 32)
        file("src/assets/minecraft/lang/en_us.json").writeText("""{ "item.nordtal.blank": "Blank", "menu.title": "Pause" }""")
        file("src/assets/minecraft/lang/de_de.json").writeText("""{ "menu.title": "Pause!" }""")

        val model = model()
        val items = model.list("items")

        assertEquals(listOf("minecraft", "nordtal"), items.map { it["category"] })
        val blank = only(items[1].list("entries"))
        assertEquals("nordtal:blank", blank["id"])
        assertEquals("src/assets/nordtal/items/blank.json", blank["file"])
        assertEquals("minecraft:empty", blank["model"])
        assertEquals(null, blank["texture"])
        val stick = only(items[0].list("entries")).map("texture")
        assertEquals("nordtal:item/wand.png", stick["id"])
        assertEquals(listOf(16, 32), listOf(stick["width"], stick["height"]))
        assertTrue(model.list("overrides").isEmpty())
        assertEquals(listOf("de_de", "en_us"), model["languages"])
        assertEquals(
            listOf(
                listOf("item.nordtal.blank", mapOf("en_us" to "Blank"), "src/assets/nordtal/items/blank.json"),
                listOf("menu.title", mapOf("de_de" to "Pause!", "en_us" to "Pause"), null),
            ),
            model.list("texts").map { listOf(it["key"], it["values"], it["owner"]) },
        )
    }

    @Test
    fun anItemOpensTheFirstTextureOfItsModelThatThePackHolds() {
        allocation("""{"fonts": [{"font": "minecraft:default", "blocks": []}]}""")
        for ((name, textures) in listOf(
            "rail" to """{"particle": "minecraft:block/gold_block", "plate": "nordtal:item/plate"}""",
            "vanilla" to """{"layer0": "minecraft:block/gold_block", "bar": "block/lapis_block"}""",
        )) {
            file("src/assets/nordtal/items/$name.json")
                .writeText("""{"model": {"type": "minecraft:model", "model": "nordtal:item/$name"}}""")
            file("src/assets/nordtal/models/item/$name.json").writeText("""{"textures": $textures}""")
        }
        png("src/assets/nordtal/textures/item/plate.png", 16, 16)
        file("src/assets/minecraft/lang/en_us.json").writeText("""{ "item.nordtal.vanilla": "Vanilla" }""")

        val model = model()
        val entries = model.list("items").flatMap { it.list("entries") }

        assertEquals(
            listOf("nordtal:rail" to "nordtal:item/plate.png", "nordtal:vanilla" to null),
            entries.map { it["id"] to (it["texture"] as Map<*, *>?)?.get("id") },
        )
        assertEquals("src/assets/nordtal/items/vanilla.json", only(model.list("texts"))["owner"])
    }

    @Test
    fun anItemTextureThatIsNoIdentifierIsLeftOut() {
        allocation("""{"fonts": [{"font": "minecraft:default", "blocks": []}]}""")
        for ((name, layer) in listOf("up" to "nordtal:../../../../Library/foo", "absolute" to "/tmp/foo")) {
            file("src/assets/nordtal/items/$name.json")
                .writeText("""{"model": {"type": "minecraft:model", "model": "nordtal:item/$name"}}""")
            file("src/assets/nordtal/models/item/$name.json").writeText("""{"textures": {"layer0": "$layer"}}""")
        }

        val entries = model().list("items").flatMap { it.list("entries") }

        assertEquals(listOf("nordtal:absolute" to null, "nordtal:up" to null), entries.map { it["id"] to it["texture"] })
    }

    @Test
    fun theRealPackListsEveryGlyphAndSheetOfGlyphsJson() {
        val root = File(System.getProperty("nordtal.resourcePack"))
        val allocation = GlyphAllocation.read(root.resolve("glyphs.json"))

        val model = PackModel.of(allocation, root)

        val fonts = model.list("fonts")
        assertEquals(allocation.fonts.map { it.id }, fonts.map { it["font"] })
        val blocks = fonts.flatMap { it.list("blocks") }
        val listed =
            blocks.flatMap { block -> if (block["kind"] == "sheet") block.list("cells") else block.list("glyphs") }
        val drawn =
            allocation.fonts.flatMap { font ->
                font.blocks.flatMap { block ->
                    block.glyphs.map { "%X".format(it.codePoint) } +
                        block.chars.orEmpty().flatMap { row ->
                            row
                                .codePoints()
                                .toArray()
                                .filter { it != 0 }
                                .map { "%X".format(it) }
                        }
                }
            }
        assertEquals(drawn, listed.map { it["code"] })
        val textures = blocks.mapNotNull { it["texture"] as Map<*, *>? } + listed.mapNotNull { it["texture"] as Map<*, *>? }
        // The chest and UI panels are drawn by drawChestPanels and drawUiPanels on every build and have no source to measure.
        val drawnByTheBuild =
            Regex(
                "nordtal:(ui/kit/(chest_(plain_)?[1-6]|dialog_[a-z0-9_]+|slot)|ui/gui/panel_[1-6](_plain)?|npc/(panel_[0-9]+_[01]|portrait))\\.png",
            )
        textures
            .filterNot { drawnByTheBuild.matches(it["id"] as String) }
            .forEach { assertTrue((it["width"] as Int) > 0, "${it["png"]} has a pixel size") }
        val overrides = model.list("overrides").flatMap { it.list("entries") }.map { it.map("texture")["id"] }
        assertTrue("minecraft:gui/sprites/boss_bar/white_progress.png" in overrides)
        val capes =
            root
                .resolve("src/assets/nordtal/textures/item/rig/cape")
                .listFiles { file -> file.extension == "png" }
                .orEmpty()
                .map { "nordtal:rig/cape/${it.nameWithoutExtension}" }
                .sorted()
        val boxes =
            root
                .resolve("src/assets/nordtal/items/rig")
                .listFiles { file -> file.extension == "json" && file.nameWithoutExtension.startsWith("box_") }
                .orEmpty()
                .map { "nordtal:rig/${it.nameWithoutExtension}" }
                .sorted()
        assertEquals(
            (
                listOf(
                    "nordtal:blank",
                    "nordtal:board/sign",
                    "nordtal:border/end_0",
                    "nordtal:border/end_1",
                    "nordtal:border/end_2",
                    "nordtal:border/end_3",
                    "nordtal:border/end_4",
                    "nordtal:border/end_5",
                    "nordtal:border/end_6",
                    "nordtal:border/end_7",
                    "nordtal:border/end_sky_0",
                    "nordtal:border/end_sky_1",
                    "nordtal:border/end_sky_2",
                    "nordtal:border/end_sky_3",
                    "nordtal:border/end_sky_4",
                    "nordtal:border/end_sky_5",
                    "nordtal:border/end_sky_6",
                    "nordtal:border/end_sky_7",
                    "nordtal:border/field_0",
                    "nordtal:border/field_1",
                    "nordtal:border/field_2",
                    "nordtal:border/field_3",
                    "nordtal:border/field_4",
                    "nordtal:border/field_5",
                    "nordtal:border/field_6",
                    "nordtal:border/field_7",
                    "nordtal:border/field_sky_0",
                    "nordtal:border/field_sky_1",
                    "nordtal:border/field_sky_2",
                    "nordtal:border/field_sky_3",
                    "nordtal:border/field_sky_4",
                    "nordtal:border/field_sky_5",
                    "nordtal:border/field_sky_6",
                    "nordtal:border/field_sky_7",
                    "nordtal:border/nether_0",
                    "nordtal:border/nether_1",
                    "nordtal:border/nether_2",
                    "nordtal:border/nether_3",
                    "nordtal:border/nether_4",
                    "nordtal:border/nether_5",
                    "nordtal:border/nether_6",
                    "nordtal:border/nether_7",
                    "nordtal:border/nether_sky_0",
                    "nordtal:border/nether_sky_1",
                    "nordtal:border/nether_sky_2",
                    "nordtal:border/nether_sky_3",
                    "nordtal:border/nether_sky_4",
                    "nordtal:border/nether_sky_5",
                    "nordtal:border/nether_sky_6",
                    "nordtal:border/nether_sky_7",
                    "nordtal:border/pixel",
                    "nordtal:border/pixel_fade_1",
                    "nordtal:border/pixel_fade_2",
                    "nordtal:border/pixel_fade_3",
                ) + boxes + capes +
                    listOf(
                        "nordtal:rig/cape/none",
                        "nordtal:rig/head",
                        "nordtal:station_rail",
                        "nordtal:tunnel_miner/bottom",
                        "nordtal:tunnel_miner/bottom_aimed",
                        "nordtal:tunnel_miner/bottom_disabled",
                        "nordtal:tunnel_miner/center",
                        "nordtal:tunnel_miner/center_aimed",
                        "nordtal:tunnel_miner/center_disabled",
                        "nordtal:tunnel_miner/left",
                        "nordtal:tunnel_miner/left_aimed",
                        "nordtal:tunnel_miner/left_disabled",
                        "nordtal:tunnel_miner/right",
                        "nordtal:tunnel_miner/right_aimed",
                        "nordtal:tunnel_miner/right_disabled",
                        "nordtal:tunnel_miner/start",
                        "nordtal:tunnel_miner/top",
                        "nordtal:tunnel_miner/top_aimed",
                        "nordtal:tunnel_miner/top_disabled",
                        "nordtal:tunnel_miner/turn_left",
                        "nordtal:tunnel_miner/turn_left_aimed",
                        "nordtal:tunnel_miner/turn_left_disabled",
                        "nordtal:tunnel_miner/turn_right",
                        "nordtal:tunnel_miner/turn_right_aimed",
                        "nordtal:tunnel_miner/turn_right_disabled",
                    )
            ),
            model.list("items").flatMap { it.list("entries") }.map { it["id"] },
        )
    }

    @Test
    fun theModelMarksEveryDraftAndListsTheDraftsWithTheirPullRequests() {
        val clone = DraftClone(pack, "star@FE000", "moon@FE001", "sun@FE002")
        clone.png("star", 0xFFFFFFFF.toInt())
        clone.writeGlyphs("star@FE000", "moon@FE001=HALF_MOON", "sun@FE002")
        clone.pack.resolve("glyphs.json").apply { writeText(readText().replace("\"Badges\"", "\"Sky\"")) }
        clone.pack
            .resolve("src/assets/minecraft/lang/en_us.json")
            .apply { parentFile.mkdirs() }
            .writeText("""{ "menu.title": "Pause" }""")

        val model =
            PackModel.of(
                GlyphAllocation.read(clone.pack.resolve("glyphs.json")),
                clone.pack,
                Drafts.list(clone.pack),
                Drafts.reviews(clone.pack),
            )
        val font = only(model.list("fonts"))
        val block = only(font.list("blocks"))

        assertEquals(null, font["draft"])
        assertEquals("block minecraft:default FE000-FE00F", block["draft"])
        assertEquals(
            listOf("nordtal:badges/star.png", "nordtal:badges/moon.png", null),
            block.list("glyphs").map { it.map("texture")["draft"] },
        )
        assertEquals(
            listOf(
                listOf("block minecraft:default FE000-FE00F", "Sky", "changed", null),
                listOf("nordtal:badges/moon.png", "moon", "changed", null),
                listOf("nordtal:badges/star.png", "star", "changed", null),
                listOf("text menu.title", "menu.title", "added", null),
            ),
            model.list("drafts").map { listOf(it["id"], it["label"], it["state"], it["review"]) },
        )
        assertEquals(listOf("menu.title"), model.list("drafts").last()["keys"])
        assertEquals(
            listOf(
                mapOf(
                    "key" to "menu.title",
                    "values" to mapOf("en_us" to "Pause"),
                    "owner" to null,
                    "draft" to "text menu.title",
                    "review" to null,
                ),
            ),
            model["texts"],
        )
        assertEquals(emptyList<Any>(), model["reviews"])
    }

    @Test
    fun anItemWithoutATextureIsMarkedAsTheDraftOfItsFile() {
        val clone = DraftClone(pack, "star@FE000")
        clone.pack
            .resolve("src/assets/minecraft/items/compass.json")
            .apply { parentFile.mkdirs() }
            .writeText("""{"model": {"type": "minecraft:select", "property": "minecraft:context_dimension", "cases": []}}""")

        val model =
            PackModel.of(
                GlyphAllocation.read(clone.pack.resolve("glyphs.json")),
                clone.pack,
                Drafts.list(clone.pack),
                Drafts.reviews(clone.pack),
            )

        val compass = only(only(model.list("items")).list("entries"))
        assertEquals("src/assets/minecraft/items/compass.json", compass["draft"])
        assertEquals(listOf("src/assets/minecraft/items/compass.json"), model.list("drafts").map { it["id"] })
    }

    @Test
    fun theModelMarksEachChangeInReviewAndListsEachConflictAndEachReview() {
        val clone = DraftClone(pack, "star@FE000", "moon@FE001")
        clone.png("star", 0xFFFFFFFF.toInt())
        Publish(clone.clone, clone.pack, clone.gh.absolutePath) {
        }.publish(listOf("nordtal:badges/star.png"), "feat(resource-pack): the star is white")
        clone.prView.writeText(""" "reviewDecision": "APPROVED", "statusCheckRollup": [], "reviews": [] """)
        clone.prComments.writeText(
            """[{ "user": { "login": "owner" }, "body": "Fine.", "path": "a.png", "html_url": "https://github.com/c/1" }]""",
        )
        Publish(clone.clone, clone.pack, clone.gh.absolutePath) {}.sync()
        clone.png("moon", 0xFFFFFFFF.toInt())
        clone.commitOnMain("feat: the moon is red") { clone.png("moon", 0xFFFF0000.toInt(), it) }
        clone.git(clone.clone, "fetch", "-q", "origin")

        val model =
            PackModel.of(
                GlyphAllocation.read(clone.pack.resolve("glyphs.json")),
                clone.pack,
                Drafts.list(clone.pack),
                Drafts.reviews(clone.pack),
            )

        val glyphs = only(only(model.list("fonts")).list("blocks")).list("glyphs").map { it.map("texture") }
        assertEquals(listOf(42 to null, null to "nordtal:badges/moon.png"), glyphs.map { it["review"] to it["draft"] })
        assertEquals(
            mapOf("files" to listOf("src/assets/nordtal/textures/badges/moon.png"), "fields" to emptyList<Any>()),
            only(model.list("drafts"))["conflict"],
        )
        assertEquals(
            listOf(
                mapOf(
                    "number" to 42,
                    "url" to "https://github.com/nordtal/season-2/pull/42",
                    "decision" to "APPROVED",
                    "checks" to null,
                    "comments" to
                        listOf(mapOf("author" to "owner", "body" to "Fine.", "path" to "a.png", "url" to "https://github.com/c/1")),
                ),
            ),
            model["reviews"],
        )
    }

    private fun model(): Map<String, Any?> = PackModel.of(GlyphAllocation.read(pack.resolve("glyphs.json")), pack)

    private fun fonts() = model().list("fonts")

    private fun allocation(json: String) = file("glyphs.json").writeText(json.trimIndent())

    private fun file(path: String): File = pack.resolve(path).apply { parentFile.mkdirs() }

    private fun png(
        path: String,
        width: Int,
        height: Int,
    ) {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        image.setRGB(0, 0, -1)
        ImageIO.write(image, "png", file(path))
    }

    private fun <T> only(items: List<T>): T = items.single()

    @Suppress("UNCHECKED_CAST")
    private fun Map<*, *>.list(key: String): List<Map<String, Any?>> = this[key] as List<Map<String, Any?>>

    @Suppress("UNCHECKED_CAST")
    private fun Map<*, *>.map(key: String): Map<String, Any?> = this[key] as Map<String, Any?>
}
