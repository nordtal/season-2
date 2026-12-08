import { cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { onSecondFactorRequired } from "@/lib/api"
import { clearDraft } from "@/lib/drafts"
import { asButton, asElement, asInput } from "@/lib/test-elements"
import { changesOf, configSaved, runSummary } from "@/lib/query-fixtures"
import { t } from "@/lib/texts"
import { documentOf } from "@/lib/setting-fixtures"
import {
  json,
  FILE,
  IDENTIFIER_PATTERN,
  backupConfig,
  run,
  saving,
  archive,
  backup,
  person,
  backend,
  draw,
  drawDetail,
} from "@/pages/backups.fixtures"

afterEach(() => {
  cleanup()
  clearDraft(FILE)
  onSecondFactorRequired(null)
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

/** The table row that names a file. */
const rowOf = async (file: string) => asElement((await screen.findByText(file)).closest("tr"))

describe("BackupsPage - the backup settings panel", () => {
  it("preserves the #backup-settings hash on the storage tab, scrolls to it, and allows switching tabs", async () => {
    vi.stubGlobal("fetch", backend({}))
    const scrollIntoView = vi.spyOn(Element.prototype, "scrollIntoView")
    const { history } = draw("?tab=storage#backup-settings")

    const section = (await screen.findByRole("region", { name: "Backup schedule" })).closest("#backup-settings")
    expect(section).toBeTruthy()
    await waitFor(() => expect(history.location.search).toBe("?tab=storage"))
    expect(history.location.hash).toBe("#backup-settings")
    expect(scrollIntoView).toHaveBeenCalled()
    fireEvent.mouseDown(screen.getByRole("tab", { name: "Updates" }), { button: 0 })

    await waitFor(() => expect(history.location.search).toBe(""))
    expect(screen.queryByRole("region", { name: "Backup schedule" })).toBeNull()
    scrollIntoView.mockRestore()
  })

  it("opens Updates from the older tab=available link even with a storage anchor", async () => {
    vi.stubGlobal("fetch", backend({}))
    const { history } = draw("?tab=available#backup-settings")

    await waitFor(() => expect(history.location.search).toBe(""))
    expect(screen.getByRole("tab", { name: "Updates" }).getAttribute("aria-selected")).toBe("true")
    expect(screen.queryByRole("region", { name: "Backup schedule" })).toBeNull()
  })

  it("opens Updates from the older tab=available link beside a storage field or OAuth result", async () => {
    vi.stubGlobal("fetch", backend({}))
    const { history } = draw("?tab=available&google=connected&field=keep-days")

    await waitFor(() => expect(history.location.search).toBe(""))
    expect(screen.getByRole("tab", { name: "Updates" }).getAttribute("aria-selected")).toBe("true")
  })

  it("opens Schedule & Storage for a settings field link that names no tab", async () => {
    vi.stubGlobal("fetch", backend({}))
    draw("?field=keep-days")

    expect(await screen.findByRole("region", { name: "Backup schedule" })).toBeTruthy()
    expect(screen.getByRole("tab", { name: "Schedule & Storage" }).getAttribute("aria-selected")).toBe("true")
  })

  it("scrolls to #backup-settings again once storage settings finish loading asynchronously", async () => {
    let releaseConfig!: () => void
    const configGate = new Promise<void>((resolve) => {
      releaseConfig = resolve
    })
    const base = backend({})
    vi.stubGlobal("fetch", async (url: string, init?: { method?: string; body?: string }) => {
      if (url === `/api/setting-groups/${FILE}`) {
        await configGate
      }
      return base(url, init)
    })
    const scrollIntoView = vi.spyOn(Element.prototype, "scrollIntoView")
    draw("?tab=storage#backup-settings")

    await waitFor(() => expect(document.getElementById("backup-settings")).not.toBeNull())
    await new Promise((resolve) => window.requestAnimationFrame(() => resolve(undefined)))
    scrollIntoView.mockClear()

    releaseConfig()
    await screen.findByLabelText(/^Daily/)

    await waitFor(() => expect(scrollIntoView).toHaveBeenCalled())
    scrollIntoView.mockRestore()
  })

  it("hoists Backups actions into OperationsHub PageHead without a redundant nested sub-header", async () => {
    vi.stubGlobal("fetch", backend({}))
    draw("?tab=backups")

    const header = within(await screen.findByRole("banner"))
    expect(header.getByRole("button", { name: "Back up now" })).toBeTruthy()
    expect(header.getByRole("button", { name: "Restore" })).toBeTruthy()
    expect(screen.queryAllByRole("banner")).toHaveLength(1)
    expect(screen.queryByRole("heading", { level: 2, name: "Backups" })).toBeNull()
  })

  it("reads schedule and retention out of network/backup", async () => {
    vi.stubGlobal("fetch", backend({}))
    draw("?tab=storage")

    const panel = within(await screen.findByRole("region", { name: "Backup schedule" }))
    expect(asInput(await panel.findByLabelText(/^Daily/)).value).toBe("14")
    const preview = await panel.findByText(/^Next run: /)
    expect(preview.textContent).toContain("4:45")
    fireEvent.change(panel.getByDisplayValue("04:45"), { target: { value: "06:45" } })
    expect(panel.getByText(/^Next run: .*6:45/)).toBeTruthy()
    expect(screen.queryByRole("button", { name: "Schedule" })).toBeNull()
    const workspace = document.querySelector('[data-slot="settings-workspace"]')
    expect(workspace).not.toBeNull()
    expect(workspace?.className).not.toContain("lg:h-settings-workspace")
  })

  it("saves a retention change into network/backup", async () => {
    let sent: unknown
    vi.stubGlobal(
      "fetch",
      backend({
        put: (body) => {
          sent = body
          return json(200, configSaved(backupConfig()))
        },
      }),
    )
    draw("?tab=storage")

    const panel = within(await screen.findByRole("region", { name: "Backup schedule" }))
    fireEvent.change(asInput(await panel.findByLabelText(/^Daily/)), { target: { value: "7" } })
    fireEvent.click(panel.getByRole("button", { name: "Save" }))

    await waitFor(() => expect(sent).toBeTruthy())
    expect(changesOf(sent)).toEqual({ "retention.daily": 7 })
  })

  it("warns when a backup time is set without any selected weekday", async () => {
    vi.stubGlobal("fetch", backend({}))
    draw("?tab=storage")

    const panel = within(await screen.findByRole("region", { name: "Backup schedule" }))
    fireEvent.click(await panel.findByRole("button", { name: "Mon" }))
    expect(panel.queryByText("Select a day to schedule backups.")).toBeNull()

    fireEvent.click(panel.getByRole("button", { name: "Thu" }))
    expect(panel.getByText("Select a day to schedule backups.")).toBeTruthy()

    fireEvent.click(panel.getByRole("button", { name: "Mon" }))
    expect(panel.queryByText("Select a day to schedule backups.")).toBeNull()
  })

  it("shows off status when backup time is blank and when weekly or monthly retention is zero", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        config: documentOf(
          "network/backup",
          {
            at: "",
            days: ["MONDAY"],
            retention: { daily: 0, weekly: 0, monthly: 0, "collapse-after-days": 3 },
          },
          "rev-1",
        ),
      }),
    )
    draw("?tab=storage")

    const panel = within(await screen.findByRole("region", { name: "Backup schedule" }))
    expect(await panel.findByText("Scheduled backups are off.")).toBeTruthy()
    expect(panel.getByText("Weekly retention is off.")).toBeTruthy()
    expect(panel.getByText("Monthly retention is off.")).toBeTruthy()
    expect(panel.getByRole("alert").textContent).toBe("Daily history must be at least 1.")
  })

  it("warns when stored backup days contain only unrecognized weekday names", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        config: documentOf(
          "network/backup",
          {
            at: "04:45",
            days: ["FUNDAY"],
            retention: { daily: 14, weekly: 8, monthly: 6, "collapse-after-days": 3 },
          },
          "rev-1",
        ),
      }),
    )
    draw("?tab=storage")

    const panel = within(await screen.findByRole("region", { name: "Backup schedule" }))
    expect(await panel.findByText("Select a day to schedule backups.")).toBeTruthy()
  })
})

