import { createRootRoute, createRoute, createRouter, lazyRouteComponent, redirect } from "@tanstack/react-router"

import { NotFoundPage } from "@/app/not-found"
import { RouteChunkError, RoutePending } from "@/app/route-boundary"
import { Shell } from "@/app/shell"
import {
  accessSearch,
  announcementsSearch,
  backupsSearch,
  journalSearch,
  leaveLegacyTab,
  networkSearch,
  npcsSearch,
  operationsSearch,
  overviewSearch,
  paymentsSearch,
  personSearch,
  serviceSearch,
  systemSearch,
  translationsSearch,
} from "@/lib/route-search"
import { OverviewPage } from "@/pages/overview"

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
    component: lazyRouteComponent(() => import("@/pages/journal"), "JournalPage"),
    validateSearch: journalSearch,
  }),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/network",
    component: lazyRouteComponent(() => import("@/pages/service"), "NetworkPage"),
    validateSearch: networkSearch,
  }),
  /** The open tab and file live in the URL, so a reload stays on them. */
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/services/$name",
    component: lazyRouteComponent(() => import("@/pages/service"), "ServicePage"),
    validateSearch: serviceSearch,
  }),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/npcs",
    component: lazyRouteComponent(() => import("@/pages/npcs"), "NpcsPage"),
    validateSearch: npcsSearch,
  }),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/npcs/$id",
    component: lazyRouteComponent(() => import("@/pages/npc-detail"), "NpcDetailPage"),
  }),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/translations",
    component: lazyRouteComponent(() => import("@/pages/translations"), "TranslationsPage"),
    validateSearch: translationsSearch,
  }),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/announcements",
    component: lazyRouteComponent(() => import("@/pages/announcements"), "AnnouncementsPage"),
    validateSearch: announcementsSearch,
  }),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/users",
    component: lazyRouteComponent(() => import("@/pages/access"), "AccessPage"),
    validateSearch: accessSearch,
  }),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/users/$id",
    component: lazyRouteComponent(() => import("@/pages/person"), "PersonPage"),
    validateSearch: personSearch,
  }),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/payments",
    component: lazyRouteComponent(() => import("@/pages/payments"), "PaymentsPage"),
    validateSearch: paymentsSearch,
  }),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/operations",
    component: lazyRouteComponent(() => import("@/pages/operations-hub"), "OperationsHub"),
    validateSearch: operationsSearch,
    beforeLoad: leaveLegacyTab,
  }),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/runs/$id",
    component: lazyRouteComponent(() => import("@/pages/operations-hub"), "RunDetailPage"),
  }),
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
    component: lazyRouteComponent(() => import("@/pages/system"), "SystemPage"),
    validateSearch: systemSearch,
  }),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/account",
    component: lazyRouteComponent(() => import("@/pages/account"), "AccountPage"),
  }),
]

const routeTree = rootRoute.addChildren(routes)

export const router = createRouter({
  routeTree,
  defaultPreload: "intent",
  defaultPendingMs: 150,
  defaultPendingComponent: RoutePending,
  defaultErrorComponent: RouteChunkError,
  // Served from a jar behind Caddy at the root of its own host, so there is no basepath.
  scrollRestoration: true,
})

declare module "@tanstack/react-router" {
  interface Register {
    router: typeof router
  }
}
