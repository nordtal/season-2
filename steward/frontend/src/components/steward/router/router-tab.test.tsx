import type { ReactNode } from "react"
import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import type { Router, Run, RunStep, StepKind } from "@/lib/api"
import { asButton, asInput } from "@/lib/test-elements"
import { TooltipProvider } from "@/components/ui/tooltip"
import { RouterTab } from "@/components/steward/router/router-tab"
import { localInput } from "@/components/steward/router/router-dialogs"

/**
 * The Router tab in each state of its cards, and that each dialog sends its change only from its last step.
 */

vi.mock("@tanstack/react-router", () => ({
  Link: ({ children, className }: { children?: ReactNode; className?: string }) => (
    <a href="#run" className={className}>
      {children}
    </a>
  ),
}))

const MINUTE = 60_000
const HOUR = 60 * MINUTE
const DAY = 24 * HOUR

const at = (offset: number) => new Date(Date.now() + offset).toISOString()

function season(over: Partial<Router> = {}): Router {
  return {
    opening: "LAUNCHED",
    launch: at(-2 * DAY),
    maintenance: false,
    mode: "SMP",
    anchoredGrants: 14,
    ...over,
  }
}

function step(kind: StepKind, over: Partial<RunStep> = {}): RunStep {
  return {
    seq: 1,
    step: kind,
    started: at(-MINUTE),
    finished: at(-MINUTE),
    outcome: "DONE",
    lines: [],
    changes: [],
    players: [],
    imagesRemoved: [],
    saved: [],
    pruned: [],
    ...over,
  }
}

function run(over: Partial<Run> = {}): Run {
  return {
    id: 412,
    kind: "SWITCH_MODE",
    status: "RUNNING",
    actorKind: "PERSON",
    actorId: "123456789012345678",
    scope: [],
    recordedServices: [],
    requested: at(-3 * MINUTE),
    scheduledFor: at(-3 * MINUTE),
    moving: [],
    started: at(-2 * MINUTE),
    steps: [],
    summary: { saved: 0, services: 0, artefacts: 0, notes: [] },
    ...over,
  }
}

function server(name: string, state: string, players = 0, over: Record<string, unknown> = {}) {
  return { service: name, containerId: name, state, hasConsole: true, drift: "UP_TO_DATE", players, ...over }
}

const SERVERS = [server("smp", "running", 21), server("hunger-games", "exited", 0, { inactiveMode: true })]

type Sent = { url: string; body: unknown }

function backend(router: Router, services: unknown[] = SERVERS) {
  const sent: Sent[] = []
  const fetched = vi.fn<(url: string, init?: { method?: string; body?: string }) => Promise<Response>>(
    async (url, init) => {
      if (init?.method === "POST") {
        sent.push({ url, body: JSON.parse(init.body ?? "{}") })
        if (url === "/api/season/switch") return json(200, { target: "HUNGER_GAMES", run: run() })
        return json(200, { previous: {}, current: {}, grants: 0, accounts: 0 })
      }
      if (url === "/api/season") return json(200, router)
      if (url === "/api/season/gate") return json(404, { error: "not mocked" })
      if (url === "/api/season/players") return json(200, { members: 21, admins: 2, withoutAccess: 7 })
      if (url === "/api/services") return json(200, { services, drift: { reached: true, unverifiable: [] } })
      if (url === "/api/updates/active") return json(200, {})
      throw new Error(`the tab asked for ${url}, which this test did not expect`)
    },
  )
  vi.stubGlobal("fetch", fetched)
  return sent
}

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } })
}

function draw() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <TooltipProvider>
        <RouterTab />
      </TooltipProvider>
    </QueryClientProvider>,
  )
}

const button = (name: string | RegExp) => asButton(screen.getByRole("button", { name }))

async function press(name: string | RegExp) {
  const found = await screen.findByRole("button", { name })
  await waitFor(() => expect(asButton(found).disabled).toBe(false))
  fireEvent.click(found)
}

