import { writeText } from "@/lib/message-tree"

import { DECORATIONS, same, type Click, type Decoration, type Format, type Run, type Style } from "./types"

/**
 * Returns the runs as the text that the parser reads back, as a case of the plural `plural` names.
 */
export function serialize(runs: Run[], format: Format, plural: string | null = null): string {
  if (format === "PLAIN") return runs.map((run) => leaf(run, format, plural)).join("")
  if (format === "DISCORD_MARKDOWN") return group(runs, MARKDOWN_LEVELS, 0, format, plural)
  return group(runs, MINI_LEVELS, 0, format, plural)
}

type Level = {
  of: (style: Style) => unknown
  open(value: unknown): string
  close(value: unknown): string
}

const decorationLevel = (name: Decoration): Level => ({
  of: (style) => style[name],
  open: (value: boolean) => (value ? `<${name}>` : `<${name}:false>`),
  close: () => `</${name}>`,
})

function quoted(value: string): string {
  return `'${value.replaceAll("'", "\\'")}'`
}

const MINI_LEVELS: Level[] = [
  {
    of: (style) => style.click,
    open: (click: Click) => `<click:${click.action}:${quoted(click.value)}>`,
    close: () => "</click>",
  },
  {
    of: (style) => style.hover,
    open: (hover: Run[]) => `<hover:show_text:${quoted(group(hover, MINI_LEVELS, 0, "MINIMESSAGE"))}>`,
    close: () => "</hover>",
  },
  {
    of: (style) => style.action,
    open: (action: string) => `<action:${action}>`,
    close: () => "</action>",
  },
  {
    of: (style) => style.tone,
    open: (tone: string) => `<${tone}>`,
    close: (tone: string) => `</${tone}>`,
  },
  {
    of: (style) => style.gradient,
    open: (colours: string[]) => `<gradient:${colours.join(":")}>`,
    close: () => "</gradient>",
  },
  {
    of: (style) => (style.gradient ? undefined : style.colour),
    open: (colour: string) => `<${colour}>`,
    close: (colour: string) => `</${colour}>`,
  },
  ...DECORATIONS.map(decorationLevel),
]

const markdownLevel = (name: keyof Style, marker: string): Level => ({
  of: (style) => (style[name] ? true : undefined),
  open: () => marker,
  close: () => marker,
})

const MARKDOWN_LEVELS: Level[] = [
  {
    of: (style) => (style.click?.action === "open_url" ? style.click : undefined),
    open: () => "[",
    close: (click: Click) => `](${click.value})`,
  },
  markdownLevel("code", "`"),
  markdownLevel("bold", "**"),
  markdownLevel("italic", "*"),
  markdownLevel("underlined", "__"),
  markdownLevel("strikethrough", "~~"),
]

function group(runs: Run[], levels: Level[], depth: number, format: Format, plural: string | null = null): string {
  if (depth >= levels.length) return runs.map((run) => leaf(run, format, plural)).join("")
  const level = levels[depth]
  let out = ""
  let start = 0
  while (start < runs.length) {
    const value = level.of(runs[start].style)
    let end = start + 1
    while (end < runs.length && same(level.of(runs[end].style), value)) end += 1
    const inner = group(runs.slice(start, end), levels, depth + 1, format, plural)
    out += value === undefined ? inner : level.open(value) + inner + level.close(value)
    start = end
  }
  return out
}

function leaf(run: Run, format: Format, plural: string | null): string {
  switch (run.kind) {
    case "text":
      return format === "DISCORD_MARKDOWN"
        ? markdownText(run.text, plural !== null)
        : writeText([run.text], format === "MINIMESSAGE", plural)
    case "placeholder":
      return writeText([{ v: run.name, k: run.k, s: run.s }], false)
    case "glyph":
      return `<glyph:${run.name}>`
    case "break":
      return format === "MINIMESSAGE" ? "<newline>" : "\n"
    case "raw":
      return run.source
    default: {
      const exhaustive: never = run
      throw new Error(`unreachable run kind: ${JSON.stringify(exhaustive)}`)
    }
  }
}

/**
 * Literal text in Discord markdown, escaped for markdown first, then the message syntax. A backslash the message parser keeps stays single, so a source's `\*` is written back as it was.
 */
function markdownText(text: string, inPlural: boolean): string {
  const marked = text.replaceAll(/([\\*_~`[\]])/g, "\\$1")
  const escaped = marked.replaceAll(/\\(?=[{}\\]|$)|[{}]/g, (c) => `\\${c}`)
  return inPlural ? escaped.replaceAll("#", "\\#") : escaped
}
