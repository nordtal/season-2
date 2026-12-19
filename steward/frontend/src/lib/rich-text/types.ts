export type Format = "MINIMESSAGE" | "DISCORD_MARKDOWN" | "PLAIN"

export type ClickAction = "open_url" | "run_command" | "suggest_command" | "copy_to_clipboard"

/** `value` is the argument as written, so it may hold values like `{player.name}`. */
export type Click = { action: ClickAction; value: string }

export type Style = {
  /** One of the palette's tones, as its tag (`good`). */
  tone?: string
  colour?: string
  gradient?: string[]
  /** `false` is an explicit "off" (`<!italic>`). `undefined` inherits. */
  bold?: boolean
  italic?: boolean
  underlined?: boolean
  strikethrough?: boolean
  obfuscated?: boolean
  code?: boolean
  hover?: Run[]
  click?: Click
  action?: string
}

/**
 * One piece of the text. A plural, a select or a tag that no editor offers (`<rainbow>`, `<lang:…>`) is kept as its source and moves as one character.
 */
export type Run =
  /** `block` names the building block whose words a preview drew in its place. */
  | { kind: "text"; text: string; style: Style; block?: string }
  | { kind: "placeholder"; name: string; k?: string; s?: string; style: Style }
  | { kind: "glyph"; name: string; style: Style }
  | { kind: "break"; style: Style }
  | { kind: "raw"; source: string; style: Style }

export const DECORATIONS = ["bold", "italic", "underlined", "strikethrough", "obfuscated"] as const
export type Decoration = (typeof DECORATIONS)[number]

export function same(a: unknown, b: unknown): boolean {
  if (a === b) return true
  if (a === undefined || b === undefined || a === null || b === null) return false
  if (typeof a !== "object" || typeof b !== "object") return false
  return JSON.stringify(a) === JSON.stringify(b)
}

export function cleanStyle(style: Style): Style {
  return Object.fromEntries(Object.entries(style).filter(([, value]) => value !== undefined))
}

export function normalize(runs: Run[]): Run[] {
  const out: Run[] = []
  for (const run of runs) {
    const style = cleanStyle(run.style)
    if (run.kind === "text" && run.text === "") continue
    const last = out.at(-1)
    if (run.kind === "text" && last?.kind === "text" && last.block === run.block && same(last.style, style)) {
      out[out.length - 1] = { ...last, text: last.text + run.text }
    } else out.push({ ...run, style })
  }
  return out
}