const dialog = () => screen.findByRole("alertdialog")

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe("RouterTab - the launch card", () => {
  it("offers only to set a date while the season is closed", async () => {
    backend(season({ opening: "CLOSED", launch: undefined }))
    draw()
    expect(await screen.findByRole("button", { name: /Set launch date/ })).toBeTruthy()
    expect(screen.getByText("not set")).toBeTruthy()
    expect(screen.queryByRole("button", { name: /Launch now/ })).toBeNull()
    expect(screen.queryByRole("button", { name: /Close season/ })).toBeNull()
  })

  it("offers Launch now and Change during the countdown", async () => {
    backend(season({ opening: "COUNTDOWN", launch: at(16 * DAY) }))
    draw()
    expect(await screen.findByRole("button", { name: /Launch now/ })).toBeTruthy()
    expect(button(/Change/)).toBeTruthy()
    expect(screen.queryByRole("button", { name: /Close season/ })).toBeNull()
  })

  it("offers Change and Close season once launched", async () => {
    backend(season())
    draw()
    expect(await screen.findByRole("button", { name: /Close season/ })).toBeTruthy()
    expect(button(/Change/)).toBeTruthy()
    expect(screen.queryByRole("button", { name: /Launch now/ })).toBeNull()
  })

  it("launches now from its dialog, with the reason typed", async () => {
    const sent = backend(season({ opening: "COUNTDOWN", launch: at(16 * DAY) }))
    draw()
    await press(/Launch now/)
    const asked = await dialog()
    expect(within(asked).getByText("Launch the season now?")).toBeTruthy()
    fireEvent.change(within(asked).getByLabelText("Reason"), { target: { value: "early start" } })
    fireEvent.click(within(asked).getByRole("button", { name: "Launch now" }))
    await waitFor(() => expect(sent).toEqual([{ url: "/api/season/launch-now", body: { reason: "early start" } }]))
  })

  it("moves the focus to the Season launch panel when the action replaces the button that opened it", async () => {
    const router = season({ opening: "COUNTDOWN", launch: at(16 * DAY) })
    backend(router)
    draw()
    await press(/Launch now/)
    const asked = await dialog()
    router.opening = "LAUNCHED"
    router.launch = at(-MINUTE)
    fireEvent.click(within(asked).getByRole("button", { name: "Launch now" }))
    await screen.findByRole("button", { name: /Close season/ })
    await waitFor(() => expect(document.activeElement).toBe(screen.getByRole("region", { name: "Season launch" })))
  })

  it("closes the season from its dialog, which names the members it moves", async () => {
    const sent = backend(season())
    draw()
    await press(/Close season/)
    const asked = await dialog()
    expect(within(asked).getByText("Close the season?")).toBeTruthy()
    expect(await within(asked).findByText("21 members move to the closed screen.")).toBeTruthy()
    fireEvent.click(within(asked).getByRole("button", { name: "Close season" }))
    await waitFor(() => expect(sent).toEqual([{ url: "/api/season/close", body: {} }]))
  })
})

