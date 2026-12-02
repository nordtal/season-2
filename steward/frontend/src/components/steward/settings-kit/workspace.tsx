import { useQueryClient } from "@tanstack/react-query"
import { createContext, use, useEffect, useId, useMemo, useState, type ReactNode } from "react"

import { EmptyState } from "@/components/steward/empty-state"
import { Failure, SkeletonText } from "@/components/steward/query-state"
import { RecreateButton } from "@/components/steward/recreate"
import { SaveBar } from "@/components/steward/save-bar"
import { RestartHoistedContext } from "@/components/steward/settings-kit/restart-context"
import { Badge } from "@/components/ui/badge"
import { ScrollArea } from "@/components/ui/scroll-area"
import { announceSave } from "@/lib/announce-save"
import { ApiError, errorMessage, type ConfigGroupSaveRequest } from "@/lib/api"
import { clearDraft, clearSavedDraft, draftRevision, useAllDrafts } from "@/lib/drafts"
import { configDocumentOptions, useSaveConfigBatch } from "@/lib/queries-settings"
import { isGroupId, settingGroup } from "@/lib/setting-groups"
import { refusalOf, worded } from "@/lib/setting-rules"
import type { SettingsTopic } from "@/lib/settings-registry"
import { combined, type SavableGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import { serviceTitle } from "@/lib/words"

/** All settings topics on the active service, used to surface cross-topic unsaved changes in SaveBar. */
export const ServiceTopicsContext = createContext<readonly SettingsTopic[]>([])

function topicName(topics: readonly SettingsTopic[], groupId: string): string {
  const topic = topics.find((item) => Object.hasOwn(item.fields, groupId))
  return topic ? t(topic.title) : groupId
}

/** Moves the keyboard to the control with `id` and brings it into view. */
export function focusField(id: string | undefined) {
  if (id === undefined) return
  const control = document.getElementById(id)
  control?.scrollIntoView({ block: "center" })
  control?.focus({ preventScroll: true })
}

/**
 * The frame of one settings topic: its title and how it applies, a band for a change that waits for a restart, the
 * topic's own controls, and one docked SaveBar for every group the topic edits (and any other dirty topics of the same
 * service).
 */
export function SettingsWorkspace({
  title,
  groups,
  focus,
  fill = false,
  embedded = false,
  headerActions,
  children,
}: {
  title: string
  groups: SavableGroup[]
  /** The id of the control a link opened this topic for. */
  focus?: string
  /** A workspace such as a plan fills the frame and scrolls its own panes. A form scrolls as one. */
  fill?: boolean
  /** Renders in-flow without the fixed-height split-pane frame or inner scroll area, for scrolling pages. */
  embedded?: boolean
  /** Optional subtle action link rendered on the right side of the workspace header. */
  headerActions?: ReactNode
  children: ReactNode
}) {
  const headingId = useId()
  const queryClient = useQueryClient()
  const allDrafts = useAllDrafts()
  const serviceTopics = use(ServiceTopicsContext)
  const loading = groups.some((group) => group.loading)
  const failure = groups.find((group) => group.failure !== null)?.failure ?? null
  const missing = failure instanceof ApiError && failure.status === 404
  const batch = useSaveConfigBatch()
  const [savingAll, setSavingAll] = useState(false)
  const [saveAllError, setSaveAllError] = useState<{ message: string; topic?: string } | null>(null)
  const draft = combined(groups)
  const refused = groups.filter((group) => group.document?.problem)
  const restarting = [...new Set(groups.filter((group) => group.restartDue).map((group) => group.group.service))]
  const allRestartRequired = groups.length > 0 && groups.every((group) => !group.group.live)

  const currentGroupIds = useMemo(() => new Set<string>(groups.map((group) => group.id)), [groups])
  const crossTopic = useMemo(() => {
    if (embedded || serviceTopics.length <= 1) {
      return {
        otherGroups: [] as { groupId: string; draft: Record<string, unknown> }[],
        otherChanges: 0,
        topicNames: [] as string[],
      }
    }
    const otherGroups: { groupId: string; draft: Record<string, unknown> }[] = []
    const topicNames: string[] = []
    let otherChanges = 0
    for (const topic of serviceTopics) {
      let topicDirty = false
      for (const groupId of Object.keys(topic.fields)) {
        const held = allDrafts.get(groupId)
        if (!held) continue
        const count = Object.keys(held).length
        if (count === 0) continue
        topicDirty = true
        if (!currentGroupIds.has(groupId)) {
          otherGroups.push({ groupId, draft: held })
          otherChanges += count
        }
      }
      if (topicDirty) topicNames.push(t(topic.title))
    }
    return { otherGroups, otherChanges, topicNames }
  }, [embedded, serviceTopics, allDrafts, currentGroupIds])

  const hasCrossTopic = crossTopic.otherChanges > 0
  const totalChanges = draft.changes + crossTopic.otherChanges

  const discardAll = () => {
    setSaveAllError(null)
    draft.discard()
    for (const item of crossTopic.otherGroups) clearDraft(item.groupId)
  }

  const saveAll = async () => {
    setSaveAllError(null)
    const entries = groups
      .map((group) => {
        const payload = group.batchPayload()
        return payload === null ? null : { group, ...payload }
      })
      .filter((item): item is NonNullable<typeof item> => item !== null)
    if (entries.length === 0 && crossTopic.otherGroups.length === 0) return
    if (entries.length === 1 && crossTopic.otherGroups.length === 0) {
      entries[0].group.save()
      return
    }

    setSavingAll(true)
    const offTopic = crossTopic.otherGroups.map(({ groupId, draft: held }) => ({
      groupId,
      revision: draftRevision(groupId),
      snapshot: structuredClone(held),
    }))
    try {
      const extraEntries: { groupId: string; request: ConfigGroupSaveRequest; snapshot: Record<string, unknown> }[] = []
      for (const { groupId, revision, snapshot } of offTopic) {
        try {
          const doc = await queryClient.ensureQueryData(configDocumentOptions(groupId))
          if (revision === undefined) {
            setSaveAllError({
              message: t("steward.answer.settings-changed", { service: doc.service, group: doc.name }),
            })
            return
          }
          extraEntries.push({
            groupId,
            snapshot,
            request: { service: doc.service, name: doc.name, revision, changes: snapshot },
          })
        } catch (error) {
          setSaveAllError({ topic: topicName(serviceTopics, groupId), message: errorMessage(error) })
          return
        }
      }
      const requests = [...entries, ...extraEntries].map((entry) => entry.request)
      const totalSaved = requests.reduce((sum, entry) => sum + Object.keys(entry.changes).length, 0)
      entries.forEach((entry) => entry.group.onBatchStarted(entry.snapshot))
      try {
        const result = await batch.mutateAsync(requests)
        const savedByGroup = new Map(result.groups.map((saved) => [saved.document.path, saved]))
        entries.forEach((entry) => {
          const saved = savedByGroup.get(entry.group.id)
          if (saved) entry.group.onBatchSuccess(saved, entry.snapshot, entry.request.revision)
        })
        extraEntries.forEach((entry) => {
          const saved = savedByGroup.get(entry.groupId)
          if (saved) {
            clearSavedDraft(entry.groupId, entry.snapshot, {
              base: entry.request.revision,
              saved: saved.document.revision,
            })
          }
        })
        const restart = result.groups.find((item) => item.reload.status === "RESTART_REQUIRED")
        const reload = (restart ?? result.groups[0])?.reload
        if (reload !== undefined) announceSave(t("steward.settings.settings-saved", { count: totalSaved }), reload)
      } catch (error) {
        const err = error instanceof Error ? error : new Error(String(error))
        const named = error instanceof ApiError ? error.body?.group : undefined
        const refusalGroup = typeof named === "string" ? named : null
        const current = entries.find((entry) => entry.group.id === refusalGroup)
        entries.forEach((entry) => entry.group.onBatchError(entry === current ? err : null))
        if (current === undefined) {
          const refusal = refusalOf(error)
          const message =
            refusal !== null && refusalGroup !== null && isGroupId(refusalGroup)
              ? worded(settingGroup(refusalGroup).schema, refusal)
              : errorMessage(error)
          setSaveAllError({
            message,
            topic: refusalGroup === null ? undefined : topicName(serviceTopics, refusalGroup),
          })
        }
      }
    } finally {
      setSavingAll(false)
    }
  }

  useEffect(() => {
    if (!loading) focusField(focus)
  }, [loading, focus])

  const content = allRestartRequired ? <RestartHoistedContext value={true}>{children}</RestartHoistedContext> : children

  const body = loading ? (
    <div className="flex flex-col gap-3 p-4">
      <SkeletonText className="text-heading" width="medium" />
      <SkeletonText className="text-body" width="long" />
      <SkeletonText className="text-body" width="long" />
    </div>
  ) : missing ? (
    <div className="p-4">
      <EmptyState
        title={t("steward.settings-kit.not-published", { service: serviceTitle(groups[0]?.group.service ?? "") })}
      />
    </div>
  ) : failure ? (
    <div className="p-4">
      <Failure error={failure} />
    </div>
  ) : fill ? (
    <div className="flex min-h-0 flex-1 flex-col">{content}</div>
  ) : embedded ? (
    <div className="flex flex-col gap-6 p-4">{content}</div>
  ) : (
    <ScrollArea className="min-h-0 flex-1">
      <div className="flex flex-col gap-8 p-4">{content}</div>
    </ScrollArea>
  )

  return (
    <section
      data-slot="settings-workspace"
      aria-labelledby={headingId}
      className={cn(
        "flex min-w-0 flex-col overflow-clip rounded-lg border border-border bg-background",
        !embedded && "lg:h-settings-workspace lg:min-h-96",
      )}
    >
      <header className="flex min-h-control shrink-0 flex-wrap items-center justify-between gap-2 border-b border-border px-4 py-2">
        <div className="flex flex-wrap items-center gap-2">
          <h2 id={headingId} className="font-heading text-heading font-semibold tracking-tight">
            {title}
          </h2>
          {allRestartRequired ? (
            <Badge variant="outline" className="font-normal text-muted-foreground">
              {t("steward.settings-kit.restart-badge")}
            </Badge>
          ) : null}
        </div>
        {headerActions ? <div className="flex shrink-0 items-center gap-2">{headerActions}</div> : null}
      </header>
      {refused.map((group) => (
        <div
          key={`${group.id}-problem`}
          role="alert"
          className="flex shrink-0 items-center gap-2 border-b border-border bg-card px-4 py-2 text-label text-destructive"
        >
          {t("steward.settings.refused", { problem: group.document?.problem ?? "" })}
        </div>
      ))}
      {restarting.map((service) => (
        <div
          key={service}
          role="status"
          className="flex shrink-0 flex-wrap items-center justify-between gap-2 border-b border-border bg-card px-4 py-2"
        >
          <span className="text-label text-foreground">
            {t("steward.settings-kit.restart-band", { service: serviceTitle(service) })}
          </span>
          <RecreateButton service={service} size="sm" />
        </div>
      ))}
      {body}
      <SaveBar
        changes={totalChanges}
        summaryLabel={
          hasCrossTopic
            ? t("steward.form.changed-across", {
                count: totalChanges,
                topics: crossTopic.topicNames.join(", "),
              })
            : undefined
        }
        saving={draft.saving || savingAll}
        error={draft.error}
        saveError={saveAllError?.message ?? draft.saveError}
        saveErrorTopic={saveAllError?.topic}
        onJumpToError={draft.errorField === undefined ? undefined : () => focusField(draft.errorField)}
        onDiscard={discardAll}
        onSave={() => void saveAll()}
        saveLabel={hasCrossTopic ? t("steward.form.save-all") : undefined}
        discardLabel={hasCrossTopic ? t("steward.form.discard-all") : undefined}
        className={embedded ? undefined : "max-lg:sticky max-lg:bottom-0 max-lg:z-20"}
      />
    </section>
  )
}
