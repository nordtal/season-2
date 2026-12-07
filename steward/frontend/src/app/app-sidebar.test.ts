import { describe, expect, it } from "vitest"

import { activeEntryId, resolveHref } from "@/app/app-sidebar"
import { navigation } from "@/app/navigation"

const NAVIGATION = navigation()

describe("primary navigation", () => {
  it("keeps optional services and their navigation chords out until configured, and includes Announcements", () => {
    const entries = NAVIGATION.flatMap((group) => group.entries)

    expect(entries).toHaveLength(12)
    expect(entries.some((entry) => entry.id === "announcements" && entry.to === "/announcements")).toBe(true)
    expect(entries.some((entry) => entry.id === "service-hunger-games")).toBe(false)
    expect(entries.some((entry) => entry.shortcut === "g h")).toBe(false)
    expect(entries.some((entry) => entry.id === "service-discord-bot")).toBe(false)
    expect(entries.some((entry) => entry.shortcut === "g d")).toBe(false)
  })

  it("shows configured optional services under Network and Announcements under Content", () => {
    const groups = navigation([{ service: "hunger-games" }, { service: "discord-bot" }])

    expect(groups.find((group) => group.id === "network")?.entries).toContainEqual(
      expect.objectContaining({ to: "/services/$name", params: { name: "hunger-games" } }),
    )
    expect(groups.find((group) => group.id === "network")?.entries).toContainEqual(
      expect.objectContaining({ to: "/services/$name", params: { name: "discord-bot" } }),
    )
    expect(groups.find((group) => group.id === "content")?.entries).toContainEqual(
      expect.objectContaining({ to: "/announcements" }),
    )
  })
})

describe("activeEntryId - the longest match wins", () => {
  it("lights up the start page for / and nothing else", () => {
    expect(activeEntryId("/", NAVIGATION)).toBe("overview")
  })

  it("does not light up the start page for a path that merely begins with a slash", () => {
    expect(activeEntryId("/users", NAVIGATION)).not.toBe("overview")
  })

  it("selects Operations on the hub", () => {
    expect(activeEntryId("/operations", NAVIGATION)).toBe("operations")
  })

  it("keeps the right service selected rather than all of them", () => {
    expect(activeEntryId("/services/limbo", NAVIGATION)).toBe("service-limbo")
    expect(activeEntryId("/services/smp", NAVIGATION)).toBe("service-smp")
    expect(activeEntryId("/services/steward", NAVIGATION)).toBeNull()
  })

  it("keeps Operations selected while you are reading a run", () => {
    expect(activeEntryId("/runs/27", NAVIGATION)).toBe("operations")
  })

  it("answers null for a path that is in no group, so the sidebar draws no selection", () => {
    expect(activeEntryId("/nowhere-at-all", NAVIGATION)).toBeNull()
  })
})

describe("resolveHref", () => {
  it("leaves a path with no parameters alone", () => {
    expect(resolveHref("/system")).toBe("/system")
  })

  it("substitutes a parameter and escapes it, because a service name reaches the URL", () => {
    expect(resolveHref("/services/$name", { name: "steward" })).toBe("/services/steward")
    expect(resolveHref("/services/$name", { name: "a b" })).toBe("/services/a%20b")
  })
})
