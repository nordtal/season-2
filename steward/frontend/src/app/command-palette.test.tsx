import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react"
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"
import { resetDrafts, setDraftValue } from "@/lib/drafts"

import { CommandPalette } from "@/app/command-palette"
import { GERMAN_BACKUP_SYNONYM } from "@/app/run-search-terms"
import {
  useConfigs,
  useDocuments,
  useMessageExamples,
  useMessageSyntax,
  useMessageTexts,
  usePluginFilesOf,
  useRuns,
  useServices,
  useTopology,
  useTranslationBlocks,
  useTranslationSearch,
} from "@/lib/queries"
import { usePeoplePage, usePaymentsPage } from "@/lib/queries-access"
import { useAnnouncements } from "@/lib/queries-announcements"
import { useNpcs } from "@/lib/queries-npcs"
import { NETWORK_MAP, queryResult } from "@/lib/query-fixtures"
import { documents, view } from "@/pages/translations.fixtures"
import { locationOf } from "@/lib/setting-fixtures"
import { takePendingTextJump } from "@/lib/settings-search"
import type {
  MessageEntry,
  MessageTexts,
  ConfigLocation,
  PluginFile,
  Run,
  ServiceTable,
  TranslationHit,
} from "@/lib/api"

const navigateSpy = vi.fn<(options: Record<string, unknown>) => void>()
vi.mock("@tanstack/react-router", () => ({ useNavigate: () => navigateSpy }))

vi.mock("@/lib/queries", () => ({
  useRuns: vi.fn<typeof useRuns>(),
  useConfigs: vi.fn<typeof useConfigs>(),
  useMessageTexts: vi.fn<typeof useMessageTexts>(),
  useTopology: vi.fn<typeof useTopology>(),
  useServices: vi.fn<typeof useServices>(),
  usePluginFilesOf: vi.fn<typeof usePluginFilesOf>(),
  useTranslationBlocks: vi.fn<typeof useTranslationBlocks>(),
  useTranslationSearch: vi.fn<typeof useTranslationSearch>(),
  useDocuments: vi.fn<typeof useDocuments>(),
  useMessageSyntax: vi.fn<typeof useMessageSyntax>(),
  useMessageExamples: vi.fn<typeof useMessageExamples>(),
}))

vi.mock("@/lib/queries-npcs", () => ({
  useNpcs: vi.fn<typeof useNpcs>(),
}))

vi.mock("@/lib/queries-access", () => ({
  usePeoplePage: vi.fn<typeof usePeoplePage>(),
  usePaymentsPage: vi.fn<typeof usePaymentsPage>(),
}))

vi.mock("@/lib/queries-announcements", () => ({
  useAnnouncements: vi.fn<typeof useAnnouncements>(),
}))

beforeEach(() => {
  vi.mocked(useRuns).mockReturnValue(queryResult([]))
  vi.mocked(usePeoplePage).mockReturnValue(
    queryResult({ items: [], total: 0, adminNames: {}, revocableBranchSizes: {}, openPaymentDeadlines: {} }),
  )
  vi.mocked(usePaymentsPage).mockReturnValue(
    queryResult({
      items: [],
      total: 0,
      totals: { openCount: 0, overdueCount: 0, paidCount: 0, paidCents: 0, donationCents: 0, requestedCents: 0 },
    }),
  )
  vi.mocked(useAnnouncements).mockReturnValue(
    queryResult({ drafts: [], sent: [], templates: [], languages: ["en"], defaultChannels: {}, globals: {} }),
  )
  vi.mocked(useNpcs).mockReturnValue(queryResult([]))
  vi.mocked(useConfigs).mockReturnValue(queryResult([]))
  oneBundle([])
  vi.mocked(useTopology).mockReturnValue(queryResult(NETWORK_MAP))
  vi.mocked(useServices).mockReturnValue(queryResult(services([])))
  vi.mocked(usePluginFilesOf).mockReturnValue([])
  vi.mocked(useTranslationBlocks).mockReturnValue(queryResult({ blocks: [], languages: ["en", "de"] }))
  vi.mocked(useTranslationSearch).mockReturnValue(queryResult([]))
  vi.mocked(useDocuments).mockReturnValue(queryResult({ documents: [], globals: {}, languages: ["en", "de"] }))
  vi.mocked(useMessageSyntax).mockReturnValue(queryResult({ tones: {}, kinds: {} }))
  vi.mocked(useMessageExamples).mockReturnValue(queryResult({}))
})

