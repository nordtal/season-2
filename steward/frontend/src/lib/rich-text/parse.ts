import { argumentText, readText, writeText } from "@/lib/message-tree"
import type { TextNode } from "@/lib/texts"

import { HEX, isColour, NAMED_COLOURS } from "./colour"
import { normalize, type Click, type ClickAction, type Decoration, type Format, type Run, type Style } from "./types"

/**
 * Returns the runs of `source`, or `null` while the parser cannot read it. Only a Minecraft text reads tags. `plural` names the number that a `#` stands for, and each `#` is a run of its own.
 */
export function parse(
  source: string,
  format: Format,
  tones: readonly string[],
  plural: string | null = null,
): Run[] | null {
  const markup = format === "MINIMESSAGE"
  const nodes = readText(source, markup, plural)
  if (nodes === null) return null
  if (format === "MINIMESSAGE") return normalize(fromTags(nodes, new Set(tones), plural))
  const queue: Run[] = []
  let flat = ""
  for (const node of nodes) {
    if (typeof node === "string") flat += node.replaceAll(HOLE, "")
    else {
      queue.push(leafOf(node, false, {}, plural))
      flat += HOLE
    }
  }
  return normalize(format === "PLAIN" ? fromPlain(flat, queue) : fromMarkdown(flat, queue, {}))
}

/** Returns the runs of a finished Discord text, which holds no values: only markdown, read as Discord reads it. */
export function markdownRuns(text: string): Run[] {
  return normalize(fromMarkdown(text, [], {}))
}

/**
 * Marks where a value or a choice stands in the text that a plain or markdown reading scans. Never typed.
 */
const HOLE = "\uFFFF"

function leafOf(node: Exclude<TextNode, string>, markup: boolean, style: Style, plural: string | null): Run {
  if ("v" in node) return { kind: "placeholder", name: node.v, k: node.k, s: node.s, style }
  return { kind: "raw", source: writeText([node], markup, plural), style }
}

type Frame = { name: string; style: Style }

function fromTags(nodes: TextNode[], tones: Set<string>, plural: string | null): Run[] {
  const out: Run[] = []
  const stack: Frame[] = []
  const style = (): Style => stack.at(-1)?.style ?? {}
  for (const node of nodes) {
    if (typeof node === "string") {
      out.push({ kind: "text", text: node, style: style() })
      continue
    }
    if (!("tag" in node)) {
      out.push(leafOf(node, true, style(), plural))
      continue
    }
    const raw: Run = { kind: "raw", source: writeText([node], true), style: style() }
    if (node.shape === "CLOSE") {
      const at = stack.findLastIndex((frame) => closes(frame.name, node.tag))
      if (at >= 0) stack.length = at
      else out.push(raw)
      continue
    }
    if (node.tag === "reset") {
      stack.length = 0
      continue
    }
    if (node.tag === "newline" || node.tag === "br") {
      out.push({ kind: "break", style: style() })
      continue
    }
    const glyph = node.tag === "glyph" && node.args.length === 1 ? literalOf(node.args[0]) : null
    if (glyph) {
      out.push({ kind: "glyph", name: glyph, style: style() })
      continue
    }
    const frame = node.shape === "OPEN" ? opening(node.tag, node.args, tones) : null
    if (frame) stack.push({ name: frame.name, style: frame.apply(style()) })
    else out.push(raw)
  }
  return out
}

function literalOf(parts: TextNode[]): string | null {
  return parts.length === 1 && typeof parts[0] === "string" ? parts[0] : parts.length === 0 ? "" : null
}

const DECORATION_NAMES: Record<string, Decoration> = {
  bold: "bold",
  b: "bold",
  italic: "italic",
  i: "italic",
  em: "italic",
  underlined: "underlined",
  u: "underlined",
  strikethrough: "strikethrough",
  st: "strikethrough",
  obfuscated: "obfuscated",
  obf: "obfuscated",
}

const CLICK_ACTIONS: Record<string, ClickAction> = {
  open_url: "open_url",
  run_command: "run_command",
  suggest_command: "suggest_command",
  copy_to_clipboard: "copy_to_clipboard",
}

/**
 * Returns what an opening tag does to the style, and the name its closing tag will use, or `null` for a tag no editor offers.
 */
