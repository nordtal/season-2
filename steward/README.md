# steward

Steward serves the web interface and its API, payments, metrics, alerts and the clocks that request
runs. It carries out no run itself. A button, a clock or `/update` writes a row into `steward_inbox`,
and `steward-agent` carries it out. Steward starts after `steward-agent` is healthy, so the schema is
current.

```bash
docker compose up -d steward                                           # Serve the interface.
docker exec nordtal-s2-steward-1 steward forget-factors <discord-id>   # Remove the second factors of one admin.
docker run --rm ghcr.io/nordtal/steward generate-vapid-keys            # Print a Web Push keypair.
```

Steward refuses any other argument.

```mermaid
flowchart LR
    browser(["browser"]) --> web["interface and API<br/>one Javalin, one set of gates"]
    web --> agent["steward-agent<br/>containers, logs, archives, plan"]
    web --> bank["steward-bunq<br/>tabs, payments"]
    web --> db[("postgres<br/>as nordtal_steward")]
    web -->|"rows in steward_inbox"| agent
```

## One process

The interface, the stack routes (`stack/Routes`) and the view of runs share one Javalin and one set of
gates.

- Most reads and easily undone changes require a signed-in admin with a second factor in this session
  (`KEY_HELD`).
- Backup downloads, plugin-file writes and saves to `steward/steward`, `steward/web`,
  `steward-agent/runs` or `proxy/pack` require a valid step-up (`KEY_FRESH`). Grants of access or money, changes of admins or keys, and destructive
  or irreversible changes also require a step-up.
- `GateTest` names the gate of every write. `Updates.needsStepUp` sets the step-up per kind of run.
- A second factor is a security key (WebAuthn) or an authenticator app (`auth/Totp`, RFC 6238: SHA-1,
  six digits, 30 seconds, one step either side, each step once).
- `web.totp-key` seals the app's secret. Without it Steward does not offer the app.
- Adding a factor needs a step-up. Steward refuses to remove the last factor.
- A step-up holds 15 minutes, or 1 or 6 hours when its sheet asks for that (`SecondFactor.StepUpLength`).
  `steward_session.step_up_until` stores its end, and `DELETE /api/step-up` ends it early.

Steward holds no Docker socket and mounts no volume. It reaches Docker through `steward-agent` with
`AgentClient`. It logs in as `nordtal_steward` (`DatabaseRole.STEWARD`), and its tests use that role, so
a statement without a grant fails in `check`.

## What it does

- **Runs:** The agent writes the stage of a run into its `steward_inbox` row and each step into
  `run_step`. Run lifecycle changes and ended `VERIFY` steps notify `nordtal_update`, where
  steward, steward-agent, the proxy and the bot's update feed listen. Every step start and end
  notifies `nordtal_run_step`, where Steward's live run view listens.
- **Containers and images:** The agent supplies state, health and the last sample. A console suggests
  commands from the `command_tree` of its server. An image whose registry did not answer shows as
  unchecked.
- **Metrics:** Every 30 seconds Steward copies the agent's new sampler rounds into `metric_sample`.
  After 30 days it folds them into hourly means.
- **Backups:** The nightly clock writes a request row. Steward lists and downloads archives through the
  agent.
- **Journal:** Every changing route has a `Gate` and one journal decision. `Journaled.as(action)` makes
  `journal.Journaling` write the lines the handler named after the route answered below 400. `Unjournaled`
  names why a route writes no line. `JournaledRoutesTest` fails on a changing route with neither.
- **Alerts:** Steward measures the stack every 30 seconds against the thresholds of the `web` group. It
  downloads the proxy's pack URL every ten minutes. It raises failed runs and unbookable payments. The bot
  raises what it could not do in Discord. An alert is a journal entry with a level and its measure rows.
  Steward sends each one once per alert type and admin to Web Push, and asks the bot to post it in the admin
  channel. The bot draws the card from the entry.
- **Payments:** Steward holds no bank credential. `Bookings` in `:database` books a payment in one
  transaction: it marks the request paid, appends the access, sets the donor flag, writes the journal line
  and tells the bot. The poll books a matched payment at the `prices` read at start. Every question to
  bunq goes to `steward-bunq`. At start Steward asks it for the account for up to thirty seconds. If it
  does not answer, Steward logs ERROR and keeps payments off until the next start.

### The live stream

A signed-in browser holds one `GET /api/live` (`KEY_HELD`), an SSE stream of `change` events with the data
`{topic, version}`: a `live.Topic` and a short hash of its new answer. The browser fetches again from the
route that owns the topic.

- `LiveFeed` reads a topic with the reads those routes use and announces it when the hash changes. It
  reads only while a browser listens.
- The hub triggers it on the channels in `Topic.byChannel()` and every minute. `Topic.SETTINGS` listens on
  both `nordtal_settings` (stored setting overrides) and `nordtal_setting_meta` (published schemas, problems
  and consumer environment locks), so services reload only on override changes.
- Steward reads the topics only the agent knows (containers, host, topology) every ten seconds.
- Logs have their own follow, which Steward relays from the agent.

### The API's types

Every route reads and answers records declared in its feature package.

