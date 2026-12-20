import type { ReactNode } from "react"
import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import type { Router } from "@/lib/api"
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
    anchoredGrants: 14,
    ...over,
  }
}

function server(name: string, state: string, players = 0, over: Record<string, unknown> = {}) {
  return { service: name, containerId: name, state, hasConsole: true, drift: "UP_TO_DATE", players, ...over }
}

const SERVERS = [server("smp", "running", 21)]

type Sent = { url: string; body: unknown }

function backend(router: Router, services: unknown[] = SERVERS) {
  const sent: Sent[] = []
  const fetched = vi.fn<(url: string, init?: { method?: string; body?: string }) => Promise<Response>>(
    async (url, init) => {
      if (init?.method === "POST") {
        sent.push({ url, body: JSON.parse(init.body ?? "{}") })
        return json(200, { previous: {}, current: {}, grants: 0, accounts: 0 })
      }
      if (url === "/api/season") return json(200, router)
      if (url === "/api/season/gate") return json(404, { error: "not mocked" })
      if (url === "/api/season/players") return json(200, { members: 21, admins: 2, withoutAccess: 7 })
      if (url === "/api/services") return json(200, { services, drift: { reached: true, unverifiable: [] } })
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