function opening(
  tag: string,
  args: TextNode[][],
  tones: Set<string>,
): { name: string; apply: (style: Style) => Style } | null {
  const words = args.map(literalOf)
  if (tones.has(tag) && args.length === 0) {
    return { name: tag, apply: (style) => ({ ...style, tone: tag, colour: undefined, gradient: undefined }) }
  }
  if (HEX.test(tag))
    return { name: tag, apply: (style) => ({ ...style, colour: tag, gradient: undefined, tone: undefined }) }
  if (tag in NAMED_COLOURS)
    return { name: tag, apply: (style) => ({ ...style, colour: tag, gradient: undefined, tone: undefined }) }
  if ((tag === "color" || tag === "colour" || tag === "c") && words.length === 1 && words[0] && isColour(words[0])) {
    const colour = HEX.test(words[0]) ? words[0] : words[0].toLowerCase()
    return { name: "color", apply: (style) => ({ ...style, colour, gradient: undefined, tone: undefined }) }
  }
  if (tag === "gradient") {
    const colours = words.filter((word): word is string => word !== null && isColour(word))
    if (colours.length < 2 || colours.length !== words.length) return null
    const gradient = colours.map((value) => (HEX.test(value) ? value : value.toLowerCase()))
    return { name: "gradient", apply: (style) => ({ ...style, gradient, colour: undefined, tone: undefined }) }
  }
  if (tag === "hover" && args.length === 2 && words[0] === "show_text") {
    const inner = readText(unquoted(argumentText(args[1])), true)
    if (inner === null) return null
    const hover = normalize(fromTags(inner, tones, null))
    return { name: "hover", apply: (style) => ({ ...style, hover }) }
  }
  if (tag === "click" && args.length === 2 && words[0] !== null && words[0] in CLICK_ACTIONS) {
    const click: Click = { action: CLICK_ACTIONS[words[0]], value: unquoted(argumentText(args[1])) }
    return { name: "click", apply: (style) => ({ ...style, click }) }
  }
  if (tag === "action" && args.length === 1 && words[0]) {
    const action = words[0]
    return { name: "action", apply: (style) => ({ ...style, action }) }
  }
  const negated = tag.startsWith("!")
  const decoration = DECORATION_NAMES[negated ? tag.slice(1) : tag]
  if (decoration && args.length <= 1) {
    const on = !negated && words[0] !== "false"
    return { name: negated ? tag.slice(1) : tag, apply: (style) => ({ ...style, [decoration]: on }) }
  }
  return null
}

function unquoted(text: string): string {
  return text.replaceAll(/\\(['"])/g, "$1")
}

function closes(frame: string, closing: string): boolean {
  const lower = closing.replace(/^!/, "")
  if (frame === lower) return true
  if (lower === "color" || lower === "colour" || lower === "c")
    return frame === "color" || frame.startsWith("#") || frame in NAMED_COLOURS
  const decoration = DECORATION_NAMES[lower]
  return decoration !== undefined && DECORATION_NAMES[frame] === decoration
}

function fromPlain(flat: string, queue: Run[]): Run[] {
  const out: Run[] = []
  let pending = ""
  const flush = () => {
    if (pending) out.push({ kind: "text", text: pending, style: {} })
    pending = ""
  }
  for (const char of flat) {
    if (char === "\n" || char === HOLE) {
      flush()
      out.push(char === "\n" ? { kind: "break", style: {} } : queue.shift()!)
    } else pending += char
  }
  flush()
  return out
}

const MARKS: [string, keyof Style][] = [
  ["**", "bold"],
  ["__", "underlined"],
  ["~~", "strikethrough"],
  ["*", "italic"],
  ["_", "italic"],
]

function fromMarkdown(source: string, queue: Run[], outer: Style): Run[] {
  const out: Run[] = []
  let style: Style = outer
  let pending = ""
  const flush = () => {
    if (pending) out.push({ kind: "text", text: pending, style })
    pending = ""
  }
  for (let index = 0; index < source.length;) {
    const char = source[index]
    if (char === "\\" && /[\\*_~`[\]]/.test(source[index + 1] ?? "")) {
      pending += source[index + 1]
      index += 2
      continue
    }
    if (char === "\n" || char === HOLE) {
      flush()
      out.push(char === "\n" ? { kind: "break", style } : { ...queue.shift()!, style })
      index += 1
      continue
    }
    if (char === "`") {
      const end = source.indexOf("`", index + 1)
      if (end > index + 1) {
        flush()
        for (const run of fromPlain(source.slice(index + 1, end), queue))
          out.push({ ...run, style: { ...style, code: true } })
        index = end + 1
        continue
      }
    }
    if (char === "[") {
      const link = /^\[([^\]\n]+)\]\(([^)\s]+)\)/.exec(source.slice(index))
      if (link) {
        flush()
        const click: Click = { action: "open_url", value: link[2] }
        out.push(...fromMarkdown(link[1], queue, { ...style, click }))
        index += link[0].length
        continue
      }
    }
    const mark = MARKS.find(([marker]) => source.startsWith(marker, index))
    if (mark) {
      const [marker, key] = mark
      const on = Boolean(style[key])
      if (on || source.indexOf(marker, index + marker.length) > index + marker.length) {
        flush()
        style = { ...style, [key]: on ? undefined : true }
        index += marker.length
        continue
      }
    }
    pending += char
    index += 1
  }
  flush()
  return out
}
