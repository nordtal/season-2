import { readdirSync, readFileSync } from "node:fs"
import path from "node:path"
import { fileURLToPath } from "node:url"

import { assert, describe, expect, it } from "vitest"

// The project fills in these three. Everything below is the kit's and stays as it is.

/** The folder of the sources, relative to this file. */
const SOURCE = path.dirname(fileURLToPath(import.meta.url))

/** The stylesheets that define the tokens. The test skips them. */
const THEME = new Set(["index.css", "brand.gen.css"])

/** `<file>: <class>` of each arbitrary value that is content, not design, with what it draws. */
const EXEMPT = new Map<string, string>([
  ["components/steward/message-editor/preview.tsx: leading-[1.375]", "Discord's line height in a message's preview"],
  ["components/steward/message-editor/preview.tsx: max-w-[364px]", "the game's boss bar at its own width"],
  ["components/steward/message-editor/preview.tsx: max-w-[400px]", "Discord's select menu at its own width"],
  ["components/steward/message-editor/preview.tsx: max-w-[432px]", "Discord's embed at its own width"],
  ["components/steward/message-editor/preview.tsx: max-w-[440px]", "Discord's modal at its own width"],
  ["components/steward/message-editor/preview.tsx: max-w-[610px]", "the game's server list entry at its own width"],
  ["components/steward/message-editor/preview.tsx: rounded-[1px]", "the corners of the game's boss bar"],
  ["components/steward/message-editor/preview.tsx: rounded-[2px]", "the corners of the game's tooltip and server icon"],
  [
    "components/steward/message-editor/preview.tsx: rounded-[3px]",
    "the corners of a Discord mention and a modal's input",
  ],
  [
    "components/steward/message-editor/preview.tsx: rounded-[4px]",
    "the corners of Discord's code, select menu, embed, channel and command",
  ],
  ["components/steward/message-editor/preview.tsx: rounded-[8px]", "the corners of Discord's button"],
  ["components/steward/message-editor/preview.tsx: text-[0.6em]", "a missing glyph's name inside the game's text"],
  ["components/steward/message-editor/preview.tsx: text-[0.85em]", "Discord's inline code"],
  ["components/steward/message-editor/preview.tsx: text-[15px]", "Discord's message text"],
  ["components/steward/message-editor/document-preview.tsx: bg-[#8B8B8B]", "the game's grey slot behind an item label"],
  ["components/steward/message-editor/document-preview.tsx: m-[2px]", "the game's inventory slot border"],
  ["components/steward/message-editor/document-preview.tsx: max-h-[400px]", "Discord's media at its own height"],
  [
    "components/steward/message-editor/document-preview.tsx: max-w-[324px]",
    "the game's inventory grid at its own width",
  ],
  ["components/steward/message-editor/document-preview.tsx: max-w-[480px]", "Discord's media gallery at its own width"],
  ["components/steward/message-editor/document-preview.tsx: px-[2px]", "the game's inventory slot padding"],
  ["components/steward/message-editor/document-preview.tsx: rounded-[2px]", "the corners of the game's item label"],
  [
    "components/steward/message-editor/document-preview.tsx: rounded-[3px]",
    "the corners of a Discord mention and a modal's input",
  ],
  ["components/steward/message-editor/document-preview.tsx: rounded-[4px]", "the corners of Discord's media"],
  ["components/steward/message-editor/document-preview.tsx: rounded-[8px]", "the corners of Discord's container"],
  [
    "components/steward/message-editor/document-preview.tsx: text-[#404040]",
    "the game's dark grey text of an inventory slot's name",
  ],
  [
    "components/steward/message-editor/document-preview.tsx: text-[#949ba4]",
    "Discord's muted text of a small line and a missing file",
  ],
  ["components/steward/message-editor/document-preview.tsx: text-[11px]", "the game's slot name in an inventory"],
  [
    "components/steward/message-editor/visual-editor.tsx: leading-[1.375]",
    "Discord's line height while a Discord text is edited",
  ],
  [
    "components/steward/message-editor/visual-editor.tsx: text-[15px]",
    "Discord's text size while a Discord text is edited",
  ],
])

/**
 * The spacing steps of padding, margin, gap and space, in units of `--spacing` (0.25rem): 1px, every 2px up
 * to 12px, every 4px up to 24px, every 8px up to 48px, then 64, 80, 96 and 128px.
 */