describe("RouterTab - the launch date dialog", () => {
  it("takes the date in its first step and sends it only from the second", async () => {
    const sent = backend(season({ opening: "CLOSED", launch: undefined }))
    draw()
    await press(/Set launch date/)
    const first = await dialog()
    expect(within(first).getByText("Set the launch date?")).toBeTruthy()
    expect(within(first).getByText("Step 1 of 2")).toBeTruthy()
    const target = new Date(Date.now() + 16 * DAY)
    target.setSeconds(0, 0)
    fireEvent.change(within(first).getByLabelText("Launch date"), { target: { value: localInput(target) } })
    fireEvent.click(within(first).getByRole("button", { name: "Continue" }))
    expect(sent).toEqual([])

    const second = await dialog()
    expect(within(second).getByText("Step 2 of 2")).toBeTruthy()
    expect(within(second).getByText("The season opens automatically")).toBeTruthy()
    expect(within(second).getByRole("button", { name: "Back" })).toBeTruthy()
    fireEvent.click(within(second).getByRole("button", { name: /^Open on / }))
    await waitFor(() => expect(sent).toEqual([{ url: "/api/season/launch", body: { at: target.toISOString() } }]))
  })

  it("gives the focus back to the button that opened it", async () => {
    backend(season({ opening: "CLOSED", launch: undefined }))
    draw()
    await press(/Set launch date/)
    const first = await dialog()
    fireEvent.click(within(first).getByRole("button", { name: "Cancel" }))
    await waitFor(() => expect(document.activeElement).toBe(button(/Set launch date/)))
  })

  it("refuses a date in the past", async () => {
    backend(season({ opening: "CLOSED", launch: undefined }))
    draw()
    await press(/Set launch date/)
    const first = await dialog()
    fireEvent.change(within(first).getByLabelText("Launch date"), {
      target: { value: localInput(new Date(Date.now() - DAY)) },
    })
    expect(within(first).getByText(/^Choose a future date\. The earliest allowed time is/)).toBeTruthy()
    expect(asButton(within(first).getByRole("button", { name: "Continue" })).disabled).toBe(true)
  })

  it("says that a new date after the launch closes the season until then", async () => {
    backend(season())
    draw()
    await press(/Change/)
    const first = await dialog()
    expect(within(first).getByText(/^Close the season until .+\?$/)).toBeTruthy()
    expect(await within(first).findByText("21 members move to the countdown screen.")).toBeTruthy()
    fireEvent.click(within(first).getByRole("button", { name: "Continue" }))
    const second = await dialog()
    expect(within(second).getByRole("button", { name: /^Close until / })).toBeTruthy()
  })

  it("starts over at its reason when opened again", async () => {
    backend(season({ opening: "COUNTDOWN", launch: at(16 * DAY) }))
    draw()
    await press(/Change/)
    const first = await dialog()
    fireEvent.change(within(first).getByLabelText("Reason"), { target: { value: "moved by a week" } })
    fireEvent.click(within(first).getByRole("button", { name: "Cancel" }))
    await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull())
    await press(/Change/)
    expect(asInput(within(await dialog()).getByLabelText("Reason")).value).toBe("")
  })
})

describe("RouterTab - the maintenance panel", () => {
  it("starts maintenance without a key, and says what it does to members", async () => {
    const sent = backend(season())
    draw()
    await press(/Start maintenance/)
    const asked = await dialog()
    expect(await within(asked).findByText("21 members go to the waiting room. Admins stay.")).toBeTruthy()
    expect(within(asked).queryByText(/Confirm your identity next/)).toBeNull()
    fireEvent.click(within(asked).getByRole("button", { name: "Start maintenance" }))
    await waitFor(() => expect(sent).toEqual([{ url: "/api/season/maintenance", body: { on: true } }]))
  })

  it("shows in amber since when and how many are in the waiting room while it is in effect, and ends it", async () => {
    const sent = backend(
      season({ maintenance: true, lastMaintenance: { on: at(-12 * MINUTE), byKind: "HOST", byId: "" } }),
      [...SERVERS, server("limbo", "running", 8)],
    )
    draw()
    const panel = await screen.findByRole("region", { name: "Maintenance" })
    expect(within(panel).getByText("on").closest("[data-tone]")?.getAttribute("data-tone")).toBe("warn")
    expect(within(panel).getByText(/^since /)).toBeTruthy()
    expect(within(panel).getByText("8 in the waiting room")).toBeTruthy()
    await press(/End maintenance/)
    const asked = await dialog()
    expect(within(asked).getByText("8 waiting members join the game server.")).toBeTruthy()
    fireEvent.click(within(asked).getByRole("button", { name: "End maintenance" }))
    await waitFor(() => expect(sent).toEqual([{ url: "/api/season/maintenance", body: { on: false } }]))
  })

  it("ends maintenance without a number while the waiting room is not reported", async () => {
    backend(season({ maintenance: true, lastMaintenance: { on: at(-12 * MINUTE), byKind: "HOST", byId: "" } }))
    draw()
    await press(/End maintenance/)
    const asked = await dialog()
    expect(within(asked).getByText("Waiting members join the game server.")).toBeTruthy()
    expect(within(asked).queryByText(/^0 /)).toBeNull()
  })

  it("is armed before the launch and takes effect at it, without amber", async () => {
    backend(season({ opening: "COUNTDOWN", launch: at(DAY), maintenance: true }))
    draw()
    const panel = await screen.findByRole("region", { name: "Maintenance" })
    expect(within(panel).getByText("armed").closest("[data-tone]")?.getAttribute("data-tone")).toBe("idle")
    expect(within(panel).getByText("Takes effect at launch")).toBeTruthy()
    expect(within(panel).queryByText(/waiting room/)).toBeNull()
  })

  it("says nothing routine while it is off and was never on", async () => {
    backend(season({ opening: "COUNTDOWN", launch: at(DAY) }))
    draw()
    const panel = await screen.findByRole("region", { name: "Maintenance" })
    expect(within(panel).getByText("off")).toBeTruthy()
    expect(within(panel).queryByText(/no effect/)).toBeNull()
    expect(within(panel).queryByText(/Last on/)).toBeNull()
  })
})

