import { describe, expect, it } from "vitest"

import type { ConfigLocation } from "@/lib/api"
import { embeddedHomes } from "@/lib/setting-home"
import { indexSettings } from "@/lib/settings-search"
import { changedCount, indexRows, settingHome } from "@/pages/system"

function location(
  service: string,
  name: string,
  overrides: Record<string, unknown> = {},
  environment: string[] = [],
): ConfigLocation {
  return {
    service,
    name,
    path: `${service}/${name}`,
    label: name,
    live: true,
    readable: true,
    writable: true,
    overrides,
    environment,
    environmentOverrides: {},
  }
}

describe("settingHome", () => {
  it("links every pilot topic group to its topic instead of its raw group path", () => {
    expect(settingHome(location("smp", "border"))).toEqual({
      label: "SMP",
      to: "/services/$name",
      params: { name: "smp" },
      search: { tab: "settings", file: "topic:border" },
    })
    expect(settingHome(location("smp", "custom-border"))).toEqual({
      label: "SMP",
      to: "/services/$name",
      params: { name: "smp" },
      search: { tab: "settings", file: "topic:border" },
    })
    expect(settingHome(location("smp", "advancement-awards"))).toEqual({
      label: "SMP",
      to: "/services/$name",
      params: { name: "smp" },
      search: { tab: "settings", file: "topic:awards" },
    })
    for (const name of ["deaths-and-graves", "rails", "tunnel-miner", "boards"]) {
      expect(settingHome(location("smp", name))).toEqual({
        label: "SMP",
        to: "/services/$name",
        params: { name: "smp" },
        search: { tab: "settings", file: "topic:gameplay" },
      })
    }
  })

  it("links every remaining setting group to its dedicated topic", () => {
    expect(settingHome(location("smp", "worlds"))).toEqual({
      label: "SMP",
      to: "/services/$name",
      params: { name: "smp" },
      search: { tab: "settings", file: "topic:worlds" },
    })
  })
})

describe("indexRows", () => {
  const groups = [
    location("smp", "worlds", { "world-nether": "underworld" }),
    location("smp", "border"),
    location("steward", "web"),
  ]

  it("lists every group while nothing narrows it", () => {
    expect(indexRows(groups, "", false)).toEqual(groups)
  })

  it("keeps only groups with a changed value when asked", () => {
    expect(indexRows(groups, "", true).map((row) => row.path)).toEqual(["smp/worlds"])
  })

  it("finds a group by the label of a setting it holds", () => {
    expect(indexRows(groups, "public url", false).map((row) => row.path)).toEqual(["steward/web"])
  })

  it("finds a group by its service's name", () => {
    expect(indexRows(groups, "steward", false).map((row) => row.path)).toEqual(["steward/web"])
  })

  it("finds a group by a nested group it holds and by a setting's path", () => {
    expect(indexRows([location("smp", "border")], "border centre", false)).toHaveLength(1)
    expect(indexRows(groups, "world-nether", false).map((row) => row.path)).toEqual(["smp/worlds"])
  })

  it("applies both at once", () => {
    expect(indexRows(groups, "border", true)).toEqual([])
  })

  it("excludes environment-pinned paths from the changed count and changed-only filter", () => {
    const pinnedOnly = location("steward", "web", { "public-url": "https://old.example" }, ["public-url"])
    const mixed = location("smp", "worlds", { "world-nether": "underworld", "world-end": "void" }, ["world-end"])
    expect(changedCount(pinnedOnly)).toBe(0)
    expect(changedCount(mixed)).toBe(1)
    expect(indexRows([pinnedOnly, mixed], "", true).map((row) => row.path)).toEqual(["smp/worlds"])
  })
})

describe("individual settings in the index", () => {
  it.each(["discord-bot", "Discord bot"])("matches the service name %s", (query) => {
    const bot = location("discord-bot", "access", {}, ["role-names.admin"])
    const hits = indexSettings([bot, location("smp", "worlds")], { query })
    expect(hits.length).toBeGreaterThan(0)
    expect(hits.every((hit) => hit.location === bot)).toBe(true)
  })

  it("opens the dialogue defaults tab and names the control to focus", () => {
    expect(settingHome(location("network", "npc-dialogue"), "typing-speed")).toMatchObject({
      to: "/npcs",
      search: { tab: "defaults", field: "network/npc-dialogue:typing-speed" },
    })
  })

  it("links embedded homes to their panels", () => {
    expect(embeddedHomes("network/backup")).toMatchObject([
      { to: "/operations", search: { tab: "storage" }, hash: "backup-settings" },
    ])
    expect(embeddedHomes("steward/alerts")).toMatchObject([{ to: "/journal", hash: "alert-thresholds" }])
    expect(embeddedHomes("network/prices")).toMatchObject([{ to: "/payments", hash: "prices" }])
    expect(embeddedHomes("steward/steward")).toMatchObject([
      { to: "/operations", search: { tab: "storage" }, hash: "update-schedule" },
      { to: "/payments", hash: "prices" },
    ])
  })
})
