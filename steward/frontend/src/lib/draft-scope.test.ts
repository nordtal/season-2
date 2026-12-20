import { describe, expect, it } from "vitest"

import { draftPlaces, openDraftPlace, pluginDraftTarget } from "@/lib/draft-scope"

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
        paths: ["start-border-diameter", "border-centre.x"],
        service: "smp",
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
        paths: ["donation-cents"],
        service: "network",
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
        service: "smp",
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
        paths: ["bunq.poll-interval-seconds"],
        service: "steward",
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
        paths: ["update.at"],
        service: "steward",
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
        paths: ["http-timeout-seconds"],
        service: "steward",
      },
    ])
  })
})

describe("pluginDraftTarget and openDraftPlace", () => {
  it("routes plugin files on proxy, steward and game services to their canonical settings tabs", () => {
    expect(pluginDraftTarget("proxy", "plugin:proxy:Velocity/config.toml")).toEqual({
      to: "/network",
      search: { tab: "settings", file: "plugin:proxy:Velocity/config.toml" },
    })
    expect(pluginDraftTarget("steward", "plugin:steward:custom.yml")).toEqual({
      to: "/system",
      search: { tab: "settings", file: "plugin:steward:custom.yml" },
    })
    expect(pluginDraftTarget("smp", "plugin:smp:Chunky/config.yml")).toEqual({
      to: "/services/$name",
      params: { name: "smp" },
      search: { tab: "settings", file: "plugin:smp:Chunky/config.yml" },
    })
  })

  it("navigates every draft target variant without losing params or search", () => {
    const calls: unknown[] = []
    const navigate: Parameters<typeof openDraftPlace>[0] = (options) => {
      calls.push(options)
      return Promise.resolve()
    }

    openDraftPlace(navigate, { target: { to: "/translations" } })
    openDraftPlace(navigate, { target: { to: "/npcs/$id", params: { id: "42" } } })
    openDraftPlace(navigate, {
      target: pluginDraftTarget("smp", "plugin:smp:LuckPerms/config.yml"),
    })
    openDraftPlace(navigate, {
      target: {
        label: "Payments",
        to: "/payments",
        search: { tab: "settings", field: "network/prices:donation-cents" },
      },
    })

    expect(calls).toEqual([
      { to: "/translations" },
      { to: "/npcs/$id", params: { id: "42" } },
      {
        to: "/services/$name",
        params: { name: "smp" },
        search: { tab: "settings", file: "plugin:smp:LuckPerms/config.yml" },
      },
      {
        to: "/payments",
        search: { tab: "settings", field: "network/prices:donation-cents" },
      },
    ])
  })
})
