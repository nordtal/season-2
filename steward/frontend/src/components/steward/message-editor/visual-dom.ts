import type { CSSProperties } from "react"

import {
  capabilities,
  cleanStyle,
  lengthOf,
  normalize,
  parse,
  plainText,
  serialize,
  sliceRuns,
  textRuns,
  totalLength,
  type Format,
  type Run,
  type Style,
} from "@/lib/rich-text"

export type Range = { from: number; to: number }

/** Custom clipboard MIME type carrying structured message runs across rich fields. */
export const RUNS_MIME = "application/x-nordtal-message-runs"

/** None of the three is visible in the game until used. */
export function marksOf(style: Style, format: Format): CSSProperties {
  if (format === "DISCORD_MARKDOWN") return style.click ? { color: "var(--primary-text)" } : {}
  const marks: CSSProperties = {}
  if (style.hover) Object.assign(marks, { borderBottom: "2px dotted var(--mark)", background: "var(--mark-wash)" })
  if (style.click || style.action)
    Object.assign(marks, { outline: "1px dashed var(--primary)", outlineOffset: 1, cursor: "pointer" })
  return marks
}

export function textStyle(style: Style, format: Format): CSSProperties {
  const lines = [style.underlined && "underline", style.strikethrough && "line-through"].filter(Boolean).join(" ")
  const css: CSSProperties = {
    fontWeight: style.bold ? 700 : undefined,
    fontStyle: style.italic ? "italic" : undefined,
    textDecorationLine: lines || undefined,
    fontSynthesis: "weight style",
  }
  if (format === "MINIMESSAGE") {
    if (lines) Object.assign(css, { textDecorationThickness: 2 })
    if (style.obfuscated)
      Object.assign(css, {
        backgroundImage: "repeating-linear-gradient(90deg, transparent 0 3px, var(--border) 3px 4px)",
      })
  }
  if (format === "DISCORD_MARKDOWN" && style.code) {
    Object.assign(css, {
      fontFamily: "var(--font-mono, monospace)",
      fontSize: "0.85em",
      background: "var(--muted)",
      borderRadius: 4,
      padding: "0 4px",
    })
  }
  return css
}

/** Filters styles and unsupported run kinds so pasted runs fit `format`, `multiline` and `nested`. */
export function adaptRuns(runs: Run[], format: Format, multiline: boolean, nested = false): Run[] {
  const can = capabilities(format)
  const stripStyle = (style: Style): Style => {
    const next: Style = {}
    if (can.colour) {
      if (style.tone !== undefined) next.tone = style.tone
      if (style.colour !== undefined) next.colour = style.colour
    }
    if (can.gradient && style.gradient !== undefined) next.gradient = style.gradient
    for (const decoration of can.decorations) {
      if (style[decoration] !== undefined) next[decoration] = style[decoration]
    }
    if (can.code && style.code !== undefined) next.code = style.code
    if (!nested && can.hover && style.hover !== undefined)
      next.hover = adaptRuns(style.hover, "MINIMESSAGE", true, true)
    if (!nested && style.click !== undefined && (can.click || (can.link && style.click.action === "open_url"))) {
      next.click = style.click
    }
    if (!nested && can.action && style.action !== undefined) next.action = style.action
    return cleanStyle(next)
  }
  const out: Run[] = []
  for (const run of runs) {
    const style = stripStyle(run.style)
    if (run.kind === "text") {
      const text = multiline ? run.text : run.text.replace(/\s*\r?\n\s*/g, " ")
      out.push({ ...run, text, style })
    } else if (run.kind === "break") {
      out.push(multiline ? { kind: "break", style } : { kind: "text", text: " ", style })
    } else if (run.kind === "glyph") {
      if (can.glyph) out.push({ ...run, style })
    } else {
      out.push({ ...run, style })
    }
  }
  return normalize(out)
}

/** Serializes the selected slice for the clipboard as both source text and structured runs. */
export function serializeClipboard(
  runs: Run[],
  range: Range,
  format: Format,
  pound: string | null = null,
): { text: string; payload: string } | null {
  const sliced = sliceRuns(runs, range.from, range.to)
  if (sliced.length === 0) return null
  return {
    text: serialize(sliced, format, pound),
    payload: JSON.stringify({ format, runs: sliced }),
  }
}

const CLICK_ACTIONS = new Set(["open_url", "run_command", "suggest_command", "copy_to_clipboard"])

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value)
}