describe("RouterTab - the game mode card", () => {
  it("shows the inactive server resting, with Start and the switch", async () => {
    backend(season())
    draw()
    expect(await screen.findByText("resting")).toBeTruthy()
    expect(screen.getByText("active")).toBeTruthy()
    expect(await screen.findByRole("button", { name: /^Start$/ })).toBeTruthy()
    expect(screen.queryByRole("button", { name: /^Stop$/ })).toBeNull()
    expect(button(/^Switch game mode/)).toBeTruthy()
  })

  it("shows a server started by hand with Stop instead", async () => {
    backend(season({ handStart: { service: "hunger-games", byKind: "HOST", byId: "", at: at(-MINUTE) } }), [
      server("smp", "running", 21),
      server("hunger-games", "running", 2, { inactiveMode: true }),
    ])
    draw()
    expect(await screen.findByText("started by hand")).toBeTruthy()
    expect(screen.getByText("2 admins connected")).toBeTruthy()
    expect(await screen.findByRole("button", { name: /^Stop$/ })).toBeTruthy()
  })

  it("shows the server-resolved person name for a hand-started server without fetching people", async () => {
    backend(
      season({
        handStart: {
          service: "hunger-games",
          byKind: "PERSON",
          byId: "100000000000000001",
          byName: "Alex",
          at: at(-MINUTE),
        },
      }),
      [server("smp", "running", 21), server("hunger-games", "running", 2, { inactiveMode: true })],
    )
    draw()
    const badge = (await screen.findByText("started by hand")).closest("[data-tone]")!
    fireEvent.focus(badge)
    expect((await screen.findByRole("tooltip")).textContent).toContain("Alex")
  })

  it("asks for the switch and sends its target", async () => {
    const sent = backend(season())
    draw()
    await press(/^Switch game mode/)
    const asked = await dialog()
    expect(within(asked).getByText("Switch to Hunger Games?")).toBeTruthy()
    expect(within(asked).getByText(/Confirm your identity next/)).toBeTruthy()
    fireEvent.click(within(asked).getByRole("button", { name: "Switch game mode" }))
    await waitFor(() => expect(sent).toEqual([{ url: "/api/season/switch", body: { target: "HUNGER_GAMES" } }]))
  })

  it("lets the game mode card span full width when no switch run card is shown", async () => {
    backend(season())
    const { container } = draw()
    await screen.findByText("Game mode")
    expect(container.querySelector(".lg\\:grid-cols-2 > [data-slot='card']")).toBeNull()
  })

  it("shows the active-round warning only when Hunger Games is running", async () => {
    backend(season({ mode: "HUNGER_GAMES" }), [
      server("hunger-games", "exited", 0, { alert: "down" }),
      server("smp", "exited", 0, { inactiveMode: true }),
    ])
    draw()
    await press(/^Switch game mode/)
    const exitedDialog = await dialog()
    expect(within(exitedDialog).queryByText("The running Hunger Games round ends.")).toBeNull()
    cleanup()

    backend(season({ mode: "HUNGER_GAMES" }), [
      server("hunger-games", "running", 4),
      server("smp", "exited", 0, { inactiveMode: true }),
    ])
    draw()
    await press(/^Switch game mode/)
    const runningDialog = await dialog()
    expect(within(runningDialog).getByText("The running Hunger Games round ends.")).toBeTruthy()
  })
})

