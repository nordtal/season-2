import { useNavigate, useParams, useSearch } from "@tanstack/react-router"

import { PageHead } from "@/components/steward/page-head"
import { RunsTable } from "@/components/steward/runs-table"
import { UpdateSchedulePanel } from "@/components/steward/settings-topics/steward-service"
import { runKind } from "@/components/steward/status"
import { Label } from "@/components/ui/label"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs"
import type { UpdateKind } from "@/lib/api.gen"
import { t } from "@/lib/texts"
import { BackupArchives, BackupStorage, RunArchives } from "@/pages/backups"
import { RunPage } from "@/pages/operations"
import { AvailableOperations } from "@/pages/updates"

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
}

export function operationsSearch(search: Record<string, unknown>): OperationsSearch {
  return {
    tab: TABS.find((tab) => tab === search.tab),
    kind: KINDS.find((kind) => kind === search.kind),
    google: typeof search.google === "string" ? search.google : undefined,
  }
}

export function OperationsHub() {
  const { tab, kind, google } = useSearch({ from: "/operations" })
  const navigate = useNavigate({ from: "/operations" })
  return (
    <Tabs
      value={tab ?? "available"}
      onValueChange={(value) => void navigate({ search: operationsSearch({ tab: value, kind, google }), hash: "" })}
      className="flex flex-col gap-4"
    >
      <PageHead
        title={t("steward.operations.title")}
        tabs={
          <TabsList variant="line" className="max-sm:flex-wrap max-sm:justify-start max-sm:data-[variant=line]:h-auto">
            <TabsTrigger value="available">{t("steward.operations.available")}</TabsTrigger>
            <TabsTrigger value="runs">{t("steward.backups.runs")}</TabsTrigger>
            <TabsTrigger value="backups">{t("steward.backups.title")}</TabsTrigger>
            <TabsTrigger value="storage">{t("steward.backups.schedule-storage")}</TabsTrigger>
          </TabsList>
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
        <BackupArchives />
      </TabsContent>
      <TabsContent value="storage" className="flex flex-col gap-6">
        <div id="update-schedule" className="scroll-mt-4">
          <UpdateSchedulePanel />
        </div>
        <BackupStorage />
      </TabsContent>
    </Tabs>
  )
}

export function RunDetailPage() {
  const { id } = useParams({ from: "/runs/$id" })
  return <RunPage id={id}>{(run) => (run.kind === "BACKUP" ? <RunArchives run={run} /> : null)}</RunPage>
}
