import { createRootRoute, createRoute, createRouter } from "@tanstack/react-router"

import { NotFoundPage } from "@/app/not-found"
import { Shell } from "@/app/shell"
import { AccessPage } from "@/pages/access"
import { AccountPage } from "@/pages/account"
import { AnnouncementsPage, announcementsSearch } from "@/pages/announcements"
import { BackupRunDetailPage, BackupsPage, backupsSearch } from "@/pages/backups"
import { JournalPage } from "@/pages/journal"
import { NpcDetailPage, NpcsPage, npcsSearch } from "@/pages/npcs"
import { UpdateRunPage } from "@/pages/operations"
import { OverviewPage } from "@/pages/overview"
import { PaymentsPage } from "@/pages/payments"
import { PersonPage, personSearch } from "@/pages/person"
import { NetworkPage, ServicePage, networkSearch, serviceSearch } from "@/pages/service"
import { SystemPage, systemSearch } from "@/pages/system"
import { TranslationsPage, translationsSearch } from "@/pages/translations"
import { UpdatesPage } from "@/pages/updates"

/**
 * The route tree, written out, because a generated `routeTree.gen.ts` would keep `viteBuild` out of date.
 */

const rootRoute = createRootRoute({
  component: Shell,
  notFoundComponent: NotFoundPage,
})

const routes = [
  createRoute({ getParentRoute: () => rootRoute, path: "/", component: OverviewPage }),
  createRoute({ getParentRoute: () => rootRoute, path: "/journal", component: JournalPage }),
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
  createRoute({ getParentRoute: () => rootRoute, path: "/users", component: AccessPage }),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/users/$id",
    component: PersonPage,
    validateSearch: personSearch,
  }),
  createRoute({ getParentRoute: () => rootRoute, path: "/payments", component: PaymentsPage }),
  createRoute({ getParentRoute: () => rootRoute, path: "/updates", component: UpdatesPage }),
  createRoute({ getParentRoute: () => rootRoute, path: "/updates/$id", component: UpdateRunPage }),
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/backups",
    component: BackupsPage,
    validateSearch: backupsSearch,
  }),
  createRoute({ getParentRoute: () => rootRoute, path: "/backups/$id", component: BackupRunDetailPage }),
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