afterEach(() => {
  cleanup()
  window.innerWidth = 1024
  navigateSpy.mockClear()
  vi.mocked(useRuns).mockReset()
  vi.mocked(useNpcs).mockReset()
  vi.mocked(useConfigs).mockReset()
  vi.mocked(useMessageTexts).mockReset()
  vi.mocked(useTopology).mockReset()
  vi.mocked(useServices).mockReset()
  vi.mocked(usePluginFilesOf).mockReset()
  vi.mocked(useTranslationSearch).mockReset()
  vi.mocked(useDocuments).mockReset()
})

const searchInput = () => screen.queryByPlaceholderText("Search pages, runs, settings…")

function nonNull<T>(value: T | null, what: string): T {
  if (value === null) throw new Error(`expected ${what}`)
  return value
}

function ctrlK(target: Element | Document) {
  fireEvent.keyDown(target, { key: "k", ctrlKey: true })
}

function run(over: Partial<Run> = {}): Run {
  return {
    id: 91,
    scope: [],
    kind: "BACKUP",
    status: "FAILED",
    actorKind: "HOST",
    actorId: "",
    steps: [],
    summary: { saved: 0, services: 0, artefacts: 0, notes: [] },
    requested: "2026-09-16T04:45:00Z",
    scheduledFor: "2026-09-16T04:45:00Z",
    countdownEnd: "2026-09-16T04:45:00Z",
    moving: [],
    started: "2026-09-16T04:45:00Z",
    finished: "2026-09-16T04:46:12Z",
    ...over,
  }
}

async function search(query: string) {
  render(<CommandPalette />)
  ctrlK(document.body)
  const input = await waitFor(() => nonNull(searchInput(), "the search input"))
  fireEvent.change(input, { target: { value: query } })
  return input
}

function services(rows: ServiceTable["services"]): ServiceTable {
  return { services: rows, drift: { checkedAt: "2026-10-19T00:00:00Z", reached: true, unverifiable: [] } }
}

function oneGroup(location: ConfigLocation) {
  vi.mocked(useConfigs).mockReturnValue(queryResult([location]))
}

function messageEntry(over: Partial<MessageEntry> & { key: string }): MessageEntry {
  return {
    bundle: "smp",
    inBundle: true,
    texts: {},
    overrides: {},
    args: [],
    section: [],
    shown: [],
    limit: 0,
    ...over,
  }
}

function oneBundle(entries: MessageEntry[]) {
  const texts: MessageTexts = {
    texts: entries.map((entry) => ({
      entry,
      path: "smp/smp",
      services: ["smp"],
      previews: {},
      status: { changed: false, missing: false, identical: false, fallenBack: false, languages: {} },
    })),
    globals: [],
    languages: [],
    colours: {},
    places: {},
    uses: {},
    revisions: {},
  }
  vi.mocked(useMessageTexts).mockReturnValue(queryResult(texts))
}

function accessFile() {
  oneGroup(locationOf("discord-bot/access", { "donor-role": "Donor" }))
}

function paletteItems(): string[] {
  return Array.from(document.querySelectorAll("[cmdk-item]")).map((row) => (row.textContent ?? "").trim())
}

function twoServicesWithTheSameSetting() {
  vi.mocked(useConfigs).mockReturnValue(queryResult([locationOf("smp/distances"), locationOf("limbo/distances")]))
}

describe("CommandPalette - unsaved drafts", () => {
  it("lists every unsaved draft first and opens the page that edits it", async () => {
    setDraftValue("smp/border", "start-border-diameter", 400)
    render(<CommandPalette />)
    ctrlK(document.body)

    const group = await screen.findByRole("group", { name: "Unsaved (1)" })
    fireEvent.click(within(group).getByText("Border"))
    expect(navigateSpy).toHaveBeenCalledWith({ to: "/services/smp" })
    resetDrafts()
  })
})

