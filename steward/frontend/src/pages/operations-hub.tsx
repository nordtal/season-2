import { useEffect, useState } from "react"
import { useLocation, useNavigate, useParams, useSearch } from "@tanstack/react-router"

import { PageHead } from "@/components/steward/page-head"
import { PageTabList, PageTabs, useRouteField, useRouteTab } from "@/components/steward/page-tabs"
import { RunsTable } from "@/components/steward/runs-table"
import { UpdateScheduleSettings } from "@/components/steward/settings-topics/update-schedule"
import { runKind } from "@/components/steward/status"
import { Label } from "@/components/ui/label"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { TabsContent } from "@/components/ui/tabs"
import type { UpdateKind } from "@/lib/api.gen"
import { listSearch, type ListSearch } from "@/lib/list-state"
import { t } from "@/lib/texts"
import {
  ARCHIVE_FILTERS,
  BackupArchives,
  BackupArchivesActions,
  BackupStorage,
  OperationsAlertsState,
  RunArchives,
} from "@/pages/backups"
import { RunPage } from "@/pages/operations"
import { AvailableOperations, AvailableOperationsActions, AvailableOperationsState } from "@/pages/updates"

const TABS = ["available", "runs", "backups", "storage"] as const
const KINDS = [
  "UPDATE",
  "RESTART",
  "BACKUP",
  "DOWN",
  "START",
  "RESTORE",
  "RECREATE",
  "DEPLOY",
  "REMOVE_PLUGIN",
  "SWITCH_MODE",
  "LIVE_SWAP",
  "ROLLBACK",
  "INSTALL",
] as const satisfies readonly UpdateKind[]

type OperationsSearch = {
  tab?: (typeof TABS)[number]
  kind?: (typeof KINDS)[number]
  google?: string
  field?: string
} & ListSearch<(typeof ARCHIVE_FILTERS)[number]>

export function operationsSearch(search: Record<string, unknown>): OperationsSearch {
  return {
    ...listSearch(search, ARCHIVE_FILTERS),
    tab: TABS.find((tab) => tab === search.tab),
    kind: KINDS.find((kind) => kind === search.kind),
    google: typeof search.google === "string" ? search.google : undefined,
    field: typeof search.field === "string" && search.field !== "" ? search.field : undefined,
  }
}

const STORAGE_ANCHORS = new Set(["update-schedule", "backup-settings"])

export function OperationsHub() {
  const { tab: searchTab, kind, google } = useSearch({ from: "/operations" })
  const hash = useLocation({ select: (location) => location.hash })
  const field = useRouteField()
  const navigate = useNavigate({ from: "/operations" })
  const [restoreOpen, setRestoreOpen] = useState(false)
  const [restoreTarget, setRestoreTarget] = useState("")
  const [routeTab, setTab] = useRouteTab(TABS, {
    fallback: "available",
    keep: { runs: ["kind"], backups: ARCHIVE_FILTERS, storage: ["google"] },
    legacyHashes: {
      "backup-settings": { tab: "storage", keepHash: true },
      "update-schedule": { tab: "storage", keepHash: true },
    },
  })
  const tab = google && searchTab === undefined ? "storage" : routeTab

  useEffect(() => {
    if (tab !== "storage" || field !== undefined || !STORAGE_ANCHORS.has(hash)) return undefined
    const scrollToSection = () => {
      const target = document.getElementById(hash)
      if (!target) return
      const viewport = target.closest<HTMLElement>('[data-slot="scroll-area-viewport"]')
      if (viewport && viewport.scrollHeight > viewport.clientHeight) {
        const viewRect = viewport.getBoundingClientRect()
        const itemRect = target.getBoundingClientRect()
        if (viewRect.height > 0) {
          viewport.scrollTop = Math.max(0, viewport.scrollTop + itemRect.top - viewRect.top - 16)
          return
        }
      }
      target.scrollIntoView({ block: "start" })
    }
    scrollToSection()
    const frame = window.requestAnimationFrame(scrollToSection)
    return () => window.cancelAnimationFrame(frame)
  }, [tab, hash, field])

  const headState = tab === "available" ? <AvailableOperationsState /> : <OperationsAlertsState />

  const headActions =
    tab === "available" ? (
      <AvailableOperationsActions />
    ) : tab === "backups" ? (
      <BackupArchivesActions
        restoreOpen={restoreOpen}
        restoreTarget={restoreTarget}
        onRestoreTargetChange={setRestoreTarget}
        onRestoreOpenChange={(next) => {
          setRestoreOpen(next)
          if (!next) setRestoreTarget("")
        }}
      />
    ) : undefined

  return (
    <PageTabs value={tab} onValueChange={setTab} className="flex flex-col gap-4">
      <PageHead
        title={t("steward.operations.title")}
        state={headState}
        actions={headActions}
        tabs={
          <PageTabList
            tabs={[
              { value: "available", label: t("steward.operations.available") },
              { value: "runs", label: t("steward.backups.runs") },
              { value: "backups", label: t("steward.backups.title") },
              { value: "storage", label: t("steward.backups.schedule-storage") },
            ]}
          />
        }
      />
      <TabsContent value="available">
        <AvailableOperations />
      </TabsContent>
      <TabsContent value="runs" className="flex flex-col gap-4">
        <div className="flex flex-wrap items-center gap-2">
          <Label htmlFor="run-kind">{t("steward.updates.kind")}</Label>
          <Select
            value={kind ?? "all"}
            onValueChange={(value) => void navigate({ search: operationsSearch({ tab: "runs", kind: value, google }) })}
          >
            <SelectTrigger id="run-kind">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value="all">{t("steward.operations.all-kinds")}</SelectItem>
              {KINDS.map((each) => (
                <SelectItem key={each} value={each}>
                  {runKind(each)}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </div>
        <RunsTable kind={kind} />
      </TabsContent>
      <TabsContent value="backups">
        <BackupArchives
          onRestore={(archive) => {
            setRestoreTarget(archive)
            setRestoreOpen(true)
          }}
        />
      </TabsContent>
      <TabsContent value="storage" className="flex flex-col gap-6">
        <div id="update-schedule" className="scroll-mt-4">
          <UpdateScheduleSettings title={t("steward.settings-kit.steward-updates")} focus={field} embedded />
        </div>
        <BackupStorage focus={field} />
      </TabsContent>
    </PageTabs>
  )
}

export function RunDetailPage() {
  const { id } = useParams({ from: "/runs/$id" })
  return <RunPage id={id}>{(run) => (run.kind === "BACKUP" ? <RunArchives run={run} /> : null)}</RunPage>
}
