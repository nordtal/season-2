import { useNavigate, useSearch } from "@tanstack/react-router"

import { PageHead } from "@/components/steward/page-head"
import { PageTabList, PageTabs, useRouteTab } from "@/components/steward/page-tabs"
import { QueryState, SkeletonText } from "@/components/steward/query-state"
import { ServiceTable } from "@/components/steward/service-table"
import { ServiceSettings } from "@/components/steward/settings"
import { SystemEnvironmentCard } from "@/components/steward/system-environment-card"
import { AlertsUnavailableBadge } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { TabsContent } from "@/components/ui/tabs"
import { alertsUnavailableCause, currentAlerts } from "@/lib/alerts"
import { useAlerts, useServices } from "@/lib/queries"
import { isInfrastructureService, servicePlace } from "@/lib/services"
import { t } from "@/lib/texts"

export type SystemSearch = {
  tab?: "settings"
  file?: string
  /** The control of an open settings topic that a link leads to. */
  field?: string
}

export function systemSearch(search: Record<string, unknown>): SystemSearch {
  const answer: SystemSearch = {}
  if (search.tab === "settings") answer.tab = search.tab
  if (typeof search.file === "string" && search.file !== "") answer.file = search.file
  if (typeof search.field === "string" && search.field !== "") answer.field = search.field
  return answer
}

type SystemTab = "services" | "settings"

const SYSTEM_TABS: readonly SystemTab[] = ["services", "settings"]

/** Infrastructure services and Steward's own settings. Ctrl+K finds every setting of every service. */
export function SystemPage() {
  const search = useSearch({ from: "/system" })
  const navigate = useNavigate({ from: "/system" })
  const services = useServices()
  const alerts = useAlerts()
  const alertsUnavailable = alertsUnavailableCause(alerts)
  const [tab, setTab] = useRouteTab(SYSTEM_TABS, { fallback: "services", keep: { settings: ["file"] } })

  const allInfra = services.data
    ? services.data.services
        .filter((row) => isInfrastructureService(row))
        .toSorted((one, other) => servicePlace(one.service) - servicePlace(other.service))
    : undefined

  return (
    <PageTabs value={tab} onValueChange={setTab} className="flex flex-col">
      <PageHead
        title={t("steward.shell.page", { page: "system" })}
        state={alertsUnavailable ? <AlertsUnavailableBadge cause={alertsUnavailable} /> : undefined}
        tabs={
          <PageTabList
            tabs={[
              { value: "services", icon: TERM_ICON.service, label: t("steward.system.services") },
              { value: "settings", icon: TERM_ICON.settings, label: t("steward.system.settings") },
            ]}
          />
        }
      />

      <TabsContent value="services" className="flex flex-col gap-4">
        <QueryState query={services}>
          {(answer) =>
            answer ? (
              <ServiceTable groups={[{ id: "infrastructure", rows: allInfra ?? [] }]} alerts={currentAlerts(alerts)} />
            ) : (
              <SkeletonText width="long" />
            )
          }
        </QueryState>
        <SystemEnvironmentCard />
      </TabsContent>

      <TabsContent value="settings">
        <ServiceSettings
          service="steward"
          also="steward-agent"
          file={search.file}
          field={search.field}
          onFile={(file, replace) =>
            void navigate({ search: file ? { tab: "settings", file } : { tab: "settings" }, replace })
          }
        />
      </TabsContent>
    </PageTabs>
  )
}
