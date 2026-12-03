import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from "@tanstack/react-router"
import { cleanup, render, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import type { AnnouncementList, DocumentView } from "@/lib/api"
import { resetDrafts } from "@/lib/drafts"
import { urlOf, wideScreen } from "@/lib/query-fixtures"
import { TooltipProvider } from "@/components/ui/tooltip"
import { AnnouncementsPage, announcementsSearch } from "@/pages/announcements"

const TEMPLATE: DocumentView = {
  declaration: {
    namespace: "discord",
    name: "announcement",
    title: "Write announcement",
    englishOnly: false,
    area: "Announcements",
    shape: "MESSAGE",
    rows: 0,
    values: {},
    slots: [],
  },
  slotLabels: {},
  services: ["discord-bot"],
  game: false,
  packaged: { parts: [] },
  hash: "h",
  outdated: false,
  adapted: [],
  status: { changed: false, missing: false, identical: false, fallenBack: false, languages: {} },
  revision: "",
}

const LIST: AnnouncementList = {
  drafts: [
    {
      id: 7,
      document: { parts: [{ type: "TEXT", lines: [{ text: { en: "Summer launch", de: "Sommerstart" } }] }] },
      changed: "2026-11-30T10:00:00Z",
      targets: [],
    },
  ],
  sent: [],
  templates: [],
  languages: ["en", "de"],
  defaultChannels: { en: "222", de: "111" },
  guildId: "999999",
  template: TEMPLATE,
  globals: {},
}

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  resetDrafts()
})

describe("a link to an announcement field", () => {
  it("opens the field in the language the link names", async () => {
    wideScreen()
    vi.stubGlobal("fetch", (input: RequestInfo | URL) => {
      const url = urlOf(input)
      if (url === "/api/announcements") return Promise.resolve(Response.json(LIST))
      if (url === "/api/documents/render")
        return Promise.resolve(Response.json({ components: 1, most: 40, problems: [] }))
      if (url === "/api/discord/channels") return Promise.resolve(Response.json({ available: true, entries: [] }))
      return Promise.resolve(Response.json({}, { status: 404 }))
    })
    const root = createRootRoute()
    const router = createRouter({
      routeTree: root.addChildren([
        createRoute({
          getParentRoute: () => root,
          path: "/announcements",
          component: AnnouncementsPage,
          validateSearch: announcementsSearch,
        }),
      ]),
      history: createMemoryHistory({
        initialEntries: ["/announcements?field=parts%2F0%2Flines%2F0&lang=de&announcement=7"],
      }),
    })
    render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <TooltipProvider>
          <RouterProvider router={router} />
        </TooltipProvider>
      </QueryClientProvider>,
    )

    const article = await screen.findByRole("article")
    await waitFor(() => expect(document.activeElement?.textContent).toBe("Sommerstart"))
    expect(article.contains(document.activeElement)).toBe(true)
    for (const toggle of screen.getAllByRole("radiogroup", { name: "Language" })) {
      expect(within(toggle).getByRole("radio", { checked: true }).textContent).toBe("DE")
    }
  })
})
