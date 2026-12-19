# designer

The Nordtal plugin of Nordtal Designer, the Aseprite build of `nordtal/designer`. The app's
bootstrap loads `init.lua` from the clone of this repository. The plugin requires version 8 of the
fork's Lua API (`app.forkApiVersion`). On an older app, a status that cannot be closed takes the place
of the Nordtal tab: it shows the install line of `nordtal/designer` to run again before a restart, and
offers only **Quit**, since the app's version changes only with a restart.

The Nordtal tab holds the embedded editor below the Minecraft bar. The bar ends in the status line.
The tab's side panel holds the **Publish** button above the tree of the resource pack, and the tree
left of the properties panel of the selected entry, with a splitter between them. The main window
docks the side panel left of the colour bar while the tab is active. The side panel keeps the width
and the splitter's place the designer drags them to. The editor takes the rest of the width. A
longer node of the tree scrolls. The plugin runs `:resource-pack:describePack` with the clone's
Gradle wrapper and builds the tree from `build/pack-model.json`. Every task starts as `java -jar
gradle/wrapper/gradle-wrapper.jar` on the JDK of the bootstrap's `JAVA_HOME`, so no shell and no
batch file reads an option. A task that cannot start shows why in the status line. A click on an
entry opens its texture in the editor, zoomed to fit, unless its PNG lies outside
`resource-pack/src/` or its source outside `resource-pack/art/`. A PNG that the build draws, such as
a chest panel, opens from `resource-pack/build/generated/`; its properties say so, and a save of it
is refused, since the next build draws it again. Its changes then hold no other entry back. Then the editor stays empty and
the tab says why. When the sprite leaves the editor without the tab, such as with **File > Close**,
the tree selects nothing, so a click opens the entry again. Each save of that sprite writes its
`.aseprite` source under `resource-pack/art/` and its PNG: the first frame for a glyph or an item,
every frame for a vanilla override. A click on another entry saves the sprite first when it has
unsaved changes, and keeps it open when that save fails. **View > Nordtal Tree on the Right** docks
the side panel right of the tools.

A glyph's node shows its title, such as `1 row`, and its code point as its badge. A glyph whose PNG
exists nowhere says `no texture` before its code point. The properties panel edits the title.

The tree's **Textures** lists every PNG under `src/assets/<namespace>/textures/` outside `minecraft`
that no glyph, sheet or item of the tree shows, by namespace and folder, so a texture that nothing
draws yet can still be drawn, animated and published. Such a texture opens and saves like a vanilla
override, with every frame, its animation and, for a GUI sprite, its scaling.

The tree's last node, **Pack icon**, opens the pack's icon `src/pack.png`, which Minecraft shows in
its list of resource packs. A save writes its first frame to the PNG and the sprite to
`art/pack.aseprite`, and both are one draft that **Publish** publishes like a texture. It has no delete.

The properties panel shows each value it edits in a sunken box. The mouse wheel and a trackpad scroll
the tree and the properties panel alike, and a panel taller than its room shows the tree's scroll bar
along its right edge, whose thumb drags. **Show in Finder** (**Show in Explorer** on Windows, **Open
Folder** on Linux) shows the entry's file in the system's file manager, selected where the system can:
a texture's PNG, an item's definition, a sound's Ogg file, and for an entry without a file of its own
the file that names it. That is `glyphs.json` for a font, a glyph block or a glyph without a texture,
the item's definition for a part of it, the language file that holds a text, in the designer's
language first, and the event's `sounds.json` for a sound event or a sound of Minecraft or of an
event. A text that no language file holds opens the folder of new language files. A click on a box asks
for the new value in a form. OK runs the resource pack's task that writes it:
`renameGlyph` for a name, `editGlyph` for title, status, display height, ascent and about, `scaleTexture`
for the scaling of a GUI sprite, `editFont` for a font's constant and about, and `editGlyphBlock` for
a block's or sheet's title, status, display height, ascent and about. The Delete button below asks
first and runs `deleteGlyph` for a glyph, `deleteTexture` for a vanilla override or a texture without
a glyph, `deleteItem` for an item, `deleteGlyphBlock` for a block or sheet and `deleteFont` for a font.
The font `minecraft:default` and a sheet of ordinary characters have no Delete button, and the default
font has no constant to edit. A glyph in a list alone, such as a chest panel, has no name or constant,
so its title, status and about are edited by its font and code point, and it has no Delete button. The rows, pitch, numbering, spaces and lists of a font stay read only and
are changed in `glyphs.json`. **Add Cells** on a sheet asks for the constants of the new cells and runs
`addSheetCells`, which widens the PNG by one cell each on the right. The tab then widens the open
sprite to match and saves it, so its source keeps the new cells. While the sheet's sprite is not in
the editor, the status line says so and no cell is added.
The tasks run one at a time, and a click while one runs says that a change is being written. The tab
reads the pack again after them. A refused task shows its reason at the top of the properties panel,
with each place that still uses the entry.

