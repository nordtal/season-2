import { afterEach, describe, expect, it } from "vitest"

import { clearDraft, clearSavedDraft, draftValue, resetDrafts, setDraftValue } from "@/lib/drafts"

afterEach(() => {
  resetDrafts()
})

describe("clearSavedDraft", () => {
  it("drops keys whose draft still matches what was saved and keeps newer edits", () => {
    setDraftValue("smp/tunnel-miner", "time-factor", 3)
    setDraftValue("smp/tunnel-miner", "other", 10)
    const sent = { "time-factor": 3, other: 10 }

    setDraftValue("smp/tunnel-miner", "time-factor", 4)
    setDraftValue("smp/tunnel-miner", "added", "during-save")

    clearSavedDraft("smp/tunnel-miner", sent)

    expect(draftValue("smp/tunnel-miner", "time-factor")).toBe(4)
    expect(draftValue("smp/tunnel-miner", "other")).toBeUndefined()
    expect(draftValue("smp/tunnel-miner", "added")).toBe("during-save")
  })

  it("compares nested structures by value so cloned snapshots clear unchanged entries", () => {
    const saved = { en: ["Hello", "World"] }
    setDraftValue("texts", "bundle/key", { en: ["Hello", "World"] })
    clearSavedDraft("texts", { "bundle/key": saved })
    expect(draftValue("texts", "bundle/key")).toBeUndefined()

    setDraftValue("texts", "bundle/key", { en: ["Hello", "Edited"] })
    clearSavedDraft("texts", { "bundle/key": saved })
    expect(draftValue("texts", "bundle/key")).toEqual({ en: ["Hello", "Edited"] })
  })
})

describe("clearDraft", () => {
  it("drops only scoped keys when a key set is given and keeps unrelated draft entries", () => {
    setDraftValue("steward/steward", "http-timeout-seconds", 25)
    setDraftValue("steward/steward", "update.at", "03:30")
    setDraftValue("steward/steward", "update.days", ["SUNDAY"])

    clearDraft("steward/steward", new Set(["update.at", "update.days"]))

    expect(draftValue("steward/steward", "update.at")).toBeUndefined()
    expect(draftValue("steward/steward", "update.days")).toBeUndefined()
    expect(draftValue("steward/steward", "http-timeout-seconds")).toBe(25)
  })
})
