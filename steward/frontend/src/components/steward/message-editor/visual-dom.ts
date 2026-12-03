import type { CSSProperties } from "react"

import {
  colourOf,
  lengthOf,
  normalize,
  plainText,
  shadowOf,
  totalLength,
  type Format,
  type Run,
  type Style,
} from "@/lib/rich-text"
import { MINECRAFT_FONT, type Tones } from "@/components/steward/message-editor/preview"

export type Range = { from: number; to: number }

export function surfaceStyle(format: Format): CSSProperties {
  if (format === "MINIMESSAGE") {
    return {
      ...MINECRAFT_FONT,
      background: "linear-gradient(rgba(0,0,0,0.5), rgba(0,0,0,0.5)), #3a4a5e",
      color: "#FFFFFF",
      caretColor: "#FFFFFF",
    }
  }
  if (format === "DISCORD_MARKDOWN") return { background: "#313338", color: "#dbdee1" }
  return {}
}

/** None of the three is visible in the game until used. */
export function marksOf(style: Style, format: Format): CSSProperties {
  if (format === "DISCORD_MARKDOWN") return style.click ? { color: "#00a8fc" } : {}
  const marks: CSSProperties = {}
  if (style.hover) Object.assign(marks, { borderBottom: "2px dotted var(--mark)", background: "var(--mark-wash)" })
  if (style.click || style.action)
    Object.assign(marks, { outline: "1px dashed var(--primary)", outlineOffset: 1, cursor: "pointer" })
  return marks
}

export function textStyle(style: Style, format: Format, tones: Tones): CSSProperties {
  const lines = [style.underlined && "underline", style.strikethrough && "line-through"].filter(Boolean).join(" ")
  const css: CSSProperties = {
    fontWeight: style.bold ? 700 : undefined,
    fontStyle: style.italic ? "italic" : undefined,
    textDecorationLine: lines || undefined,
    fontSynthesis: "weight style",
  }
  if (format === "MINIMESSAGE") {
    const colour = colourOf(style, tones, "#FFFFFF")
    Object.assign(css, {
      color: colour,
      textShadow: `2px 2px 0 ${shadowOf(colour)}`,
      textDecorationThickness: lines ? 2 : undefined,
    })
    if (style.obfuscated)
      Object.assign(css, {
        backgroundImage: "repeating-linear-gradient(90deg, transparent 0 3px, rgba(255,255,255,0.15) 3px 4px)",
      })
  }
  if (format === "DISCORD_MARKDOWN" && style.code) {
    Object.assign(css, {
      fontFamily: "var(--font-mono, monospace)",
      fontSize: "0.85em",
      background: "#2b2d31",
      borderRadius: 4,
      padding: "0 4px",
    })
  }
  return css
}

function runLength(run: Run): number {
  return run.kind === "text" ? run.text.length : run.kind === "placeholder" ? 1 : 0
}

export function gradientSpan(runs: Run[], index: number): { start: number; total: number } {
  const key = JSON.stringify(runs[index].style.gradient)
  let first = index
  while (first > 0 && JSON.stringify(runs[first - 1].style.gradient) === key) first -= 1
  let end = index
  while (end < runs.length && JSON.stringify(runs[end].style.gradient) === key) end += 1
  const start = runs.slice(first, index).reduce((sum, run) => sum + runLength(run), 0)
  const total = runs.slice(first, end).reduce((sum, run) => sum + runLength(run), 0)
  return { start, total }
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

export function modelOffset(root: HTMLElement, runs: Run[], node: Node, offset: number): number {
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
  if (runs[index]?.kind !== "text")
    return position + (offset === 0 && (node === top || node === top.firstChild) ? 0 : 1)
  return position + textOffsetWithin(top, node, offset)
}

export function currentRange(root: HTMLElement, runs: Run[]): Range | null {
  const selection = document.getSelection()
  if (!selection || selection.rangeCount === 0) return null
  const range = selection.getRangeAt(0)
  if (!root.contains(range.startContainer) || !root.contains(range.endContainer)) return null
  return {
    from: modelOffset(root, runs, range.startContainer, range.startOffset),
    to: modelOffset(root, runs, range.endContainer, range.endOffset),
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
