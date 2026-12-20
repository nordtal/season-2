import { readText, writeText } from "@/lib/message-tree"
import { blockText, chosen, type TextNode, type Words } from "@/lib/texts"

import { parse } from "./rich-text/parse"
import { serialize } from "./rich-text/serialize"
import {
  cleanStyle,
  DECORATIONS,
  normalize,
  same,
  type Decoration,
  type Format,
  type Run,
  type Style,
} from "./rich-text/types"

/**
 * A message as the translation editor edits it: runs, each with its whole style, read from the tree of the one parser. Only {@link parse} and {@link serialize} know how a style is spelled.
 */

export { colourOf, gradientAt, hexOf, isColour, NAMED_COLOURS, shadowOf } from "./rich-text/colour"
export { markdownRuns, parse } from "./rich-text/parse"
export { serialize } from "./rich-text/serialize"
export {
  cleanStyle,
  DECORATIONS,
  normalize,
  same,
  type Click,
  type ClickAction,
  type Decoration,
  type Format,
  type Run,
  type Style,
} from "./rich-text/types"

/** Returns `style` written inside `around`. A colour of its own replaces the outer one. */
export function inside(around: Style, style: Style): Style {
  const own = Object.fromEntries(Object.entries(style).filter(([, value]) => value !== undefined))
  const coloured = style.tone !== undefined || style.colour !== undefined || style.gradient !== undefined
  return { ...around, ...(coloured ? { tone: undefined, colour: undefined, gradient: undefined } : {}), ...own }
}

/** Returns what a format lets a text carry. An editor offers exactly this. */
export function capabilities(format: Format) {
  const mini = format === "MINIMESSAGE"
  const discord = format === "DISCORD_MARKDOWN"
  const decorations: readonly Decoration[] = mini
    ? DECORATIONS
    : discord
      ? ["bold", "italic", "underlined", "strikethrough"]
      : []
  return {
    colour: mini,
    gradient: mini,
    decorations,
    code: discord,
    hover: mini,
    click: mini,
    action: mini,
    link: discord,
    glyph: mini,
    breaks: format !== "PLAIN",
  }
}

export function formatOf(value: string | undefined): Format {
  return value === "DISCORD_MARKDOWN" || value === "PLAIN" ? value : "MINIMESSAGE"
}

export function lengthOf(run: Run): number {
  return run.kind === "text" ? run.text.length : 1
}

export function totalLength(runs: Run[]): number {
  return runs.reduce((sum, run) => sum + lengthOf(run), 0)
}

function splitAt(runs: Run[], offset: number): { runs: Run[]; index: number } {
  let position = 0
  for (let index = 0; index < runs.length; index += 1) {
    const run = runs[index]
    const length = lengthOf(run)
    if (offset === position) return { runs, index }
    if (offset < position + length && run.kind === "text") {
      const cut = offset - position
      const next = [...runs]
      next.splice(index, 1, { ...run, text: run.text.slice(0, cut) }, { ...run, text: run.text.slice(cut) })
      return { runs: next, index: index + 1 }
    }
    position += length
  }
  return { runs, index: runs.length }
}

export function applyStyle(runs: Run[], from: number, to: number, change: (style: Style) => Style): Run[] {
  if (from >= to) return runs
  const first = splitAt(runs, from)
  const second = splitAt(first.runs, to)
  const next = second.runs.map((run, index) =>
    index >= first.index && index < second.index ? { ...run, style: change(run.style) } : run,
  )
  return normalize(next)
}

export function remove(runs: Run[], from: number, to: number): Run[] {
  if (from >= to) return runs
  const first = splitAt(runs, from)
  const second = splitAt(first.runs, to)
  return normalize([...second.runs.slice(0, first.index), ...second.runs.slice(second.index)])
}

/** Returns the runs covered by `[from, to)`, splitting text runs on boundaries. */
export function sliceRuns(runs: Run[], from: number, to: number): Run[] {
  if (from >= to) return []
  const first = splitAt(runs, from)
  const second = splitAt(first.runs, to)
  return normalize(second.runs.slice(first.index, second.index))
}

/** Inserts runs at `offset`. An unstyled text run takes the style of the run it follows. */
export function insert(runs: Run[], offset: number, inserted: Run[], inherit = true): Run[] {
  const { runs: split, index } = splitAt(runs, offset)
  const before = split[index - 1] ?? split[index]
  const style = inherit && before ? before.style : {}
  const placed = inserted.map((run) => (Object.keys(run.style).length === 0 ? { ...run, style } : run))
  return normalize([...split.slice(0, index), ...placed, ...split.slice(index)])
}

export function commonStyle(runs: Run[], from: number, to: number): Style {
  const covered: Style[] = []
  let position = 0
  for (const run of runs) {
    const length = lengthOf(run)
    const overlaps =
      to > from ? position < to && position + length > from : position < from && position + length >= from
    if (overlaps) covered.push(run.style)
    position += length
  }
  if (covered.length === 0) return {}
  const [first, ...rest] = covered
  const result: Style = {}
  for (const key of STYLE_KEYS) {
    if (!(key in first)) continue
    setShared(result, key, first, rest)
  }
  return cleanStyle(result)
}

const STYLE_KEYS: (keyof Style)[] = [
  "tone",
  "colour",
  "gradient",
  "bold",
  "italic",
  "underlined",
  "strikethrough",
  "obfuscated",
  "code",
  "hover",
  "click",
  "action",
]

