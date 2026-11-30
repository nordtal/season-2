import { readFileSync } from "node:fs"
import path from "node:path"
import { fileURLToPath } from "node:url"

import { describe, expect, it } from "vitest"

const SOURCE = path.dirname(fileURLToPath(import.meta.url))

/** Reads `--name: #rrggbb` and `--name: var(--other)` declarations from the theme stylesheets. */
function readTokens(): Map<string, string> {
  const raw = new Map<string, string>()
  for (const file of ["brand.gen.css", "index.css"]) {
    const text = readFileSync(path.join(SOURCE, file), "utf8")
    for (const [, name, value] of text.matchAll(/--([\w-]+)\s*:\s*(#[0-9a-fA-F]{6}|var\(--[\w-]+\))\s*;/g)) {
      raw.set(name, value.toLowerCase())
    }
  }
  const resolved = new Map<string, string>()
  for (const [name] of raw) {
    let current: string | undefined = raw.get(name)
    let depth = 0
    while (current && current.startsWith("var(--") && depth < 8) {
      const target = current.slice(6, -1)
      current = raw.get(target)
      depth += 1
    }
    if (current?.startsWith("#")) resolved.set(name, current)
  }
  return resolved
}

function luminance(hex: string): number {
  const clean = hex.slice(1)
  const channels = [0, 2, 4].map((offset) => {
    const channel = parseInt(clean.slice(offset, offset + 2), 16) / 255
    return channel <= 0.03928 ? channel / 12.92 : ((channel + 0.055) / 1.055) ** 2.4
  })
  return 0.2126 * channels[0] + 0.7152 * channels[1] + 0.0722 * channels[2]
}

function contrast(first: string, second: string): number {
  const [bright, dark] = [luminance(first), luminance(second)].toSorted((a, b) => b - a)
  return (bright + 0.05) / (dark + 0.05)
}

function token(tokens: Map<string, string>, name: string): string {
  const value = tokens.get(name)
  expect(value, `index.css must define --${name} as a hex colour or token alias`).toBeDefined()
  return value!
}

describe("surface contrast ladder", () => {
  const tokens = readTokens()

  it("separates the four surface levels and control hover by the required ratios", () => {
    const frame = token(tokens, "frame")
    const page = token(tokens, "background")
    const floating = token(tokens, "popover")
    const control = token(tokens, "control")
    const controlHover = token(tokens, "control-hover")

    expect(contrast(page, frame), "page vs frame").toBeGreaterThanOrEqual(1.1)
    expect(contrast(floating, page), "floating vs page").toBeGreaterThanOrEqual(1.1)
    expect(contrast(control, floating), "control vs floating").toBeGreaterThanOrEqual(1.1)
    expect(contrast(control, page), "control vs page").toBeGreaterThanOrEqual(1.25)
    expect(contrast(controlHover, control), "control hover vs control").toBeGreaterThanOrEqual(1.1)
  })

  it("keeps cards on the page tone and interactive aliases on their surface tones", () => {
    const frame = token(tokens, "frame")
    const page = token(tokens, "background")
    const control = token(tokens, "control")

    expect(token(tokens, "sidebar"), "sidebar aliases frame").toBe(frame)
    expect(token(tokens, "card"), "card aliases page").toBe(page)
    expect(token(tokens, "muted"), "muted aliases page").toBe(page)
    expect(token(tokens, "secondary"), "secondary aliases control").toBe(control)
    expect(token(tokens, "accent"), "accent aliases control").toBe(control)
  })

  it("keeps hairlines and control edges readable on the page and controls", () => {
    const sidebar = token(tokens, "sidebar")
    const sidebarBorder = token(tokens, "sidebar-border")
    const page = token(tokens, "background")
    const card = token(tokens, "card")
    const control = token(tokens, "control")
    const border = token(tokens, "border")
    const input = token(tokens, "input")

    expect(contrast(sidebarBorder, sidebar), "sidebar-border on sidebar").toBeGreaterThanOrEqual(1.5)
    expect(contrast(border, page), "border on page").toBeGreaterThanOrEqual(1.5)
    expect(contrast(border, card), "border on card").toBeGreaterThanOrEqual(1.5)
    expect(contrast(input, control), "input edge on control").toBeGreaterThanOrEqual(1.8)
    expect(contrast(input, page), "input edge on page").toBeGreaterThanOrEqual(2.2)
    expect(contrast(input, card), "input edge on card").toBeGreaterThanOrEqual(2.2)
  })

  it("keeps primary-text and muted-foreground at least 4.5:1 on every surface level", () => {
    const levels = ["frame", "background", "popover", "control"] as const
    const primaryText = token(tokens, "primary-text")
    const mutedForeground = token(tokens, "muted-foreground")
    const foreground = token(tokens, "foreground")
    const brand = token(tokens, "brand")

    for (const level of levels) {
      const surface = token(tokens, level)
      expect(contrast(primaryText, surface), `primary-text on ${level}`).toBeGreaterThanOrEqual(4.5)
      expect(contrast(mutedForeground, surface), `muted-foreground on ${level}`).toBeGreaterThanOrEqual(4.5)
    }
    expect(contrast(foreground, brand), "foreground on primary").toBeGreaterThanOrEqual(4.5)
  })
})
