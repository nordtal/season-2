import { readdirSync, readFileSync } from "node:fs"
import path from "node:path"
import { fileURLToPath } from "node:url"

import { assert, describe, expect, it } from "vitest"

const SOURCE = path.dirname(fileURLToPath(import.meta.url))

/**
 * Components that render what the game or code spells: game text previews, console lines, commands,
 * identifiers, coordinates, keys, or code files. Bare figures and stats use Inter tabular numerals instead.
 */
const ALLOWED = new Map<string, string>([
  ["app/authenticator-app.tsx", "TOTP secret and verification code"],
  ["app/notifications.tsx", "setting group identifier in read-only notice"],
  ["app/user-menu.tsx", "Discord snowflake identifier"],
  ["components/steward/code-editor.tsx", "YAML and JSON configuration files"],
  ["components/steward/colour-control.tsx", "hex colour code"],
  ["components/steward/config-controls.tsx", "raw config identifiers and values"],
  ["components/steward/console.tsx", "server console output and command input"],
  ["components/steward/document-editor.tsx", "document message key and placeholders"],
  ["components/steward/document-fields.tsx", "command, glyph, and item identifiers"],
  ["components/steward/game-groups/parts.tsx", "coordinate and identifier inputs"],
  ["components/steward/game-groups/places.tsx", "world coordinates"],
  ["components/steward/game-groups/spawn-exceptions-editor.tsx", "world coordinates"],
  ["components/steward/identity.tsx", "UUID and Discord snowflake copy field"],
  ["components/steward/kbd.tsx", "keyboard shortcut keycap"],
  ["components/steward/message-editor/cases.tsx", "message case key"],
  ["components/steward/message-editor/colour-menu.tsx", "hex colour code"],
  ["components/steward/message-editor/document-preview.tsx", "game inventory slot label"],
  ["components/steward/message-editor/message-editor.tsx", "message key identifier"],
  ["components/steward/message-editor/parts.tsx", "message part key"],
  ["components/steward/message-editor/preview.tsx", "Minecraft game text preview"],
  ["components/steward/message-editor/source-editor.tsx", "message source markup"],
  ["components/steward/message-editor/visual-editor.tsx", "Minecraft game text editor"],
  ["components/steward/message-preview.tsx", "Minecraft game text preview"],
  ["components/steward/message-text.tsx", "Minecraft game text and placeholders"],
  ["components/steward/milestone-track.tsx", "milestone and objective identifiers"],
  ["components/steward/npc/preview.tsx", "in-game NPC dialogue preview"],
  ["components/steward/reference-picker.tsx", "Minecraft resource identifiers"],
  ["components/steward/repeatable-cards.tsx", "config identifier input"],
  ["components/steward/section-summary.tsx", "world coordinates summary"],
  ["components/steward/texts.tsx", "message key in warning"],
  ["pages/backups.tsx", "archive filename and command output"],
  ["pages/npcs.tsx", "NPC world coordinates"],
  ["pages/payments.tsx", "payment reference identifier"],
  ["pages/person.tsx", "UUID and Discord snowflake"],
  ["pages/updates.tsx", "image tag and version identifier"],
])

function listSourceFiles(directory: string): string[] {
  return readdirSync(directory, { recursive: true, encoding: "utf8" })
    .filter((file) => /\.tsx?$/.test(file) && !/\.(test|spec|fixtures)\./.test(file))
    .map((file) => path.join(directory, file))
}

describe("Monocraft is for code and game text", () => {
  it("uses font-mono only in the listed components", () => {
    const offenders: string[] = []
    for (const file of listSourceFiles(SOURCE)) {
      const relative = path.relative(SOURCE, file).split(path.sep).join("/")
      if (ALLOWED.has(relative)) continue
      const text = readFileSync(file, "utf8")
      if (/\bfont-mono\b/.test(text)) offenders.push(relative)
    }
    assert.deepEqual(
      offenders,
      [],
      "Monocraft sets only game text, console lines, commands, identifiers, coordinates, or files. Use Inter with tnum for figures.",
    )
  })

  it("keeps no stale entry in the allowlist", () => {
    const stale: string[] = []
    for (const [relative] of ALLOWED) {
      try {
        const text = readFileSync(path.join(SOURCE, relative), "utf8")
        if (!/\bfont-mono\b/.test(text)) stale.push(`${relative} uses no font-mono`)
      } catch {
        stale.push(`${relative} does not exist`)
      }
    }
    expect(stale).toEqual([])
  })
})
