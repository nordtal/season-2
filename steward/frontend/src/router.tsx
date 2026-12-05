import { createRootRoute, createRoute, createRouter, redirect } from "@tanstack/react-router"

import { NotFoundPage } from "@/app/not-found"
import { Shell } from "@/app/shell"
import { AccessPage, accessSearch } from "@/pages/access"
import { AccountPage } from "@/pages/account"
import { AnnouncementsPage, announcementsSearch } from "@/pages/announcements"
import { backupsSearch } from "@/pages/backups"
import { JournalPage, journalSearch } from "@/pages/journal"
import { NpcDetailPage, NpcsPage, npcsSearch } from "@/pages/npcs"
import { OperationsHub, RunDetailPage, leaveLegacyTab, operationsSearch } from "@/pages/operations-hub"
import { OverviewPage, overviewSearch } from "@/pages/overview"
import { PaymentsPage, paymentsSearch } from "@/pages/payments"
import { PersonPage, personSearch } from "@/pages/person"
import { NetworkPage, ServicePage, networkSearch, serviceSearch } from "@/pages/service"
import { SystemPage, systemSearch } from "@/pages/system"
import { TranslationsPage, translationsSearch } from "@/pages/translations"

/**
 * The route tree, written out, because a generated `routeTree.gen.ts` would keep `viteBuild` out of date.
 */

const rootRoute = createRootRoute({
  component: Shell,
  notFoundComponent: NotFoundPage,
})

const routes = [
  createRoute({ getParentRoute: () => rootRoute, path: "/", component: OverviewPage, validateSearch: overviewSearch }),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/journal",
    component: JournalPage,
    validateSearch: journalSearch,
  }),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/network",
    component: NetworkPage,
    validateSearch: networkSearch,
  }),
  /** The open tab and file live in the URL, so a reload stays on them. */
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/services/$name",
    component: ServicePage,
    validateSearch: serviceSearch,
  }),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/npcs",
    component: NpcsPage,
    validateSearch: npcsSearch,
  }),
  createRoute({ getParentRoute: () => rootRoute, path: "/npcs/$id", component: NpcDetailPage }),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/translations",
    component: TranslationsPage,
    validateSearch: translationsSearch,
  }),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/announcements",
    component: AnnouncementsPage,
    validateSearch: announcementsSearch,
  }),
  createRoute({ getParentRoute: () => rootRoute, path: "/users", component: AccessPage, validateSearch: accessSearch }),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/users/$id",
    component: PersonPage,
    validateSearch: personSearch,
  }),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/payments",
    component: PaymentsPage,
    validateSearch: paymentsSearch,
  }),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/operations",
    component: OperationsHub,
    validateSearch: operationsSearch,
    beforeLoad: leaveLegacyTab,
  }),
  createRoute({ getParentRoute: () => rootRoute, path: "/runs/$id", component: RunDetailPage }),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/updates",
    beforeLoad: ({ location }) => {
      const search = location.search as Record<string, unknown>
      const field = typeof search.field === "string" && search.field !== "" ? search.field : undefined
      const storage = location.hash === "update-schedule" || field !== undefined
      throw redirect({
        to: "/operations",
        search: { tab: storage ? "storage" : undefined, field },
        hash: location.hash,
        replace: true,
      })
    },
  }),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/backups",
    validateSearch: backupsSearch,
    beforeLoad: ({ search, location }) => {
      const storage = search.tab === "storage" || search.google || search.field || location.hash === "backup-settings"
      throw redirect({
        to: "/operations",
        search: {
          tab: storage ? "storage" : search.tab === "runs" ? "runs" : "backups",
          kind: search.tab === "runs" ? "BACKUP" : undefined,
          google: search.google,
          field: search.field,
        },
        hash: location.hash,
        replace: true,
      })
    },
  }),
  ...(["/updates/$id", "/backups/$id"] as const).map((path) =>
    createRoute({
      getParentRoute: () => rootRoute,
      path,
      beforeLoad: ({ params }) => {
        throw redirect({ to: "/runs/$id", params, replace: true })
      },
    }),
  ),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/system",
    component: SystemPage,
    validateSearch: systemSearch,
  }),
  createRoute({ getParentRoute: () => rootRoute, path: "/account", component: AccountPage }),
]

const routeTree = rootRoute.addChildren(routes)

export const router = createRouter({
  routeTree,
  defaultPreload: "intent",
  // Served from a jar behind Caddy at the root of its own host, so there is no basepath.
  scrollRestoration: true,
})

declare module "@tanstack/react-router" {
  interface Register {
    router: typeof router
  }
}
