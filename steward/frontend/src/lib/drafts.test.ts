import { afterEach, describe, expect, it } from "vitest"

import { clearSavedDraft, draftValue, resetDrafts, setDraftValue } from "@/lib/drafts"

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
