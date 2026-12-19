import type { ReactNode } from "react"
import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react"
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

import { BatchRecreateButton, RecreateButton, RestartPendingCue } from "@/components/steward/recreate"
import type { Service } from "@/lib/api"
import { words } from "@/lib/query-fixtures"
import type { MessageRef } from "@/lib/texts"
import { asButton, tipOf } from "@/lib/test-elements"
import { TooltipProvider } from "@/components/ui/tooltip"

/**
 * The fake backend answers by URL, because the dialog asks three questions in an order that may change.
 */

type Answer = { status?: number; body: unknown }

function json({ status = 200, body }: Answer): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  })
}

function backend(
  over: {
    available?: boolean
    reachable?: boolean
    reason?: MessageRef
    ask?: () => Answer
  } = {},
) {
  return vi.fn<(url: string, init?: RequestInit) => Promise<Response>>(async (url: string, init?: RequestInit) => {
    if (url === "/api/agent") {
      return json({
        body: {
          available: over.available ?? true,
          reachable: over.reachable ?? true,
          reason: over.reason,
        },
      })
    }
    if (url === "/api/updates" && init?.method === "POST") {
      return json(over.ask?.() ?? { status: 202, body: { id: 77, kind: "RECREATE", status: "PENDING" } })
    }
    throw new Error(`the dialog asked for ${url}, which this test did not expect`)
  })
}

function draw(node: ReactNode) {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  })
  /** The Shell's tooltip provider, without which `StatusBadge` throws. */
  return render(
    <QueryClientProvider client={queryClient}>
      <TooltipProvider>{node}</TooltipProvider>
    </QueryClientProvider>,
  )
}

async function start() {
  fireEvent.click(screen.getByRole("button", { name: /Recreate/ }))
  const dialog = await screen.findByRole("alertdialog")
  fireEvent.click(within(dialog).getByRole("button", { name: "Recreate" }))
  return dialog
}

let fetched: ReturnType<typeof backend>

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe("RecreateButton - before anything is pressed", () => {
  beforeEach(() => {
    fetched = backend()
    vi.stubGlobal("fetch", fetched)
  })

  it("is not drawn at all for the agent itself", async () => {
    draw(<RecreateButton service="steward-agent" />)

    expect(screen.queryByRole("button")).toBeNull()
  })

  it("is disabled with the agent's own reason on it when there is no shared secret", async () => {
    fetched = backend({ available: false, reason: words("No shared secret has been set up.") })
    vi.stubGlobal("fetch", fetched)
    draw(<RecreateButton service="smp" />)

    /** `toBeDisabled` needs jest-dom, which this project does not install. */
    await waitFor(() => expect(asButton(screen.getByRole("button", { name: /Recreate/ })).disabled).toBe(true))
    expect(tipOf(screen.getByRole("button", { name: /Recreate/ }))).toBe("No shared secret has been set up.")
  })

  it("is disabled when the agent is configured but its container is not answering", async () => {
    /**
     * `reachable: false` is a measured answer from the endpoint, and an answer locks the button.
     */
    fetched = backend({ available: true, reachable: false })
    vi.stubGlobal("fetch", fetched)
    draw(<RecreateButton service="smp" />)

    await waitFor(() => expect(asButton(screen.getByRole("button", { name: /Recreate/ })).disabled).toBe(true))
    const tip = tipOf(screen.getByRole("button", { name: /Recreate/ }))
    expect(tip).toBe("The Steward agent is configured but is not responding.")
    expect(tip).not.toContain("already on this host")
  })

  it("asks first, names the service, and opening it asks for nothing", async () => {
    draw(<RecreateButton service="smp" />)
    fireEvent.click(screen.getByRole("button", { name: /Recreate/ }))

    const dialog = await screen.findByRole("alertdialog")
    expect(dialog.textContent).toContain("Recreate SMP?")
    expect(fetched.mock.calls.some(([, init]) => init?.method === "POST")).toBe(false)
  })
})

