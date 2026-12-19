import { tipOf } from "@/lib/test-elements"
import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { ServicePlugins } from "@/components/steward/plugins"
import { TooltipProvider } from "@/components/ui/tooltip"

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } })
}

const PLUGINS = {
  service: "smp",
  loader: "paper",
  gameVersion: "26.2",
  mounted: true,
  plugins: [
    {
      name: "SMP",
      running: true,
      removable: false,
      fileName: "smp-0.9.4.jar",
      release: "0.10.3",
      group: "nordtal",
      rank: 1,
    },
    {
      name: "packetevents",
      running: true,
      removable: false,
      fileName: "packetevents-spigot-2.13.0.jar",
      projectId: "HYKaKraK",
      pageUrl: "https://modrinth.com/plugin/packetevents",
      group: "preinstalled",
    },
    {
      name: "Chunky",
      running: true,
      removable: false,
      fileName: "Chunky-Bukkit-1.5.3.jar",
      projectId: "fALzjamp",
      pageUrl: "https://modrinth.com/plugin/chunky",
      group: "preinstalled",
    },
    {
      name: "Display Tags",
      running: true,
      removable: false,
      fileName: "papermc-display-tags-2.2.0.jar",
      group: "nordtal",
      rank: 0,
    },
    {
      name: "CoreProtect",
      running: false,
      removable: false,
      artifact: "coreprotect",
      projectId: "Lu3KuzdV",
      iconUrl: "https://cdn.modrinth.com/data/Lu3KuzdV/icon.png",
      pageUrl: "https://modrinth.com/plugin/coreprotect",
      group: "preinstalled",
    },
    {
      name: "JourneyMap",
      running: true,
      removable: true,
      fileName: "journeymap-1.0.jar",
      artifact: "journeymap",
      projectId: "lfHFW1mp",
      dataFolder: "journeymap",
      addedBy: { kind: "PERSON", person: "300000000000000077" },
      group: "added",
    },
  ],
}

const PREVIEW = {
  scope: ["smp"],
  evaluatedAt: "2026-09-24T00:00:00Z",
  resolvedAt: "2026-09-24T00:00:00Z",
  resolverRevision: "res-1",
  previewRevision: "prev-1",
  seasonPrerelease: false,
  coverage: "COMPLETE",
  hasWork: true,
  hasFailures: false,
  precondition: "plan-smp",
  items: [
    {
      workKey: "artifact:smp:packetevents",
      kind: "ARTIFACT",
      service: "smp",
      artifact: "packetevents",
      installed: "packetevents-spigot-2.13.0.jar",
      proposedFileName: "packetevents-spigot-2.14.0.jar",
      disposition: "READY",
      blockingReasons: [],
      lookupStatus: "OUTDATED",
    },
    {
      workKey: "artifact:smp:coreprotect",
      kind: "ARTIFACT",
      service: "smp",
      artifact: "coreprotect",
      proposed: "24.1",
      proposedFileName: "CoreProtect-CE-24.1.jar",
      disposition: "READY",
      blockingReasons: [],
      lookupStatus: "MISSING",
    },
  ],
  findings: [],
  steps: [],
  localReplacements: [],
  changes: [
    {
      service: "smp",
      artifact: "packetevents",
      status: "OUTDATED",
      work: true,
      failure: false,
      held: false,
      installed: "packetevents-spigot-2.13.0.jar",
      fileName: "packetevents-spigot-2.14.0.jar",
    },
    {
      service: "smp",
      artifact: "chunky",
      status: "UP_TO_DATE",
      work: false,
      failure: false,
      held: false,
      installed: "Chunky-Bukkit-1.5.3.jar",
      fileName: "Chunky-Bukkit-1.5.3.jar",
    },
    {
      service: "smp",
      artifact: "coreprotect",
      status: "MISSING",
      work: true,
      failure: false,
      held: false,
      version: "24.1",
      fileName: "CoreProtect-CE-24.1.jar",
    },
    {
      service: "smp",
      artifact: "smp",
      status: "UNRESOLVED",
      work: false,
      failure: true,
      held: false,
      installed: "smp-0.9.4.jar",
    },
    {
      service: "limbo",
      artifact: "chunky",
      status: "UNSUPPORTED",
      work: false,
      failure: false,
      held: false,
      installed: "Chunky-Bukkit-1.5.3.jar",
    },
  ],
}

