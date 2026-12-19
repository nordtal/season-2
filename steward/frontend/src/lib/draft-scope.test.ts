import { describe, expect, it } from "vitest"

import { draftPlaces } from "@/lib/draft-scope"

describe("draftPlaces", () => {
  it("names the page that edits each unsaved draft and counts its changes", () => {
    const places = draftPlaces(
      new Map<string, Record<string, unknown>>([
        ["smp/border", { "start-border-diameter": 400, "border-centre.x": 2 }],
        ["network/prices", { "donation-cents": 300 }],
        ["texts", { "smp/grave.decay.announce": { en: ["x"] } }],
        ["npc:42", { draft: { npc: { name: { en: "Ada", de: "" } }, base: 1 } }],
        ["plugin:smp:LuckPerms/config.yml", { text: "a: 1" }],
        ["steward/steward", {}],
      ]),
    )
    expect(places).toEqual([
      {
        file: "smp/border",
        label: "Border",
        href: "/services/smp",
        target: {
          label: "SMP",
          to: "/services/$name",
          params: { name: "smp" },
          search: { tab: "settings", file: "topic:border", field: "smp/border:start-border-diameter" },
        },
        changes: 2,
      },
      {
        file: "network/prices",
        label: "Prices & bunq",
        href: "/payments",
        target: {
          label: "Payments",
          to: "/payments",
          search: { tab: "settings", field: "network/prices:donation-cents" },
        },
        changes: 1,
      },
      {
        file: "texts",
        label: "Translations",
        href: "/translations",
        target: { to: "/translations" },
        changes: 1,
      },
      {
        file: "npc:42",
        label: "Ada",
        href: "/npcs/42",
        target: { to: "/npcs/$id", params: { id: "42" } },
        changes: 1,
      },
      {
        file: "plugin:smp:LuckPerms/config.yml",
        label: "LuckPerms/config.yml",
        href: "/services/smp",
        target: {
          to: "/services/$name",
          params: { name: "smp" },
          search: { tab: "settings", file: "plugin:smp:LuckPerms/config.yml" },
        },
        changes: 1,
      },
    ])
  })

  it("marks the page of each changed field of a group that several pages share", () => {
    const places = draftPlaces(
      new Map<string, Record<string, unknown>>([
        ["steward/steward", { "bunq.poll-interval-seconds": 60, "update.at": "04:00", "http-timeout-seconds": 9 }],
      ]),
    )
    expect(places).toEqual([
      {
        file: "steward/steward",
        label: "Prices & bunq",
        href: "/payments",
        target: {
          label: "Payments",
          to: "/payments",
          search: { tab: "settings", field: "steward/steward:bunq.poll-interval-seconds" },
        },
        changes: 1,
      },
      {
        file: "steward/steward",
        label: "Update schedule",
        href: "/operations",
        target: {
          label: "Updates & Backups",
          to: "/operations",
          search: { tab: "storage", field: "steward/steward:update.at" },
        },
        changes: 1,
      },
      {
        file: "steward/steward",
        label: "Agent and runtime",
        href: "/system",
        target: {
          label: "System",
          to: "/system",
          search: { tab: "settings", file: "topic:steward-agent", field: "steward/steward:http-timeout-seconds" },
        },
        changes: 1,
      },
    ])
  })
})
