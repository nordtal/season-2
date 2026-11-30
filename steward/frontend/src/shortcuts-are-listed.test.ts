import { readdirSync, readFileSync } from "node:fs"
import path from "node:path"
import { fileURLToPath } from "node:url"

import { assert, describe, expect, it } from "vitest"

const SOURCE = path.dirname(fileURLToPath(import.meta.url))

/** Only the shortcut registry attaches global keydown listeners on window or document. */
const ALLOWED = new Set(["lib/shortcuts.ts"])

const GLOBAL_KEYDOWN = /\b(?:window|document)\.addEventListener\(\s*["']keydown["']/

function listSourceFiles(directory: string): string[] {
  return readdirSync(directory, { recursive: true, encoding: "utf8" })
    .filter((file) => /\.tsx?$/.test(file) && !/\.(test|spec|fixtures)\./.test(file))
    .map((file) => path.join(directory, file))
}

describe("shortcuts are listed", () => {
  it("registers global keydown handlers only through lib/shortcuts.ts", () => {
    const offenders: string[] = []
    for (const file of listSourceFiles(SOURCE)) {
      const relative = path.relative(SOURCE, file).split(path.sep).join("/")
      if (ALLOWED.has(relative)) continue
      const text = readFileSync(file, "utf8")
      if (GLOBAL_KEYDOWN.test(text)) offenders.push(relative)
    }
    assert.deepEqual(
      offenders,
      [],
      "Global keydown handlers must register through lib/shortcuts.ts so every shortcut appears in the ? sheet.",
    )
  })

  it("keeps the shortcut registry in place", () => {
    const registry = readFileSync(path.join(SOURCE, "lib/shortcuts.ts"), "utf8")
    expect(registry).toMatch(GLOBAL_KEYDOWN)
  })
})