function isValidStyle(value: unknown, depth = 0): value is Style {
  if (!isRecord(value) || depth > 2) return false
  if (value.tone !== undefined && typeof value.tone !== "string") return false
  if (value.colour !== undefined && typeof value.colour !== "string") return false
  if (
    value.gradient !== undefined &&
    (!Array.isArray(value.gradient) || !value.gradient.every((c) => typeof c === "string"))
  ) {
    return false
  }
  for (const flag of ["bold", "italic", "underlined", "strikethrough", "obfuscated", "code"]) {
    if (value[flag] !== undefined && typeof value[flag] !== "boolean") return false
  }
  if (
    value.hover !== undefined &&
    (!Array.isArray(value.hover) || !value.hover.every((child) => isRun(child, depth + 1)))
  ) {
    return false
  }
  if (value.click !== undefined) {
    if (!isRecord(value.click)) return false
    if (
      typeof value.click.action !== "string" ||
      !CLICK_ACTIONS.has(value.click.action) ||
      typeof value.click.value !== "string"
    ) {
      return false
    }
  }
  if (value.action !== undefined && typeof value.action !== "string") return false
  return true
}

function isRun(value: unknown, depth = 0): value is Run {
  if (!isRecord(value) || !("kind" in value) || !("style" in value)) return false
  if (!isValidStyle(value.style, depth)) return false
  switch (value.kind) {
    case "text":
      return typeof value.text === "string"
    case "placeholder":
      return (
        typeof value.name === "string" &&
        (value.k === undefined || typeof value.k === "string") &&
        (value.s === undefined || typeof value.s === "string")
      )
    case "glyph":
      return typeof value.name === "string"
    case "break":
      return true
    case "raw":
      return typeof value.source === "string"
    default:
      return false
  }
}

/** Reads pasted or dropped clipboard data into runs adapted to `format`, parsing source syntax when valid. */
export function runsFromClipboard(
  data: Pick<DataTransfer, "getData"> | null | undefined,
  format: Format,
  tones: readonly string[],
  multiline: boolean,
  pound: string | null = null,
  fallbackText?: string,
  nested = false,
): Run[] {
  const structured = data?.getData(RUNS_MIME)
  if (structured) {
    try {
      const parsed: unknown = JSON.parse(structured)
      if (
        typeof parsed === "object" &&
        parsed !== null &&
        "runs" in parsed &&
        Array.isArray(parsed.runs) &&
        parsed.runs.every((run) => isRun(run))
      ) {
        return adaptRuns(parsed.runs, format, multiline, nested)
      }
    } catch {
      // Other origins may place non-JSON payloads under the custom MIME type.
    }
  }
  const raw = data?.getData("text/plain") || fallbackText || ""
  if (!raw) return []
  const normalized = raw.replace(/\r\n?/g, "\n")
  const text = multiline ? normalized : normalized.replace(/\s*\n\s*/g, " ")
  const parsed = parse(text, format, tones, pound)
  if (parsed !== null) return adaptRuns(parsed, format, multiline, nested)
  return textRuns(text, multiline)
}

/** Flattens runs up to `offset` into text, replacing non-text runs with a newline sentinel so triggers never cross chips. */
export function textBeforeCaret(runs: readonly Run[], offset: number): string {
  let out = ""
  let remaining = offset
  for (const run of runs) {
    if (remaining <= 0) break
    if (run.kind === "text") {
      out += run.text.slice(0, remaining)
      remaining -= run.text.length
    } else {
      out += "\n"
      remaining -= 1
    }
  }
  return out
}

export function backward(runs: Run[], offset: number, type: string): number {
  if (offset === 0) return 0
  if (type === "deleteContentBackward") return offset - 1
  const text = plainText(runs, () => "\u0001")
  if (type === "deleteWordBackward") {
    let at = offset
    while (at > 0 && /\s/.test(text[at - 1])) at -= 1
    while (at > 0 && !/\s/.test(text[at - 1])) at -= 1
    return at
  }
  const line = text.lastIndexOf("\n", offset - 1)
  return line + 1
}

export function forward(runs: Run[], offset: number, type: string): number {
  const length = totalLength(runs)
  if (offset >= length) return length
  if (type === "deleteContentForward") return offset + 1
  const text = plainText(runs, () => "\u0001")
  let at = offset
  while (at < length && /\s/.test(text[at])) at += 1
  while (at < length && !/\s/.test(text[at])) at += 1
  return at
}

function runIndex(node: Node): number | null {
  if (!(node instanceof HTMLElement)) return null
  const value = node.dataset.run
  return value === undefined ? null : Number(value)
}

function lengthOfNode(node: Node, runs: Run[]): number {
  const index = runIndex(node)
  if (index !== null) {
    const run = runs[index]
    return run?.kind === "text" ? (node.textContent ?? "").length : 1
  }
  return node.nodeType === Node.TEXT_NODE ? (node.textContent ?? "").length : 0
}

