import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from "@tanstack/react-router"
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react"
import { afterEach, assert, beforeEach, describe, expect, it, vi } from "vitest"

import { AppFrame } from "@/app/frames"
import type { Me } from "@/lib/api"
import { NETWORK_MAP } from "@/lib/query-fixtures"
import { SidebarProvider } from "@/components/ui/sidebar"
import { TooltipProvider } from "@/components/ui/tooltip"

/** jsdom has no layout, so a browser checks how each shape looks. */
const ME: Me = {
  signedIn: true,
  id: "214906139328839681",
  name: "ally",
  csrf: "t",
  relyingPartyId: "nordtal.eu",
  stepUpHolds: [],
  authenticatorOffered: false,
  verified: true,
  keys: [{ id: "k1", label: "YubiKey", registeredAt: "2026-09-01T10:00:00Z" }],
}

const PATHS = [
  "/network",
  "/services/$name",
  "/npcs",
  "/translations",
  "/updates",
  "/updates/$id",
  "/backups",
  "/backups/$id",
  "/users",
  "/payments",
  "/journal",
  "/system",
  "/account",
]

function drawAt(path: string, { open = true }: { open?: boolean } = {}) {
  const root = createRootRoute({
    component: () => (
      <TooltipProvider delayDuration={300}>
        <SidebarProvider defaultOpen={open}>
          <AppFrame me={ME} />
        </SidebarProvider>
      </TooltipProvider>
    ),
  })
  const children = [
    createRoute({ getParentRoute: () => root, path: "/", component: () => <p>a page</p> }),
    ...PATHS.map((to) => createRoute({ getParentRoute: () => root, path: to, component: () => <p>a page</p> })),
  ]
  const router = createRouter({
    routeTree: root.addChildren(children),
    history: createMemoryHistory({ initialEntries: [path] }),
  })
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
}

