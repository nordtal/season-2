import { readdirSync, readFileSync } from "node:fs"
import path from "node:path"
import { fileURLToPath } from "node:url"

import { assert, describe, expect, it } from "vitest"

const SOURCE = path.dirname(fileURLToPath(import.meta.url))

/**
 * Only the shortcut registry attaches global key listeners. `visual-editor.tsx` attaches a local listener on its own
 * contenteditable element.
 */
const ALLOWED = new Set(["lib/shortcuts.ts", "components/steward/message-editor/visual-editor.tsx"])

const KEY_LISTENER = /\.addEventListener\(\s*["']key(?:down|up|press)["']/
const ON_KEY_PROP = /\.onkey(?:down|up|press)\s*=/
const EMPTY_REGISTER = /\bregisterKeyListener\([^)]*,\s*\[\s*\]/

function listSourceFiles(directory: string): string[] {
  return readdirSync(directory, { recursive: true, encoding: "utf8" })
    .filter((file) => /\.tsx?$/.test(file) && !/\.(test|spec|fixtures)\./.test(file))
    .map((file) => path.join(directory, file))
}

describe("shortcuts are listed", () => {
  it("registers global key handlers only through lib/shortcuts.ts", () => {
    const offenders: string[] = []
    for (const file of listSourceFiles(SOURCE)) {
      const relative = path.relative(SOURCE, file).split(path.sep).join("/")
      if (ALLOWED.has(relative)) continue
      const text = readFileSync(file, "utf8")
      if (KEY_LISTENER.test(text) || ON_KEY_PROP.test(text)) offenders.push(relative)
    }
    assert.deepEqual(
      offenders,
      [],
      "Global key handlers must register through lib/shortcuts.ts so every shortcut appears in the ? sheet.",
    )
  })

  it("requires every registerKeyListener call to list its shortcuts", () => {
    const offenders: string[] = []
    for (const file of listSourceFiles(SOURCE)) {
      const relative = path.relative(SOURCE, file).split(path.sep).join("/")
      if (relative === "lib/shortcuts.ts") continue
      const text = readFileSync(file, "utf8")
      if (EMPTY_REGISTER.test(text)) offenders.push(relative)
    }
    assert.deepEqual(offenders, [], "Every registerKeyListener call must declare at least one shortcut descriptor.")
  })

  it("keeps the shortcut registry in place", () => {
    const registry = readFileSync(path.join(SOURCE, "lib/shortcuts.ts"), "utf8")
    expect(registry).toMatch(KEY_LISTENER)
  })
})