describe("CommandPalette - Ctrl+K", () => {
  it("opens on Ctrl+K when nobody is typing", async () => {
    render(<CommandPalette />)
    expect(searchInput()).toBeNull()
    ctrlK(document.body)
    await waitFor(() => expect(searchInput()).not.toBeNull())
  })

  it("opens on Cmd+K as well, so the label the interface prints is a courtesy", async () => {
    render(<CommandPalette />)
    fireEvent.keyDown(document.body, { key: "k", metaKey: true })
    await waitFor(() => expect(searchInput()).not.toBeNull())
  })

  it("leaves a plain k alone", () => {
    render(<CommandPalette />)
    fireEvent.keyDown(document.body, { key: "k" })
    expect(searchInput()).toBeNull()
  })

  it.each(["INPUT", "TEXTAREA", "SELECT"])("opens from inside a focused %s", async (tag) => {
    render(<CommandPalette />)
    const field = document.createElement(tag.toLowerCase())
    document.body.append(field)
    ctrlK(field)
    await waitFor(() => expect(searchInput()).not.toBeNull())
    field.remove()
  })

  it("leaves Ctrl+K to a field that handles it itself", () => {
    render(<CommandPalette />)
    const field = document.createElement("input")
    field.addEventListener("keydown", (event) => event.preventDefault())
    document.body.append(field)
    ctrlK(field)
    expect(searchInput()).toBeNull()
    field.remove()
  })

  it("opens right after Escape closed a dialog that is still animating out", async () => {
    render(<CommandPalette />)
    const closing = document.createElement("div")
    closing.setAttribute("role", "dialog")
    closing.setAttribute("data-state", "closed")
    document.body.append(closing)
    ctrlK(document.body)
    await waitFor(() => expect(searchInput()).not.toBeNull())
    closing.remove()
  })

  it("closes again on Ctrl+K in its own input, which is the one typing that counts", async () => {
    render(<CommandPalette />)
    ctrlK(document.body)
    await waitFor(() => expect(searchInput()).not.toBeNull())
    const input = nonNull(searchInput(), "the search input")
    ctrlK(input)
    await waitFor(() => expect(searchInput()).toBeNull())
  })
})