describe("BackupsPage - the numbers it opens with", () => {
  it("shows real local backup disk capacity instead of not tracked", async () => {
    vi.stubGlobal("fetch", backend({}))
    draw()

    expect(await screen.findByText("Storage available")).toBeTruthy()
    expect(await screen.findByText(/free$/)).toBeTruthy()
    expect(screen.queryByText("not tracked")).toBeNull()
  })

  it("says there is no nightly clock rather than drawing a next run there is none of", async () => {
    vi.stubGlobal("fetch", backend({}))
    draw()

    expect(await screen.findByText("No nightly backup scheduled")).toBeTruthy()
  })

  it("combines archive contents and copy filters", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        backups: [backup({ offsite: true }), backup({ name: "nordtal-20260917T044500Z.dump", offsite: false })],
      }),
    )
    draw()
    expect(await screen.findByRole("button", { name: /^Archive actions for nordtal-s2_mc-smp/ })).toBeTruthy()
    fireEvent.click(screen.getByRole("button", { name: "Filters" }))
    fireEvent.click(await screen.findByRole("button", { name: "Database" }))
    await waitFor(() =>
      expect(screen.queryByRole("button", { name: /^Archive actions for nordtal-s2_mc-smp/ })).toBeNull(),
    )
    expect(screen.getByRole("button", { name: /^Archive actions for nordtal-/ })).toBeTruthy()
    fireEvent.click(screen.getByRole("button", { name: "Offsite" }))
    expect(await screen.findByText("No archives match these filters.")).toBeTruthy()
    expect(screen.getByRole("button", { name: "Filters 2" })).toBeTruthy()
  })

  it("renders the disk archives catalogue directly on the backups page", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        backups: [
          backup({
            runId: 41,
            volume: "nordtal-s2_mc-smp",
            stopVerified: false,
            offsite: true,
          }),
        ],
      }),
    )
    draw()

    expect(await screen.findByRole("link", { name: "Run #41" })).toBeTruthy()
    expect(screen.getByText("Server stop unverified")).toBeTruthy()
    expect(screen.getByRole("button", { name: "Filters" })).toBeTruthy()
    expect(
      screen.getByRole("button", { name: "Archive actions for nordtal-s2_mc-smp-20260917T044500Z.tar.zst" }),
    ).toBeTruthy()
  })
})

