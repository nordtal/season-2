import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import {
  RouterProvider,
  createMemoryHistory,
  createRootRoute,
  createRoute,
  createRouter,
  useRouterState,
} from "@tanstack/react-router"
import { useEffect, useState, type ReactNode } from "react"
import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react"
import { afterEach, assert, beforeEach, describe, expect, it, vi } from "vitest"

import { AppFrame } from "@/app/frames"
import type { Me } from "@/lib/api"
import { NETWORK_MAP } from "@/lib/query-fixtures"
import { SidebarProvider } from "@/components/ui/sidebar"
import { TooltipProvider } from "@/components/ui/tooltip"

function APage() {
  return <p>a page</p>
}

/** A page whose title renders a moment after the page, as one does that waits for its data. */
function SlowTitlePage() {
  const pathname = useRouterState({ select: (state) => state.location.pathname })
  const [ready, setReady] = useState(false)
  useEffect(() => {
    const timer = setTimeout(() => setReady(true), 50)
    return () => clearTimeout(timer)
  }, [])
  return (
    <div>
      {ready ? <h1>{`Title of ${pathname}`}</h1> : null}
      <button type="button">Row</button>
    </div>
  )
}

/** A page that puts the focus on its own field as it opens, as a link to one field does. */
function FieldPage() {
  const pathname = useRouterState({ select: (state) => state.location.pathname })
  useEffect(() => {
    document.querySelector<HTMLElement>(`[data-page="${pathname}"]`)?.focus()
  }, [pathname])
  return (
    <div>
      <h1>Field page</h1>
      <input data-page={pathname} aria-label="Linked field" />
    </div>
  )
}

/** jsdom has no layout, so a browser checks how each shape looks. */
const ME = {
  signedIn: true,
  id: "214906139328839681",
  name: "ally",
  csrf: "t",
  relyingPartyId: "nordtal.eu",
  stepUpHolds: [],
  authenticatorOffered: false,
  verified: true,
  keys: [{ id: "k1", label: "YubiKey", registeredAt: "2026-09-01T10:00:00Z" }],
  minecraftHeadBaseUrl: "",
} satisfies Me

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

function drawAt(path: string, { open = true, page: Page = APage }: { open?: boolean; page?: () => ReactNode } = {}) {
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
    createRoute({ getParentRoute: () => root, path: "/", component: Page }),
    ...PATHS.map((to) => createRoute({ getParentRoute: () => root, path: to, component: Page })),
  ]
  const router = createRouter({
    routeTree: root.addChildren(children),
    history: createMemoryHistory({ initialEntries: [path] }),
  })
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return Object.assign(
    render(
      <QueryClientProvider client={client}>
        <RouterProvider router={router} />
      </QueryClientProvider>,
    ),
    { router },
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
  it("moves the focus to the new page's title once it renders, after a row inside the old page opened it", async () => {
    atWidth(1280)
    const { router } = drawAt("/users", { page: SlowTitlePage })
    const row = await screen.findByRole("button", { name: "Row" })
    row.focus()
    await act(() => router.navigate({ to: "/payments" }))
    await waitFor(() => expect(document.activeElement?.textContent).toBe("Title of /payments"))
  })

  it("keeps the focus on a field the new page focused as it opened", async () => {
    atWidth(1280)
    const { router } = drawAt("/users", { page: FieldPage })
    await screen.findByRole("textbox", { name: "Linked field" })
    screen.getByRole("heading", { name: "Field page" }).tabIndex = -1
    screen.getByRole("heading", { name: "Field page" }).focus()
    await act(() => router.navigate({ to: "/payments" }))
    const field = await screen.findByRole("textbox", { name: "Linked field" })
    await waitFor(() => expect(document.activeElement).toBe(field))
  })

  it("moves the focus to the new page's title after a sidebar link opened it", async () => {
    atWidth(1280)
    drawAt("/users", { page: SlowTitlePage })
    const sidebar = await screen.findByRole("complementary", { name: "Navigation" })
    fireEvent.click(await within(sidebar).findByRole("link", { name: /Payments/ }))
    await waitFor(() => expect(document.activeElement?.textContent).toBe("Title of /payments"))
  })

  it("goes to Hunger Games with G then H while the service runs", async () => {
    atWidth(1280)
    vi.stubGlobal(
      "fetch",
      vi.fn(
        async (url: string) =>
          new Response(
            JSON.stringify(
              url === "/api/topology"
                ? NETWORK_MAP
                : {
                    services: [{ service: "hunger-games", containerId: "c1", state: "running", name: "hunger-games" }],
                  },
            ),
            { status: 200, headers: { "Content-Type": "application/json" } },
          ),
      ),
    )
    const { router } = drawAt("/network")
    await screen.findByRole("link", { name: /Hunger Games/ })
    await waitFor(() => {
      fireEvent.keyDown(window, { key: "g" })
      fireEvent.keyDown(window, { key: "h" })
      expect(router.state.location.pathname).toBe("/services/hunger-games")
    })
  })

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
    const toggle = screen.getByRole("button", { name: "Expand navigation" })
    expect(toggle.getAttribute("aria-expanded")).toBe("false")
    const sidebar = screen.getByRole("complementary", { name: "Navigation" })
    expect(within(sidebar).getByRole("button", { name: "Search pages" })).toBeTruthy()
    expect(within(sidebar).getByRole("button", { name: /Account/ })).toBeTruthy()
    expect((await within(sidebar).findByRole("link", { name: "SMP" })).getAttribute("aria-current")).toBe("page")
  })

  it("opens the account popover from the name in the sidebar footer", async () => {
    atWidth(1280)
    drawAt("/")

    await waitFor(() => expect(screen.getByText("a page")).toBeTruthy())
    fireEvent.click(screen.getByText(ME.name, { exact: true }))

    expect(await screen.findByRole("link", { name: "Account settings" })).toBeTruthy()
    expect(within(screen.getByRole("dialog")).queryByText(ME.id, { exact: false })).toBeNull()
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
      expect(screen.getByRole("button", { name: "Expand navigation" }).getAttribute("aria-expanded")).toBe("false"),
    )
    expect(document.activeElement).toBe(screen.getByRole("button", { name: "Expand navigation" }))
  })

  it("keeps the desktop spacer wide until the sidebar width transition ends on collapse", async () => {
    atWidth(1280)
    drawAt("/")
    await waitFor(() => expect(screen.getByText("a page")).toBeTruthy())

    const spacer = document.querySelector('[data-slot="sidebar-spacer"]')
    const sidebar = screen.getByRole("complementary", { name: "Navigation" })
    expect(spacer?.className).toContain("w-sidebar")

    fireEvent.click(screen.getByRole("button", { name: "Navigation" }))
    await screen.findByRole("button", { name: "Expand navigation" })
    expect(spacer?.className).toContain("w-sidebar")

    const end = new Event("transitionend", { bubbles: true })
    Object.defineProperty(end, "propertyName", { value: "width" })
    fireEvent(sidebar, end)
    expect(spacer?.className).toContain("w-rail")
  })
})

