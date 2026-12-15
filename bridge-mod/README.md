# bridge-mod

A Fabric mod that runs only in the client. The Nordtal Designer reaches it over a WebSocket on
`127.0.0.1` to reload the resource packs and to show a texture in chat, the actionbar, the title, a
boss bar, a chest title, a dialog, the hand, or a block or a station rail placed in the client only.
It also saves screenshots of what the client shows, and draws areas for the area editor. It works in
singleplayer and on servers, and it needs Fabric Loader and the Fabric API (`fabric-api` in
`gradle/libs.versions.toml` or newer). It accepts the loader that Fabric names for players of the
season's Minecraft, `bridge-loader-minimum` in `gradle/libs.versions.toml`, not only the newer loader
it compiles against. Every release attaches it as
`nordtal-bridge-<version>.jar`.

| File             | What it does                                                           |
| ---------------- | ---------------------------------------------------------------------- |
| `BridgeMod`      | The client entry point: reads the settings file and starts the server. |
| `BridgeSettings` | Reads port and token from the settings file.                           |
| `BridgeServer`   | The WebSocket server, on Netty from the client's own libraries.        |
| `Session`        | One connection: the hello with the token, then one reply per request.  |
| `Request`        | Reads and checks a request's JSON.                                     |
| `ClientActions`  | Carries a request out on the client thread.                            |
| `area`           | The click-first area editor: drawing, targeting, editing and its menu. |

## Settings

`:resource-pack:installBridgeMod` writes `config/nordtal-bridge.properties` into the instance once,
beside the jar in `mods/`:

```properties
port=29415
token=<at least 16 characters>
```

Without the file the mod stays off and logs that once. The port is read when the client starts, and
the token again for every connection.

## Protocol

Every frame is one JSON object as text. The first frame of a connection is the hello:

```json
{ "op": "hello", "token": "<the token of the file>" }
```

The mod answers each frame with one reply that echoes the request's `id` when it has one:

```json
{ "id": 7, "ok": true }
{ "id": 7, "ok": false, "error": "give needs creative mode." }
```

A wrong token, or any frame before the hello, gets a reply with `"ok": false` and then a close with
status 1008. A connection without a hello after 5 seconds is closed with status 1008 as well. A reply comes once the client has carried the request out; for `reload` that is once the
packs are reloaded. A reply to `screenshot` adds the `file` it saved as an absolute path. A text
component (`text`, `subtitle`) is the JSON that `/tellraw` takes.

| `op`         | Fields                                                              | What the client does                                                                          |
| ------------ | ------------------------------------------------------------------- | --------------------------------------------------------------------------------------------- |
| `reload`     |                                                                     | Reloads every resource pack.                                                                  |
| `chat`       | `text`                                                              | Adds the component to the chat.                                                               |
| `actionbar`  | `text`                                                              | Shows the component above the hotbar.                                                         |
| `title`      | `text`, `subtitle` optional                                         | Shows the title with the default times.                                                       |
| `bossbar`    | `text` (absent removes), `color`, `overlay`, `progress`             | Shows the mod's one boss bar; `white`, `progress` and 1 by default.                           |
| `chest`      | `text`, `rows` from 1 to 6, 3 by default                            | Opens an empty chest under the title, in the client only; it ignores every click.             |
| `give`       | `item` as `/give` writes it, `count` from 1 to 99                   | Puts the item into the selected hotbar slot, in creative mode and up to its stack size.       |
| `block`      | `block` as `/setblock` writes it, `pos` as `[x, y, z]`              | Places the block state in the client only; without `pos`, on the face under the crosshair.    |
| `rail`       | `item` as `/give` writes it, `pos`, `axis` optional                 | Places a rail with the item on it as the server draws a station rail, in the client only.     |
| `sound`      | `sound` as an event id, `volume` from 0 to 1, `pitch` from 0.5 to 2 | Plays the event of the loaded packs to the player alone; 1 and 1 by default.                  |
| `dialog`     | `dialog` as `/dialog show` takes it, in JSON: an object or an id    | Shows the dialog as the server's show-dialog packet does, and replaces an open one.           |
| `screenshot` |                                                                     | Saves the last frame the client drew into `screenshots/`, named as F2 names it.               |
| `clear`      |                                                                     | Removes the boss bar and the title, and every block and item display it placed in this world. |

`color` is one of `pink`, `blue`, `red`, `green`, `yellow`, `purple` and `white`, and `overlay` one
of `progress`, `notched_6`, `notched_10`, `notched_12` and `notched_20`. A server sends its own
state of a block again when the chunk reloads, which ends a client block. `axis` of `rail` is
`north_south` or `east_west`, by default the way the player looks. The item shows on an item display
at the middle of the block, turned by 90 degrees along `east_west`, and `pos` works as for `block`. A
rail or block placed there again takes the place of that display.

A dialog's buttons act as a server's dialog's do: a `run_command` or `custom` action reaches the
server the client is connected to. `screenshot` saves the frame drawn last before it runs, so a tool
waits for the reply of the request before it, and then about 100 ms for the client to draw the
change.

## Area editor

When connecting to `smp`, the mod completes a `nordtal:areas` handshake (`HELLO` and `HELLO_ACK`).
Active editing sessions start in Steward and push polygons and 3D boxes over `nordtal:areas`
(`REGION_BATCH`, `REGION_ADD`, `REGION_REMOVE` and `REGIONS_CLEAR`). While holding the breeze rod in
a polygon session, no click breaks, places or uses anything, and the crosshair names what the mouse
buttons do:

| Aimed at                 | Right-click                                    | Left-click |
| ------------------------ | ---------------------------------------------- | ---------- |
| a corner                 | grabs it, a second right-click places it       | removes it |
| an edge, marked with `+` | inserts a corner there and grabs it            |            |
| the bottom or the top    | grabs it, the look or the mouse wheel moves it |            |
| nothing                  | opens the menu                                 |            |

A grabbed part follows the look locally with zero latency and lands on whole blocks: on the block
the look hits within 64 blocks or, against the sky, at the height it was grabbed. A left-click puts
it back without messaging the server. Placing or removing sends the edit to `smp`, which keeps the
authoritative undo and redo history. A polygon keeps at least 3 corners, and its bottom stays at or
below its top. A polygon whose edges cross or touch turns red. In spawn exception sessions, the
active spawn polygon renders as translucent context, marked doors and trapdoors render as 3D boxes,
right-clicking a block toggles it and right-clicking air opens the menu. The menu holds Undo, Redo,
Snapping (Off, Chunk for the outer blocks of a chunk, 90° for a line with the corner before), and
Cancel editing, which asks once more before closing the capture session on `smp`.

The outlines run around the corner blocks, as the server's block containment counts them. Parts of
the drawing adapt the region rendering of Ducula, see `NOTICE`.

## Testing

`sh gradlew :bridge-mod:test` runs the protocol, the settings and the server against the JDK's
WebSocket client, and the chest's menu, the item of `give` and the dialog of `dialog` against the
game's registries, without a client. In a client, write the settings file into
`bridge-mod/run/config/`, start `sh gradlew :bridge-mod:runClient`, and send frames with any
WebSocket client, such as `websocat ws://127.0.0.1:29415/`.