describe("BackupsPage - the runs table (items 2, 3, 4)", () => {
  it("requests and shows both backups and restores in the Runs tab", async () => {
    const fetchMock = backend({ runs: [run(), run({ id: 42, kind: "RESTORE", steps: [] })] })
    vi.stubGlobal("fetch", fetchMock)
    draw()
    fireEvent.mouseDown(await screen.findByRole("tab", { name: "Runs" }), { button: 0 })
    expect((await screen.findByRole("link", { name: "#42" })).getAttribute("href")).toBe("/runs/42")
    const url = fetchMock.mock.calls.find(([path]) => path.startsWith("/api/updates?"))?.[0]
    expect(new URL(url ?? "", window.location.origin).searchParams.getAll("kind")).toEqual([])
  })

  it("shows unified Result column instead of the old Volumes fraction", async () => {
    vi.stubGlobal("fetch", backend({}))
    draw("?tab=runs&kind=BACKUP")

    expect(await screen.findByRole("columnheader", { name: "Result" })).toBeTruthy()
    expect(screen.queryByText("Volumes")).toBeNull()
    expect(screen.queryByText("0 of 12")).toBeNull()
  })

  it("shows how many archives a run actually wrote in the Result column", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        runs: [
          run({
            stage: "DONE",
            steps: [
              saving("a", [archive("a-20260917T044500Z.tar.zst")]),
              saving("b", [archive("b-20260917T044500Z.tar.zst")]),
              saving("c", [], "FAILED"),
            ],
            summary: runSummary({ saved: 2 }),
          }),
        ],
      }),
    )
    draw("?tab=runs&kind=BACKUP")

    const row = (await screen.findByText("#41")).closest("tr")
    expect(row).not.toBeNull()
    expect(within(asElement(row)).getByText("2 archives saved")).toBeTruthy()
  })

  it("makes the whole row a link, not only the run number", async () => {
    vi.stubGlobal("fetch", backend({}))
    const { history } = draw("?tab=runs&kind=BACKUP")

    const row = asElement((await screen.findByText("#41")).closest("tr"))
    fireEvent.click(within(row).getByText(/2026/))

    await waitFor(() => expect(history.location.pathname).toBe("/runs/41"))
  })

  it("labels the column 'Initiated by' and never prints the raw Discord id", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        runs: [run({ actorKind: "PERSON", actorId: "300000000000000077" })],
        people: [person({ discordUsername: "hm.ally" })],
      }),
    )
    draw("?tab=runs&kind=BACKUP")

    expect(await screen.findByText("Initiated by")).toBeTruthy()
    expect(screen.queryByText("Requested by")).toBeNull()
    await screen.findByText("hm.ally")
    expect(document.body.textContent).not.toMatch(IDENTIFIER_PATTERN)
  })

  it("draws Steward itself for the nightly clock, not a blank person", async () => {
    vi.stubGlobal("fetch", backend({ runs: [run({ actorKind: "STEWARD" })] }))
    draw("?tab=runs&kind=BACKUP")

    expect(await screen.findByText("Steward")).toBeTruthy()
  })

  it("names the host for a run asked for through the installer", async () => {
    vi.stubGlobal("fetch", backend({ runs: [run({ actorKind: "HOST" })] }))
    draw("?tab=runs&kind=BACKUP")

    expect(await screen.findByText("Host")).toBeTruthy()
  })
})