function backend(preview: () => Response, onCheck?: () => Response) {
  return vi.fn<(url: string, init?: RequestInit) => Promise<Response>>(async (url: string, init?: RequestInit) => {
    if (url === "/api/services/smp/plugins") return json(200, PLUGINS)
    if (url.startsWith("/api/people/lookup")) {
      return json(200, { items: [{ discordId: "300000000000000077", discordDisplayName: "Alex" }] })
    }
    if (url === "/api/me") return json(200, { signedIn: true, minecraftHeadBaseUrl: "" })
    if (url === "/api/updates/checks" && init?.method === "POST") {
      return onCheck
        ? onCheck()
        : json(202, {
            id: "chk-smp-1",
            status: "SUCCEEDED",
            attemptedAt: "2026-09-24T00:05:00Z",
            completedAt: "2026-09-24T00:05:01Z",
            service: "smp",
            resolverRevision: "res-2",
            previewRevision: "prev-2",
            lastUsableResolvedAt: "2026-09-24T00:05:00Z",
          })
    }
    if (url.startsWith("/api/updates/preview")) return preview()
    return json(404, { error: `not stubbed: ${url}` })
  })
}

function draw() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <TooltipProvider>
        <ServicePlugins service="smp" />
      </TooltipProvider>
    </QueryClientProvider>,
  )
}

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

const namesIn = (heading: string) =>
  within(screen.getByRole("heading", { name: heading }).parentElement!)
    .getAllByRole("listitem")
    .map((element) => element.querySelector(".font-medium")?.textContent)

