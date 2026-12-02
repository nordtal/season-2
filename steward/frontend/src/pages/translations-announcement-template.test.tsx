import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from "@tanstack/react-router"
import { cleanup, render, waitFor } from "@testing-library/react"
import { afterEach, describe, expect, it } from "vitest"

import { announcementsSearch } from "@/pages/announcements"
import { TranslationsPage, translationsSearch } from "@/pages/translations"

afterEach(cleanup)

describe("the announcement template", () => {
  it("has one home: a Translations link to it opens the base template under Announcements", async () => {
    const root = createRootRoute()
    const router = createRouter({
      routeTree: root.addChildren([
        createRoute({
          getParentRoute: () => root,
          path: "/translations",
          component: TranslationsPage,
          validateSearch: translationsSearch,
        }),
        createRoute({
          getParentRoute: () => root,
          path: "/announcements",
          component: () => <p>Announcements</p>,
          validateSearch: announcementsSearch,
        }),
      ]),
      history: createMemoryHistory({ initialEntries: ["/translations?document=discord/announcement"] }),
    })
    render(
      <QueryClientProvider client={new QueryClient()}>
        <RouterProvider router={router} />
      </QueryClientProvider>,
    )
    await waitFor(() => expect(router.state.location.pathname).toBe("/announcements"))
    expect(router.state.location.search).toEqual({ template: "base" })
  })
})