- `./gradlew :steward:generateApiTypes` writes `frontend/src/lib/api.gen.ts` from them. `ApiTypesTest`
  fails `check` when the committed file differs.
- `ApiTypes`, `StewardWire` and `ApiRoots` (test sources) reflect over the records and list the roots.
- A `@Nullable` component is an absent field, never `null`.
- `WireJson` is the one codec of the routes.
- `lib/api.ts` holds three hand-written types: the bodies of a settings save and a message save (`null`
  resets, absent leaves) and the glyph manifest.

### Texts

Every word the page shows is a key of the English-only `steward` bundle, declared by `texts.StewardTexts`.
Static interface chrome stays in `texts.gen.json` and is not overridden at runtime.

- `GET /api/texts` serves the live `admin`, `terms`, `values` and `snippets` trees with overrides applied.
  It needs no sign-in.
- `lib/texts.ts` fills a tree into text nodes, never markup.
- `generateApiTypes` writes `texts.gen.ts` and `texts.gen.json`. `TextTypesTest` fails when either
  differs.
- A refusal shown to a person is a `texts.RequestRefused` with a status, a message of the bundle and a
  code the page branches on. A refused write of `:database` (`Refused`) reaches the same handlers.
- Steward answers a malformed request with a literal.
- `texts.Forms` holds the words of every settings dialog. A server's own answer passes through
  `steward.said.words`.

### Game data, pickers, editors

- `GET /api/game-data` serves the union of the servers' catalogues for the newest version with the index
  of the icon sheet. Steward caches the sheet per version.
- Settings pages draw pickers for fields that reference game data or Discord channels. If nothing can be
  listed, the field accepts typed input.
- Channels come from the list discord-bot publishes into `guild_channels`. Steward holds no bot token and
  shows the last list while the bot is down.

### Plugin config files

The text config files of the plugins that are not Nordtal's stay files on the server's volume.
steward-agent lists, reads and writes them (`plan.PluginFiles`); `/api/services/{name}/plugin-file`
forwards the asker.

- A request reaches only a file the listing found. A path from the request is never joined.
- A save writes the whole text and refuses with 409 when the file changed since its revision. It
  restarts nothing; the server reads the file when it next starts. The journal records it as a settings
  save.

### The Translations page

`/translations` edits every runtime text bundle (Discord, in-game, admin notifications and building blocks)
from `GET /api/messages`. Static Steward interface chrome stays in `texts.gen.json` and is not edited there.

- The page lists its areas (Discord, in game, Steward and admin, building blocks), then an area's sections, then
  their texts and documents (`lib/translation-items.ts`). From 1024 pixels wide the list stays left of the
  open item. On a phone the open item is a page of its own, with a back arrow.
- The language toggle picks the language of the whole page. The bar under the open item discards or
  saves that item alone.
- `GET /api/messages` answers in `uses` each building block with the texts and documents that name it
  themselves. A block's row counts them, the open block links each one, and the open text or document
  links the blocks it names. The building blocks filter to those shared by several or used by one.

- A service shows a text its jar ships where it draws one of the text's places (`TextServices`): the bot
  in Discord, Steward on its page, every other service in the game. A building block stays with every
  service that ships it.
- A bundle that ships English only is edited in English only.
- The styled view edits runs of text with values as pills (`lib/rich-text.ts`). The source view colours
  the source with the one parser in `lib/message-tree.ts`.
- `MessageCheck` alone decides whether a text is right. The editor calls `GET /api/message-check` when
  typing pauses, and the save refuses what it errs on.
- `GET /api/message-fallbacks` lists overrides no process shows.
- A preview draws a plural or a choice as the case the example of its value picks. It uses `other` if
  the example names none.
- The counter shows the `limit` of the key, the strictest of its places.
- The send button of a place calls `POST /api/message-preview`. A Discord place arrives as a direct
  message from the bot. A game place arrives on the server of the admin's linked player.
- `PUT /api/messages` saves the changes of every bundle, keyed by bundle and key.
- A building block reaches every text and document that names it, itself or through another block.
  `POST /api/message-changes` answers each one, before and after the change in the body, with what
  the change breaks in it: a text as it shows with every value at its example, a document as
  `POST /api/documents/render` draws it. `PUT /api/messages` refuses a change of a block that breaks
  one. Every drawing of a document fills the blocks with the admins' texts.

### Documents

