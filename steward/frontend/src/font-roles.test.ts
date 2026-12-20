import { readdirSync, readFileSync } from "node:fs"
import path from "node:path"
import { fileURLToPath } from "node:url"

import { assert, describe, expect, it } from "vitest"

const SOURCE = path.dirname(fileURLToPath(import.meta.url))

/**
 * Holds each monospace utility to the places that use its font role. An extra use fails even within the same file.
 */
const TECHNICAL = new Map<string, { count: number; reason: string }>([
  ["app/authenticator-app.tsx", { count: 2, reason: "TOTP secret and verification code" }],
  ["app/pack-save-watcher.tsx", { count: 1, reason: "published resource pack SHA-1 prefix" }],
  ["components/steward/building-block-panels.tsx", { count: 1, reason: "building block key reference" }],
  ["components/steward/building-blocks.tsx", { count: 5, reason: "building block key, parameter name and reference" }],
  ["components/steward/code-editor.tsx", { count: 1, reason: "YAML and JSON configuration files" }],
  ["components/steward/colour-control.tsx", { count: 1, reason: "hex colour code" }],
  ["components/steward/console.tsx", { count: 1, reason: "server console output and command input" }],
  ["components/steward/document-part-editor.tsx", { count: 1, reason: "document slot identifier" }],
  ["components/steward/document-fields.tsx", { count: 7, reason: "command, glyph, condition and item identifiers" }],
  ["components/steward/document-versions.tsx", { count: 1, reason: "document slot identifier in release adaptations" }],
  [
    "components/steward/game-groups/border-editor-dialogs.tsx",
    { count: 1, reason: "world identifier in pending-close game draft banner" },
  ],
  [
    "components/steward/game-groups/border-editor.tsx",
    { count: 1, reason: "world identifier in open game draft status" },
  ],
  [
    "components/steward/game-reference.tsx",
    { count: 2, reason: "non-vanilla namespace badge and canonical resource identifier" },
  ],
  ["components/steward/identity.tsx", { count: 1, reason: "UUID and Discord snowflake copy field" }],
  ["components/steward/kbd.tsx", { count: 1, reason: "keyboard shortcut keycap" }],
  [
    "components/steward/message-editor/block-chip.tsx",
    { count: 11, reason: "building block keys, parameter names and bindings" },
  ],
  ["components/steward/message-editor/cases.tsx", { count: 2, reason: "message case key" }],
  ["components/steward/message-editor/colour-menu.tsx", { count: 1, reason: "hex colour code" }],
  [
    "components/steward/message-editor/document-preview.tsx",
    { count: 3, reason: "inventory slot keys and attachment names" },
  ],
  ["components/steward/message-editor/insert-menu.tsx", { count: 4, reason: "building block keys and value styles" }],
  ["components/steward/message-editor/message-editor.tsx", { count: 1, reason: "message key identifier" }],
  ["components/steward/message-editor/parts.tsx", { count: 4, reason: "message part key" }],
  ["components/steward/message-editor/preview.tsx", { count: 1, reason: "Discord inline code" }],
  ["components/steward/message-editor/source-editor.tsx", { count: 1, reason: "message source markup" }],
  ["components/steward/message-editor/value-format-chip.tsx", { count: 1, reason: "argument placeholder name" }],
  ["components/steward/message-editor/visual-dom.ts", { count: 1, reason: "Discord inline code markup" }],
  ["components/steward/message-editor/visual-runs.tsx", { count: 1, reason: "argument placeholder name" }],
  ["components/steward/message-text.tsx", { count: 1, reason: "Discord inline code in bundled texts" }],
  ["components/steward/npc/settings.tsx", { count: 1, reason: "fallback item identifier" }],
  ["components/steward/pack-apply-dialog.tsx", { count: 2, reason: "resource pack and map pack SHA-1 hashes" }],
  [
    "components/steward/pack-offer-details.tsx",
    { count: 2, reason: "offered resource pack and map pack SHA-1 prefixes" },
  ],
  [
    "components/steward/pending-review.tsx",
    { count: 2, reason: "drafted setting field path and pending restart reason key" },
  ],
  ["components/steward/recreate.tsx", { count: 1, reason: "pending restart setting group or plugin file key" }],
  ["components/steward/reference-picker.tsx", { count: 7, reason: "Minecraft resource identifiers" }],
  [
    "components/steward/reference-picker-options.tsx",
    { count: 3, reason: "Minecraft tag selectors and non-game option identifiers" },
  ],
  [
    "components/steward/resource-pack-section.tsx",
    { count: 2, reason: "published and unresolved pack SHA-1 prefixes and inspectable hashes" },
  ],
  ["components/steward/settings-index.tsx", { count: 1, reason: "setting group and field technical path" }],
  [
    "components/steward/settings-kit/area-plan-editor.tsx",
    { count: 1, reason: "world identifiers in map world switcher" },
  ],
  [
    "components/steward/settings-kit/chip-combobox.tsx",
    { count: 2, reason: "world and entry identifiers in chips and options" },
  ],
  ["components/steward/settings-kit/fields.tsx", { count: 1, reason: "technical text settings" }],
  ["components/steward/settings-kit/location.tsx", { count: 1, reason: "world identifiers" }],
  ["components/steward/settings-topics/awards.tsx", { count: 1, reason: "canonical advancement identifier" }],
  ["components/steward/settings-topics/border.tsx", { count: 1, reason: "world identifier in Border wall heading" }],
  [
    "components/steward/settings-topics/duel-kit-loadout.tsx",
    { count: 1, reason: "unknown typed loadout item identifier" },
  ],
  [
    "components/steward/settings-topics/milestone-inspector.tsx",
    { count: 1, reason: "milestone technical key identifier" },
  ],
  [
    "components/steward/settings-topics/milestone-objectives.tsx",
    { count: 1, reason: "objective technical key identifier" },
  ],
  ["components/steward/settings-topics/wheel.tsx", { count: 2, reason: "unknown typed wheel prize identifier" }],
  ["components/steward/settings-topics/worlds.tsx", { count: 1, reason: "core world identifiers in read-only strip" }],
  ["components/steward/stack-details.tsx", { count: 2, reason: "Minecraft item and contained stack identifiers" }],
  ["components/steward/texts.tsx", { count: 1, reason: "message key in warning" }],
  ["components/steward/restore-dialog.tsx", { count: 1, reason: "restore target identifier" }],
  ["pages/operations.tsx", { count: 1, reason: "local build SHA-256 digest identifier" }],
  ["pages/payments.tsx", { count: 1, reason: "payment reference identifier" }],
  ["pages/person.tsx", { count: 1, reason: "grant payment reference" }],
  ["pages/updates.tsx", { count: 1, reason: "image tag and version identifier" }],
])