A new pixel size resizes the sprite with nearest neighbour and saves it. A size that is no whole
multiple of the old one up asks first, since it loses or doubles rows and columns of pixels. A save
of a glyph whose pixel height changed runs `resizeGlyph`, which scales the display height while the
switch under the size couples them. The switch is on by default. The plugin's preferences keep its
state. A save of a vanilla override writes all its frames as a column of the PNG and runs
`animateTexture` with their durations. The status line shows the reason when a task that a save ran
is refused, and the model keeps the old size until such a task succeeds. A save while its task still
waits runs after it. An override with an animation and no source yet opens with one frame per frame
of its PNG. A save passes the frame count the sprite was opened with as `from`, and the status line
shows each notice that `animateTexture` printed. The pixel size of an animated texture is the size
of one frame.

A click on an item runs `readItem`, and the tree shows the models of its definition below it: each
case, entry, tint and model that the definition nests, such as the fallback of a `select`. The properties panel
edits the item's own fields and the type, the property and the fields of the node's model, as the
task's `types` name them, with a button to add each case, entry, tint or optional model and one to
remove a node that its parent does not require. OK runs `editItem` for that one change, and the tab
reads the definition and the pack again. When `editItem` names required fields that the change
still lacks, a form asks for them and the change runs again with them. A field of the kind `json`
takes a text that is no JSON as a string. The properties panel lists the textures of a `minecraft:model`, and
the first one that the pack holds opens in the editor. Its save writes every frame and the
animation, as for an override. A texture that only the client jar holds shows its id. On a node that
draws one model or nothing, **Import Model...** runs `importBlockbench` for a Blockbench project of
the format Java Block/Item or for a model that Blockbench exported as JSON. The task writes the model
and its textures and makes the node draw it in one run. The model ID it proposes lies in the
namespace `nordtal`. An item that the pack overrides from the client jar is edited the same way.

A model of the pack lists its texture keys as rows that edit them. A click on one opens a form with
the key and its texture. OK runs `editModel`, which sets the texture, renames the key, or both. A
texture ID of the pack that does not exist yet becomes a transparent 16x16 texture in the same run,
and the tree shows it. **Open in Editor** opens the key's texture when the pack holds its PNG, and
**Remove Key** removes a key the model sets itself. **Add Texture Key...** adds a key. A model of the
client jar shows its keys, and a click on one whose PNG the pack holds opens it in the editor. **Edit in Blockbench**
runs `exportBlockbench` for the model a node draws and opens the project with the application that
the system chose for `.bbmodel` files. **Import Model...** then proposes that project and, when the
file keeps the name of a model of the pack, that model's ID, so the import writes the model and its
own textures again in place.

**File > New Texture...** opens a dialog that asks for the kind first: glyph, glyph block, sheet, font,
item, texture, vanilla item or vanilla override. A font has no texture: once `createFont` succeeded,
the tab selects it in the tree. It then shows the options of the kind's task in
`resource-pack/README.md`, with font and block to choose and namespace and path for the id. Create runs the task, which checks every
value. A refusal shows below the field it names, and the dialog stays open with what was typed. Once
the task succeeded, the tab reads the pack again and opens the new texture in the editor. A vanilla
override is chosen from the textures of the client jar, which `listVanillaAssets` lists once per
session together with its items, by folder, with a search for the words of its id. Every folder
shows. A folder of more than 300 entries, like the items, which have no folder, is split by first
letter, and each letter shows at most 300. A search that hides the chosen id clears the choice. A
choice hides the refusal of Create. A vanilla item is chosen the same way from the items that the
pack does not override yet. Create runs `editItem` without a change,
which writes the item's definition from the client jar into the pack, and the item editor opens it.

