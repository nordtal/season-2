import { readdirSync, readFileSync } from "node:fs"
import path from "node:path"
import { fileURLToPath } from "node:url"

import { assert, describe, expect, it } from "vitest"

const SOURCE = path.dirname(fileURLToPath(import.meta.url))

/** Content preview files that follow Minecraft or Discord type sizes instead of Steward's scale. */
const EXEMPT = new Set([
  "components/steward/message-editor/preview.tsx",
  "components/steward/message-editor/document-preview.tsx",
  "components/steward/message-editor/visual-editor.tsx",
])

/**
 * Tailwind text sizes and retired micro-steps outside Steward's seven roles (figure, title, heading, subhead, body,
 * caption, badge), NPC canvas roles and inline chips. Only `max-md:text-base` (iOS input zoom guard) stays allowed.
 */
const FORBIDDEN_SIZE =
  /(?<![\w:-])(?:[a-z0-9-]+:)*text-(?:xs|sm|lg|xl|[2-9]xl|base|topic|label|\[(?:length:|(?:\d|\.)|(?:calc|clamp|min|max)\()[^\]\s"'`]*\])(?![\w-])/g

const NPC_ONLY_SIZE = /(?<![\w:-])(?:[a-z0-9-]+:)*text-npc-(?:title|body)(?![\w-])/g

function listSourceFiles(directory: string): string[] {
  return readdirSync(directory, { recursive: true, encoding: "utf8" })
    .filter((file) => /\.tsx?$/.test(file) && !/\.(test|spec|fixtures)\./.test(file))
    .map((file) => path.join(directory, file))
}

function findOffenders(): string[] {
  const found: string[] = []
  for (const file of listSourceFiles(SOURCE)) {
    const relative = path.relative(SOURCE, file).split(path.sep).join("/")
    if (EXEMPT.has(relative)) continue
    const text = readFileSync(file, "utf8")
      .replace(/\/\*[\s\S]*?\*\//g, (comment) => comment.replace(/[^\n]/g, " "))
      .replace(/^\s*\/\/.*$/gm, " ")
    text.split("\n").forEach((line, index) => {
      for (const match of line.matchAll(FORBIDDEN_SIZE)) {
        const token = match[0]
        if (token === "max-md:text-base") continue
        found.push(`${relative}:${index + 1}: ${token}`)
      }
      if (relative !== "components/steward/npc/step-node.tsx") {
        for (const match of line.matchAll(NPC_ONLY_SIZE)) {
          found.push(`${relative}:${index + 1}: ${match[0]} (NPC step cards only)`)
        }
      }
    })
  }
  return found
}

describe("one type scale", () => {
  it("defines every type role with an explicit line-height in index.css and removes retired micro-steps", () => {
    const css = readFileSync(path.join(SOURCE, "index.css"), "utf8")
    for (const role of [
      "figure",
      "title",
      "heading",
      "subhead",
      "body",
      "caption",
      "badge",
      "npc-title",
      "npc-body",
      "inline",
    ]) {
      expect(css, `index.css must define --text-${role}`).toMatch(new RegExp(`--text-${role}\\s*:`))
      expect(css, `index.css must define --text-${role}--line-height`).toMatch(
        new RegExp(`--text-${role}--line-height\\s*:\\s*(?!calc\\()`),
      )
    }
    expect(css, "retired --text-topic must not exist").not.toMatch(/--text-topic\s*:/)
    expect(css, "retired --text-label must not exist").not.toMatch(/--text-label\s*:/)
    const badgeMatch = /--text-badge\s*:\s*([\d.]+)rem/.exec(css)
    expect(badgeMatch, "--text-badge must be defined in rem").not.toBeNull()
    expect(Number(badgeMatch![1]) * 16, "badge size must be at least 11 px").toBeGreaterThanOrEqual(11)
  })

  it("uses no off-scale, duplicate alias or arbitrary text sizes outside content previews", () => {
    assert.deepEqual(
      findOffenders(),
      [],
      "Use one of Steward's type roles (text-figure, text-title, text-heading, text-subhead, text-body, text-caption, text-badge)" +
        " instead of duplicate aliases (text-sm, text-xs), retired roles (text-topic, text-label), text-lg..text-9xl, unprefixed text-base or arbitrary text-[...].",
    )
  })
})