function listSourceFiles(directory: string): string[] {
  return readdirSync(directory, { recursive: true, encoding: "utf8" })
    .filter((file) => /\.tsx?$/.test(file) && !/\.(test|spec|fixtures)\./.test(file))
    .map((file) => path.join(directory, file))
}

const GAME = new Map([
  ["components/steward/colour-control.tsx", { count: 1, reason: "Minecraft chat colour preview" }],
  ["components/steward/message-editor/document-preview.tsx", { count: 1, reason: "Minecraft menu labels" }],
  ["components/steward/message-editor/preview.tsx", { count: 3, reason: "Minecraft text and tooltips" }],
  ["components/steward/npc/preview.tsx", { count: 2, reason: "NPC dialogue and nametag" }],
])

describe("font roles", () => {
  for (const [utility, allowed] of [
    ["font-mono", TECHNICAL],
    ["font-game", GAME],
  ] as const) {
    it(`keeps ${utility} within its audited occurrences`, () => {
      const actual = new Map<string, number>()
      const pattern = new RegExp(`\\b${utility}\\b`, "g")
      for (const file of listSourceFiles(SOURCE)) {
        const relative = path.relative(SOURCE, file).split(path.sep).join("/")
        const count = readFileSync(file, "utf8").match(pattern)?.length ?? 0
        if (count > 0) actual.set(relative, count)
      }
      expect(actual).toEqual(new Map([...allowed].map(([file, { count }]) => [file, count])))
    })
  }

  it("uses Inter with tabular figures for numerical values", () => {
    const offenders: string[] = []
    for (const file of listSourceFiles(SOURCE)) {
      const relative = path.relative(SOURCE, file).split(path.sep).join("/")
      const lines = readFileSync(file, "utf8").split("\n")
      lines.forEach((line, index) => {
        if (/\btext-figure\b/.test(line) && /\bfont-(mono|game)\b/.test(line)) {
          offenders.push(`${relative}:${index + 1}`)
        }
      })
    }
    assert.deepEqual(offenders, [], "Figures use Inter with tnum.")
  })
})
