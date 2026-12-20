import { describe, expect, it } from "vitest"

import type { ConfigLocation } from "@/lib/api"
import { settingHome, topicHome } from "@/lib/setting-home"
import { TOPICS, topicsOf } from "@/lib/settings-registry"

function location(service: string, name: string): ConfigLocation {
  return {
    service,
    name,
    path: `${service}/${name}`,
    label: name,
    live: true,
    readable: true,
    writable: true,
    overrides: {},
    environment: [],
    environmentOverrides: {},
  }
}

describe("settingHome", () => {
  it("links every game group to its topic on its service's Settings tab", () => {
    expect(settingHome(location("smp", "custom-border"))).toEqual({
      label: "SMP",
      to: "/services/$name",
      params: { name: "smp" },
      search: { tab: "settings", file: "topic:border" },
    })
    for (const name of ["deaths-and-graves", "rails", "tunnel-miner", "boards"]) {
      expect(settingHome(location("smp", name)).search).toEqual({ tab: "settings", file: "topic:gameplay" })
    }
  })

  it("links each group with an operational home to that page and no Settings tab", () => {
    expect(settingHome(location("network", "prices"), "donation-cents")).toMatchObject({
      to: "/payments",
      search: { tab: "settings", field: "network/prices:donation-cents" },
    })
    expect(settingHome(location("network", "backup"))).toMatchObject({ to: "/operations", search: { tab: "storage" } })
    expect(settingHome(location("steward", "alerts"))).toMatchObject({ to: "/journal", search: { tab: "alerts" } })
    expect(settingHome(location("network", "npc-dialogue"), "typing-speed")).toMatchObject({
      to: "/npcs",
      search: { tab: "defaults", field: "network/npc-dialogue:typing-speed" },
    })
  })

  it("sends each field of a shared group to the topic that edits it", () => {
    const steward = location("steward", "steward")
    expect(settingHome(steward, "update.days")).toMatchObject({ to: "/operations", search: { tab: "storage" } })
    expect(settingHome(steward, "bunq.recent-payment-count")).toMatchObject({ to: "/payments" })
    expect(settingHome(steward, "http-timeout-seconds")).toMatchObject({
      to: "/system",
      search: { tab: "settings", file: "topic:steward-agent" },
    })
  })
})

describe("topicsOf", () => {
  it("lists no topic that lives on an operational page", () => {
    const listed = TOPICS.flatMap((topic) => topicsOf(topic.service))
    expect(listed.filter((topic) => topic.home !== undefined)).toEqual([])
  })

  it("opens the network on its season before its rewards", () => {
    expect(topicsOf("network")[0]?.id).toBe("season")
  })

  it("splits Steward's own settings into web and agent", () => {
    expect(topicsOf("steward").map((topic) => topic.id)).toEqual(["steward-web", "steward-agent"])
  })
})

describe("topicHome", () => {
  it("routes each shared-group topic to its own canonical page without focusing a single field", () => {
    const byId = new Map(TOPICS.map((topic) => [topic.id, topic]))
    expect(topicHome(byId.get("payments")!)).toEqual({
      label: "Payments",
      to: "/payments",
      search: { tab: "settings" },
    })
    expect(topicHome(byId.get("updates")!)).toEqual({
      label: "Updates & Backups",
      to: "/operations",
      search: { tab: "storage" },
    })
    expect(topicHome(byId.get("steward-agent")!)).toEqual({
      label: "System",
      to: "/system",
      search: { tab: "settings", file: "topic:steward-agent" },
    })
  })
})