describe("RecreateButton - when /api/agent itself cannot be asked", () => {
  it("disables the button and stops claiming a state nobody has checked, on a 404", async () => {
    /**
     * There is no answer at all. `agent.data` stays undefined, which must not read as available.
     */
    vi.stubGlobal(
      "fetch",
      vi.fn(async (url: string) => {
        if (url === "/api/agent") return json({ status: 404, body: { error: "not found", where: "steward" } })
        throw new Error(`the test did not expect ${url}`)
      }),
    )
    draw(<RecreateButton service="smp" />)

    await waitFor(() => expect(asButton(screen.getByRole("button", { name: /Recreate/ })).disabled).toBe(true))
    expect(tipOf(screen.getByRole("button", { name: /Recreate/ }))).toBeTruthy()
  })
})

describe("RecreateButton - before /api/agent has answered at all", () => {
  it("keeps the button active but says nobody has checked yet, until the agent answers", async () => {
    let settle!: (response: Response) => void
    vi.stubGlobal(
      "fetch",
      vi.fn((url: string) => {
        if (url === "/api/agent") return new Promise<Response>((resolve) => (settle = resolve))
        throw new Error(`the test did not expect ${url}`)
      }),
    )
    draw(<RecreateButton service="smp" />)

    const button = asButton(screen.getByRole("button", { name: /Recreate/ }))
    expect(button.disabled).toBe(false)
    expect(tipOf(button)).toBeTruthy()

    // Resolves the pending fetch, so no timer leaks into the next test.
    settle(json({ body: { available: true, reachable: true } }))
    /** Polled by hand: `tipOf` changes the page, which would wake `waitFor` again on every try. */
    await vi.waitFor(() => expect(tipOf(button)).toBeNull(), { interval: 20 })
  })
})

describe("RecreateButton - pressed", () => {
  beforeEach(() => {
    fetched = backend()
    vi.stubGlobal("fetch", fetched)
  })

  it("asks for a RECREATE run naming this one service", async () => {
    draw(<RecreateButton service="smp" />)
    await start()

    await waitFor(() => expect(fetched.mock.calls.some(([url]) => url === "/api/updates")).toBe(true))
    const [, init] = fetched.mock.calls.find(([url]) => url === "/api/updates") ?? []
    expect(JSON.parse(typeof init?.body === "string" ? init.body : "")).toEqual({ kind: "RECREATE", services: ["smp"] })
    expect(fetched.mock.calls.some(([url]) => url.startsWith("/api/agent/"))).toBe(false)
  })

  it("keeps the dialog open when the inbox refuses, since another run is open", async () => {
    fetched = backend({ ask: () => ({ status: 409, body: { error: "a run is already open", where: "steward" } }) })
    vi.stubGlobal("fetch", fetched)
    draw(<RecreateButton service="smp" />)
    const dialog = await start()

    await waitFor(() => expect(fetched.mock.calls.some(([url]) => url === "/api/updates")).toBe(true))
    expect(within(dialog).getByRole("button", { name: "Recreate" })).toBeTruthy()
  })
})

function serviceRow(name: string, over: Partial<Service> = {}): Service {
  return {
    service: name,
    containerId: `id-${name}`,
    state: "running",
    hasConsole: name === "smp",
    group: "game",
    inTopology: true,
    drift: "UP_TO_DATE",
    ...over,
  }
}

