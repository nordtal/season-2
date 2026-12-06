import { cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { asButton, asElement } from "@/lib/test-elements"
import { backend, backup, draw, json, run } from "@/pages/backups.fixtures"

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

describe("Backups contracts - dynamic contents, group-before-filter, summary matrix, accessible locks", () => {
  it("builds dynamic Contents filter options from services and archives without hardcoded retired services", async () => {
    const base = backend({
      backups: [
        backup({ name: "nordtal-s2_mc-smp-20260917T044500Z.tar.zst", runId: 41 }),
        backup({
          name: "nordtal-s2_mc-creative-20260917T044500Z.tar.zst",
          restoresInto: "nordtal-s2_mc-creative",
          runId: 41,
        }),
      ],
    })
    vi.stubGlobal(
      "fetch",
      vi.fn(async (input: string | URL | Request, init?: { method?: string; body?: string }) => {
        const raw = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url
        if (raw === "/api/services") {
          return json(200, {
            services: [
              { service: "smp", containerId: "smp", state: "running", hasConsole: true, drift: "UP_TO_DATE" },
              { service: "limbo", containerId: "limbo", state: "running", hasConsole: true, drift: "UP_TO_DATE" },
            ],
          })
        }
        return base(raw, init)
      }),
    )

    draw("?tab=backups")
    await screen.findByRole("link", { name: "Run #41" })
    expect(screen.queryByRole("searchbox")).toBeNull()

    fireEvent.click(screen.getByRole("button", { name: "Filters" }))

    const contentsGroup = await screen.findByRole("group", { name: "Contents" })
    expect(within(contentsGroup).getByRole("button", { name: "Database" })).toBeTruthy()
    expect(within(contentsGroup).getByRole("button", { name: "SMP" })).toBeTruthy()
    expect(within(contentsGroup).getByRole("button", { name: "Limbo" })).toBeTruthy()
    expect(within(contentsGroup).getByRole("button", { name: "creative" })).toBeTruthy()
    expect(within(contentsGroup).queryByRole("button", { name: "Hunger Games" })).toBeNull()
  })

  it("groups before filtering so whole-run offsite state and totals stay honest while showing filtered count", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        backups: [
          backup({
            name: "nordtal-s2_mc-smp-20260917T044500Z.tar.zst",
            runId: 41,
            offsite: true,
            bytes: 1_000_000,
          }),
          backup({
            name: "nordtal-20260917T044500Z.dump",
            runId: 41,
            offsite: false,
            bytes: 2_000_000,
            restoresInto: "nordtal",
          }),
        ],
      }),
    )

    draw("?tab=backups&copy=offsite")

    const groupHeading = await screen.findByRole("link", { name: "Run #41" })
    const section = asElement(groupHeading.closest("section"))
    expect(within(section).getByText("Showing 1 of 2 archives")).toBeTruthy()
    expect(within(section).getByText("Partially copied offsite")).toBeTruthy()
    expect(within(section).getByText(/^2 archives,/)).toBeTruthy()
    expect(screen.getByRole("button", { name: "Remove Offsite filter" })).toBeTruthy()
  })

  it("labels uncatalogued finished disk archives honestly as Uncatalogued archives", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        backups: [backup({ name: "nordtal-s2_mc-smp-20260917T044500Z.tar.zst", partial: false, runId: undefined })],
      }),
    )

    draw("?tab=backups")

    expect(await screen.findByText("Uncatalogued archives")).toBeTruthy()
  })

  it("shows Unavailable immediately in Latest backup when summary fails while backups are still pending", async () => {
    const base = backend({ summary: 503 })
    vi.stubGlobal(
      "fetch",
      vi.fn(async (input: string | URL | Request, init?: { method?: string; body?: string }) => {
        const raw = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url
        if (raw === "/api/backups") {
          return new Promise<Response>(() => {})
        }
        return base(raw, init)
      }),
    )

    draw("?tab=backups")

    const latest = asElement((await screen.findByText("Latest backup")).closest("[data-stat-card]"))
    await waitFor(() => expect(within(latest).getByText("Unavailable")).toBeTruthy())
    expect(within(latest).getByText("Could not load the backup status.")).toBeTruthy()
  })

  it("qualifies Latest backup with Latest saved archive and Last known notice when summary fails", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        summary: 503,
        backups: [backup({ name: "nordtal-s2_mc-smp-20260917T044500Z.tar.zst", human: "1.4 GiB" })],
      }),
    )

    draw("?tab=backups")

    const latest = asElement((await screen.findByText("Latest backup")).closest("[data-stat-card]"))
    await waitFor(() => expect(within(latest).getByText("Latest saved archive")).toBeTruthy())
    expect(within(latest).getByText("1.4 GiB")).toBeTruthy()
    expect(within(latest).getByText("Last known reading. Backup status is unavailable.")).toBeTruthy()
  })

  it("restores focus to Filters when Clear filters is clicked in the filtered-empty state", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        backups: [backup({ name: "nordtal-s2_mc-smp-20260917T044500Z.tar.zst", offsite: false })],
      }),
    )

    draw("?tab=backups&copy=offsite")

    const emptyClear = await screen.findByRole("button", { name: "Clear filters" })
    fireEvent.click(emptyClear)

    expect(document.activeElement).toBe(screen.getByRole("button", { name: /Filters/ }))
  })

  it("keeps locked triggers focusable with aria-disabled and guards an open RestoreDialog live", async () => {
    let locked = false
    const base = backend({
      backups: [backup({ restoresInto: "nordtal-s2_mc-smp" })],
    })
    vi.stubGlobal(
      "fetch",
      vi.fn(async (input: string | URL | Request, init?: { method?: string; body?: string }) => {
        const raw = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url
        if (raw === "/api/updates/active") {
          return json(200, {
            run: locked ? run({ id: 55, kind: "UPDATE", status: "RUNNING", stage: "INSTALLING" }) : null,
          })
        }
        return base(raw, init)
      }),
    )

    const { client } = draw("?tab=backups")

    const restoreTrigger = await screen.findByRole("button", { name: "Restore" })
    fireEvent.click(restoreTrigger)
    fireEvent.keyDown(await screen.findByRole("combobox", { name: "Target" }), { key: "Enter" })
    fireEvent.click(await screen.findByRole("option", { name: "SMP" }))
    fireEvent.keyDown(screen.getByRole("combobox", { name: "Snapshot" }), { key: "Enter" })
    fireEvent.click(await screen.findByRole("option", { name: /2026.*GiB/ }))

    const dialog = screen.getByRole("alertdialog")
    fireEvent.change(within(dialog).getByLabelText(/Type/), { target: { value: "SMP" } })

    // Another run starts while the dialog is open.
    locked = true
    await client.invalidateQueries({ queryKey: ["runs", "active"] })

    expect(await within(dialog).findByText("Run #55 is running: Update")).toBeTruthy()
    const confirm = within(dialog).getByRole("button", { name: "Restore" })
    expect(confirm.getAttribute("aria-disabled")).toBe("true")
    expect(asButton(confirm).disabled).toBe(false)
    // Clicking confirm while locked does not submit POST /restore.
    fireEvent.click(confirm)
    expect(screen.getByRole("alertdialog")).toBeTruthy()

    // Close the dialog so page-level triggers become accessible again and verify aria-disabled="true".
    fireEvent.click(within(dialog).getByRole("button", { name: "Cancel" }))
    await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull())
    expect(screen.getByRole("button", { name: /back up now/i }).getAttribute("aria-disabled")).toBe("true")
  })
})
