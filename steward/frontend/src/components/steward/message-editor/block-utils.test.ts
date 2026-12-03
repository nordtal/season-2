import { describe, expect, it } from "vitest"

import type { MessageArg, TranslationBlock } from "@/lib/api"
import type { Run } from "@/lib/rich-text"

import {
  defaultBindingsFor,
  findInlineTrigger,
  formatBlockRef,
  matchesArg,
  matchesBlock,
  parseBlockRef,
  resolveBlockPreview,
  usedPlaceholders,
} from "./block-utils"

const daysBlock: TranslationBlock = {
  key: "values.duration.days",
  bundle: "values",
  name: "Days",
  custom: false,
  parameters: [{ name: "n", kind: "number", example: "3" }],
  texts: { en: "{n, plural, one {# day} other {# days}}", de: "{n, plural, one {# Tag} other {# Tage}}" },
  examples: { en: "3 days", de: "3 Tage" },
  uses: { texts: [], documents: [], blocks: [], announcements: [], announcementTemplates: [], npcs: [], places: [] },
}

const accessBlock: TranslationBlock = {
  key: "terms.access",
  bundle: "terms",
  name: "Access",
  custom: false,
  parameters: [],
  texts: { en: "access", de: "Zugang" },
  examples: { en: "access", de: "Zugang" },
  uses: { texts: [], documents: [], blocks: [], announcements: [], announcementTemplates: [], npcs: [], places: [] },
}

describe("parseBlockRef and formatBlockRef", () => {
  it("parses and serialises plain and bound building blocks", () => {
    expect(parseBlockRef("{@terms.access}")).toEqual({ key: "terms.access", bindings: {} })
    expect(parseBlockRef("{@values.duration.days, n=days, capital=first}")).toEqual({
      key: "values.duration.days",
      bindings: { n: "days", capital: "first" },
    })
    expect(parseBlockRef("{player}")).toBeNull()
    expect(formatBlockRef("terms.access", { capital: "first", empty: "  " })).toBe("{@terms.access, capital=first}")
    expect(formatBlockRef("terms.access", {})).toBe("{@terms.access}")
  })
})

describe("usedPlaceholders", () => {
  it("collects placeholders from runs, block bindings and choices", () => {
    const runs: Run[] = [
      { kind: "placeholder", name: "player", style: {} },
      { kind: "raw", source: "{@values.duration.days, n=days}", style: {} },
      { kind: "raw", source: "{count, plural, one {# item} other {# items}}", style: {} },
    ]
    expect([...usedPlaceholders(runs, "")].toSorted()).toEqual(["count", "days", "player"])
  })

  it("falls back to scanning raw text when runs are null", () => {
    const used = usedPlaceholders(null, "Hello {player}, {@values.duration.days, n=days} {unclosed")
    expect(used.has("player")).toBe(true)
    expect(used.has("days")).toBe(true)
  })
})

describe("defaultBindingsFor and resolveBlockPreview", () => {
  it("pre-fills matching local placeholders and capitalises when requested", () => {
    const args: MessageArg[] = [
      { name: "days", kind: "number", global: false, action: false, example: "5" },
      { name: "player", kind: "text", global: false, action: false, example: "Alex" },
    ]
    expect(defaultBindingsFor(daysBlock, args)).toEqual({ n: "days" })
    expect(resolveBlockPreview(accessBlock, {}, "en")).toBe("access")
    expect(resolveBlockPreview(accessBlock, { capital: "first" }, "en")).toBe("Access")
    expect(resolveBlockPreview(accessBlock, {}, "de")).toBe("Zugang")
  })
})

describe("findInlineTrigger", () => {
  it("detects open brace and at-sign triggers while ignoring escapes and email addresses", () => {
    expect(findInlineTrigger("Hello {pl")).toEqual({ trigger: "{", query: "pl", start: 6 })
    expect(findInlineTrigger("Hello {@terms.")).toEqual({ trigger: "{", query: "@terms.", start: 6 })
    expect(findInlineTrigger("See @snip")).toEqual({ trigger: "@", query: "snip", start: 4 })
    expect(findInlineTrigger("@")).toEqual({ trigger: "@", query: "", start: 0 })
    expect(findInlineTrigger("Escaped \\{pl")).toBeNull()
    expect(findInlineTrigger("admin@nordtal.eu")).toBeNull()
    expect(findInlineTrigger("Closed {player} text")).toBeNull()
  })
})

describe("matchesBlock and matchesArg", () => {
  it("matches blocks by key, name or EN/DE example and args by name, kind or example", () => {
    expect(matchesBlock(accessBlock, "@Zugang")).toBe(true)
    expect(matchesBlock(accessBlock, "terms.acc")).toBe(true)
    expect(matchesBlock(accessBlock, "nope")).toBe(false)
    const arg: MessageArg = { name: "left", kind: "duration", global: false, action: false, example: "PT2M" }
    expect(matchesArg(arg, "2 minutes", "dur")).toBe(true)
    expect(matchesArg(arg, "2 minutes", "minutes")).toBe(true)
    expect(matchesArg(arg, "2 minutes", "player")).toBe(false)
  })
})
