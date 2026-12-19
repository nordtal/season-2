import { Suspense, useEffect, useRef, useState } from "react"
import { useLocation, useParams, useSearch } from "@tanstack/react-router"

import { PAGE_GAP, PAGE_WIDTH, SECTION_GAP } from "@/app/frames"
import { PageHead } from "@/components/steward/page-head"
import { PageTabList, PageTabs, useRouteField, useRouteTab } from "@/components/steward/page-tabs"
import { RunsTable } from "@/components/steward/runs-table"
import { lazyTopic, TopicSkeleton } from "@/components/steward/settings-topics/topic-loader"
import { TabsContent } from "@/components/ui/tabs"
import {
  ARCHIVE_FILTERS,
  leaveLegacyTab,
  OPERATION_KINDS as KINDS,
  OPERATION_TABS as TABS,
  operationsSearch,
} from "@/lib/route-search"
import { t } from "@/lib/texts"
import {
  BackupArchives,
  BackupArchivesActions,
  BackupStorage,
  OperationsAlertsState,
  RunArchives,
} from "@/pages/backups"
import { RunPage } from "@/pages/operations"
import { AvailableOperations, AvailableOperationsActions, AvailableOperationsState } from "@/pages/updates"

export { leaveLegacyTab, operationsSearch }

const UpdateScheduleSettings = lazyTopic(
  () => import("@/components/steward/settings-topics/update-schedule"),
  "UpdateScheduleSettings",
)

const STORAGE_ANCHORS = new Set(["update-schedule", "backup-settings"])

export function OperationsHub() {
  const { tab: searchTab, google } = useSearch({ from: "/operations" })
  const hash = useLocation({ select: (location) => location.hash })
  const field = useRouteField()
  const [restoreOpen, setRestoreOpen] = useState(false)
  const [restoreTarget, setRestoreTarget] = useState("")
  const storageRef = useRef<HTMLDivElement>(null)
  const [routeTab, setTab] = useRouteTab(TABS, {
    fallback: "updates",
    keep: {
      runs: ["kind", "status", "service", "q", "sort", "after", "page"],
      backups: ARCHIVE_FILTERS,
      storage: ["google"],
    },
    legacyHashes: {
      "backup-settings": { tab: "storage", keepHash: true },
      "update-schedule": { tab: "storage", keepHash: true },
    },
  })
  // A settings field or an OAuth result without a tab can only belong to Schedule & Storage.
  const tab = (google || field) && searchTab === undefined ? "storage" : routeTab

  useEffect(() => {
    if (tab !== "storage" || field !== undefined || !STORAGE_ANCHORS.has(hash)) return undefined
    let cancelled = false
    let frame = 0

    const scrollToSection = () => {
      if (cancelled) return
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

    const scheduleScroll = () => {
      if (cancelled) return
      window.cancelAnimationFrame(frame)
      frame = window.requestAnimationFrame(scrollToSection)
    }

    scrollToSection()
    scheduleScroll()

    const mutationObserver = new MutationObserver(scheduleScroll)
    mutationObserver.observe(storageRef.current ?? document.body, { childList: true, subtree: true })

    const resizeObserver = typeof ResizeObserver === "function" ? new ResizeObserver(scheduleScroll) : null
    if (resizeObserver && storageRef.current) {
      resizeObserver.observe(storageRef.current)
    }

    const stop = () => {
      cancelled = true
      window.cancelAnimationFrame(frame)
      mutationObserver.disconnect()
      resizeObserver?.disconnect()
    }

    // Stop re-aligning once cold-load queries settle or the user scrolls.
    const timeout = window.setTimeout(stop, 4000)
    window.addEventListener("wheel", stop, { passive: true, once: true })
    window.addEventListener("touchmove", stop, { passive: true, once: true })
    window.addEventListener("pointerdown", stop, { passive: true, once: true })

    return () => {
      window.clearTimeout(timeout)
      window.removeEventListener("wheel", stop)
      window.removeEventListener("touchmove", stop)
      window.removeEventListener("pointerdown", stop)
      stop()
    }
  }, [tab, hash, field])

  const headState = tab === "updates" ? <AvailableOperationsState /> : <OperationsAlertsState />

  const headActions =
    tab === "updates" ? (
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
    <PageTabs value={tab} onValueChange={setTab} className={`flex flex-col ${PAGE_GAP.standard}`}>
      <PageHead
        title={t("steward.operations.title")}
        state={headState}
        actions={headActions}
        tabs={
          <PageTabList
            tabs={[
              { value: "updates", label: t("steward.shell.page", { page: "updates" }) },
              { value: "backups", label: t("steward.backups.title") },
              { value: "runs", label: t("steward.backups.runs") },
              { value: "storage", label: t("steward.backups.schedule-storage") },
            ]}
          />
        }
      />
      <TabsContent value="updates">
        <AvailableOperations />
      </TabsContent>
      <TabsContent value="runs" className="flex flex-col gap-4">
        <RunsTable kinds={KINDS} />
      </TabsContent>
      <TabsContent value="backups">
        <BackupArchives
          onRestore={(archive) => {
            setRestoreTarget(archive)
            setRestoreOpen(true)
          }}
        />
      </TabsContent>
      <TabsContent value="storage" ref={storageRef} className={`flex flex-col ${SECTION_GAP} ${PAGE_WIDTH.reading}`}>
        <div id="update-schedule" className="scroll-mt-4">
          <Suspense fallback={<TopicSkeleton embedded />}>
            <UpdateScheduleSettings title={t("steward.settings-kit.steward-updates")} focus={field} embedded />
          </Suspense>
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