`GET /api/documents` answers each packaged document, a Discord message or a game text, (`messages.DocumentsApi`) with its
declaration, the services that ship it, its hash and the admin's document. The admin's document is
carried over to the jar's declaration, and `adapted` lists what that changed. The answer also holds the
network's languages, and each document says whether a release changed the packaged document after the
admin saved. The Translations page shows an open document as its preview with its editor below.
A game text's lines are edited in the key editor's field (`message-editor/rich-field.tsx`), with the
game's tones, glyphs and values; it adds only text blocks and offers no Discord line style.
`PUT /api/documents/{namespace}/{name}` saves the admin's document against the packaged hash and
refuses one that `DocumentCheck` refuses; the bot follows the change and edits its managed messages
at once. Each save is kept as a version with its admin and time: `GET /api/documents/{namespace}/{name}/versions`
answers them newest first, each carried over to the jar's declaration, and the editor restores one by saving it again.
`DELETE /api/documents/{namespace}/{name}` makes the packaged document live again and is kept as a version too.
`POST /api/documents/render` draws a draft, every value at its declared example, and answers
what a save would be refused for. A Discord document is drawn with the bot's own renderer from
`discord-rendering` as Discord's JSON, which the preview only draws, with the count of components. A
menu is drawn with the game's `GameDocument` as its title, then each item's name and lore and each
label, in MiniMessage. A chat text, a tab list, a kick screen, a title, a boss bar and a server list are drawn with
`GameDocument` as their lines in MiniMessage; a title's first line is the title and the lines after it
its subtitle.
`POST /api/document-preview` sends a draft of a message or a plain document to the admin alone: the bot
draws it with the same renderer, every value at its example, and sends it as a direct message. A game
text's draft goes to the game server of the admin's linked player, which shows it where its shape is.
It refuses a modal, a channel name and a draft a save would refuse.
`GET /api/discord/channels` answers the live channels.

`POST /api/document-images` stores a PNG, JPEG, GIF or WebP image of at most 8 MiB, and
`GET /api/document-images/{id}` serves it; a document shows it as `upload://<id>`.

### NPCs

`/npcs` lists the NPCs and edits one: its dialogue as steps on a canvas, and its name, pose, pitch, position, items and
skin (`npc.NpcApi`).

- The browser holds the draft. `PUT /api/npcs/{id}` publishes the whole NPC against the version the draft was read at
  and answers 409 when another admin published since. The page then loads the live version or publishes over it.
- A step's menu and the end of a dialogue are drawn as boxes of their own. The stored step holds the menu, or no next
  step.
- `POST /api/npc-text/measure` wraps a text as the panel does. The page marks a text the panel cuts, and draws its
  preview from the measured lines with the panel's art, which the jar serves under `/glyphs/npc/`.
- `POST /api/npc-preview` plays the draft on the admin's linked player on smp, in the language the preview shows.
- An item comes from the game through `POST /api/smp/take-in` with the purpose `NPC_ITEM`, and the position through
  `/api/smp/take-position`.

## Configuration

The environment supplies the database connection, internal endpoints and secrets. Steward publishes
three database settings groups at start. Its settings pages edit those groups. `StewardSettings` checks them
before the web starts. A change to `steward` rearms both clocks without a restart. A change to `alerts`
applies at the next reading.

| group         | environment                                             | holds                                                                                          |
| ------------- | ------------------------------------------------------- | ---------------------------------------------------------------------------------------------- |
| `steward`     | `NORDTAL_STEWARD_*`                                     | the schedules and payment polling                                                              |
| `web`         | `NORDTAL_STEWARD_WEB_*`                                 | the port, the public address, Discord sign-in, WebAuthn, Web Push, the authenticator app's key |
| `alerts`      | `NORDTAL_STEWARD_ALERTS_*`                              | the thresholds steward's measured alerts fire on                                               |
| `connections` | `NORDTAL_STEWARD_AGENT_URL`, `NORDTAL_STEWARD_BUNQ_URL` | the endpoints of steward-agent and steward-bunq, set by compose.yml, with no default           |
| `database`    | `NORDTAL_STEWARD_DATABASE_*`                            | the connection, from the environment alone                                                     |

## Tests

```bash
./gradlew :steward:test       # Run without network. Stack tests talk to AgentStandIn, the agent's API over a fake daemon.
./gradlew :steward:preview    # Serve the real interface on http://localhost:18180 over stand-ins and a scratch database.
```

[`ui-stack/`](ui-stack/README.md) runs the same preview behind Vite's hot reload as one `docker compose` stack, for
work on the interface with Docker alone.

`preview` signs in as an invented admin whose key counts as just held. `--args="--dump FILE"` first
restores a `pg_dump`. Preview writes the session cookie to `build/preview/state.json` as Playwright's
`storageState`. The stand-in agent reads Steward's own jar, so the Translations page lists Steward's texts;
the other services' texts appear once `--jars DIR` supplies their jars, one directory per service
(`DIR/smp/smp-<version>.jar`, `DIR/discord-bot/discord-bot-<version>.jar`).

`SettingsPageEndToEndTest` and `RenderedInvariantsEndToEndTest` start the same preview and drive
the interface in Chromium with `playwright-core` (`frontend/e2e/settings-plugins.ts` and
`frontend/e2e/rendered-invariants.ts`). `PlaywrightPreviewRunner` resolves Chromium from
`NORDTAL_CHROMIUM`, `PLAYWRIGHT_BROWSERS_PATH`, the local Playwright cache (`~/.cache/ms-playwright`
or `~/Library/Caches/ms-playwright`) and system paths. Local runs skip only when no Chromium binary
is installed; `CI=true`, `-PrequireBrowserTests=true` or an invalid `NORDTAL_CHROMIUM` fails the
test instead of skipping. `SettingsPageEndToEndTest` writes its 390 and 1280 pixel screenshots to
`build/e2e-shots/`.
