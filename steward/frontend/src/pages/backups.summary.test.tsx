import { cleanup, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { asElement } from "@/lib/test-elements"
import { backend, draw } from "@/pages/backups.fixtures"

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

describe("BackupsPage - the framed summary", () => {
  it("says a figure is unavailable when its reading failed, apart from a figure with nothing to show", async () => {
    vi.stubGlobal("fetch", backend({ summary: 500, backupsDown: true, scheduleDown: true }))
    draw()

    const latest = asElement((await screen.findByText("Latest backup")).closest("[data-stat-card]"))
    await waitFor(() => expect(within(latest).getByText("Unavailable")).toBeTruthy())
    expect(within(latest).getByText("Could not load the backup status.")).toBeTruthy()
    const storage = asElement(screen.getByText("Storage available").closest("[data-stat-card]"))
    await waitFor(() => expect(within(storage).getByText("Could not load the storage figures.")).toBeTruthy())
    const next = asElement(screen.getByText("Next").closest("[data-stat-card]"))
    await waitFor(() => expect(within(next).getByText("Could not load the schedule.")).toBeTruthy())
  })

  it("gives the reason storage is unavailable ahead of the archive totals", async () => {
    vi.stubGlobal("fetch", backend({ summary: 500 }))
    draw()

    const storage = asElement((await screen.findByText("Storage available")).closest("[data-stat-card]"))
    await waitFor(() => expect(within(storage).getByText("Could not load the storage figures.")).toBeTruthy())
    expect(within(storage).getByText("Unavailable")).toBeTruthy()
  })

  it("says None when both readings came back without a finished backup", async () => {
    vi.stubGlobal("fetch", backend({ summary: { totalBytes: 0, archiveCount: 0, offsite: "none" }, backups: [] }))
    draw()

    const latest = asElement((await screen.findByText("Latest backup")).closest("[data-stat-card]"))
    await waitFor(() => expect(within(latest).getByText("None")).toBeTruthy())
    expect(within(latest).getByText("No completed backup")).toBeTruthy()
    const storage = asElement(screen.getByText("Storage available").closest("[data-stat-card]"))
    expect(within(storage).getByText("Unavailable")).toBeTruthy()
    const next = asElement(screen.getByText("Next").closest("[data-stat-card]"))
    expect(within(next).getByText("Not scheduled")).toBeTruthy()
  })
})