describe("BackupsPage - the volumes panel is gone and archives read by volume", () => {
  it("heads a group of only partial files as incomplete, not as an earlier backup", async () => {
    vi.stubGlobal(
      "fetch",
      backend({ backups: [backup({ name: "nordtal-s2_mc-smp-20260917T044500Z.tar.zst.partial", partial: true })] }),
    )
    draw()

    expect(await screen.findByText(t("steward.backups.archive-group-partial"))).toBeTruthy()
    expect(screen.queryByText(t("steward.backups.archive-group-uncatalogued"))).toBeNull()
  })

  it("gives distinct dated headings when several uncatalogued archive groups exist", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        backups: [
          backup({ name: "nordtal-s2_mc-smp-20260917T044500Z.tar.zst", modified: "2026-09-17T04:45:00Z" }),
          backup({ name: "nordtal-s2_mc-smp-20260916T044500Z.tar.zst", modified: "2026-09-16T04:45:00Z" }),
        ],
      }),
    )
    draw()

    const headings = await screen.findAllByText(/^Uncatalogued archives \(/)
    expect(headings).toHaveLength(2)
    expect(new Set(headings.map((node) => node.textContent)).size).toBe(2)
  })

  it("draws no separate volumes panel - the run's own steps already carry that", async () => {
    vi.stubGlobal("fetch", backend({}))
    draw()
    await screen.findByText("Runs")

    expect(screen.queryByRole("heading", { name: "Volumes" })).toBeNull()
  })

  it("names an archive by its human-readable volume label, not by its file name", async () => {
    vi.stubGlobal("fetch", backend({}))
    draw()

    expect(await screen.findByRole("button", { name: /^Archive actions for nordtal-s2_mc-smp/ })).toBeTruthy()
    expect(screen.queryByText("nordtal-s2_mc-smp")).toBeNull()
    expect(screen.queryByText("nordtal-s2_mc-smp-20260917T044500Z.tar.zst")).toBeNull()
  })
})