The tree marks each draft of the pack model with the icon of a modified tab: a texture with its
entries, or the fields of a block or a font. A node with drafts inside it shows their count in
brackets as its badge, such as `(2)`, so a collapsed font or block shows them too. A draft is no
longer marked once a publish has opened its pull request. An entry whose sprite has unsaved changes,
and each node above it, shows `*` at the start of its badge until a save or an undo back to the last
save. A sprite that the tab built from the frames of a PNG has no unsaved changes until the designer
changes it. The tree's **Texts** lists each key of the pack's language files, and its properties
show the asset that owns the key, one value per language that `editText` writes, and **Delete
Text**. **Add Text** on **Texts** asks for a key, a language and a value. Aseprite's font has no glyph of
the pack, so a value or subtitle shows each private-use character as a token of its code point and title,
such as `[FE021: Logo, 32 px high]`, in the panel and its dialogs; the conflict dialog shows the code point
alone, such as `[FE021]`. A field turns
each token back into its character, whatever title it carries, and `[FE021]` typed alone adds the
glyph. The properties panel of a
draft has **Discard Changes**, which runs `discardDraft` once confirmed. **Publish** above the tree
shows the number of drafts and is disabled while there are none. It opens the same dialog as
**File > Publish...**, which lists every draft with a check, and a title that names the drafts
chosen until it is edited. **Discard Chosen...** discards the chosen drafts once confirmed. The
dialog's **Publish** writes the title to
`resource-pack/build/publish-message.txt` and runs `.githooks/commit-msg` on it through `git hook
run` with the bootstrap's git. A refusal of the hook shows in the dialog over at most six lines, and
the dialog stays open. The last line ends with `...` when the refusal is longer. An accepted title
runs `publishDrafts` with the bootstrap's gh, and the status line shows the address of the pull
request. After a publish, failed or not, the tab reads the pack again. Every task runs with the
folder of the bootstrap's git first on `PATH`. The bootstrap runs `syncReviews` before it loads the
plugin and passes any failure to the tab's status line. The tab runs `syncReviews` every five
minutes regardless of drafts (and after the first read when an older bootstrap did not run it and
drafts or pull requests exist), reads the pack again after a merge, a close, a put back of a pull
that stopped halfway, a move of main or a change of a pull request, and asks for a restart in the
status line when the move changed files under `designer/`.

A draft that main changed too has a conflict. The tree marks it and each node above it with the
theme's warning box, and the publish dialog leaves it unchosen and refuses it. Its properties panel lists the
files and fields of the conflict and has **Resolve Conflict...**, which runs `readConflict` and shows
both versions of the texture side by side, the clone's on the left. The dialog asks which version of
the files to keep and which side of each field, the clone's chosen at first. OK runs
`resolveConflict`, and a texture that takes main's version opens again once the pack was read. The
status line then names the folder that holds the clone's version. A value that one side removed reads
as such.

A node in review shows the number of its pull request as its badge, such as `#42`, followed by
**failed** while a check fails. A glyph shows it in place of its code point. The properties panel shows the pull request's
review decision, its checks and its comments, and **Open on GitHub** opens it in the browser. Replies
are written on GitHub.

