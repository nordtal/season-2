import { readFileSync, readdirSync } from "node:fs"
import path from "node:path"
import { fileURLToPath } from "node:url"

import { assert, describe, expect, it } from "vitest"

const source = path.resolve(path.dirname(fileURLToPath(import.meta.url)))

/**
 * No character separates the places of a row in the interface: not a middle dot, a bullet or a chevron, and not a
 * vertical bar between two texts. A bar in a type union of string literals stays allowed.
 */
const SEPARATOR = /[·•›]|\.join\(\s*["'`] \| ["'`]\s*\)|\{\s*["'`] \| ["'`]\s*\}/

/**
 * Files that may use a middle dot, each with its reason. The map is empty and stays for the next exemption.
 */
const EXEMPT = new Map<string, string>([])

function sourceFiles(directory: string): string[] {
  const found: string[] = []
  for (const entry of readdirSync(directory, { withFileTypes: true })) {
    const full = path.join(directory, entry.name)
    if (entry.isDirectory()) {
      found.push(...sourceFiles(full))
    } else if (/\.tsx?$/.test(entry.name) && !entry.name.includes(".test.") && !entry.name.includes(".gen.")) {
      found.push(full)
    }
  }
  return found
}

function offenders(): string[] {
  const found: string[] = []
  for (const file of sourceFiles(source)) {
    const relative = path.relative(source, file)
    if (EXEMPT.has(relative)) continue
    const text = readFileSync(file, "utf8")
    text.split("\n").forEach((line, index) => {
      if (SEPARATOR.test(line)) {
        found.push(`${relative}:${index + 1}  ${line.trim().slice(0, 90)}`)
      }
    })
  }
  return found
}

describe("no separator character between texts", () => {
  it("has none in the sources this sweep covers", () => {
    assert.deepEqual(
      offenders(),
      [],
      "A separator character showed up again. No separator character in the UI at all -" +
        " drop the second value, or give it its own place, but never another character in the" +
        " same spot.\n\n" +
        offenders().join("\n"),
    )
  })

  /** A pattern that matched nothing would make the rule above pass. */
  it("finds a middle dot, a bullet, a chevron and a spaced bar, but not a type union or a key join", () => {
    for (const line of ["a · b", "a • b", 'places.join(" › ")', "parts.join(' | ')", '<span>{" | "}</span>']) {
      expect(SEPARATOR.test(line)).toBe(true)
    }
    for (const line of ['type Kind = "a" | "b"', 'parts.join("|")', "const x = a || b"]) {
      expect(SEPARATOR.test(line)).toBe(false)
    }
  })

  /** A broken path would make the rule above pass by finding nothing. */
  it("actually reads the sources, so an empty result means something", () => {
    const files = sourceFiles(source)
    expect(files.length).toBeGreaterThan(30)
    expect(files.some((f) => f.endsWith("app/sign-in.tsx"))).toBe(true)
  })

  /** An exemption for a clean file fails, so the list cannot only grow. */
  it("has no exemption for a file that is already clean or gone", () => {
    const stale: string[] = []
    for (const [relative, reason] of EXEMPT) {
      const full = path.join(source, relative)
      let text: string
      try {
        text = readFileSync(full, "utf8")
      } catch {
        stale.push(`${relative} (${reason}) no longer exists`)
        continue
      }
      if (!SEPARATOR.test(text)) {
        stale.push(`${relative} (${reason}) has no separator left - drop the exemption`)
      }
    }
    expect(stale).toEqual([])
  })
})
