import { readFileSync, readdirSync } from "node:fs"
import path from "node:path"
import { fileURLToPath } from "node:url"

import { assert, describe, expect, it } from "vitest"

const source = path.resolve(path.dirname(fileURLToPath(import.meta.url)))

/**
 * No decorative separator character may appear between UI values: not a middle dot, bullet, chevron, em/en dash or
 * spaced vertical bar. Type unions and key joins stay allowed.
 */
const BANNED_CHAR = /[·•›\u2014\u2013]/

function hasDecorativeSeparator(line: string): boolean {
  if (BANNED_CHAR.test(line)) {
    return true
  }
  if (!line.includes(" | ")) {
    return false
  }
  let quote: string | null = null
  let literal = ""
  for (let i = 0; i < line.length; i++) {
    const ch = line[i]
    if (quote !== null) {
      if (ch === "\\" && i + 1 < line.length) {
        literal += ch + line[i + 1]
        i++
      } else if (ch === quote) {
        if (literal.includes(" | ")) {
          return true
        }
        quote = null
        literal = ""
      } else {
        literal += ch
      }
    } else if (ch === '"' || ch === "'" || ch === "`") {
      quote = ch
      literal = ""
    }
  }
  return />[^<{]* \| [^<}]*</.test(line)
}

function sourceFiles(directory: string): string[] {
  const found: string[] = []
  for (const entry of readdirSync(directory, { withFileTypes: true })) {
    const full = path.join(directory, entry.name)
    if (entry.isDirectory()) {
      found.push(...sourceFiles(full))
    } else if (/\.tsx?$/.test(entry.name) && !entry.name.includes(".test.")) {
      found.push(full)
    }
  }
  return found
}

function offenders(): string[] {
  const found: string[] = []
  for (const file of sourceFiles(source)) {
    const relative = path.relative(source, file)
    const text = readFileSync(file, "utf8")
    text.split("\n").forEach((line, index) => {
      if (hasDecorativeSeparator(line)) {
        found.push(`${relative}:${index + 1}  ${line.trim().slice(0, 90)}`)
      }
    })
  }
  return found
}

describe("no decorative separator character in map UI", () => {
  it("has none in the map frontend sources", () => {
    assert.deepEqual(
      offenders(),
      [],
      "A decorative separator character appeared in the map UI.\n\n" + offenders().join("\n"),
    )
  })

  it("matches middle dot, bullet, chevron, dashes and spaced bars without false positives", () => {
    for (const line of [
      "a · b",
      "a • b",
      "a › b",
      "a \u2014 b",
      "a \u2013 b",
      "parts.join(' | ')",
      '<span>{" | "}</span>',
      "<span>A | B</span>",
      'const label = "A | B"',
    ]) {
      expect(hasDecorativeSeparator(line)).toBe(true)
    }
    for (const line of ['type View = "perspective" | "flat"', 'parts.join("|")', "const ok = a || b"]) {
      expect(hasDecorativeSeparator(line)).toBe(false)
    }
  })

  it("reads the real map source tree", () => {
    const files = sourceFiles(source)
    expect(files.length).toBeGreaterThanOrEqual(6)
    expect(files.some((file) => file.endsWith("App.tsx"))).toBe(true)
  })
})