describe("where the desktop sidebar collapses to a rail", () => {
  it.each([
    [1280, "true"],
    [1024, "false"],
    [768, "false"],
    [639, "false"],
  ])("at %ipx the navigation starts expanded: %s", async (width, expanded) => {
    atWidth(width)
    drawAt("/services/smp")

    await waitFor(() => expect(screen.getByText("a page")).toBeTruthy())
    const label = expanded === "false" && width >= 768 ? "Expand navigation" : "Navigation"
    expect(screen.getByRole("button", { name: label }).getAttribute("aria-expanded")).toBe(expanded)
  })
  it("keeps the sidebar expanded at 1280px on Translations just like every other route", async () => {
    atWidth(1280)
    drawAt("/translations")

    await waitFor(() => expect(screen.getByText("a page")).toBeTruthy())
    expect(screen.getByRole("button", { name: "Navigation" }).getAttribute("aria-expanded")).toBe("true")
  })
  it("expands the desktop rail from the logo below 1280px, then lets the logo take focus to Overview", async () => {
    atWidth(1024)
    const { router } = drawAt("/translations", { page: SlowTitlePage })
    const logo = await screen.findByRole("button", { name: "Expand navigation" })
    logo.focus()
    fireEvent.click(logo)

    const overview = await screen.findByRole("link", { name: "Steward Overview" })
    expect(document.activeElement).toBe(overview)
    expect(router.state.location.pathname).toBe("/translations")

    fireEvent.keyDown(window, { key: "Escape" })
    const reopenedLogo = await screen.findByRole("button", { name: "Expand navigation" })
    expect(document.activeElement).toBe(reopenedLogo)
    fireEvent.click(reopenedLogo)
    fireEvent.click(await screen.findByRole("link", { name: "Steward Overview" }))
    await waitFor(() => expect(document.activeElement?.textContent).toBe("Title of /"))
    expect(router.state.location.pathname).toBe("/")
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

    expect(screen.getByRole("button", { name: "Expand navigation" }).getAttribute("aria-expanded")).toBe("false")
    expect(workspaceButton.closest("[inert]")).toBeNull()

    fireEvent.keyDown(workspaceButton, { key: "b", ctrlKey: true })
    const toggle = await screen.findByRole("button", { name: "Navigation" })
    expect(toggle.getAttribute("aria-expanded")).toBe("true")
    const inertRegion = workspaceButton.closest("[inert]")
    expect(inertRegion).not.toBeNull()
    expect(inertRegion?.getAttribute("aria-hidden")).toBe("true")

    fireEvent.keyDown(window, { key: "Escape" })
    await screen.findByRole("button", { name: "Expand navigation" })
    expect(workspaceButton.closest("[inert]")).toBeNull()
    expect(document.activeElement).toBe(workspaceButton)
  })

  it("keeps the compact overlay scrim and rail placeholder mounted across collapse", async () => {
    atWidth(1024)
    drawAt("/services/smp")
    await waitFor(() => expect(screen.getByText("a page")).toBeTruthy())

    const scrim = document.querySelector('[data-slot="sidebar-scrim"]')
    expect(scrim).not.toBeNull()
    expect(scrim?.className).toContain("opacity-0")
    expect(scrim?.className).toContain("pointer-events-none")

    fireEvent.click(screen.getByRole("button", { name: "Expand navigation" }))
    await screen.findByRole("button", { name: "Navigation" })
    expect(scrim?.className).toContain("opacity-100")
    expect(scrim?.className).not.toContain("pointer-events-none")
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
