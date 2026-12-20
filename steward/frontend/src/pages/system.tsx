import { useNavigate, useSearch } from "@tanstack/react-router"

import { PAGE_GAP } from "@/app/frames"
import { usePendingCounts } from "@/app/pending-indicator"
import { PageHead } from "@/components/steward/page-head"
import { PageTabList, PageTabs, useRouteTab } from "@/components/steward/page-tabs"
import { PendingReview } from "@/components/steward/pending-review"
import { QueryState, SkeletonText } from "@/components/steward/query-state"
import { ServiceTable } from "@/components/steward/service-table"
import { ServiceSettings, SettingsBackButton } from "@/components/steward/settings"
import { SettingsIndex } from "@/components/steward/settings-index"
import { AlertsUnavailableBadge, CountBadge } from "@/components/steward/status"
import { SystemEnvironmentCard } from "@/components/steward/system-environment-card"
import { TERM_ICON } from "@/components/steward/term-icons"
import { ClockCountdownIcon, ListIcon } from "@/components/ui/icons"
import { TabsContent } from "@/components/ui/tabs"
import { alertsUnavailableCause, currentAlerts } from "@/lib/alerts"
import { useAlerts, useServices } from "@/lib/queries"
import { isInfrastructureService, servicePlace } from "@/lib/services"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import { useTier } from "@/lib/viewport"

import { systemSearch, type SystemSearch } from "@/lib/route-search"

export { systemSearch, type SystemSearch }

type SystemTab = "services" | "settings" | "index" | "pending"

const SYSTEM_TABS: readonly SystemTab[] = ["services", "settings", "index", "pending"]

/** Infrastructure services, Steward settings, the browsable Settings Index and global pending review. */
export function SystemPage() {
  const search = useSearch({ from: "/system" })
  const navigate = useNavigate({ from: "/system" })
  const services = useServices()
  const alerts = useAlerts()
  const pending = usePendingCounts()
  const alertsUnavailable = alertsUnavailableCause(alerts)
  const [tab, setTab] = useRouteTab(SYSTEM_TABS, {
    fallback: "services",
    keep: { settings: ["file"], index: ["q", "service", "owner", "state", "view"] },
  })

  const allInfra = services.data
    ? services.data.services
        .filter((row) => isInfrastructureService(row))
        .toSorted((one, other) => servicePlace(one.service) - servicePlace(other.service))
    : undefined

  const isPhoneSettings = useTier() === "phone"
  const onFile = (file: string | undefined, replace?: boolean) =>
    void navigate({ search: file ? { tab: "settings", file } : { tab: "settings" }, replace })
  const onIndexSearchChange = (next: SystemSearch) => void navigate({ search: next, replace: true })
  const settingsBack =
    isPhoneSettings && tab === "settings" && search.file !== undefined ? (
      <SettingsBackButton onBack={() => onFile(undefined)} />
    ) : undefined

  return (
    <PageTabs
      value={tab}
      onValueChange={setTab}
      viewportFrame={tab === "settings" ? "xl" : undefined}
      className={cn("flex flex-col", PAGE_GAP.standard, tab === "settings" && "xl:min-h-0 xl:flex-1")}
    >
      <PageHead
        title={t("steward.shell.page", { page: "system" })}
        back={settingsBack}
        state={alertsUnavailable ? <AlertsUnavailableBadge cause={alertsUnavailable} /> : undefined}
        tabs={
          <PageTabList
            tabs={[
              { value: "services", icon: TERM_ICON.service, label: t("steward.system.services") },
              { value: "settings", icon: TERM_ICON.settings, label: t("steward.system.settings") },
              { value: "index", icon: ListIcon, label: t("steward.system.index") },
              {
                value: "pending",
                icon: ClockCountdownIcon,
                label: (
                  <span className="inline-flex items-center gap-1.5">
                    <span>{t("steward.system.pending")}</span>
                    {pending.total > 0 ? <CountBadge count={pending.total} /> : null}
                  </span>
                ),
              },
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

      <TabsContent value="settings" className="xl:flex xl:min-h-0 xl:flex-1 xl:flex-col">
        <ServiceSettings
          service="steward"
          also="steward-agent"
          file={search.file}
          field={search.field}
          backInPageHead
          onFile={onFile}
        />
      </TabsContent>

      <TabsContent value="index">
        <SettingsIndex search={search} onSearchChange={onIndexSearchChange} />
      </TabsContent>

      <TabsContent value="pending">
        <PendingReview />
      </TabsContent>
    </PageTabs>
  )
}