describe("RestartPendingCue and BatchRecreateButton", () => {
  beforeEach(() => {
    fetched = backend()
    vi.stubGlobal("fetch", fetched)
  })

  it("renders RestartPendingCue only when server restartPending is present and lists reasons in its tooltip", async () => {
    const { rerender } = draw(<RestartPendingCue service="smp" pending={undefined} />)
    expect(screen.queryByText("Restart pending")).toBeNull()

    rerender(
      <QueryClientProvider
        client={new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })}
      >
        <TooltipProvider>
          <RestartPendingCue
            service="smp"
            pending={{
              since: "2026-08-01T10:00:00Z",
              reasons: [{ kind: "PLUGIN_FILE", key: "CoreProtect/config.yml", markedAt: "2026-08-01T10:00:00Z" }],
            }}
          />
        </TooltipProvider>
      </QueryClientProvider>,
    )

    const badge = screen.getByText("Restart pending")
    expect(tipOf(badge)).toContain("CoreProtect/config.yml")
    expect(screen.getByRole("button", { name: "Apply and restart" })).toBeTruthy()
  })

  it("submits one combined RECREATE run excluding steward-agent and resting services", async () => {
    const pending = {
      since: "2026-08-01T10:00:00Z",
      reasons: [{ kind: "SETTING" as const, key: "network/shared", markedAt: "2026-08-01T10:00:00Z" }],
    }
    const services: Service[] = [
      serviceRow("smp", { restartPending: pending }),
      serviceRow("proxy", { restartPending: pending }),
      serviceRow("steward-agent", { restartPending: pending }),
      serviceRow("hunger-games", { state: "exited", inactiveMode: true, restartPending: pending }),
    ]

    draw(<BatchRecreateButton services={services} />)
    fireEvent.click(screen.getByRole("button", { name: "Apply and restart" }))
    const dialog = await screen.findByRole("alertdialog")
    expect(dialog.textContent).toContain("SMP, Proxy")
    fireEvent.click(within(dialog).getByRole("button", { name: "Recreate" }))

    await waitFor(() => expect(fetched.mock.calls.some(([url]) => url === "/api/updates")).toBe(true))
    const [, init] = fetched.mock.calls.find(([url]) => url === "/api/updates") ?? []
    expect(JSON.parse(typeof init?.body === "string" ? init.body : "")).toEqual({
      kind: "RECREATE",
      services: ["smp", "proxy"],
    })
  })

  it("snapshots batch recreate targets when opening the dialog so live updates cannot empty or widen it", async () => {
    const pending = {
      since: "2026-08-01T10:00:00Z",
      reasons: [{ kind: "SETTING" as const, key: "network/shared", markedAt: "2026-08-01T10:00:00Z" }],
    }
    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
    })
    const wrap = (services: Service[]) => (
      <QueryClientProvider client={queryClient}>
        <TooltipProvider>
          <BatchRecreateButton services={services} />
        </TooltipProvider>
      </QueryClientProvider>
    )

    const { rerender } = render(
      wrap([serviceRow("smp", { restartPending: pending }), serviceRow("proxy", { restartPending: pending })]),
    )

    fireEvent.click(screen.getByRole("button", { name: "Apply and restart" }))
    const dialog = await screen.findByRole("alertdialog")
    expect(dialog.textContent).toContain("Recreate SMP, Proxy?")

    // While open, pending services change: smp and proxy rest while steward gains a new mark.
    rerender(
      wrap([
        serviceRow("smp", { state: "exited", inactiveMode: true, restartPending: pending }),
        serviceRow("proxy", { state: "exited", inactiveMode: true, restartPending: pending }),
        serviceRow("steward", { restartPending: pending }),
      ]),
    )

    expect(dialog.textContent).toContain("Recreate SMP, Proxy?")
    expect(dialog.textContent).not.toContain("Steward")

    fireEvent.click(within(dialog).getByRole("button", { name: "Recreate" }))
    await waitFor(() => expect(fetched.mock.calls.some(([url]) => url === "/api/updates")).toBe(true))
    const [, init] = fetched.mock.calls.find(([url]) => url === "/api/updates") ?? []
    expect(JSON.parse(typeof init?.body === "string" ? init.body : "")).toEqual({
      kind: "RECREATE",
      services: ["smp", "proxy"],
    })
  })
})
