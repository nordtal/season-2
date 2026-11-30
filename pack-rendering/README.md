# pack-rendering

`pack-rendering` draws from the resource pack: the glyph constants in `Glyphs`, the `<glyph:name>`
tag, the boss bar and tab list layers in `hud`, the chest menus, dialogs and tooltips in `ui`, the
chest menu title of the menus not yet in `ui` in `menu` and the sheets of the
boards at spawn in `board`. Only the Minecraft plugins depend on it.

`:resource-pack`'s `generateGlyphs` writes `Glyphs` and the advance table of the menu rows from
`resource-pack/glyphs.json` on every build. They are never committed. The build
copies `Glyphs` into this module's build directory before compiling, because Checkstyle and Error
Prone skip generated sources there.

`CountryFlags` chooses the flag of a player's country.

## The ui kit

`ui` composes the redesign's surfaces from the ui fonts that `resource-pack/README.md` describes.
`Pen` draws one line left to right: art, letters, symbols and moves, every piece without a shadow.
On it stand:

| class         | draws                                                                                          |
| ------------- | ---------------------------------------------------------------------------------------------- |
| `ChestTitle`  | a chest window's title: the panel, the header with its marks, slot frames, plates and labels   |
| `DialogTitle` | a dialog's title: a `DialogPanel` from the Panels table and its header, net width 250          |
| `BodyLine`    | a dialog body line: plates, rows, the star, the pager, a card with its bar, the primary button |
| `Tooltip`     | a hover text in the `nordtal:panel` style, with the cover over a native widget's box           |
| `Pill`        | a label pill around a short text                                                               |

`Letters` measures and cuts text in vanilla's letters, `Colours` holds the ink and soft colours,
`Look` the three plate looks and `Symbol` the 7 × 7 symbols. `MenuTitle`, `MenuFont` and
`SlotGeometry` in `menu` draw the menus not yet in `ui`.

The test fixtures publish `FontFile` and `PackAdvances`, which read the pack's fonts as the client
does.

## Glyph previews

`renderGlyphPreviews` draws one glyph alone and in the chest menu panel, which the plugins compose
with `MenuTitle`. The menu preview is what a player sees. Nordtal Designer runs it and hands each
component to the bridge mod.

```bash
sh gradlew :pack-rendering:renderGlyphPreviews -Pfont='nordtal:gui_r{row}' -Pcode=FE100 -Prow=1
```

`-Pfont` and `-Pcode` name the glyph as `glyphs.json` does. The optional `-Prows` (3) is the panel's
row count, `-Prow` (0) the row of a row glyph, `-Px` (7) the window x of a row glyph or a surface,
and `-Ptext` (`Nordtal`) the text beside the glyph.
The task prints the path of `build/glyph-previews.json` and fails without writing it when the glyph
does not fit. The file holds one object:

| field   | value                         |
| ------- | ----------------------------- |
| `font`  | the font as given             |
| `code`  | the code point in capital hex |
| `glyph` | the glyph alone in its font   |
| `menu`  | the chest menu title, or null |

Each component is Minecraft text-component JSON as Adventure's Gson serializer writes it. `glyph`
names the font of a row glyph's row and has no shadow, except in `minecraft:default`. The menu of
a font that no menu draws is null:

| font                 | menu                                         |
| -------------------- | -------------------------------------------- |
| `nordtal:gui`        | the panel if 176 wide, else drawn on it at x |
| `nordtal:gui_r{row}` | drawn on its row at x                        |
| `nordtal:board`      | null                                         |
| `minecraft:default`  | in the title before the text                 |