beforeEach(() => {
  vi.stubGlobal(
    "fetch",
    vi.fn(
      async (url: string) =>
        new Response(JSON.stringify(url === "/api/topology" ? NETWORK_MAP : { services: [] }), {
          status: 200,
          headers: { "Content-Type": "application/json" },
        }),
    ),
  )
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

function asPhone() {
  atWidth(390)
}

function atWidth(value: number) {
  Object.defineProperty(window, "innerWidth", { configurable: true, writable: true, value })
}

afterEach(() => {
  Object.defineProperty(window, "innerWidth", { configurable: true, writable: true, value: 1280 })
})

describe("the frame on a desktop", () => {
  it("draws the page it was asked for, with no header anywhere in the shell", async () => {
    atWidth(1280)
    drawAt("/services/smp")

    await waitFor(() => expect(screen.getByText("a page")).toBeTruthy())
    assert.isNull(document.querySelector("header"), "The shell draws no top bar header.")
  })

  it("shows the expanded sidebar with active row and account controls at desktop width", async () => {
    atWidth(1280)
    drawAt("/services/smp", { open: true })

    await waitFor(() => expect(screen.getByText("a page")).toBeTruthy())
    const sidebar = screen.getByRole("complementary", { name: "Navigation" })
    expect(within(sidebar).getByText("Steward")).toBeTruthy()
    expect(within(sidebar).getByRole("button", { name: "Search pages" })).toBeTruthy()
    expect(within(sidebar).getByRole("button", { name: /Account/ })).toBeTruthy()
    expect((await within(sidebar).findByRole("link", { name: /SMP/ })).getAttribute("aria-current")).toBe("page")
  })

  it("collapses to the icon rail when toggled or when open is false", async () => {
    atWidth(1280)
    drawAt("/services/smp", { open: false })

    await waitFor(() => expect(screen.getByText("a page")).toBeTruthy())
    const toggle = screen.getByRole("button", { name: "Navigation" })
    expect(toggle.getAttribute("aria-expanded")).toBe("false")
    const sidebar = screen.getByRole("complementary", { name: "Navigation" })
    expect(within(sidebar).getByRole("button", { name: "Search pages" })).toBeTruthy()
    expect(within(sidebar).getByRole("button", { name: /Account/ })).toBeTruthy()
    expect((await within(sidebar).findByRole("link", { name: "SMP" })).getAttribute("aria-current")).toBe("page")
  })

  it("opens the account popover from the sidebar footer", async () => {
    atWidth(1280)
    drawAt("/")

    await waitFor(() => expect(screen.getByText("a page")).toBeTruthy())
    fireEvent.click(screen.getByRole("button", { name: /Account/ }))

    expect(await screen.findByRole("link", { name: "Account settings" })).toBeTruthy()
    expect(screen.getByRole("button", { name: /Sign out/ })).toBeTruthy()
  })

  it("answers the navigation toggle", async () => {
    atWidth(1280)
    drawAt("/")
    await waitFor(() => expect(screen.getByText("a page")).toBeTruthy())

    const toggle = screen.getByRole("button", { name: "Navigation" })
    expect(toggle.getAttribute("aria-expanded")).toBe("true")
    fireEvent.click(toggle)

    await waitFor(() =>
      expect(screen.getByRole("button", { name: "Navigation" }).getAttribute("aria-expanded")).toBe("false"),
    )
  })
})

describe("where the desktop sidebar collapses to a rail", () => {
  it.each([
    [1280, "true"],
    [1024, "true"],
    [768, "false"],
    [639, "false"],
  ])("at %ipx the navigation starts expanded: %s", async (width, expanded) => {
    atWidth(width)
    drawAt("/services/smp")

    await waitFor(() => expect(screen.getByText("a page")).toBeTruthy())
    expect(screen.getByRole("button", { name: "Navigation" }).getAttribute("aria-expanded")).toBe(expanded)
  })
  it("makes the dimmed workspace inert while the tablet overlay is open and restores focus on close", async () => {
    atWidth(768)
    const root = createRootRoute({
      component: () => (
        <TooltipProvider delayDuration={300}>
          <SidebarProvider defaultOpen>
            <AppFrame me={ME} />
          </SidebarProvider>
        </TooltipProvider>
      ),
    })
    const children = [
      createRoute({
        getParentRoute: () => root,
        path: "/",
        component: () => <button type="button">Latest backup</button>,
      }),
      ...PATHS.map((to) => createRoute({ getParentRoute: () => root, path: to, component: () => <p>a page</p> })),
    ]
    const router = createRouter({
      routeTree: root.addChildren(children),
      history: createMemoryHistory({ initialEntries: ["/"] }),
    })
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={client}>
        <RouterProvider router={router} />
      </QueryClientProvider>,
    )

    const workspaceButton = await screen.findByRole("button", { name: "Latest backup" })
    workspaceButton.focus()
    expect(document.activeElement).toBe(workspaceButton)

    const toggle = screen.getByRole("button", { name: "Navigation" })
    expect(toggle.getAttribute("aria-expanded")).toBe("false")
    expect(workspaceButton.closest("[inert]")).toBeNull()

    fireEvent.click(toggle)
    await waitFor(() => expect(toggle.getAttribute("aria-expanded")).toBe("true"))
    const inertRegion = workspaceButton.closest("[inert]")
    expect(inertRegion).not.toBeNull()
    expect(inertRegion?.getAttribute("aria-hidden")).toBe("true")

    fireEvent.keyDown(window, { key: "Escape" })
    await waitFor(() => expect(toggle.getAttribute("aria-expanded")).toBe("false"))
    expect(workspaceButton.closest("[inert]")).toBeNull()
    expect(document.activeElement).toBe(workspaceButton)
  })
})

describe("the frame on a phone", () => {
  it("draws a docked bottom bar with brand, search, account, and folded list", async () => {
    asPhone()
    drawAt("/services/smp")

    await waitFor(() => expect(screen.getByText("a page")).toBeTruthy())
    const toggle = screen.getByRole("button", { name: "Navigation" })
    expect(toggle.getAttribute("aria-expanded")).toBe("false")
    const dock = toggle.parentElement!
    await waitFor(() => expect(dock.textContent).toContain("Steward"))
    expect(dock.querySelector('img[src="/icon.png"]')).toBeTruthy()
    expect(within(dock).getByRole("button", { name: "Search pages" })).toBeTruthy()
    expect(within(dock).getByRole("button", { name: /Account/ })).toBeTruthy()
    expect(screen.queryByRole("navigation", { name: "Pages" })).toBeNull()
  })

  it("opens the list inside the dock and closes it again when a place is tapped", async () => {
    asPhone()
    drawAt("/services/smp")
    await waitFor(() => expect(screen.getByText("a page")).toBeTruthy())

    fireEvent.click(screen.getByRole("button", { name: "Navigation" }))
    const list = await screen.findByRole("navigation", { name: "Pages" })
    fireEvent.click(within(list).getByRole("link", { name: /Limbo/ }))

    await waitFor(() =>
      expect(screen.getByRole("button", { name: "Navigation" }).getAttribute("aria-expanded")).toBe("false"),
    )
  })
})