describe("RouterTab - the switch run card", () => {
  it("shows a queued switch with Cancel and hides the switch", async () => {
    backend(
      season({
        mode: "SMP",
        lastSwitch: { target: "SMP", run: run({ status: "PENDING", started: undefined, scheduledFor: at(HOUR) }) },
      }),
    )
    draw()
    expect(await screen.findByText("waiting")).toBeTruthy()
    expect(await screen.findByRole("button", { name: /Cancel/ })).toBeTruthy()
    expect(screen.queryByRole("button", { name: /^Switch game mode/ })).toBeNull()
  })

  it("draws a running switch on its four stages", async () => {
    const moved = { from: "hunger-games", to: "limbo", moved: 31, returned: 0 }
    backend(
      season({
        lastSwitch: {
          target: "SMP",
          run: run({
            steps: [
              step("PLAYERS_MOVED", { players: [moved] }),
              step("STOP", { service: "hunger-games" }),
              step("START", { service: "smp", finished: undefined, outcome: undefined }),
            ],
          }),
        },
      }),
    )
    draw()
    expect(await screen.findByText("Game mode switch")).toBeTruthy()
    for (const name of ["Move players to the waiting room", "Stop Hunger Games", "Start SMP", "Move players to SMP"]) {
      expect(screen.getByText(name)).toBeTruthy()
    }
    expect(screen.getByText("31 / 31 arrived")).toBeTruthy()
    expect(screen.getByText(/^for /)).toBeTruthy()
  })

  it("offers Try again and the way back after a failed switch", async () => {
    const sent = backend(
      season({
        lastSwitch: {
          target: "SMP",
          run: run({
            status: "FAILED",
            finished: at(0),
            steps: [step("START", { service: "smp", outcome: "FAILED", reason: "NOT_HEALTHY" })],
          }),
        },
      }),
    )
    draw()
    expect(await screen.findByText("failed")).toBeTruthy()
    expect(screen.getByText("Open the run log")).toBeTruthy()
    await press(/Back to Hunger Games/)
    const asked = await dialog()
    fireEvent.click(within(asked).getByRole("button", { name: "Switch game mode" }))
    await waitFor(() => expect(sent).toEqual([{ url: "/api/season/switch", body: { target: "HUNGER_GAMES" } }]))
    expect(button(/Try again/)).toBeTruthy()
  })

  it("sums up the last switch once it is done", async () => {
    backend(
      season({
        lastSwitch: {
          target: "SMP",
          run: run({
            status: "DONE",
            finished: at(0),
            steps: [step("PLAYERS_BACK", { players: [{ from: "limbo", to: "smp", moved: 31, returned: 24 }] })],
          }),
        },
      }),
    )
    draw()
    expect(await screen.findByText("Last switch")).toBeTruthy()
    expect(screen.getByText("24 to SMP")).toBeTruthy()
    expect(screen.getByText("7 without access")).toBeTruthy()
  })
})
