import { describe, expect, it } from "vitest"

import type { ConfigLocation } from "@/lib/api"
import { settingHome } from "@/pages/system"

function location(service: string, name: string): ConfigLocation {
  return { service, name, path: `${service}/${name}`, label: name, live: true, readable: true, writable: true }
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
