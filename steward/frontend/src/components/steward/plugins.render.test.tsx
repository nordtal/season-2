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

const AVAILABLE = {
  resolvedAt: "2026-09-24T00:00:00Z",
  seasonPrerelease: false,
  hasWork: true,
  hasFailures: false,
  steps: [],
  changes: [
    {
      service: "smp",
      artifact: "packetevents",
      status: "OUTDATED",
      work: true,
      failure: false,
      installed: "packetevents-spigot-2.13.0.jar",
      fileName: "packetevents-spigot-2.14.0.jar",
    },
    {
      service: "smp",
      artifact: "chunky",
      status: "UP_TO_DATE",
      work: false,
      failure: false,
      installed: "Chunky-Bukkit-1.5.3.jar",
      fileName: "Chunky-Bukkit-1.5.3.jar",
    },
    {
      service: "smp",
      artifact: "coreprotect",
      status: "MISSING",
      work: true,
      failure: false,
      version: "24.1",
      fileName: "CoreProtect-CE-24.1.jar",
    },
    { service: "smp", artifact: "smp", status: "UNRESOLVED", work: false, failure: true, installed: "smp-0.9.4.jar" },
    {
      service: "limbo",
      artifact: "chunky",
      status: "UNSUPPORTED",
      work: false,
      failure: false,
      installed: "Chunky-Bukkit-1.5.3.jar",
    },
  ],
}

function backend(available: () => Response) {
  return vi.fn<(url: string, init?: RequestInit) => Promise<Response>>(async (url: string) => {
    if (url === "/api/services/smp/plugins") return json(200, PLUGINS)
    if (url.startsWith("/api/people")) {
      return json(200, { items: [{ discordId: "300000000000000077", discordDisplayName: "Alex" }], total: 1 })
    }
    if (url === "/api/settings") return json(200, { minecraftHeadBaseUrl: "" })
    if (url.startsWith("/api/updates/available")) return available()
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
      backend(() => json(200, AVAILABLE)),
    )
    draw()

    await screen.findByText("JourneyMap")
    const headings = screen.getAllByRole("heading").map((heading) => heading.textContent)
    expect(headings).toEqual(["Nordtal", "Preinstalled", "Added"])

    // The name-tag fork is Nordtal's own and leads that list. The rest is alphabetical.
    expect(namesIn("Nordtal")).toEqual(["Display Tags", "SMP"])
    expect(namesIn("Preinstalled")).toEqual(["Chunky", "CoreProtect", "packetevents"])
  })

  it("puts the update check's answer on the row it belongs to", async () => {
    vi.stubGlobal(
      "fetch",
      backend(() => json(200, AVAILABLE)),
    )
    draw()

    expect(await screen.findByText("2.13.0 → 2.14.0")).toBeTruthy()
    expect(screen.getAllByText("up to date")).toHaveLength(1)
    // The plugin is not on the disk, and the row says so, with Modrinth's picture and name.
    const coreprotect = screen.getByText("CoreProtect").closest("li")!
    expect(within(coreprotect).getByText("not installed")).toBeTruthy()
    expect(coreprotect.querySelector("img")).toBeTruthy()
    expect(screen.queryByText(/pre-booked/i)).toBeNull()
  })

  it("shows who added a plugin as their profile", async () => {
    vi.stubGlobal(
      "fetch",
      backend(() => json(200, AVAILABLE)),
    )
    draw()

    const journeymap = (await screen.findByText("JourneyMap")).closest("li")!
    expect(await within(journeymap).findByText("Alex")).toBeTruthy()
  })

  it("names the release that installed a jar, and none where no run noted one", async () => {
    vi.stubGlobal(
      "fetch",
      backend(() => json(200, AVAILABLE)),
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
      ...AVAILABLE,
      changes: AVAILABLE.changes.map((change) =>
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
      backend(() => json(200, AVAILABLE)),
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

  it("says nothing about updates when they cannot be checked", async () => {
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

  it("takes the old answer off the rows when a check fails", async () => {
    let calls = 0
    vi.stubGlobal(
      "fetch",
      backend(() => (++calls === 1 ? json(200, AVAILABLE) : json(503, { error: "no GitHub" }))),
    )
    draw()

    await screen.findByText("up to date")
    fireEvent.click(screen.getByRole("button", { name: "Check for updates" }))

    expect(await screen.findByText(/^Could not check for updates: /)).toBeTruthy()
    expect(screen.queryByText("up to date")).toBeNull()
  })

  it("checks for updates by asking again, and writes nothing", async () => {
    const fetch = backend(() => json(200, AVAILABLE))
    vi.stubGlobal("fetch", fetch)
    draw()

    await screen.findByText("up to date")
    fireEvent.click(screen.getByRole("button", { name: "Check for updates" }))

    await waitFor(() => expect(fetch.mock.calls.some(([url]) => url === "/api/updates/available?refresh")).toBe(true))
    for (const call of fetch.mock.calls) {
      expect(call[1]?.method ?? "GET").toBe("GET")
    }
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
        if (url.startsWith("/api/updates/available")) return json(200, AVAILABLE)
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
})
