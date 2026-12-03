import type { BlockParameter, MessageArg, TranslationBlock } from "@/lib/api"
import { readText, writeText } from "@/lib/message-tree"
import type { Run } from "@/lib/rich-text"

/** A parsed building-block reference from a message source, such as `{@terms.access, n=days}`. */
export type BlockRef = {
  key: string
  bindings: Record<string, string>
}

/** Parses a single `{@...}` source string into its block key and bindings, or returns `null`. */
export function parseBlockRef(source: string): BlockRef | null {
  const nodes = readText(source, false)
  if (!nodes || nodes.length !== 1) return null
  const node = nodes[0]
  if (typeof node === "string" || !("b" in node)) return null
  return { key: node.b, bindings: { ...node.with } }
}

/** Serialises a building-block key and its non-empty bindings back into `{@...}` source syntax. */
export function formatBlockRef(key: string, bindings: Record<string, string>): string {
  const cleaned: Record<string, string> = {}
  for (const [param, value] of Object.entries(bindings)) {
    const trimmed = value.trim()
    if (trimmed !== "") cleaned[param] = trimmed
  }
  return writeText([Object.keys(cleaned).length === 0 ? { b: key } : { b: key, with: cleaned }], false)
}

/** Returns every placeholder name referenced in the current text, including block bindings and choices. */
export function usedPlaceholders(runs: readonly Run[] | null, text: string): Set<string> {
  const used = new Set<string>()
  if (runs !== null) {
    for (const run of runs) {
      if (run.kind === "placeholder") {
        used.add(run.name)
      } else if (run.kind === "raw") {
        const nodes = readText(run.source, false)
        if (nodes) collectNodePlaceholders(nodes, used)
      }
      if (run.style.hover) {
        for (const name of usedPlaceholders(run.style.hover, "")) used.add(name)
      }
    }
    return used
  }
  // Fallback when source mode holds an unreadable draft.
  for (const match of text.matchAll(/\{([a-zA-Z_][\w.-]*)(?:\s*[,}])/g)) {
    if (match[1]) used.add(match[1])
  }
  for (const match of text.matchAll(/=\s*([a-zA-Z_][\w.-]*)/g)) {
    if (match[1]) used.add(match[1])
  }
  return used
}

function collectNodePlaceholders(nodes: ReturnType<typeof readText>, used: Set<string>): void {
  if (!nodes) return
  for (const node of nodes) {
    if (typeof node === "string") continue
    if ("v" in node) {
      used.add(node.v)
    } else if ("b" in node) {
      for (const value of Object.values(node.with ?? {})) {
        if (!/^\d+(?:\.\d+)?$/.test(value)) used.add(value)
      }
    } else if ("c" in node) {
      used.add(node.c)
      for (const branch of Object.values(node.cases)) collectNodePlaceholders(branch, used)
    } else if ("tag" in node) {
      for (const arg of node.args) collectNodePlaceholders(arg, used)
    }
  }
}

/** Returns the non-action placeholders compatible with a building-block parameter. */
export function compatibleArgs(param: BlockParameter, args: readonly MessageArg[]): MessageArg[] {
  const values = args.filter((arg) => !arg.action)
  if (!param.kind || param.kind === "text") return values
  const exact = values.filter((arg) => arg.kind === param.kind)
  return exact.length > 0 ? exact : values
}

/** Returns initial bindings for a building block, pre-filling required parameters from matching args or examples. */
export function defaultBindingsFor(block: TranslationBlock, args: readonly MessageArg[]): Record<string, string> {
  const bindings: Record<string, string> = {}
  const local = args.filter((arg) => !arg.action && !arg.global)
  for (const param of block.parameters) {
    if (param.name === "capital" || param.name === "case") continue
    const sameName = local.find((arg) => arg.name === param.name)
    if (sameName) {
      bindings[param.name] = sameName.name
      continue
    }
    const sameKind = local.find((arg) => arg.kind === param.kind)
    if (sameKind) {
      bindings[param.name] = sameKind.name
      continue
    }
    if (param.choices && param.choices.length > 0) {
      bindings[param.name] = param.choices[0]
    } else if (param.kind === "number" && /^\d+(?:\.\d+)?$/.test(param.example)) {
      bindings[param.name] = param.example
    }
  }
  return bindings
}

/** Whether a building block has parameters that can be configured when inserted. */
export function hasConfigurableParameters(block: TranslationBlock): boolean {
  return block.parameters.length > 0 || block.bundle === "terms" || block.bundle === "values"
}

/** Returns the live example text of `block` in `language` (falling back to English), applying `capital=first`. */
export function resolveBlockPreview(
  block: TranslationBlock | undefined,
  bindings: Record<string, string>,
  language: string,
): string {
  if (!block) return ""
  const base = block.examples[language] ?? block.examples.en ?? block.texts[language] ?? block.texts.en ?? block.name
  if (bindings.capital === "first" && base.length > 0) {
    return base[0].toLocaleUpperCase(language) + base.slice(1)
  }
  return base
}

/** An active inline completion trigger detected immediately before the caret. */
export type InlineTrigger = {
  trigger: "{" | "@"
  /** Characters typed after the trigger symbol (for `{@foo`, `query` is `@foo`). */
  query: string
  /** Character offset in the text before the caret where the trigger symbol sits. */
  start: number
}

/**
 * Detects an open `{` or `@` inline completion trigger immediately before the caret.
 * Escaped `\{` and mid-word `@` (such as an email address) return `null`.
 */
export function findInlineTrigger(textBeforeCaret: string): InlineTrigger | null {
  const brace = /(?<!\\)\{(@?[a-zA-Z0-9_.-]*)$/.exec(textBeforeCaret)
  if (brace) {
    return { trigger: "{", query: brace[1] ?? "", start: brace.index }
  }
  const at = /(?:^|[\s([{"'])@([a-zA-Z0-9_.-]*)$/.exec(textBeforeCaret)
  if (at) {
    const start = textBeforeCaret.length - (at[1]?.length ?? 0) - 1
    return { trigger: "@", query: at[1] ?? "", start }
  }
  return null
}

/** Returns whether a block matches a user search query against its key, name or rendered EN/DE examples. */
export function matchesBlock(block: TranslationBlock, rawQuery: string): boolean {
  const query = rawQuery.trim().toLowerCase().replace(/^@/, "")
  if (query === "") return true
  if (block.key.toLowerCase().includes(query)) return true
  if (block.name.toLowerCase().includes(query)) return true
  return Object.values(block.examples).some((example) => example.toLowerCase().includes(query))
}

/** Returns whether a placeholder matches a user search query against its name, kind or live example. */
export function matchesArg(arg: MessageArg, example: string, rawQuery: string): boolean {
  const query = rawQuery.trim().toLowerCase()
  if (query === "") return true
  if (arg.name.toLowerCase().includes(query)) return true
  if (arg.kind?.toLowerCase().includes(query)) return true
  return example.toLowerCase().includes(query)
}
