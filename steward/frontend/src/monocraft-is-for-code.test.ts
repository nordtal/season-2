import { readdirSync, readFileSync } from "node:fs"
import path from "node:path"
import { fileURLToPath } from "node:url"

import { assert, describe, expect, it } from "vitest"

const SOURCE = path.dirname(fileURLToPath(import.meta.url))

/**
 * Exact `font-mono` occurrence budgets per file for what the game or code spells: game text previews, console lines,
 * commands, identifiers, coordinates, keycaps, or code files. Adding `font-mono` to a figure inside an allowed file
 * fails the count check.
 */
const ALLOWED = new Map<string, { count: number; reason: string }>([
  ["app/authenticator-app.tsx", { count: 2, reason: "TOTP secret and verification code" }],
  ["app/notifications.tsx", { count: 1, reason: "setting group identifier in read-only notice" }],
  ["app/user-menu.tsx", { count: 1, reason: "Discord snowflake identifier" }],
  ["components/steward/building-blocks.tsx", { count: 6, reason: "building block key, parameter name and reference" }],
  ["components/steward/code-editor.tsx", { count: 1, reason: "YAML and JSON configuration files" }],
  ["components/steward/colour-control.tsx", { count: 2, reason: "hex colour code" }],
  ["components/steward/console.tsx", { count: 1, reason: "server console output and command input" }],
  ["components/steward/document-editor.tsx", { count: 1, reason: "document slot identifier" }],
  ["components/steward/document-fields.tsx", { count: 7, reason: "command, glyph, condition and item identifiers" }],
  ["components/steward/document-versions.tsx", { count: 1, reason: "document slot identifier in release adaptations" }],
  ["components/steward/game-groups/parts.tsx", { count: 2, reason: "coordinate and identifier inputs" }],
  ["components/steward/game-groups/places.tsx", { count: 1, reason: "world coordinates" }],
  ["components/steward/game-icon.tsx", { count: 1, reason: "fallback item identifier monogram" }],
  ["components/steward/identity.tsx", { count: 1, reason: "UUID and Discord snowflake copy field" }],
  ["components/steward/kbd.tsx", { count: 1, reason: "keyboard shortcut keycap" }],
  [
    "components/steward/message-editor/block-chip.tsx",
    { count: 11, reason: "building block keys, parameter names and bindings" },
  ],
  ["components/steward/message-editor/cases.tsx", { count: 2, reason: "message case key" }],
  ["components/steward/message-editor/colour-menu.tsx", { count: 1, reason: "hex colour code" }],
  ["components/steward/message-editor/document-preview.tsx", { count: 4, reason: "game inventory slot label" }],
  ["components/steward/message-editor/insert-menu.tsx", { count: 4, reason: "building block keys and value styles" }],
  ["components/steward/message-editor/message-editor.tsx", { count: 1, reason: "message key identifier" }],
  ["components/steward/message-editor/parts.tsx", { count: 5, reason: "message part key" }],
  ["components/steward/message-editor/preview.tsx", { count: 4, reason: "Minecraft game text preview" }],
  ["components/steward/message-editor/source-editor.tsx", { count: 1, reason: "message source markup" }],
  ["components/steward/message-editor/visual-dom.ts", { count: 1, reason: "Discord inline code markup" }],
  ["components/steward/message-editor/visual-editor.tsx", { count: 2, reason: "Minecraft game text editor" }],
  ["components/steward/message-preview.tsx", { count: 3, reason: "Minecraft game text preview" }],
  ["components/steward/message-text.tsx", { count: 1, reason: "Minecraft game text and placeholders" }],
  ["components/steward/milestone-track.tsx", { count: 1, reason: "milestone and objective identifiers" }],
  ["components/steward/npc/preview.tsx", { count: 2, reason: "in-game NPC dialogue preview" }],
  ["components/steward/reference-picker.tsx", { count: 7, reason: "Minecraft resource identifiers" }],
  [
    "components/steward/settings-kit/fields.tsx",
    { count: 1, reason: "mono mode for identifier and URL text settings" },
  ],
  [
    "components/steward/settings-topics/discord-onboarding.tsx",
    { count: 1, reason: "verification code or identifier" },
  ],
  [
    "components/steward/settings-topics/milestones.tsx",
    { count: 2, reason: "milestone and objective key identifiers" },
  ],
  [
    "components/steward/system-environment-card.tsx",
    { count: 3, reason: "environment variable names, paths, and identifiers" },
  ],
  ["components/steward/texts.tsx", { count: 1, reason: "message key in warning" }],
  ["pages/account.tsx", { count: 1, reason: "Discord snowflake identifier" }],
  ["pages/backups.tsx", { count: 1, reason: "archive filename and command output" }],
  ["pages/npcs.tsx", { count: 1, reason: "NPC world coordinates" }],
  ["pages/payments.tsx", { count: 1, reason: "payment reference identifier" }],
  ["pages/person-inventories.tsx", { count: 1, reason: "Minecraft item identifier" }],
  ["pages/person.tsx", { count: 2, reason: "UUID and copyable Discord snowflake" }],
  ["pages/updates.tsx", { count: 1, reason: "image tag and version identifier" }],
])

function listSourceFiles(directory: string): string[] {
  return readdirSync(directory, { recursive: true, encoding: "utf8" })
    .filter((file) => /\.tsx?$/.test(file) && !/\.(test|spec|fixtures)\./.test(file))
    .map((file) => path.join(directory, file))
}

function countFontMono(text: string): number {
  return text.match(/\bfont-mono\b/g)?.length ?? 0
}

describe("Monocraft is for code and game text", () => {
  it("uses font-mono only within the exact listed occurrences", () => {
    const offenders: string[] = []
    for (const file of listSourceFiles(SOURCE)) {
      const relative = path.relative(SOURCE, file).split(path.sep).join("/")
      const count = countFontMono(readFileSync(file, "utf8"))
      if (count === 0) continue
      const entry = ALLOWED.get(relative)
      if (!entry) offenders.push(`${relative} (${count})`)
      else if (count > entry.count) offenders.push(`${relative} (${count} > ${entry.count})`)
    }
    assert.deepEqual(
      offenders,
      [],
      "Monocraft sets only game text, console lines, commands, identifiers, coordinates, or files. Use Inter with tnum for figures.",
    )
  })

  it("keeps no stale or oversized entry in the allowlist", () => {
    const stale: string[] = []
    for (const [relative, entry] of ALLOWED) {
      try {
        const count = countFontMono(readFileSync(path.join(SOURCE, relative), "utf8"))
        if (count !== entry.count) stale.push(`${relative}: expected ${entry.count}, found ${count}`)
      } catch {
        stale.push(`${relative} does not exist`)
      }
    }
    expect(stale).toEqual([])
  })

  it("never combines font-mono with text-figure", () => {
    const offenders: string[] = []
    for (const file of listSourceFiles(SOURCE)) {
      const relative = path.relative(SOURCE, file).split(path.sep).join("/")
      const lines = readFileSync(file, "utf8").split("\n")
      lines.forEach((line, index) => {
        if (/\btext-figure\b/.test(line) && /\bfont-mono\b/.test(line)) {
          offenders.push(`${relative}:${index + 1}`)
        }
      })
    }
    assert.deepEqual(offenders, [], "Figures use Inter with tnum, never font-mono.")
  })
})
