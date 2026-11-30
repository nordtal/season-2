import { readdirSync, readFileSync } from "node:fs"
import path from "node:path"
import { fileURLToPath } from "node:url"

import { assert, describe, expect, it } from "vitest"

const SOURCE = path.dirname(fileURLToPath(import.meta.url))

/** Non-empty-state elements that draw a dashed border for a diagram or game preview. */
const EXEMPT = new Set(["components/steward/message-editor/preview.tsx", "components/steward/network/node.tsx"])

const DASHED_BORDER =
  /\bborder-dashed\b|\[border-style:dashed\]|border-style\s*:\s*dashed|borderStyle\s*:\s*["']dashed["']/

function listSourceFiles(directory: string): string[] {
  return readdirSync(directory, { recursive: true, encoding: "utf8" })
    .filter((file) => /\.tsx?$/.test(file) && !/\.(test|spec|fixtures)\./.test(file))
    .map((file) => path.join(directory, file))
}

describe("one empty state", () => {
  it("draws no dashed box outside content diagrams", () => {
    const offenders: string[] = []
    for (const file of listSourceFiles(SOURCE)) {
      const relative = path.relative(SOURCE, file).split(path.sep).join("/")
      if (EXEMPT.has(relative)) continue
      const text = readFileSync(file, "utf8")
      if (DASHED_BORDER.test(text)) offenders.push(relative)
    }
    assert.deepEqual(
      offenders,
      [],
      "Use EmptyState (one line of text and an optional action, with no dashed box) instead of a dashed border.",
    )
  })

  it("keeps EmptyState without a dashed box", () => {
    const text = readFileSync(path.join(SOURCE, "components/steward/empty-state.tsx"), "utf8")
    expect(text).not.toMatch(DASHED_BORDER)
  })
})
