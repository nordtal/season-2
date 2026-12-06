import { describe, expect, it } from "vitest"

import type { ConfigLocation } from "@/lib/api"
import { locationOf } from "@/lib/setting-fixtures"
import {
  parseSettingsQuery,
  placesOf,
  recordPath,
  indexSettings,
  rankValue,
  searchValue,
  matchesQuery,
  onPendingTextJump,
  searchAcross,
  setPendingTextJump,
  takePendingTextJump,
  type SearchableSetting,
} from "@/lib/settings-search"

/** A secret's value must never be findable. */

function entry(over: Partial<SearchableSetting> & { path: string }): SearchableSetting {
  return {
    label: over.path,
    explanation: "",
    valueText: "",
    trail: [],
    ...over,
  }
}

function location(over: Partial<ConfigLocation> & { path: string; name: string }): ConfigLocation {
  return {
    service: "steward",
    label: "",
    live: true,
    readable: true,
    writable: true,
    overrides: {},
    environment: [],
    environmentOverrides: {},
    ...over,
  }
}

describe("entryHaystack / matchesQuery", () => {
  it("matches on the label", () => {
    const e = entry({ path: "agent.base-url", label: "Base url" })
    expect(matchesQuery(e, "base url")).toBe(true)
  })

  it("matches on the key path", () => {
    const e = entry({ path: "agent.base-url", label: "Base url" })
    expect(matchesQuery(e, "agent.base-url")).toBe(true)
  })

  it("matches on the current value", () => {
    const e = entry({ path: "agent.base-url", valueText: "http://steward:8081" })
    expect(matchesQuery(e, "8081")).toBe(true)
  })

  it("matches on the explanation text", () => {
    const e = entry({
      path: "limits.max-attempts",
      explanation: "How many times a failed job is retried before it is given up on.",
    })
    expect(matchesQuery(e, "given up")).toBe(true)
  })

  it("is case-insensitive", () => {
    const e = entry({ path: "agent.base-url", label: "Base url" })
    expect(matchesQuery(e, "BASE URL")).toBe(true)
  })

  it("finds nothing for an empty query", () => {
    const e = entry({ path: "agent.base-url", label: "Base url" })
    expect(matchesQuery(e, "   ")).toBe(false)
  })

  it("RED, then fixed: a secret or unknown value must never be findable by that value", () => {
    const token = "MTA1NzE4.super-secret-discord-token"
    expect(searchAcross([locationOf("steward/steward", { "api-key": token })], token)).toEqual([])
  })

  it("still finds schema settings in the same group by label or path", () => {
    const hits = searchAcross([locationOf("steward/steward")], "bunq.poll-interval-seconds")
    expect(hits.length).toBe(1)
  })
})

describe("recordPath", () => {
  it("names the first record of each list above a field", () => {
    expect(recordPath("milestones.*.objectives.*.key")).toBe("milestones.0.objectives.0.key")
    expect(recordPath("border-centre.x")).toBe("border-centre.x")
  })
})

describe("placesOf", () => {
  it("leaves out a place that only repeats the one before it", () => {
    expect(placesOf(["Hunger Games", "Hunger Games", "Lobby"])).toEqual(["Hunger Games", "Lobby"])
    expect(placesOf(["SMP", undefined, "Border"])).toEqual(["SMP", "Border"])
  })
})