const SPACING_STEPS = new Set("0 px 0.5 1 1.5 2 2.5 3 4 5 6 8 10 12 16 20 24 32".split(" "))

/** Utilities whose value is a token: spacing, sizes, colours, radii, type, depth and layering. */
const TOKEN_UTILITY =
  /(?<![\w-])-?(p[xytrblse]?|m[xytrblse]?|gap(?:-[xy])?|space-[xy]|inset(?:-[xy])?|top|right|bottom|left|start|end|w|h|size|min-[wh]|max-[wh]|basis|indent|translate-[xy]|scroll-[mp][xytrblse]?|text|bg|border(?:-[xytrblse])?|outline(?:-offset)?|ring(?:-offset)?|divide(?:-[xy])?|fill|stroke|from|via|to|decoration|underline-offset|caret|accent|placeholder|shadow|inset-shadow|drop-shadow|rounded(?:-[a-z]{1,2})?|leading|tracking|font|opacity|z)-(\[[^\]\s"'`]+\]|\(--[\w-]+\)|[\d.]+|px)(?![\w.\-[])/g

/** An arbitrary property that sets what a token utility sets, such as `[padding:13px]`. */
const DESIGN_PROPERTY =
  /(?<![\w-])\[((?:padding|margin|inset|gap|row-gap|column-gap|top|right|bottom|left|width|height|min-width|min-height|max-width|max-height|color|background|border|outline|font|line-height|letter-spacing|box-shadow|text-shadow|opacity|z-index)(?:-[a-z]+)*):([^\]\s"'`]+)\]/g

/** A spacing utility, whose numeric step must be on the scale. */
const SPACING_UTILITY = /^(?:p[xytrblse]?|m[xytrblse]?|gap(?:-[xy])?|space-[xy])$/

/** A token: a variable, with an optional fallback, a step of the spacing scale, or an environment variable. */
const TOKEN_REFERENCE = /var\(--[\w-]+(?:,[^()]*(?:\([^()]*\))?[^()]*)?\)|--spacing\([\d.]+\)|env\([\w-]+\)/g

/** An absolute length or a colour beside a token. A share of the parent or the screen and a 1px hairline pass there. */
const RAW_VALUE =
  /(?<![A-Za-z0-9.])(?!1px(?![A-Za-z0-9]))\d*\.?\d+(?:px|rem|em|ch|lh|ex|pt)(?![A-Za-z0-9])|#[0-9a-fA-F]{3,8}(?![A-Za-z0-9])|\b(?:rgba?|hsla?|hwb|lab|lch|oklab|oklch|color-mix)\(/

/** A bracketed value names no token, or a raw length or colour beside one. */
function isRaw(value: string): boolean {
  const rest = value.replace(TOKEN_REFERENCE, "")
  return rest === value || RAW_VALUE.test(rest)
}

/** A `--spacing(n)` in a value whose step is not on the scale. */
function hasStepOffTheScale(value: string): boolean {
  return [...value.matchAll(/--spacing\(([\d.]+)\)/g)].some((match) => !SPACING_STEPS.has(match[1] ?? ""))
}

function isOffTheScale(utility: string, value: string): boolean {
  if (value.startsWith("(--")) return false
  const isSpacing = SPACING_UTILITY.test(utility)
  if (value.startsWith("[")) return isRaw(value.slice(1, -1)) || hasStepOffTheScale(value)
  return isSpacing && !SPACING_STEPS.has(value)
}

/** Every class in a text that names a value outside the tokens. */
function findOffTheScale(text: string): string[] {
  const utilities = [...text.matchAll(TOKEN_UTILITY)].filter((match) => isOffTheScale(match[1] ?? "", match[2] ?? ""))
  const properties = [...text.matchAll(DESIGN_PROPERTY)].filter((match) => isRaw(match[2] ?? ""))
  return [...utilities, ...properties].map((match) => match[0].replace(/^-/, ""))
}

function listSourceFiles(directory: string): string[] {
  return readdirSync(directory, { recursive: true, encoding: "utf8" })
    .filter((file) => /\.([jt]sx?|css)$/.test(file) && !/\.(test|spec)\./.test(file))
    .map((file) => path.join(directory, file))
}

/** Every class of a file that names a value outside the tokens, as `<file>: <class>`. */
function findOffenders(file: string): string[] {
  const relative = path.relative(SOURCE, file).split(path.sep).join("/")
  if (THEME.has(relative)) return []
  return findOffTheScale(readFileSync(file, "utf8")).map((offTheScale) => `${relative}: ${offTheScale}`)
}

const offenders = listSourceFiles(SOURCE).flatMap(findOffenders)

describe("design tokens", () => {
  it("are the only values a class names", () => {
    assert.deepEqual(
      offenders.filter((offender) => !EXEMPT.has(offender)),
      [],
      "These classes name a value outside the tokens of DESIGN.md. Use a token, or add one to the theme where" +
        " none fits. Only content (a picture, a game's or another app's own look) is exempt.",
    )
  })

  it("exempt only classes that still occur", () => {
    expect([...EXEMPT.keys()].filter((exempt) => !offenders.includes(exempt))).toEqual([])
  })

  /** A wrong folder or a broken pattern would make the rule above pass by finding nothing. */
  it("read the sources and recognise a value off the scale", () => {
    expect(listSourceFiles(SOURCE)).not.toEqual([])
    const offTheScale = [
      "p-[13px]",
      "gap-7",
      "text-[#123456]",
      "max-w-[calc(100%-2rem)]",
      "rounded-[min(var(--radius),12px)]",
      "p-[--spacing(7)]",
      "h-[calc(100%-(--spacing(0.25)))]",
      "shadow-[0_4px_12px_var(--shadow)]",
      "[padding:13px]",
    ]
    expect(findOffTheScale(offTheScale.join(" "))).toEqual(offTheScale)
    const onTheScale = [
      "p-4",
      "-mt-2",
      "gap-(--gap)",
      "h-[calc(var(--rows)*var(--cell))]",
      "max-w-[calc(100%-(--spacing(8)))]",
      "after:h-[calc(var(--gap)+1px)]",
      "data-[size=sm]:px-2",
      "[--gap:0.75rem]",
      "pb-[env(safe-area-inset-bottom)]",
    ]
    expect(findOffTheScale(onTheScale.join(" "))).toEqual([])
  })
})

/** Translucent status fills (`bg-warning/10`, `bg-destructive/15`), coloured side borders, and green normal-state classes. */
const TINTED_STATUS_FILL = /(?<![\w-])bg-(?:warning|destructive)\/\d+/g
const COLOURED_SIDE_BORDER = /(?<![\w-])border-l-(?:success|warning|destructive)\b/g
const SUCCESS_STATUS_CLASS = /(?<![\w-])(?:bg|text|border|ring|fill|stroke)-success(?:\/\d+)?\b/g
/** The verified-health green, which only the status dots may draw. */
const HEALTHY_CLASS = /(?<![\w-])(?:bg|text|border|ring|fill|stroke)-healthy(?:\/\d+)?\b/g
const HEALTHY_PLACES = new Set(["components/steward/status.tsx"])

/** Allowed non-fill positive marks: the status dot in status.tsx and transient confirmation toast icons in sonner.tsx. */
const CALM_EXEMPT = new Set<string>([
  "components/steward/status.tsx: bg-success",
  "components/ui/sonner.tsx: text-success",
])

function findCalmOffenders(file: string): string[] {
  const relative = path.relative(SOURCE, file).split(path.sep).join("/")
  if (THEME.has(relative)) return []
  const text = readFileSync(file, "utf8")
  const fills = [...text.matchAll(TINTED_STATUS_FILL)].map((match) => `${relative}: ${match[0]}`)
  const borders = [...text.matchAll(COLOURED_SIDE_BORDER)].map((match) => `${relative}: ${match[0]}`)
  const greens = [...text.matchAll(SUCCESS_STATUS_CLASS)].map((match) => `${relative}: ${match[0]}`)
  if (!HEALTHY_PLACES.has(relative)) {
    greens.push(...[...text.matchAll(HEALTHY_CLASS)].map((match) => `${relative}: ${match[0]}`))
  }
  return [...fills, ...borders, ...greens]
}

const calmOffenders = listSourceFiles(SOURCE).flatMap(findCalmOffenders)

describe("calm status look", () => {
  it("uses no translucent tinted status fills, no coloured side borders and no green on normal states", () => {
    assert.deepEqual(
      calmOffenders.filter((offender) => !CALM_EXEMPT.has(offender)),
      [],
      "Status elements use muted grey for normal states, amber or red only for problems, and no translucent tinted fills or coloured side borders (DESIGN.md).",
    )
  })

  it("exempts only non-status interactive classes that still occur", () => {
    expect([...CALM_EXEMPT].filter((exempt) => !calmOffenders.includes(exempt))).toEqual([])
  })

  it("recognises success colour classes on normal states", () => {
    const sample = "bg-success text-success bg-success/15 border-success"
    expect([...sample.matchAll(SUCCESS_STATUS_CLASS)].map((match) => match[0])).toEqual([
      "bg-success",
      "text-success",
      "bg-success/15",
      "border-success",
    ])
  })
})

/** Hover, selection, expanded and pressed states must not paint muted or card fills because both are quiet container tones. */
const PAGE_TONE_INTERACTIVE_STATE =
  /(?<![\w-])(?:[\w[\]-]+:)*(?:hover|aria-(?:current|selected|pressed|expanded)|aria-\[(?:current|selected|pressed|expanded)=[^\]]+\]|data-selected|data-\[state=selected\]|has-aria-expanded):bg-(?:muted|card)(?:\/\d+)?(?![\w-])/g

/** Skeleton primitives must not paint muted or card fills because placeholders blend into card containers. */
const PAGE_TONE_FILL = /(?<![\w-])bg-(?:muted|card)(?:\/\d+)?(?![\w-])/g

/** Secondary controls sit on the control tone, so hovering back to control or secondary produces zero contrast change. */
const SECONDARY_HOVER_NOOP =
  /(?<![\w-])bg-secondary\b[^\n"']*hover:bg-(?:control|secondary)(?![\w-])|(?<![\w-])hover:bg-(?:control|secondary)(?![\w-])[^\n"']*\bbg-secondary\b/g

/** Intermediate heights outside Steward's two-size control scale (24 px compact and 32 px default). */
const INTERMEDIATE_CONTROL_HEIGHT = /(?<![\w-])(?:[a-z0-9-]+:)*(?:min-)?(?:h|size)-(?:7|9|11)(?![\w./-])/g

/** Radii outside Steward's nested radius scale (none, sm, md, lg, xl, full, inherit). */
const OFF_SCALE_RADIUS = /(?<![\w-])(?:[a-z0-9-]+:)*rounded(?:-[trblse]{1,2})?-(?:xs|[2-9]xl)(?![\w-])/g

/** Shadows outside Steward's elevation scale (none, sm, md, lg, xl). */
const OFF_SCALE_SHADOW = /(?<![\w-])(?:[a-z0-9-]+:)*shadow-(?:2xs|xs|2xl|inner)(?![\w-])/g

function findSurfaceStateOffenders(file: string): string[] {
  const relative = path.relative(SOURCE, file).split(path.sep).join("/")
  if (THEME.has(relative)) return []
  const text = readFileSync(file, "utf8")
  const interactive = [...text.matchAll(PAGE_TONE_INTERACTIVE_STATE)].map((match) => `${relative}: ${match[0]}`)
  const secondaryNoops = [...text.matchAll(SECONDARY_HOVER_NOOP)].map((match) => `${relative}: ${match[0]}`)
  const skeleton =
    relative === "components/ui/skeleton.tsx"
      ? [...text.matchAll(PAGE_TONE_FILL)].map((match) => `${relative}: ${match[0]}`)
      : text
          .split("\n")
          .filter((line) => line.includes("skeleton-shimmer"))
          .flatMap((line) => [...line.matchAll(PAGE_TONE_FILL)].map((match) => `${relative}: ${match[0]}`))
  return [...interactive, ...secondaryNoops, ...skeleton]
}

function findScaleAllowlistOffenders(file: string): string[] {
  const relative = path.relative(SOURCE, file).split(path.sep).join("/")
  if (THEME.has(relative)) return []
  const stripped = readFileSync(file, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, (comment) => comment.replace(/[^\n]/g, " "))
    .replace(/^\s*\/\/.*$/gm, " ")
  const found: string[] = []
  stripped.split("\n").forEach((line, index) => {
    for (const pattern of [INTERMEDIATE_CONTROL_HEIGHT, OFF_SCALE_RADIUS, OFF_SCALE_SHADOW]) {
      for (const match of line.matchAll(pattern)) {
        found.push(`${relative}:${index + 1}: ${match[0]}`)
      }
    }
  })
  return found
}

const surfaceStateOffenders = listSourceFiles(SOURCE).flatMap(findSurfaceStateOffenders)
const scaleAllowlistOffenders = listSourceFiles(SOURCE).flatMap(findScaleAllowlistOffenders)

describe("surface state contrast", () => {
  it("keeps muted and card fills off hover, selection and skeleton states and avoids secondary hover no-ops", () => {
    assert.deepEqual(
      surfaceStateOffenders,
      [],
      "Use control or control-hover fills for hover, selection and skeleton states, and hover:bg-control-hover on bg-secondary controls (DESIGN.md).",
    )
  })

  it("forbids intermediate control heights, off-scale radii and off-scale shadows", () => {
    assert.deepEqual(
      scaleAllowlistOffenders,
      [],
      "Use only Steward's two fine-pointer control heights (h-6/size-6 compact, h-8/size-8 default), nested radii (none, sm, md, lg, xl, full, inherit) and shadows (none, sm, md, lg, xl).",
    )
  })

  it("recognises muted and card fills on hover, selection, skeleton states and secondary hover no-ops", () => {
    const sample =
      "hover:bg-muted/50 [a]:hover:bg-card aria-[current=true]:bg-muted aria-pressed:bg-muted data-selected:bg-muted data-[state=selected]:bg-muted has-aria-expanded:bg-muted/50 aria-expanded:bg-card"
    expect([...sample.matchAll(PAGE_TONE_INTERACTIVE_STATE)].map((match) => match[0])).toEqual([
      "hover:bg-muted/50",
      "[a]:hover:bg-card",
      "aria-[current=true]:bg-muted",
      "aria-pressed:bg-muted",
      "data-selected:bg-muted",
      "data-[state=selected]:bg-muted",
      "has-aria-expanded:bg-muted/50",
      "aria-expanded:bg-card",
    ])
    expect([..."skeleton-shimmer bg-muted bg-card/50 bg-control".matchAll(PAGE_TONE_FILL)].map((m) => m[0])).toEqual([
      "bg-muted",
      "bg-card/50",
    ])
    expect([..."bg-secondary px-2 hover:bg-control".matchAll(SECONDARY_HOVER_NOOP)].length).toBe(1)
    expect([..."h-7 size-9 rounded-xs rounded-2xl shadow-2xl".matchAll(INTERMEDIATE_CONTROL_HEIGHT)].length).toBe(2)
    expect([..."h-7 size-9 rounded-xs rounded-2xl shadow-2xl".matchAll(OFF_SCALE_RADIUS)].length).toBe(2)
    expect([..."h-7 size-9 rounded-xs rounded-2xl shadow-2xl".matchAll(OFF_SCALE_SHADOW)].length).toBe(1)
  })
})

function relativeLuminance(hex: string): number {
  const clean = hex.slice(1)
  const channels = [0, 2, 4].map((offset) => {
    const channel = parseInt(clean.slice(offset, offset + 2), 16) / 255
    return channel <= 0.03928 ? channel / 12.92 : ((channel + 0.055) / 1.055) ** 2.4
  })
  return 0.2126 * channels[0] + 0.7152 * channels[1] + 0.0722 * channels[2]
}

function contrastRatio(first: string, second: string): number {
  const [bright, dark] = [relativeLuminance(first), relativeLuminance(second)].toSorted((a, b) => b - a)
  return (bright + 0.05) / (dark + 0.05)
}

function themeToken(css: string, name: string): string {
  const match = css.match(new RegExp(`--${name}\\s*:\\s*(#[0-9a-fA-F]{6})\\s*;`))
  expect(match?.[1], `index.css must define --${name} as a 6-digit hex colour`).toBeDefined()
  return match![1].toLowerCase()
}

describe("destructive button contrast", () => {
  it("keeps destructive-foreground at least 4.5:1 on destructive and destructive-hover", () => {
    const css = readFileSync(path.join(SOURCE, "index.css"), "utf8")
    const foreground = themeToken(css, "destructive-foreground")
    const destructive = themeToken(css, "destructive")
    const destructiveHover = themeToken(css, "destructive-hover")

    expect(contrastRatio(foreground, destructive), "destructive-foreground on destructive").toBeGreaterThanOrEqual(4.5)
    expect(
      contrastRatio(foreground, destructiveHover),
      "destructive-foreground on destructive-hover",
    ).toBeGreaterThanOrEqual(4.5)
  })
})