The Minecraft bar along the top of the tab installs the pack into a Minecraft instance of any
launcher. The bar shows only the status until `describeInstance` has answered once. The instance box
shows the folder name of the instance, and its tip shows the whole path. A click on it opens a
folder dialog and runs `chooseMinecraftInstance`, and the tab then reads the instance with
`describeInstance`. **Install Pack** appears once an instance is chosen and runs `installPack`.
**Live sync** is disabled, neither on nor off, until an instance is chosen. Then it is on until the
designer switches it off, and each save of a texture runs `installPack` too. After an install, the
bridge mod reloads the pack, or the status line asks for F3+T. **Install Bridge Mod** appears for an
instance with Fabric and runs `installBridgeMod` with the bootstrap's gh. It reads **Update Bridge
Mod** once a jar of the bridge mod is in the instance. The tab connects to the bridge mod with the
port and token of the instance. The state of the bridge mod is one coloured word. A refused token
closes the connection, and the word becomes a button. A click on it reads the instance again and
connects again. The word reads **Connecting** while that read runs and becomes the button again
when the read fails. The tab also connects again when `describeInstance` reads another port or
token. A divider separates the status line from the state of the bridge mod. From the start, the
bar holds the instance box, the buttons, live sync and the state of the bridge mod, and every box,
button and switch has the same height. The bar shortens the instance box from its start and the
status line from its end, each down to a few characters, and removes no item. When the items do
not fit even then, **Install Pack** and the button of the bridge mod show a short label. The status
line takes the freed room. When the items still do not fit, the status line shortens below its few
characters and ends with "..." inside the bar. Moving the pointer onto an item shows its long text
in Aseprite's tip above the status bar. A status line that the bar cuts shows whole in that tip
when it is set.

The tree's **Sounds** lists each sound event of the pack and, below it, each of its sounds. The
properties of an event show its subtitle in each of the pack's languages, which `subtitleSound`
writes, and for a `minecraft:` event whether the pack's sounds replace vanilla's. A vanilla event
that keeps vanilla's sounds shows no subtitle, because the client shows vanilla's. **Add Sound
File...** takes an Ogg Vorbis file, and **Add Sound by Name...** a sound that Minecraft or the pack
already has. The properties of a sound show its file and its volume, pitch, weight and stream, which
`editSound` writes, and **Remove Sound**. **Play** on either runs `playSound` and plays the WAV it
writes with the system's player: `afplay` on macOS, `Media.SoundPlayer` through PowerShell on
Windows, and `paplay` or else `aplay` on Linux. **Delete Sound Event** runs `deleteSound` once
confirmed, and an event's draft is discarded like any other. **File > New Sound...** and **New
Sound...** on **Sounds** open the wizard for a sound event of its own from an audio file, or for an
override of one of the client's sound events, chosen in a browser of its dotted words. The override
replaces vanilla's sounds or keeps them, and keeping them needs a file of the pack's to add. An
override that replaces them without a file starts from copies of vanilla's `.ogg` files in the pack.

The tree's **Files** lists every other file of the pack, such as models, block states, atlases, equipment,
particles, shaders and `texts/splashes.txt`, by namespace and folder. A file with problems shows their count as its
badge. Its properties show its path, its kind and each problem that `describePack` found, or that there is none.
**Open in Text Editor** opens it in the system's text editor: on macOS the default text editor, elsewhere the
application chosen for its type. The tab then looks at the file every second, and a save there reads the pack again
and, with live sync on, installs it. **Delete File** runs `deleteFile` once confirmed. **File > New Pack File...** and
**New File...** on **Files** open the wizard for a file of the pack, made by `createFile` from a path below the
namespace, or a copy of a file of the client jar, chosen in a browser of its folders.

The properties panel lists the previews of the selected entry. A glyph or a cell runs `renderGlyphPreviews`
first, with **Show Previews**, and then offers itself alone in each place the bridge mod shows text,
and the menu that its font draws. An item offers a give of each of its `states`, and
an item of `nordtal` also **On a rail**, its first state on a rail as the server draws a station rail.
An override under `block` or `item` offers the block or item of its name, and a sound event or one of
its sounds a play of the event. With Fabric, a click sends the
preview to the bridge mod. Without Fabric, each preview is a list of vanilla commands, and a click
copies one. A text of the properties panel wraps only at a space or after the last of a run of punctuation
marks. It never wraps at an underscore or at a full stop between two letters or digits, and it
splits a word only when the word is longer than the line. A command writes each character beyond
ASCII as an SNBT escape, `\U000F0000` for U+F0000, so the text shown is the text copied. A command
longer than the chat's 256 characters is shown with its length and is not copied.

The interface strings are Aseprite string files in `strings/`, in English and German. The plugin
reads the one of Aseprite's language setting, and English for each key it lacks. A key
`<key>_one` holds the text of `<key>` for a count of 1.

```bash
# Run the Lua tests with Lua 5.4.6 and the current busted and dkjson, as CI does.
cd designer && busted
```