describe("searchAcross", () => {
  it("pairs a hit with the group it lives in, across several groups", () => {
    const hits = searchAcross(
      [
        locationOf("steward/alerts", { "disk-percent": 8081 }),
        locationOf("proxy/gate", { "link-code-ttl-minutes": 8081 }),
      ],
      "8081",
    )
    expect(hits.map((hit) => hit.location.path).toSorted()).toEqual(["proxy/gate", "steward/alerts"])
  })

  it("finds a setting by its default while nobody changed it", () => {
    const hits = searchAcross([locationOf("smp/worlds")], "nordtal_nether")
    expect(hits.map((hit) => hit.entry.path)).toEqual(["world-nether"])
  })

  it("finds a changed setting by its change and no longer by its default", () => {
    const changed = [locationOf("smp/worlds", { "world-nether": "underworld" })]
    expect(searchAcross(changed, "underworld").map((hit) => hit.entry.path)).toEqual(["world-nether"])
    expect(searchAcross(changed, "nordtal_nether")).toEqual([])
  })

  it("names the groups above a nested setting and finds it by them", () => {
    const hits = searchAcross([locationOf("smp/border")], "border centre")
    expect(hits.map((hit) => [hit.entry.path, hit.entry.trail])).toEqual([
      ["border-centre.x", ["Border centre"]],
      ["border-centre.z", ["Border centre"]],
    ])
  })

  it("finds the fields of a list's records by their label, under the list that holds them", () => {
    const hits = searchAcross([locationOf("smp/wheel")], "draw weight")
    expect(hits.map((hit) => [hit.entry.path, hit.entry.label, hit.entry.trail])).toEqual([
      ["wheel-prizes.*.weight", "Draw weight", ["Wheel prizes"]],
    ])
  })

  it("finds a record field by a value one of its records holds and by the help of the field", () => {
    const held = locationOf("smp/wheel", {
      "wheel-prizes": [{ item: "minecraft:diamond", amount: 1, weight: 7, data: "", structure: "" }],
    })
    expect(searchAcross([held], "minecraft:diamond").map((hit) => hit.entry.path)).toContain("wheel-prizes.*.item")
    expect(searchAcross([held], "larger share").map((hit) => hit.entry.path)).toEqual(["wheel-prizes.*.weight"])
  })

  it("names the lists above a field of a record nested in a record", () => {
    const hits = searchAcross([locationOf("smp/milestones")], "objectives.*.key")
    expect(hits.map((hit) => [hit.entry.path, hit.entry.trail])).toEqual([
      ["milestones.*.objectives.*.key", ["Milestones", "Objectives"]],
    ])
  })

  it("leaves a record field out of the changed and environment filters, as its list is the one that changed", () => {
    const held = locationOf("smp/wheel", { "wheel-prizes": [] }, ["wheel-prizes"])
    expect(indexSettings([held], { changedOnly: true }).map((hit) => hit.entry.path)).toEqual([])
    expect(indexSettings([held], { envOnly: true }).map((hit) => hit.entry.path)).toEqual(["wheel-prizes"])
  })

  it("skips a group the static index does not know", () => {
    expect(searchAcross([location({ path: "steward/gone", name: "gone" })], "anything")).toEqual([])
  })

  it("returns nothing for an empty query", () => {
    expect(searchAcross([locationOf("steward/web", { "public-url": "https://steward.example:8081" })], "")).toEqual([])
  })

  it("marks environment-pinned settings without exposing a shadowed override value", () => {
    const hits = searchAcross(
      [locationOf("steward/web", { "public-url": "https://shadowed.example" }, ["public-url"])],
      "public url",
    )
    expect(hits).toHaveLength(1)
    expect(hits[0].entry.environmentOverridden).toBe(true)
    expect(hits[0].entry.valueText).toBe("")
  })

  it("finds settings by their localized topic title", () => {
    const hits = searchAcross([locationOf("steward/alerts")], "alerts")
    expect(hits.map((hit) => hit.entry.path)).toEqual(["disk-percent", "memory-percent", "backup-age-hours"])
  })

  it("tags provisioning-owned and release-default settings and finds them by owner", () => {
    const provisioning = searchAcross([locationOf("steward/web"), locationOf("network/backup")], "provisioning")
    expect(provisioning.some((hit) => hit.location.path === "steward/web" && hit.entry.path === "public-url")).toBe(
      true,
    )
    expect(
      provisioning.some((hit) => hit.location.path === "network/backup" && hit.entry.path === "database-service"),
    ).toBe(true)
    expect(
      provisioning.some((hit) => hit.location.path === "network/backup" && hit.entry.path === "budget-percent"),
    ).toBe(false)
    expect(provisioning[0]?.entry.owner).toBe("provisioning")

    const releaseDefaults = searchAcross([locationOf("proxy/gate"), locationOf("smp/nametags")], "release defaults")
    expect(
      releaseDefaults.some(
        (hit) => hit.location.path === "proxy/gate" && hit.entry.path === "playtime-flush-interval-seconds",
      ),
    ).toBe(true)
    expect(
      releaseDefaults.some((hit) => hit.location.path === "proxy/gate" && hit.entry.path === "link-code-ttl-minutes"),
    ).toBe(false)
    expect(
      releaseDefaults.some((hit) => hit.location.path === "smp/nametags" && hit.entry.path === "show-to-self"),
    ).toBe(true)

    const stewardOwned = searchAcross([locationOf("network/backup")], "backup share")
    expect(stewardOwned[0]?.entry.owner).toBeUndefined()
  })
})