describe("ServicePlugins", () => {
  it("draws Nordtal, Preinstalled and Added in that order, each alphabetical", async () => {
    vi.stubGlobal(
      "fetch",
      backend(() => json(200, PREVIEW)),
    )
    draw()

    await screen.findByText("JourneyMap")
    const headings = screen.getAllByRole("heading").map((heading) => heading.textContent)
    expect(headings).toEqual(["Nordtal", "Preinstalled", "Added"])

    expect(namesIn("Nordtal")).toEqual(["Display Tags", "SMP"])
    expect(namesIn("Preinstalled")).toEqual(["Chunky", "CoreProtect", "packetevents"])
  })

  it("puts the update check's answer on the row it belongs to", async () => {
    vi.stubGlobal(
      "fetch",
      backend(() => json(200, PREVIEW)),
    )
    draw()

    expect(await screen.findByText("2.13.0 → 2.14.0")).toBeTruthy()
    expect(screen.queryByText("up to date")).toBeNull()
    const coreprotect = screen.getByText("CoreProtect").closest("li")!
    expect(within(coreprotect).getByText("not installed")).toBeTruthy()
    expect(coreprotect.querySelector("img")).toBeTruthy()
    expect(screen.queryByText(/pre-booked/i)).toBeNull()
  })

  it("shows who added a plugin as their profile", async () => {
    vi.stubGlobal(
      "fetch",
      backend(() => json(200, PREVIEW)),
    )
    draw()

    const journeymap = (await screen.findByText("JourneyMap")).closest("li")!
    expect(await within(journeymap).findByText("Alex")).toBeTruthy()
  })

  it("names the release that installed a jar, and none where no run noted one", async () => {
    vi.stubGlobal(
      "fetch",
      backend(() => json(200, PREVIEW)),
    )
    draw()

    const smp = (await screen.findByText("SMP")).closest("li")!
    expect(within(smp).getByText("jar 0.9.4")).toBeTruthy()
    expect(tipOf(within(smp).getByText("release v0.10.3"))).toBe("Installed by release v0.10.3")
    const chunky = screen.getByText("Chunky").closest("li")!
    expect(within(chunky).queryByText(/^release /)).toBeNull()
  })

  it("says there is no build when nothing resolves for a plugin that is not installed", async () => {
    const unsupported = {
      ...PREVIEW,
      changes: PREVIEW.changes.map((change) =>
        change.artifact === "coreprotect" ? { ...change, status: "UNSUPPORTED", work: false } : change,
      ),
    }
    vi.stubGlobal(
      "fetch",
      backend(() => json(200, unsupported)),
    )
    draw()

    const coreprotect = (await screen.findByText("CoreProtect")).closest("li")!
    expect(within(coreprotect).getByText("no 26.2 build")).toBeTruthy()
  })

  it("offers removal only for what somebody added, and Modrinth only for Modrinth plugins", async () => {
    vi.stubGlobal(
      "fetch",
      backend(() => json(200, PREVIEW)),
    )
    draw()

    await screen.findByText("JourneyMap")
    expect(
      screen.getAllByRole("button", { name: /^Remove / }).map((button) => button.getAttribute("aria-label")),
    ).toEqual(["Remove JourneyMap"])
    expect(screen.getAllByRole("link").map((link) => link.getAttribute("aria-label"))).toEqual([
      "Chunky on Modrinth",
      "CoreProtect on Modrinth",
      "packetevents on Modrinth",
    ])
  })

  it("says nothing about updates when initial load fails", async () => {
    vi.stubGlobal(
      "fetch",
      backend(() => json(503, { error: "no GitHub" })),
    )
    draw()

    expect(await screen.findByText(/^Could not check for updates: /)).toBeTruthy()
    await screen.findByText("JourneyMap")
    expect(screen.queryByText("up to date")).toBeNull()
    expect(screen.queryByText(/→/)).toBeNull()
  })

  it("retains the prior preview and shows Last checked when a manual check attempt fails", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        () => json(200, PREVIEW),
        () =>
          json(202, {
            id: "chk-fail",
            status: "FAILED",
            attemptedAt: "2026-09-24T00:05:00Z",
            completedAt: "2026-09-24T00:05:01Z",
            service: "smp",
            lastUsableResolvedAt: PREVIEW.resolvedAt,
            error: "no GitHub",
          }),
      ),
    )
    draw()

    await screen.findByText("2.13.0 → 2.14.0")
    fireEvent.click(screen.getByRole("button", { name: "Check for updates" }))

    expect(await screen.findByText(/^Could not check for updates: no GitHub/)).toBeTruthy()
    expect(screen.getByText(/^Last checked /)).toBeTruthy()
    expect(screen.getByText("2.13.0 → 2.14.0")).toBeTruthy()
  })

  it("starts a scoped check attempt when Check for updates is clicked", async () => {
    const fetch = backend(() => json(200, PREVIEW))
    vi.stubGlobal("fetch", fetch)
    draw()

    await screen.findByText("2.13.0 → 2.14.0")
    fireEvent.click(screen.getByRole("button", { name: "Check for updates" }))

    await waitFor(() =>
      expect(
        fetch.mock.calls.some(
          ([url, init]) =>
            url === "/api/updates/checks" && init?.method === "POST" && init?.body === '{"service":"smp"}',
        ),
      ).toBe(true),
    )
  })

  it("gives both single-file and multi-file config buttons accessible names, tooltips and multi-file affordance", async () => {
    const withConfigs = {
      ...PLUGINS,
      plugins: [
        {
          name: "Chunky",
          running: true,
          removable: false,
          fileName: "Chunky-Bukkit-1.5.3.jar",
          dataFolder: "Chunky",
          configFiles: ["config.yml"],
          group: "preinstalled",
        },
        {
          name: "LuckPerms",
          running: true,
          removable: false,
          fileName: "LuckPerms-5.4.jar",
          dataFolder: "LuckPerms",
          configFiles: ["config.yml", "storage.json"],
          group: "preinstalled",
        },
      ],
    }
    vi.stubGlobal(
      "fetch",
      vi.fn<(url: string) => Promise<Response>>(async (url) => {
        if (url === "/api/services/smp/plugins") return json(200, withConfigs)
        if (url.startsWith("/api/updates/preview")) return json(200, PREVIEW)
        return json(404, {})
      }),
    )
    const opened: string[] = []
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={client}>
        <TooltipProvider>
          <ServicePlugins service="smp" onOpenFile={(id) => opened.push(id)} />
        </TooltipProvider>
      </QueryClientProvider>,
    )

    const chunkyBtn = await screen.findByRole("button", { name: "Config file for Chunky: config.yml" })
    expect(tipOf(chunkyBtn)).toBe("Config file for Chunky: config.yml")
    expect(chunkyBtn.textContent).toContain("Config file")
    expect(chunkyBtn.textContent).not.toContain("Config files")
    fireEvent.click(chunkyBtn)
    expect(opened).toEqual(["plugin:smp:Chunky/config.yml"])

    const lpBtn = screen.getByRole("button", { name: "Config files for LuckPerms" })
    expect(tipOf(lpBtn)).toBe("Config files for LuckPerms")
    expect(lpBtn.textContent).toContain("2")
  })

  it("joins held and local-build replacement dispositions by canonical work key", async () => {
    const heldAndLocal = {
      ...PREVIEW,
      items: [
        {
          workKey: "artifact:smp:packetevents",
          kind: "ARTIFACT",
          service: "smp",
          artifact: "packetevents",
          installed: "packetevents-spigot-2.13.0.jar",
          proposedFileName: "packetevents-spigot-2.14.0.jar",
          disposition: "HELD",
          blockingReasons: ["ADMINISTRATIVE_HOLD"],
          lookupStatus: "OUTDATED",
        },
      ],
    }
    vi.stubGlobal(
      "fetch",
      backend(() => json(200, heldAndLocal)),
    )
    draw()

    expect(await screen.findByText("held down")).toBeTruthy()
  })
})