describe("BackupRunDetailPage - a run's own archives, downloadable (item 6)", () => {
  it("lists the archives the run saved, each one on the disk downloadable", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        runs: [
          run({
            steps: [
              saving("nordtal-s2_mc-smp", [archive("nordtal-s2_mc-smp-20260917T044505Z.tar.zst")]),
              {
                ...saving("nordtal", [archive("nordtal-20260917T044550Z.dump", { volume: "nordtal" })]),
                step: "DUMP_DATABASE",
              },
            ],
          }),
        ],
        backups: [
          backup({ name: "nordtal-s2_mc-smp-20260917T044505Z.tar.zst", modified: "2026-09-17T04:45:05Z" }),
          backup({ name: "nordtal-20260917T044550Z.dump", modified: "2026-09-17T04:45:50Z" }),
          backup({ name: "nordtal-s2_mc-smp-20260918T044500Z.tar.zst", modified: "2026-09-18T04:45:00Z" }),
        ],
      }),
    )
    drawDetail("41")

    await screen.findByText("nordtal-s2_mc-smp-20260917T044505Z.tar.zst")
    expect(await screen.findByText("nordtal-20260917T044550Z.dump")).toBeTruthy()
    expect(screen.queryByText("nordtal-s2_mc-smp-20260918T044500Z.tar.zst")).toBeNull()

    const download = vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(function (
      this: HTMLAnchorElement,
    ) {
      expect(this.getAttribute("href")).toBe("/api/backups/nordtal-s2_mc-smp-20260917T044505Z.tar.zst/download")
      expect(this.download).toBe("nordtal-s2_mc-smp-20260917T044505Z.tar.zst")
    })
    const fetch = vi.mocked(globalThis.fetch)
    fetch.mockResolvedValueOnce(json(403, { code: "SECOND_FACTOR_REQUIRED" }))
    fetch.mockResolvedValueOnce(new Response(null, { status: 204 }))
    const verify = vi.fn<() => Promise<void>>(async () => expect(download).not.toHaveBeenCalled())
    onSecondFactorRequired(verify)

    fireEvent.click(screen.getByLabelText("Download nordtal-s2_mc-smp-20260917T044505Z.tar.zst"))

    await waitFor(() => expect(download).toHaveBeenCalledTimes(1))
    expect(fetch.mock.calls.filter(([url]) => url === "/api/step-up")).toHaveLength(2)
    expect(verify).toHaveBeenCalledTimes(1)
  })

  it("marks an archive pruned since with its rule, and one gone from the disk as missing", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        runs: [
          run({
            steps: [
              saving("nordtal-s2_mc-smp", [
                archive("nordtal-s2_mc-smp-20260917T044505Z.tar.zst", { rule: "RETENTION" }),
                archive("nordtal-s2_mc-limbo-20260917T044505Z.tar.zst"),
              ]),
              {
                ...saving("", []),
                step: "PRUNE",
                service: undefined,
                pruned: [archive("nordtal-s2_mc-smp-20260910T044500Z.tar.zst", { rule: "OVER_BUDGET" })],
              },
            ],
          }),
        ],
        backups: [],
      }),
    )
    drawDetail("41")

    expect(
      within(await rowOf("nordtal-s2_mc-smp-20260917T044505Z.tar.zst")).getByText("pruned, no retention rule kept it"),
    ).toBeTruthy()
    expect(
      within(await rowOf("nordtal-s2_mc-limbo-20260917T044505Z.tar.zst")).getByText("Not found on disk"),
    ).toBeTruthy()
    expect(
      within(await rowOf("nordtal-s2_mc-smp-20260910T044500Z.tar.zst")).getByText("pruned, over the disk budget"),
    ).toBeTruthy()
    expect(screen.queryByLabelText(/^Download /)).toBeNull()
  })

  it("leads back to the unified Runs tab", async () => {
    vi.stubGlobal("fetch", backend({ runs: [run({ steps: [] })], backups: [] }))
    drawDetail("41")

    const back = await screen.findByRole("link", { name: "Runs" })
    expect(back.getAttribute("href")).toBe("/operations?tab=runs")
  })

  it("says so when no run matches the id, rather than drawing an empty page", async () => {
    vi.stubGlobal("fetch", backend({ runs: [] }))
    drawDetail("999")

    expect(await screen.findByText(/There is no request 999/)).toBeTruthy()
  })

  it("reads its one run by id, so a run older than the list's limit has its page", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        runs: [],
        one: [
          run({ id: 3, steps: [saving("nordtal-s2_mc-smp", [archive("nordtal-s2_mc-smp-20250101T044500Z.tar.zst")])] }),
        ],
        backups: [],
      }),
    )
    drawDetail("3")

    expect(await screen.findByText("nordtal-s2_mc-smp-20250101T044500Z.tar.zst")).toBeTruthy()
  })

  it("draws a running backup's stages as the update run's page does", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        runs: [
          run({
            status: "RUNNING",
            stage: "BACKING_UP",
            finished: null,
            steps: [saving("nordtal-s2_mc-smp", [archive("nordtal-s2_mc-smp-20260917T044505Z.tar.zst")])],
          }),
        ],
        backups: [],
      }),
    )
    drawDetail("41")

    const stage = await screen.findByRole("button", { name: "Backup" })
    expect(screen.getByRole("heading", { name: "Stages" })).toBeTruthy()
    expect(within(stage.parentElement!).getByText("1 archive saved")).toBeTruthy()
    fireEvent.click(stage)
    expect(screen.getByText("Save nordtal-s2_mc-smp")).toBeTruthy()
  })

  it("says a run that saved archives without catalogue rows wrote archives the catalogue does not list", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        runs: [
          run({
            status: "DONE",
            stage: "DONE",
            steps: [saving("nordtal-s2_mc-smp", [])],
            summary: runSummary({ saved: 1 }),
          }),
        ],
        backups: [],
      }),
    )
    drawDetail("41")

    expect(await screen.findByText("This run created archives that are not in the catalogue")).toBeTruthy()
  })

  it("says a running backup has written no archive yet", async () => {
    vi.stubGlobal(
      "fetch",
      backend({ runs: [run({ status: "RUNNING", stage: "PLANNED", finished: null, steps: [] })], backups: [] }),
    )
    drawDetail("41")

    expect(await screen.findByText("No archive created yet")).toBeTruthy()
  })

  it("says a run whose saves all failed wrote no archive", async () => {
    vi.stubGlobal("fetch", backend({ runs: [run()], backups: [] }))
    drawDetail("41")

    expect(await screen.findByText("This run created no archive")).toBeTruthy()
  })

  it("names a failed catalogue in the archives panel instead of waiting on it", async () => {
    vi.stubGlobal("fetch", backend({ backupsDown: true }))
    drawDetail("41")

    expect(await screen.findByText(/The catalogue is not readable/)).toBeTruthy()
  })

  it("uses the common route for a restart", async () => {
    vi.stubGlobal("fetch", backend({ runs: [run({ kind: "RESTART", steps: [] })], backups: [] }))
    const router = drawDetail("41")

    expect(await screen.findByRole("heading", { name: "Run #41" })).toBeTruthy()
    expect(router.state.location.pathname).toBe("/runs/41")
  })
})