describe("parseSettingsQuery", () => {
  it("takes the filter tokens out of the text", () => {
    expect(parseSettingsQuery("is:changed  border ")).toEqual({ text: "border", changedOnly: true, envOnly: false })
    expect(parseSettingsQuery("is:env")).toEqual({ text: "", changedOnly: false, envOnly: true })
    expect(parseSettingsQuery("public url")).toEqual({ text: "public url", changedOnly: false, envOnly: false })
  })
})

describe("pending text jump", () => {
  it("hands a jump to the one read that follows, then forgets it", () => {
    setPendingTextJump({ id: "smp/grave.decay.announce", language: "en" })
    expect(takePendingTextJump()).toEqual({ id: "smp/grave.decay.announce", language: "en" })
    expect(takePendingTextJump()).toBeUndefined()
  })

  it("notifies a subscriber immediately - the same-page case, where nothing navigates", () => {
    const seen: string[] = []
    const unsubscribe = onPendingTextJump(() => seen.push("notified"))
    setPendingTextJump({ id: "smp/a", language: "en" })
    expect(seen).toEqual(["notified"])
    unsubscribe()
    setPendingTextJump({ id: "smp/b", language: "en" })
    expect(seen).toEqual(["notified"])
    takePendingTextJump() // Cleans up, so this jump does not leak into a later test.
  })
})

/** A row that must not match at all, and a row that must not come first. */
describe("rankValue - a name outranks a mention, and a subsequence is not a match", () => {
  const donor = searchValue(
    "Donor",
    "role-names.donor",
    "Granted on a donation and never revoked - safe to hand out manually in Discord.",
  )
  const donationCents = searchValue(
    "Donation cents",
    "donation-cents",
    "The extra amount that grants the donor role - also how a payment above the order total is recognised as a donation.",
  )
  const smpPage = searchValue("smp", "Services Log window and console for smp. container log console restart")

  it("scores a setting whose whole name was typed at the top of the scale", () => {
    expect(rankValue(donor, "Donor")).toBe(1)
  })

  it("refuses the service page that only contains those letters in order", () => {
    /**
     * "donor" is a subsequence of "window and console … restart", which cmdk's default filter matched.
     */
    expect(rankValue(smpPage, "donor")).toBe(0)
  })

  it("keeps a setting that merely mentions a donor, but below the one that is named it", () => {
    expect(rankValue(donationCents, "donor")).toBeGreaterThan(0)
    expect(rankValue(donationCents, "donor")).toBeLessThan(rankValue(donor, "donor"))
  })

  it("still finds a setting by a fragment of its explanation - the half that already worked", () => {
    expect(rankValue(donor, "Granted on")).toBeGreaterThan(0)
    expect(rankValue(donationCents, "Granted on")).toBe(0)
  })

  it("treats a hyphen and a space as the same spelling, which is the one thing cmdk got right", () => {
    expect(rankValue(searchValue("hunger-games", "Services"), "hunger games")).toBe(1)
    expect(rankValue(searchValue("Base url", "agent.base-url"), "base-url")).toBeGreaterThan(0)
  })

  it("ranks the start of a name above the middle of one", () => {
    const start = searchValue("Donor role", "")
    const middle = searchValue("Payment donor", "")
    expect(rankValue(start, "donor")).toBeGreaterThan(rankValue(middle, "donor"))
  })

  it("scores nothing for an empty query - an unopened search is not a match", () => {
    expect(rankValue(donor, "")).toBe(0)
    expect(rankValue(donor, "   ")).toBe(0)
  })
})

describe("indexSettings", () => {
  it("filters env-locked settings and exposes their variable name and active non-secret value", () => {
    const loc = location({
      service: "smp",
      name: "distances",
      path: "smp/distances",
      overrides: { "simulation-distance": 8 },
      environment: ["view-distance"],
      environmentOverrides: {
        "view-distance": { variable: "NORDTAL_SMP_DISTANCES_VIEW_DISTANCE", value: 16 },
      },
    })
    const envOnly = indexSettings([loc], { envOnly: true })
    expect(envOnly.map((hit) => hit.entry.path)).toEqual(["view-distance"])
    expect(envOnly[0]?.entry.envVariable).toBe("NORDTAL_SMP_DISTANCES_VIEW_DISTANCE")
    expect(envOnly[0]?.entry.valueText).toBe("16")

    const changedOnly = indexSettings([loc], { changedOnly: true })
    expect(changedOnly.map((hit) => hit.entry.path)).toEqual(["simulation-distance"])
    expect(changedOnly[0]?.entry.valueText).toBe("8")
  })
})
