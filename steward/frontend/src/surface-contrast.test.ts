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

  it("separates the five surface levels and control hover by the required ratios", () => {
    const frame = token(tokens, "frame")
    const page = token(tokens, "background")
    const card = token(tokens, "card")
    const floating = token(tokens, "popover")
    const control = token(tokens, "control")
    const controlHover = token(tokens, "control-hover")

    expect(contrast(page, frame), "page vs frame").toBeGreaterThanOrEqual(1.1)
    expect(contrast(card, page), "card vs page").toBeGreaterThanOrEqual(1.04)
    expect(contrast(floating, card), "floating vs card").toBeGreaterThanOrEqual(1.05)
    expect(contrast(floating, page), "floating vs page").toBeGreaterThanOrEqual(1.1)
    expect(contrast(control, floating), "control vs floating").toBeGreaterThanOrEqual(1.1)
    expect(contrast(control, page), "control vs page").toBeGreaterThanOrEqual(1.25)
    expect(contrast(controlHover, control), "control hover vs control").toBeGreaterThanOrEqual(1.1)
    expect(card, "card must be distinct from page").not.toBe(page)
    expect(card, "card must be distinct from floating").not.toBe(floating)
  })

  it("keeps surface aliases consistent and prevents secondary/accent collisions", () => {
    const frame = token(tokens, "frame")
    const card = token(tokens, "card")
    const control = token(tokens, "control")
    const controlHover = token(tokens, "control-hover")

    expect(token(tokens, "sidebar"), "sidebar aliases frame").toBe(frame)
    expect(token(tokens, "muted"), "muted aliases card").toBe(card)
    expect(token(tokens, "secondary"), "secondary aliases control").toBe(control)
    expect(token(tokens, "secondary-hover"), "secondary-hover aliases control-hover").toBe(controlHover)
    expect(token(tokens, "accent"), "accent aliases control-hover").toBe(controlHover)
    expect(token(tokens, "accent"), "accent must differ from secondary").not.toBe(token(tokens, "secondary"))
  })

  it("keeps hairlines quiet and control edges legible across page, card and control", () => {
    const sidebar = token(tokens, "sidebar")
    const sidebarBorder = token(tokens, "sidebar-border")
    const page = token(tokens, "background")
    const card = token(tokens, "card")
    const control = token(tokens, "control")
    const border = token(tokens, "border")
    const input = token(tokens, "input")

    expect(contrast(sidebarBorder, sidebar), "sidebar-border on sidebar").toBeGreaterThanOrEqual(1.25)
    expect(contrast(border, page), "border on page").toBeGreaterThanOrEqual(1.25)
    expect(contrast(border, card), "border on card").toBeGreaterThanOrEqual(1.2)
    expect(contrast(input, control), "input edge on control").toBeGreaterThanOrEqual(1.3)
    expect(contrast(input, page), "input edge on page").toBeGreaterThanOrEqual(1.5)
    expect(contrast(input, card), "input edge on card").toBeGreaterThanOrEqual(1.5)
    expect(luminance(input), "input edge stands above hairlines").toBeGreaterThan(luminance(border))
  })

  it("keeps foreground, primary-text, muted-foreground and destructive-text at least 4.5:1 on every surface level", () => {
    const levels = ["frame", "background", "card", "popover", "control", "control-hover"] as const
    const primaryText = token(tokens, "primary-text")
    const mutedForeground = token(tokens, "muted-foreground")
    const destructiveText = token(tokens, "destructive-text")
    const foreground = token(tokens, "foreground")
    const brand = token(tokens, "brand")

    for (const level of levels) {
      const surface = token(tokens, level)
      expect(contrast(foreground, surface), `foreground on ${level}`).toBeGreaterThanOrEqual(4.5)
      expect(contrast(primaryText, surface), `primary-text on ${level}`).toBeGreaterThanOrEqual(4.5)
      expect(contrast(mutedForeground, surface), `muted-foreground on ${level}`).toBeGreaterThanOrEqual(4.5)
      expect(contrast(destructiveText, surface), `destructive-text on ${level}`).toBeGreaterThanOrEqual(4.5)
    }
    expect(contrast(foreground, brand), "foreground on primary").toBeGreaterThanOrEqual(4.5)
  })
})
