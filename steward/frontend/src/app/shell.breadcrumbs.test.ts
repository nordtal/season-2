import { renderHook } from "@testing-library/react"
import { describe, expect, it } from "vitest"

import { breadcrumbsFor } from "@/app/shell"
import { useDocumentTitle } from "@/app/breadcrumbs"
import type { Person } from "@/lib/api"

/** `decodeURIComponent` throws on `/services/%`. The test covers the header's `try`/`catch`. */
describe("breadcrumbsFor", () => {
  it("is just Overview at the root", () => {
    expect(breadcrumbsFor("/")).toEqual([{ label: "Overview", href: "/" }])
  })

  it("names the sections it knows and builds each href cumulatively", () => {
    expect(breadcrumbsFor("/runs/27")).toEqual([
      { label: "Overview", href: "/" },
      { label: "Updates & Backups", href: "/operations", search: { tab: "runs" } },
      { label: "Run #27", href: "/runs/27" },
    ])
  })

  it.each([
    ["/backups/12", "Run #12"],
    ["/updates/249", "Run #249"],
  ])("names the run %s by its kind and number", (path, label) => {
    expect(breadcrumbsFor(path).at(-1)?.label).toBe(label)
  })

  it("names an NPC editor route under NPCs", () => {
    expect(breadcrumbsFor("/npcs/n1", undefined, "Runa")).toEqual([
      { label: "Overview", href: "/" },
      { label: "NPCs", href: "/npcs" },
      { label: "Runa", href: "/npcs/n1" },
    ])
  })

  it.each([
    ["/translations", "Translations"],
    ["/announcements", "Announcements"],
    ["/network", "Network"],
    ["/system", "System"],
    ["/account", "Account"],
  ])("names %s by its page", (path, label) => {
    expect(breadcrumbsFor(path).at(-1)?.label).toBe(label)
  })

  it("names a user's page after the user, and by the id until the roster is there", () => {
    const ally: Person = {
      discordId: "123",
      discordDisplayName: "Ally",
      memberState: "MEMBER",
      donor: false,
      admin: false,
      locale: "en",
      localeChosen: false,
      accessStatus: "NONE",
      updated: "2026-09-01T00:00:00Z",
      accessActive: false,
      online: false,
      aura: 0,
      spins: 0,
    }
    const people = [ally]
    expect(breadcrumbsFor("/users/123", people).at(-1)).toEqual({ label: "Ally", href: "/users/123" })
    expect(breadcrumbsFor("/users/123").at(-1)?.label).toBe("123")
    expect(breadcrumbsFor("/users/456", people).at(-1)?.label).toBe("No user with this ID")
  })

  it("decodes a segment that a person should read", () => {
    expect(breadcrumbsFor("/services/a%20b").at(-1)).toEqual({
      label: "a b",
      href: "/services/a%20b",
    })
  })

  it("survives a malformed escape and shows the segment as it arrived", () => {
    expect(() => breadcrumbsFor("/services/%")).not.toThrow()
    expect(breadcrumbsFor("/services/%").at(-1)).toEqual({
      label: "%",
      href: "/services/%",
    })
  })

  it.each(["%E0%A4%A", "%C3", "%zz", "100%"])(
    "survives %s, which is the same fault in four other shapes",
    (segment) => {
      expect(() => breadcrumbsFor(`/services/${segment}`)).not.toThrow()
    },
  )

  it("keeps the href encoded even when the label is decoded, so the crumb still links", () => {
    // The label is for people and the href is for the router. The test keeps them apart.
    const crumb = breadcrumbsFor("/services/a%20b").at(-1)
    expect(crumb?.href).toBe("/services/a%20b")
    expect(crumb?.label).toBe("a b")
  })
})

describe("useDocumentTitle", () => {
  it("names the tab after the deepest crumb, and the overview after the brand", () => {
    const brand = document.title
    const { rerender } = renderHook(({ path }) => useDocumentTitle(breadcrumbsFor(path)), {
      initialProps: { path: "/backups" },
    })
    expect(document.title).toBe("Backups")
    rerender({ path: "/" })
    expect(document.title).toBe(brand)
  })
})