describe("BackupsPage - what moved here from Operations", () => {
  it("offers a backup by hand", async () => {
    vi.stubGlobal("fetch", backend({}))
    draw()

    expect(await screen.findByRole("button", { name: /back up now/i })).toBeTruthy()
  })

  it("asks for a restore run only once what it replaces is typed back", async () => {
    const fetchMock = backend({ backups: [backup({ restoresInto: "nordtal-s2_mc-smp" })] })
    vi.stubGlobal("fetch", fetchMock)
    draw()

    fireEvent.click(await screen.findByRole("button", { name: "Restore" }))
    fireEvent.keyDown(await screen.findByRole("combobox", { name: "Target" }), { key: "Enter" })
    fireEvent.click(await screen.findByRole("option", { name: "SMP" }))
    fireEvent.keyDown(screen.getByRole("combobox", { name: "Snapshot" }), { key: "Enter" })
    fireEvent.click(await screen.findByRole("option", { name: /2026.*GiB/ }))
    const dialog = screen.getByRole("alertdialog")
    const confirm = within(dialog).getByRole("button", { name: "Restore" })
    expect(asButton(confirm).disabled).toBe(true)

    fireEvent.change(within(dialog).getByLabelText(/Type/), { target: { value: "nordtal-s2_mc-smp-plugins" } })
    expect(asButton(confirm).disabled).toBe(true)
    fireEvent.change(within(dialog).getByLabelText(/Type/), { target: { value: "SMP" } })
    fireEvent.click(confirm)

    await waitFor(() => {
      const posted = fetchMock.mock.calls.filter((call) => call[1]?.method === "POST")
      expect(posted.map((call) => [call[0], JSON.parse(call[1]?.body ?? "")])).toEqual([
        ["/api/backups/nordtal-s2_mc-smp-20260917T044500Z.tar.zst/restore", { confirm: "SMP", backupFirst: true }],
      ])
    })
  })

  it("marks the archive of a volume that left the backup", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        backups: [
          backup({ restoresInto: "nordtal-s2_mc-smp" }),
          backup({
            name: "nordtal-s2_mc-proxy-20260917T044500Z.tar.zst",
            restoresInto: "nordtal-s2_mc-proxy",
            inBackup: false,
          }),
        ],
      }),
    )
    draw()

    fireEvent.click(await screen.findByRole("button", { name: "Restore" }))
    fireEvent.keyDown(await screen.findByRole("combobox", { name: "Target" }), { key: "Enter" })
    fireEvent.click(await screen.findByRole("option", { name: "Proxy" }))
    fireEvent.keyDown(screen.getByRole("combobox", { name: "Snapshot" }), { key: "Enter" })
    const left = await screen.findByRole("option", { name: /2026.*GiB/ })
    expect(left.textContent).toContain("No longer included in backups")
    expect(screen.getAllByRole("option")).toHaveLength(1)
  })

  it("offers no archive that is still being written", async () => {
    vi.stubGlobal("fetch", backend({ backups: [backup({ partial: true, name: "x.tar.zst.partial" })] }))
    draw()

    fireEvent.click(await screen.findByRole("button", { name: "Restore" }))
    expect(await screen.findByText("All archives are incomplete (.partial files).")).toBeTruthy()
  })
})