describe("CommandPalette - finding a run", () => {
  it("still finds a page by its title", async () => {
    await search("operations")
    expect(screen.queryByText("Updates & Backups")).not.toBeNull()
  })

  it("finds and navigates to the Account page", async () => {
    await search("account")
    fireEvent.click(await screen.findByRole("option", { name: "Account" }))
    expect(navigateSpy).toHaveBeenCalledWith({ to: "/account" })
  })

  it("names a service once, not again as its route's parameter", async () => {
    await search("smp")
    expect(paletteItems()).toContain("SMP")
  })

  it('finds the failed backup run on "report"', async () => {
    vi.mocked(useRuns).mockReturnValue(queryResult([run()]))
    await search("report")
    expect(screen.queryByText(/Run #91/)).not.toBeNull()
  })

  it("takes German with it: the German synonym on the backup entry finds the same run", async () => {
    vi.mocked(useRuns).mockReturnValue(queryResult([run()]))
    await search(GERMAN_BACKUP_SYNONYM)
    expect(screen.queryByText(/Run #91/)).not.toBeNull()
  })

  it("makes a run findable by its outcome, not only by its kind", async () => {
    vi.mocked(useRuns).mockReturnValue(queryResult([run({ id: 12, kind: "UPDATE", status: "FAILED" })]))
    await search("failed")
    expect(screen.queryByText(/Run #12/)).not.toBeNull()
  })

  it("makes a run findable by its kind, e.g. a restart", async () => {
    vi.mocked(useRuns).mockReturnValue(queryResult([run({ id: 7, kind: "RESTART", status: "DONE" })]))
    await search("restart")
    expect(screen.queryByText(/Run #7/)).not.toBeNull()
  })

  it('selecting a run entry navigates to that run, not to "latest"', async () => {
    vi.mocked(useRuns).mockReturnValue(queryResult([run({ id: 91 })]))
    await search("report")
    const item = await screen.findByText(/Run #91/)
    fireEvent.click(item)
    expect(navigateSpy).toHaveBeenCalledWith({
      to: "/runs/$id",
      params: { id: "91" },
    })
  })
})

describe("CommandPalette - finding a setting", () => {
  it("finds a setting by its label and names the service it belongs to", async () => {
    oneGroup(locationOf("steward/web"))

    await search("public url")

    expect(screen.queryByText("Public URL")).not.toBeNull()
    expect(screen.queryByText(/Steward/)).not.toBeNull()
  })

  it("finds a setting by its current value", async () => {
    oneGroup(locationOf("steward/web", { "public-url": "http://steward:8081" }))

    await search("8081")

    expect(screen.queryByText("Public URL")).not.toBeNull()
  })

  it("never finds a secret or unknown key by its value, even when it is the only thing typed", async () => {
    const token = "super-secret-bunq-key"
    oneGroup(locationOf("steward/steward", { "api-key": token }))

    await search(token)

    expect(screen.queryByText("API key")).toBeNull()
  })

  it("still finds a non-secret setting in the same group by its label", async () => {
    oneGroup(locationOf("steward/steward"))

    await search("check interval")

    expect(screen.queryByText(/payment check interval/i)).not.toBeNull()
  })

  it("shows nothing before anything is typed - not hundreds of settings on open", async () => {
    oneGroup(locationOf("steward/web"))

    render(<CommandPalette />)
    ctrlK(document.body)
    await waitFor(() => expect(searchInput()).not.toBeNull())

    expect(screen.queryByText("Public URL")).toBeNull()
  })

  it("keeps the trailing grey column off a phone entirely", async () => {
    /** The path is hidden below 640px. jsdom checks the classes only. */
    oneGroup(locationOf("steward/web"))

    await search("public url")
    await screen.findByText("Public URL")

    const trailing = document.querySelectorAll('[data-slot="command-shortcut"]')
    expect(trailing.length).toBeGreaterThan(0)
    for (const column of trailing) {
      expect(column.className).toContain("hidden")
      expect(column.className).toContain("sm:block")
    }
  })

  it("names every group above a nested setting, so two settings called X tell apart", async () => {
    oneGroup(locationOf("smp/border"))

    await search("border centre")

    const trails = await screen.findAllByRole("list")
    const places = trails.map((trail) =>
      within(trail)
        .getAllByRole("listitem")
        .map((place) => place.textContent.trim()),
    )
    expect(places.filter((trail) => trail.join("/") === "SMP/Border/Border centre")).toHaveLength(2)
    expect(document.body.textContent).not.toContain("›")
  })

  it("selecting a hit of the network's settings navigates to the proxy's settings, where they are", async () => {
    oneGroup(locationOf("network/players"))

    await search("maximum players")
    fireEvent.click(await screen.findByText("Maximum players"))

    expect(navigateSpy).toHaveBeenCalledWith({
      to: "/network",
      search: { tab: "settings", file: "topic:season", field: "network/players:max-players" },
    })
  })

  it("selecting the hit of a record's field opens the first record's field", async () => {
    oneGroup(locationOf("smp/wheel"))

    await search("draw weight")
    fireEvent.click(await screen.findByText("Draw weight"))

    expect(navigateSpy).toHaveBeenCalledWith({
      to: "/services/$name",
      params: { name: "smp" },
      search: { tab: "settings", file: "topic:wheel", field: "smp/wheel:wheel-prizes.0.weight" },
    })
  })

  it("selecting an NPC setting hit opens dialogue defaults at that field", async () => {
    oneGroup(locationOf("network/npc-dialogue"))

    await search("typing speed")
    fireEvent.click(await screen.findByText("Typing speed"))

    expect(navigateSpy).toHaveBeenCalledWith({
      to: "/npcs",
      search: { tab: "defaults", field: "network/npc-dialogue:typing-speed" },
    })
  })

  it("selecting a Steward setting hit navigates to /system instead of /services/steward", async () => {
    oneGroup(locationOf("steward/web"))

    await search("public url")
    fireEvent.click(await screen.findByText("Public URL"))

    expect(navigateSpy).toHaveBeenCalledWith({
      to: "/system",
      search: { tab: "settings", file: "topic:steward-web", field: "steward/web:public-url" },
    })
  })

  it("routes each setting to its one home: alerts to Journal, backups to Backups, games to their service", async () => {
    oneGroup(locationOf("steward/alerts"))
    await search("disk usage")
    fireEvent.click(await screen.findByText("Disk usage alert threshold"))
    expect(navigateSpy).toHaveBeenLastCalledWith({
      to: "/journal",
      search: { tab: "alerts", field: "steward/alerts:disk-percent" },
    })

    cleanup()
    oneGroup(locationOf("network/backup"))
    await search("share of disk")
    fireEvent.click(await screen.findByText("Backup share of disk"))
    expect(navigateSpy).toHaveBeenLastCalledWith({
      to: "/operations",
      search: { tab: "storage", field: "network/backup:budget-percent" },
    })

    cleanup()
    oneGroup(locationOf("smp/distances"))
    await search("view distance")
    fireEvent.click(await screen.findByText("View distance"))
    expect(navigateSpy).toHaveBeenLastCalledWith({
      to: "/services/$name",
      params: { name: "smp" },
      search: { tab: "settings", file: "topic:worlds", field: "smp/distances:view-distance" },
    })
  })

  it('searching "alerts" returns both Journal and Alerts settings and routes Alerts hits to the Journal', async () => {
    oneGroup(locationOf("steward/alerts"))
    await search("alerts")

    expect(screen.queryByText("Nothing found.")).toBeNull()
    expect(screen.queryByRole("option", { name: "Journal" })).not.toBeNull()
    const diskHit = await screen.findByText("Disk usage alert threshold")
    fireEvent.click(diskHit)

    expect(navigateSpy).toHaveBeenCalledWith({
      to: "/journal",
      search: { tab: "alerts", field: "steward/alerts:disk-percent" },
    })
  })

  it("splits one group between homes: the bunq poll on Payments, the update time on Updates", async () => {
    oneGroup(locationOf("steward/steward"))
    await search("update")
    const hits = await screen.findAllByRole("option")
    const updateAt = hits.find((hit) => hit.getAttribute("data-value")?.includes("update.at"))
    fireEvent.click(nonNull(updateAt ?? null, "the update time hit"))
    expect(navigateSpy).toHaveBeenLastCalledWith({
      to: "/operations",
      search: { tab: "storage", field: "steward/steward:update.at" },
    })
  })

  it("lists only changed or pinned settings after a filter token", async () => {
    oneGroup(locationOf("steward/alerts", { "disk-percent": 70 }))
    await search("is:changed")
    expect(await screen.findByText("Disk usage alert threshold")).toBeTruthy()
    expect(screen.queryByText("Memory usage")).toBeNull()
    expect(screen.queryByRole("option", { name: "Journal" })).toBeNull()
  })
})

describe("CommandPalette - finding a plugin's file", () => {
  const luckPerms: PluginFile = {
    service: "smp",
    plugin: "LuckPerms",
    name: "LuckPerms",
    path: "yaml-storage/groups/default.yml",
    size: 10,
    readable: true,
    writable: true,
  }

  it("finds it by its plugin's name and opens it on the service's settings tab", async () => {
    vi.mocked(useServices).mockReturnValue(
      queryResult(
        services([
          {
            service: "smp",
            containerId: "c",
            state: "running",
            hasConsole: true,
            group: "game",
            inTopology: true,
            drift: "UP_TO_DATE",
            hasPlugins: true,
          },
        ]),
      ),
    )
    vi.mocked(usePluginFilesOf).mockReturnValue([queryResult({ service: "smp", mounted: true, files: [luckPerms] })])

    await search("luckperms")
    fireEvent.click(await screen.findByText("LuckPerms"))

    expect(vi.mocked(usePluginFilesOf)).toHaveBeenCalledWith(["smp"], true)
    expect(navigateSpy).toHaveBeenCalledWith({
      to: "/services/$name",
      params: { name: "smp" },
      search: { tab: "settings", file: "plugin:smp:LuckPerms/yaml-storage/groups/default.yml" },
    })
  })

  it("opens proxy plugin files on /network instead of /services/proxy", async () => {
    const proxyPlugin: PluginFile = {
      service: "proxy",
      plugin: "MiniMOTD",
      name: "MiniMOTD",
      path: "main.conf",
      size: 10,
      readable: true,
      writable: true,
    }
    vi.mocked(useServices).mockReturnValue(
      queryResult(
        services([
          {
            service: "proxy",
            containerId: "p",
            state: "running",
            hasConsole: true,
            group: "network",
            inTopology: true,
            drift: "UP_TO_DATE",
            hasPlugins: true,
          },
        ]),
      ),
    )
    vi.mocked(usePluginFilesOf).mockReturnValue([
      queryResult({ service: "proxy", mounted: true, files: [proxyPlugin] }),
    ])

    await search("minimotd")
    fireEvent.click(await screen.findByText("MiniMOTD"))

    expect(navigateSpy).toHaveBeenCalledWith({
      to: "/network",
      search: { tab: "settings", file: "plugin:proxy:MiniMOTD/main.conf" },
    })
  })
})

const DOCUMENTS = documents([view({ name: "payment-link", title: "Payment link", area: "Shop" }, { parts: [] })], {
  languages: ["en", "de"],
})

function found(hits: TranslationHit[]) {
  vi.mocked(useTranslationSearch).mockReturnValue(queryResult(hits))
}

const textHit = (over: Partial<TranslationHit> = {}): TranslationHit => ({
  kind: "TEXT",
  id: "smp/grave.decay.announce",
  language: "en",
  field: "TEXT",
  exact: false,
  text: "Your grave decays in {minutes, plural, one {# minute} other {# minutes}}.",
  ...over,
})

describe("CommandPalette - finding a translation", () => {
  const grave = messageEntry({
    texts: { en: ["Your grave decays in {minutes, plural, one {# minute} other {# minutes}}."], de: ["de-marker"] },
    key: "grave.decay.announce",
    section: ["Graves"],
    args: [{ name: "minutes", kind: "number", global: false, example: "5", action: false }],
  })

  it("lists what the server found in a group of its own, with its path, language and rendered text", async () => {
    oneBundle([grave, messageEntry({ key: "dm.granted", bundle: "admin", format: "DISCORD_MARKDOWN" })])
    found([textHit()])

    await search("decyas")

    expect(vi.mocked(useTranslationSearch)).toHaveBeenLastCalledWith("decyas", true)
    const group = screen.getByRole("group", { name: "Translations" })
    expect(group.textContent).toContain("Announce")
    expect(
      within(group)
        .getAllByRole("listitem")
        .map((place) => place.textContent.trim()),
    ).toEqual(["In game", "Graves", "Decay"])
    expect(group.textContent).toContain("EN")
    expect(group.textContent).toContain("Your grave decays in 5 minutes.")
    expect(group.textContent).not.toContain("plural")
    expect(screen.queryByText("Nothing found.")).toBeNull()
  })

  it("keeps the server's order and every hit, even one that no word of the query spells", async () => {
    oneBundle([grave, messageEntry({ key: "grave.robbed", texts: { en: ["Robbed"] } })])
    found([textHit({ id: "smp/grave.robbed", text: "Robbed" }), textHit()])

    await search("zzz")

    const rows = Array.from(screen.getByRole("group", { name: "Translations" }).querySelectorAll("[cmdk-item]"))
    expect(rows.map((row) => row.textContent)).toEqual([
      expect.stringContaining("Robbed"),
      expect.stringContaining("Announce"),
    ])
  })

  it("selects the first hit when the server's answer comes after the typing, so Enter opens it", async () => {
    oneBundle([grave])
    const palette = render(<CommandPalette />)
    ctrlK(document.body)
    const input = await waitFor(() => nonNull(searchInput(), "the search input"))
    fireEvent.change(input, { target: { value: "zzz" } })
    found([textHit({ language: "de", text: "de-marker" })])
    palette.rerender(<CommandPalette />)

    const first = screen.getByRole("group", { name: "Translations" }).querySelector("[cmdk-item]")
    await waitFor(() => expect(first?.getAttribute("aria-selected")).toBe("true"))
    fireEvent.keyDown(input, { key: "Enter" })

    expect(takePendingTextJump()).toEqual({ id: "smp/grave.decay.announce", language: "de" })
  })

  it("opens a text in the language it was found in", async () => {
    oneBundle([grave])
    found([textHit({ language: "de", text: "de-marker" })])

    await search("marker")
    fireEvent.click(await screen.findByText("Announce"))

    expect(navigateSpy).toHaveBeenCalledWith({ to: "/translations", search: {} })
    expect(takePendingTextJump()).toEqual({ id: "smp/grave.decay.announce", language: "de" })
  })

  it("finds a document by its title and opens it in the language of the hit", async () => {
    oneBundle([])
    vi.mocked(useDocuments).mockReturnValue(queryResult(DOCUMENTS))
    found([
      {
        kind: "DOCUMENT",
        id: "discord/payment-link",
        language: "de",
        field: "NAME",
        exact: true,
        text: "de-marker {amount}",
      },
    ])

    await search("payment link")
    fireEvent.click(await screen.findByText("Payment link"))

    expect(takePendingTextJump()).toEqual({ id: "document:discord/payment-link", language: "de" })
  })

  it("asks nothing before anything is typed", async () => {
    oneBundle([grave])
    found([])

    render(<CommandPalette />)
    ctrlK(document.body)
    await waitFor(() => expect(searchInput()).not.toBeNull())

    expect(vi.mocked(useTranslationSearch)).toHaveBeenLastCalledWith("", true)
    expect(screen.queryByRole("group", { name: "Translations" })).toBeNull()
  })
})

/** `cmdk` gives its `role="combobox"` no placeholder name, so the field has its own label. */
describe("CommandPalette - the input says what it is", () => {
  it("is findable by role and name, not only by its placeholder", async () => {
    render(<CommandPalette />)
    ctrlK(document.body)
    await waitFor(() => expect(searchInput()).not.toBeNull())

    expect(screen.getByRole("combobox", { name: "Search pages, runs, settings" })).toBe(searchInput())
  })
})

describe("CommandPalette - what an exact name outranks", () => {
  it("puts the setting named Donor above the service pages that only fuzzily contain those letters", async () => {
    accessFile()

    await search("Donor")

    const rows = paletteItems()
    const donor = rows.findIndex((row) => row.startsWith("Donor"))
    expect(donor).toBeGreaterThanOrEqual(0)
    const firstService = rows.findIndex((row) => /^(smp|limbo|postgres|caddy)/.test(row))
    expect(donor).toBeLessThan(firstService === -1 ? rows.length : firstService)
    expect(donor).toBe(0)
  })
})

/**
 * cmdk treats two rows with the same search text as two rows, so pointing at one highlights only that one.
 */
describe("CommandPalette - one row lights up, not every row that reads alike", () => {
  it("draws both hits, because they are two different settings in two different services", async () => {
    twoServicesWithTheSameSetting()

    await search("view distance")

    const rows = Array.from(document.querySelectorAll("[cmdk-item]"))
    expect(rows.length).toBe(2)
  })

  it("marks exactly one of them as selected", async () => {
    twoServicesWithTheSameSetting()

    await search("view distance")

    const selected = document.querySelectorAll('[cmdk-item][aria-selected="true"]')
    expect(selected.length).toBe(1)
  })
})

describe("CommandPalette - the shell is a sheet on a phone", () => {
  it("is a centred dialog on a desktop", async () => {
    window.innerWidth = 1024
    render(<CommandPalette />)
    ctrlK(document.body)

    const input = await waitFor(() => nonNull(searchInput(), "the search input"))
    expect(input.closest("[data-slot='dialog-content']")).not.toBeNull()
    expect(input.closest("[data-slot='drawer-content']")).toBeNull()
  })

  it("is a bottom sheet on a phone", async () => {
    window.innerWidth = 390
    render(<CommandPalette />)
    ctrlK(document.body)

    const input = await waitFor(() => nonNull(searchInput(), "the search input"))
    expect(input.closest("[data-slot='drawer-content']")).not.toBeNull()
    expect(input.closest("[data-slot='dialog-content']")).toBeNull()
  })

  it("takes the typing at once on a phone, and spans the sheet's full width", async () => {
    window.innerWidth = 390
    render(<CommandPalette />)
    ctrlK(document.body)

    const input = await waitFor(() => nonNull(searchInput(), "the search input"))
    await waitFor(() => expect(document.activeElement).toBe(input))
    // The dialog's width and offset classes apply to the desktop only. They would shrink and shift a sheet.
    const sheet = nonNull(input.closest("[data-slot='drawer-content']"), "the drawer content")
    const bare = sheet.className.split(/\s+/).filter((name) => !name.includes(":"))
    expect(
      bare.some((name) => name.startsWith("w-[") || name.startsWith("top-[") || name.startsWith("translate-")),
    ).toBe(false)
  })
})