function setShared(result: Style, key: keyof Style, first: Style, rest: Style[]): void {
  const value = first[key]
  if (rest.every((style) => same(style[key], value))) Object.assign(result, { [key]: value })
}

/**
 * Returns the runs as a preview draws them: each plural and select as the case its value's example in `values` picks, with
 * `#` as the number, and each building block as its words in `words`, which a preview without them leaves out.
 */
export function branchesOf(
  runs: Run[],
  format: Format,
  tones: readonly string[],
  values: Record<string, unknown>,
  words?: Words,
): Run[] {
  const markup = format === "MINIMESSAGE"
  return normalize(
    runs.flatMap((run) => {
      const nodes = run.kind === "raw" ? readText(run.source, markup) : null
      const node = nodes?.length === 1 ? nodes[0] : undefined
      if (node !== undefined && typeof node !== "string" && "b" in node && words) {
        return [{ kind: "text", text: blockText(node, values, words), style: run.style, block: node.b }]
      }
      if (node === undefined || typeof node === "string" || !("c" in node)) return [run]
      const picked = chosen(node, values[node.c] ?? node.c)
      const inner = parse(writeText(node.plural ? numbered(picked, node.c) : picked, markup), format, tones)
      if (inner === null) return [run]
      return branchesOf(inner, format, tones, values, words).map((part) => ({
        ...part,
        style: within(run.style, part.style),
      }))
    }),
  )
}

export type Choice = { name: string; plural: boolean; cases: [string, Run[]][] }

/**
 * Returns the plural or select that a raw run is, or `null`. `outer` names the plural around the run.
 */
export function choiceOf(
  run: Run,
  format: Format,
  tones: readonly string[],
  outer: string | null = null,
): Choice | null {
  if (run.kind !== "raw") return null
  const markup = format === "MINIMESSAGE"
  const nodes = readText(run.source, markup, outer)
  const node = nodes?.length === 1 ? nodes[0] : undefined
  if (node === undefined || typeof node === "string" || !("c" in node)) return null
  const inner = node.plural ? node.c : outer
  const cases: [string, Run[]][] = []
  for (const [key, value] of Object.entries(node.cases)) {
    const runs = parse(writeText(value, markup, inner), format, tones, inner)
    if (runs === null) return null
    cases.push([key, runs])
  }
  return { name: node.c, plural: node.plural, cases }
}

export function choiceSource(choice: Choice, format: Format, outer: string | null = null): string {
  const inner = choice.plural ? choice.name : outer
  const cases = choice.cases.map(([key, runs]) => `${key} {${serialize(runs, format, inner)}}`)
  return `{${choice.name}, ${choice.plural ? "plural" : "select"}, ${cases.join(" ")}}`
}

function numbered(nodes: TextNode[], name: string): TextNode[] {
  return nodes.map((node) => {
    if (typeof node === "string" || "v" in node || "b" in node) return node
    if ("pound" in node) return { v: name, k: "number" }
    if ("c" in node) {
      if (node.plural) return node
      return {
        ...node,
        cases: Object.fromEntries(Object.entries(node.cases).map(([key, value]) => [key, numbered(value, name)])),
      }
    }
    return { ...node, args: node.args.map((arg) => numbered(arg, name)) }
  })
}

/** Its own colour replaces the outer one, as a nested tag's does. */
function within(around: Style, own: Style): Style {
  const coloured = own.tone !== undefined || own.colour !== undefined || own.gradient !== undefined
  const kept = coloured ? { ...around, tone: undefined, colour: undefined, gradient: undefined } : around
  return cleanStyle({ ...kept, ...own })
}

/**
 * Pasted or typed text as runs. A line break stays one where the format has breaks, and otherwise becomes a space.
 */
export function textRuns(text: string, breaks: boolean): Run[] {
  const lines = text.replace(/\r\n?/g, "\n").split("\n")
  const out: Run[] = []
  lines.forEach((line, index) => {
    if (index > 0) out.push(breaks ? { kind: "break", style: {} } : { kind: "text", text: " ", style: {} })
    if (line) out.push({ kind: "text", text: line, style: {} })
  })
  return out
}

/** Returns the plain characters of the runs with placeholders filled, for counting and search. */
export function plainText(runs: Run[], fill: (name: string, style?: string) => string = (name) => `{${name}}`): string {
  return runs
    .map((run) =>
      run.kind === "text"
        ? run.text
        : run.kind === "placeholder"
          ? fill(run.name, run.s)
          : run.kind === "break"
            ? "\n"
            : run.kind === "glyph"
              ? "□"
              : "",
    )
    .join("")
}

/** Returns the length of `runs` as drawn, each plural and choice counted as its longest case. */
export function longestLength(
  runs: Run[],
  format: Format,
  tones: readonly string[],
  fill: (name: string, style?: string) => string,
  outer: string | null = null,
): number {
  return runs.reduce((sum, run) => {
    if (run.kind === "raw" && run.source === "#" && outer !== null) return sum + fill(outer).length
    const choice = choiceOf(run, format, tones, outer)
    if (choice === null) return sum + plainText([run], fill).length
    const inner = choice.plural ? choice.name : outer
    return sum + Math.max(0, ...choice.cases.map(([, cased]) => longestLength(cased, format, tones, fill, inner)))
  }, 0)
}
