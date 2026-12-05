import { afterEach, describe, expect, it } from "vitest"

import {
  adoptDraftRevision,
  clearDraft,
  clearSavedDraft,
  draftRevision,
  draftValue,
  hydrateDraftsFromStorage,
  leavingLosesDrafts,
  markDraftUntouched,
  pruneDraftMatches,
  setDraftAccount,
  setDraftValue,
} from "@/lib/drafts"

afterEach(() => {
  setDraftAccount(undefined)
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

describe("pruneDraftMatches", () => {
  it("prunes only matching keys within the given key set and leaves hidden entries untouched", () => {
    setDraftValue("steward/steward", "http-timeout-seconds", 15)
    setDraftValue("steward/steward", "update.at", "")
    setDraftValue("steward/steward", "update.days", ["MONDAY"])
    const stored: Record<string, unknown> = {
      "http-timeout-seconds": 15,
      "update.at": "",
      "update.days": ["SUNDAY"],
    }

    pruneDraftMatches("steward/steward", (key) => stored[key], new Set(["update.at", "update.days"]))

    expect(draftValue("steward/steward", "update.at")).toBeUndefined()
    expect(draftValue("steward/steward", "update.days")).toEqual(["MONDAY"])
    expect(draftValue("steward/steward", "http-timeout-seconds")).toBe(15)
  })
})

describe("sessionStorage persistence", () => {
  it("isolates accounts and removes drafts when the admin signs out", () => {
    setDraftAccount("admin-1")
    setDraftValue("texts", "smp/welcome", "First account")
    setDraftAccount("admin-2")
    expect(draftValue("texts", "smp/welcome")).toBeUndefined()
    setDraftValue("texts", "smp/welcome", "Second account")

    setDraftAccount(undefined)
    setDraftAccount("admin-2")
    expect(draftValue("texts", "smp/welcome")).toBeUndefined()
  })

  it("persists drafts across simulated reloads and removes storage when cleared", () => {
    setDraftAccount("admin-1")
    setDraftValue("texts", "smp/welcome", { en: ["Updated welcome"] })
    setDraftValue("npc:n1", "draft", { npc: { id: "n1" }, base: 2 })

    hydrateDraftsFromStorage()

    expect(draftValue("texts", "smp/welcome")).toEqual({ en: ["Updated welcome"] })
    expect(draftValue("npc:n1", "draft")).toEqual({ npc: { id: "n1" }, base: 2 })

    clearDraft("texts")
    clearDraft("npc:n1")
    hydrateDraftsFromStorage()

    expect(draftValue("texts", "smp/welcome")).toBeUndefined()
    expect(draftValue("npc:n1", "draft")).toBeUndefined()
  })

  it("gives a draft without a revision the one read first and keeps a revision a draft already holds", () => {
    setDraftAccount("admin-1")
    setDraftValue("smp/tunnel-miner", "time-factor", 3)
    setDraftValue("smp/duels", "enabled", false, "r9")

    adoptDraftRevision("smp/tunnel-miner", "r4")
    adoptDraftRevision("smp/tunnel-miner", "r5")
    adoptDraftRevision("smp/duels", "r5")
    adoptDraftRevision("smp/rails", "r5")
    hydrateDraftsFromStorage()

    expect(draftRevision("smp/tunnel-miner")).toBe("r4")
    expect(draftRevision("smp/duels")).toBe("r9")
    expect(draftRevision("smp/rails")).toBeUndefined()
  })

  it("restores each settings draft with its revision and drops both on an account change", () => {
    setDraftAccount("admin-1")
    setDraftValue("smp/tunnel-miner", "time-factor", 3, "r1")
    setDraftValue("smp/tunnel-miner", "time-factor", 4, "r1")
    setDraftValue("smp/duels", "enabled", false, "r9")
    clearSavedDraft("smp/tunnel-miner", { "time-factor": 3 }, { base: "r1", saved: "r2" })

    hydrateDraftsFromStorage()

    expect(draftValue("smp/tunnel-miner", "time-factor")).toBe(4)
    expect(draftRevision("smp/tunnel-miner")).toBe("r2")
    expect(draftRevision("smp/duels")).toBe("r9")

    setDraftAccount("admin-2")

    expect(draftValue("smp/tunnel-miner", "time-factor")).toBeUndefined()
    expect(draftRevision("smp/tunnel-miner")).toBeUndefined()
    expect(draftRevision("smp/duels")).toBeUndefined()
  })
})

describe("leaving the page", () => {
  it("asks for every edited draft even when sessionStorage holds it, as closing the tab drops sessionStorage", () => {
    setDraftAccount("person-1")
    expect(leavingLosesDrafts()).toBe(false)
    setDraftValue("smp/tunnel-miner", "time-factor", 3)
    expect(window.sessionStorage.getItem("steward.drafts.v1")).not.toBeNull()
    expect(leavingLosesDrafts()).toBe(true)
  })

  it("does not ask for a draft nobody edited yet, until its first edit", () => {
    setDraftAccount("person-1")
    setDraftValue("npc:copy", "draft", { name: "Copy" })
    markDraftUntouched("npc:copy")
    expect(leavingLosesDrafts()).toBe(false)

    setDraftValue("npc:copy", "draft", { name: "Copy 2" })
    expect(leavingLosesDrafts()).toBe(true)
  })

  it("keeps an untouched draft untouched over a reload", () => {
    setDraftAccount("person-1")
    setDraftValue("npc:copy", "draft", { name: "Copy" })
    markDraftUntouched("npc:copy")
    hydrateDraftsFromStorage()
    expect(draftValue("npc:copy", "draft")).toEqual({ name: "Copy" })
    expect(leavingLosesDrafts()).toBe(false)
  })

  it("asks when an untouched draft sits beside an edited one", () => {
    setDraftAccount("person-1")
    setDraftValue("npc:copy", "draft", { name: "Copy" })
    markDraftUntouched("npc:copy")
    setDraftValue("smp/tunnel-miner", "time-factor", 3)
    expect(leavingLosesDrafts()).toBe(true)
    clearDraft("smp/tunnel-miner")
    expect(leavingLosesDrafts()).toBe(false)
  })

  it("asks when no account holds the drafts", () => {
    setDraftValue("smp/tunnel-miner", "time-factor", 3)
    expect(leavingLosesDrafts()).toBe(true)
  })
})