function textOffsetWithin(element: Node, node: Node, offset: number): number {
  let sum = 0
  const walker = document.createTreeWalker(element, NodeFilter.SHOW_TEXT)
  const stop: Node | null = node.nodeType === Node.TEXT_NODE ? node : (node.childNodes[offset] ?? null)
  for (let current = walker.nextNode(); current; current = walker.nextNode()) {
    if (current === stop) return sum + (node.nodeType === Node.TEXT_NODE ? offset : 0)
    if (stop && stop.contains(current)) return sum
    sum += (current.textContent ?? "").length
  }
  return sum
}

function nonTextEdgeOffset(top: Node, node: Node, offset: number, edge: "caret" | "start" | "end"): number {
  if (node === top) return offset === 0 ? 0 : 1
  const within = textOffsetWithin(top, node, offset)
  if (edge === "start") {
    const total = (top.textContent ?? "").length
    return total > 0 && within >= total ? 1 : 0
  }
  return within === 0 && offset === 0 ? 0 : 1
}

export function modelOffset(
  root: HTMLElement,
  runs: Run[],
  node: Node,
  offset: number,
  edge: "caret" | "start" | "end" = "caret",
): number {
  const children = Array.from(root.childNodes)
  if (node === root) return children.slice(0, offset).reduce((sum, child) => sum + lengthOfNode(child, runs), 0)
  let top: Node | null = node
  while (top && top.parentNode !== root) top = top.parentNode
  if (!top) return 0
  let position = 0
  for (const child of children) {
    if (child === top) break
    position += lengthOfNode(child, runs)
  }
  const index = runIndex(top)
  if (index === null) return position + (top.nodeType === Node.TEXT_NODE ? offset : 0)
  if (runs[index]?.kind !== "text") return position + nonTextEdgeOffset(top, node, offset, edge)
  return position + textOffsetWithin(top, node, offset)
}

export function currentRange(root: HTMLElement, runs: Run[]): Range | null {
  const selection = document.getSelection()
  if (!selection || selection.rangeCount === 0) return null
  const range = selection.getRangeAt(0)
  if (!root.contains(range.startContainer) || !root.contains(range.endContainer)) return null
  if (range.collapsed) {
    const at = modelOffset(root, runs, range.startContainer, range.startOffset, "caret")
    return { from: at, to: at }
  }
  return {
    from: modelOffset(root, runs, range.startContainer, range.startOffset, "start"),
    to: modelOffset(root, runs, range.endContainer, range.endOffset, "end"),
  }
}

function domPoint(root: HTMLElement, runs: Run[], target: number): { node: Node; offset: number } {
  let position = 0
  const children = Array.from(root.childNodes)
  for (let index = 0; index < runs.length; index += 1) {
    const run = runs[index]
    const length = lengthOf(run)
    const element = children.find((child) => runIndex(child) === index)
    if (!element) continue
    if (run.kind === "text" && target >= position && target <= position + length) {
      let remaining = target - position
      const walker = document.createTreeWalker(element, NodeFilter.SHOW_TEXT)
      let lastText: Node | null = null
      for (let current = walker.nextNode(); current; current = walker.nextNode()) {
        const size = (current.textContent ?? "").length
        if (remaining <= size) return { node: current, offset: remaining }
        remaining -= size
        lastText = current
      }
      if (lastText) return { node: lastText, offset: (lastText.textContent ?? "").length }
    }
    if (run.kind !== "text" && target === position) return { node: root, offset: children.indexOf(element) }
    position += length
    if (run.kind !== "text" && target === position && runs[index + 1]?.kind !== "text") {
      return { node: root, offset: children.indexOf(element) + 1 }
    }
  }
  return { node: root, offset: children.length }
}

export function placeCaret(root: HTMLElement, runs: Run[], range: Range) {
  const selection = document.getSelection()
  if (!selection) return
  const start = domPoint(root, runs, range.from)
  const end = range.to === range.from ? start : domPoint(root, runs, range.to)
  selection.setBaseAndExtent(start.node, start.offset, end.node, end.offset)
}

export function readDom(root: HTMLElement, runs: Run[]): { runs: Run[]; caret: Range } {
  const selection = document.getSelection()
  const caretAt =
    selection && selection.rangeCount > 0 && root.contains(selection.focusNode)
      ? modelOffset(root, runs, selection.focusNode!, selection.focusOffset)
      : totalLength(runs)
  const out: Run[] = []
  for (const child of Array.from(root.childNodes)) {
    const index = runIndex(child)
    if (index !== null && runs[index]) {
      const run = runs[index]
      out.push(run.kind === "text" ? { ...run, text: child.textContent ?? "" } : run)
    } else if (child.nodeType === Node.TEXT_NODE && child.textContent) {
      const before = out[out.length - 1]
      out.push({ kind: "text", text: child.textContent, style: before?.style ?? {} })
    }
  }
  return { runs: normalize(out), caret: { from: caretAt, to: caretAt } }
}
