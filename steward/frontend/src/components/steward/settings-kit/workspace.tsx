import { useQueryClient } from "@tanstack/react-query"
import { createContext, use, useEffect, useId, useMemo, useRef, useState, type ReactNode } from "react"
import { createPortal } from "react-dom"

import { PAGE_WIDTH, SECTION_GAP } from "@/app/frames"
import { EmptyState } from "@/components/steward/empty-state"
import { Failure, SkeletonText } from "@/components/steward/query-state"
import { RecreateButton } from "@/components/steward/recreate"
import { SaveBar } from "@/components/steward/save-bar"
import { ConflictReview, findConflicts } from "@/components/steward/settings-kit/conflict-review"
import { FocusedFieldContext, FocusedFieldTargetContext } from "@/components/steward/settings-kit/record-focus"
import {
  OwnerHoistedContext,
  RestartHoistedContext,
  StepUpHoistedContext,
} from "@/components/steward/settings-kit/restart-context"
import { Tip } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { enrichMilestonesChanges } from "@/components/steward/settings-topics/milestone-track-helpers"
import { announceSave } from "@/lib/announce-save"
import { onFieldJump } from "@/lib/field-jump"
import { markRestartPending } from "@/lib/restart-pending"
import { ApiError, errorMessage, type ConfigDocument, type ConfigGroupSaveRequest } from "@/lib/api"
import { clearDraft, clearSavedDraft, draftRevision, useAllDrafts } from "@/lib/drafts"
import { configDocumentOptions, useSaveConfigBatch } from "@/lib/queries-settings"
import { keys } from "@/lib/query-keys"
import {
  entryFile,
  fieldId,
  isGroupId,
  isJson,
  leafOf,
  pruneChanges,
  put,
  settingEditValue,
  settingGroup,
  unreadFile,
  valuesOf,
} from "@/lib/setting-groups"
import { breaches, breachesById, refusalOf, worded } from "@/lib/setting-rules"
import {
  ownerLabel,
  ownerTip,
  requiresStepUp,
  topicOfField,
  topicOfGroups,
  topicOwner,
  type SettingOwner,
  type SettingsTopic,
  type TopicId,
} from "@/lib/settings-registry"
import { combined, type SavableGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import { serviceTitle } from "@/lib/words"

/** All settings topics on the active service, used to surface cross-topic unsaved changes in SaveBar. */
export const ServiceTopicsContext = createContext<readonly SettingsTopic[]>([])

/** Callback provided by ServiceSettings to switch to another topic and optionally focus a field. */
export const TopicJumpContext = createContext<((topicId: TopicId, field?: string) => void) | undefined>(undefined)

function topicForGroup(topics: readonly SettingsTopic[], groupId: string): SettingsTopic | undefined {
  return topics.find((item) => Object.hasOwn(item.fields, groupId))
}

function topicName(topics: readonly SettingsTopic[], groupId: string): string {
  const topic = topicForGroup(topics, groupId)
  return topic ? t(topic.title) : groupId
}

const highlightTimers = new WeakMap<HTMLElement, number>()

/** Moves the keyboard to `id`, scrolls every scrollable ancestor viewport so the field is visible, and highlights it. */
export function focusField(id: string | undefined): boolean {
  if (id === undefined) return false
  const control =
    document.getElementById(id) ?? document.querySelector<HTMLElement>(`[data-field-ids~="${CSS.escape(id)}"]`)
  if (control === null) return false
  const container = control.closest<HTMLElement>('[data-slot="field"]') ?? control
  const viewportSelector = '[data-slot="scroll-area-viewport"], [data-slot="settings-scroll"]'
  const viewports: HTMLElement[] = []
  let current = container.closest<HTMLElement>(viewportSelector)
  while (current !== null) {
    if (current.scrollHeight > current.clientHeight) viewports.push(current)
    current = current.parentElement?.closest<HTMLElement>(viewportSelector) ?? null
  }
  if (viewports.length > 0) {
    const bar = container.closest('[data-slot="settings-workspace"]')?.querySelector('[data-slot="save-bar"]')
    for (const viewport of viewports) {
      const viewRect = viewport.getBoundingClientRect()
      if (viewRect.height === 0) continue
      const itemRect = container.getBoundingClientRect()
      const sticky = bar && viewport.contains(bar) && getComputedStyle(bar).position === "sticky"
      const inset = sticky ? bar.getBoundingClientRect().height : 0
      const centreOffset = Math.max(0, (viewRect.height - inset - itemRect.height) / 2)
      viewport.scrollTop = Math.max(0, viewport.scrollTop + itemRect.top - viewRect.top - centreOffset)
    }
  } else {
    container.scrollIntoView({ block: "center" })
  }
  const prior = highlightTimers.get(container)
  if (prior !== undefined) window.clearTimeout(prior)
  container.setAttribute("data-field-highlight", "true")
  highlightTimers.set(
    container,
    window.setTimeout(() => {
      container.removeAttribute("data-field-highlight")
      highlightTimers.delete(container)
    }, 2400),
  )
  const isDisabled = "disabled" in control && control.disabled === true
  if (!isDisabled) control.focus({ preventScroll: true })
  return true
}

/**
 * The frame of one settings topic: its title and how it applies, a band for a change that waits for a restart, the
 * topic's own controls, and one docked SaveBar for every group the topic edits (and any other dirty topics of the same
 * service).
 */
export function SettingsWorkspace({
  title,
  groups,
  owner,
  scope,
  focus,
  fill = false,
  embedded = false,
  hideHeader = false,
  headerActions,
  beforeSave,
  beforeDiscard,
  saveBarHost,
  onJumpToErrorField,
  children,
}: {
  title: string
  groups: SavableGroup[]
  /** Canonical owner of every setting in this workspace, derived from `TOPICS` when omitted. */
  owner?: SettingOwner
  /** Overrides the scope label derived from `groups` when the storage namespace differs from the executing service. */
  scope?: string
  /** The id of the control a link opened this topic for. */
  focus?: string
  /** A workspace such as a plan fills a viewport-high frame and scrolls its own panes. A form scrolls with the page. */
  fill?: boolean
  /** Renders in-flow without the fixed-height split-pane frame or inner scroll area, for scrolling pages. */
  embedded?: boolean
  /** Omits the workspace heading and outer border when hosted inside a tab or dialog with its own title. */
  hideHeader?: boolean
  /** Optional subtle action link rendered on the right side of the workspace header. */
  headerActions?: ReactNode
  /** Intercepts Save when a confirmation is needed; returns false to hold off until `proceed` is called. */
  beforeSave?: (proceed: () => void) => boolean
  /** Intercepts Discard when a confirmation is needed; returns false to hold off until `proceed` is called. */
  beforeDiscard?: (proceed: () => void) => boolean
  /** Optional DOM container (e.g. an open phone inspector drawer footer) into which the single SaveBar portals. */
  saveBarHost?: HTMLElement | null
  /** Optional hook invoked before focusing an error field, e.g. to open a drawer or switch selection first. */
  onJumpToErrorField?: (id: string) => void
  children: ReactNode
}) {
  const headingId = useId()
  const sectionId = useId()
  const queryClient = useQueryClient()
  const allDrafts = useAllDrafts()
  const serviceTopics = use(ServiceTopicsContext)
  const jumpToTopic = use(TopicJumpContext)
  const loading = groups.some((group) => group.loading)
  const failure = groups.find((group) => group.failure !== null)?.failure ?? null
  const missing = failure instanceof ApiError && failure.status === 404
  const batch = useSaveConfigBatch()
  const [savingAll, setSavingAll] = useState(false)
  const [saveAllError, setSaveAllError] = useState<{ message: string; topic?: string; topicId?: TopicId } | null>(null)
  const draft = combined(groups)
  const refused = groups.filter((group) => group.document?.problem)
  const restarting = [...new Set(groups.filter((group) => group.restartDue).map((group) => group.group.service))]
  const matchedTopic = topicOfGroups(groups.map((group) => group.id))
  const resolvedOwner = owner ?? (matchedTopic ? topicOwner(matchedTopic) : "steward")
  const allRestartRequired = groups.length > 0 && groups.every((group) => !group.group.live)
  const allLive = groups.length > 0 && groups.every((group) => group.group.live)
  const hoistsRestart = allRestartRequired || allLive
  const scopeText = scope ?? [...new Set(groups.map((group) => serviceTitle(group.group.service)))].join(", ")
  const allReadOnly =
    groups.length > 0 && groups.every((group) => group.document !== undefined && !group.document.writable)
  const partialReadOnly =
    !allReadOnly && groups.some((group) => group.document !== undefined && !group.document.writable)
  const writableGroups = groups.filter((group) => group.document === undefined || group.document.writable)
  const allStepUp = writableGroups.length > 0 && writableGroups.every((group) => requiresStepUp(group.id))
  const someStepUp = writableGroups.some((group) => requiresStepUp(group.id))
  const mixedStepUp = someStepUp && !allStepUp
  const workspaceOwnerTip = ownerTip(resolvedOwner)

  const currentGroupIds = useMemo(() => new Set<string>(groups.map((group) => group.id)), [groups])
  const crossTopic = useMemo(() => {
    if (embedded || serviceTopics.length <= 1) {
      return {
        otherGroups: [] as { groupId: string; draft: Record<string, unknown> }[],
        otherChanges: 0,
        topicNames: [] as string[],
        error: null as { message: string; topicId: TopicId; topicTitle: string; controlId: string } | null,
      }
    }
    const otherGroups: { groupId: string; draft: Record<string, unknown> }[] = []
    const topicNames: string[] = []
    let otherChanges = 0
    let firstError: { message: string; topicId: TopicId; topicTitle: string; controlId: string } | null = null
    for (const topic of serviceTopics) {
      let topicDirty = false
      for (const groupId of Object.keys(topic.fields)) {
        // A group that several homes share counts here only with the fields this topic owns.
        if (firstError === null) {
          // A list entry typed but not added stays in its input, so Save must not pass it by, even when no input mounts.
          const typed = Object.entries(ownedDraft(topic, groupId, allDrafts.get(entryFile(groupId)))).find(
            ([, text]) => typeof text === "string" && text.trim() !== "",
          )?.[0]
          if (typed !== undefined) {
            firstError = {
              message: t("steward.settings-kit.unfinished-entry"),
              topicId: topic.id,
              topicTitle: t(topic.title),
              controlId: fieldId(groupId, typed),
            }
          }
        }
        if (firstError === null) {
          const unreadEntries = allDrafts.get(unreadFile(groupId))
          if (unreadEntries !== undefined) {
            const cached = isGroupId(groupId)
              ? queryClient.getQueryData<ConfigDocument>(keys.config(groupId))
              : undefined
            const pinned = cached ? new Set(cached.environment) : undefined
            const schema = isGroupId(groupId) ? settingGroup(groupId).schema : undefined
            for (const value of Object.values(unreadEntries)) {
              if (
                typeof value === "object" &&
                value !== null &&
                "path" in value &&
                typeof value.path === "string" &&
                "problem" in value &&
                typeof value.problem === "string" &&
                topicOfField(groupId, value.path)?.id === topic.id &&
                !(pinned && schema && pinned.has(leafOf(schema, value.path)))
              ) {
                firstError = {
                  message: value.problem,
                  topicId: topic.id,
                  topicTitle: t(topic.title),
                  controlId: fieldId(groupId, value.path),
                }
                break
              }
            }
          }
        }
        const held = ownedDraft(topic, groupId, allDrafts.get(groupId))
        const count = Object.keys(held).length
        if (count === 0) continue
        topicDirty = true
        if (!currentGroupIds.has(groupId)) {
          const known = otherGroups.find((item) => item.groupId === groupId)
          if (known) Object.assign(known.draft, held)
          else otherGroups.push({ groupId, draft: held })
          otherChanges += count
          if (firstError === null && isGroupId(groupId)) {
            const cached = queryClient.getQueryData<ConfigDocument>(keys.config(groupId))
            // The batch save fetches missing documents and the server validates the merged values.
            if (cached === undefined) continue
            const groupMeta = settingGroup(groupId)
            const merged = valuesOf(groupMeta, cached)
            for (const [path, value] of Object.entries(held)) {
              if (isJson(value)) put(merged, path, settingEditValue(value))
            }
            const skipped = new Set(cached.environment)
            const byId = breachesById(groupMeta.schema, breaches(groupMeta.schema, merged, skipped))
            const first = byId.entries().next().value
            if (first !== undefined) {
              const [path, message] = first
              firstError = {
                message,
                topicId: topic.id,
                topicTitle: t(topic.title),
                controlId: fieldId(groupId, path),
              }
            }
          }
        }
      }
      if (topicDirty) topicNames.push(t(topic.title))
    }
    return { otherGroups, otherChanges, topicNames, error: firstError }
  }, [embedded, serviceTopics, allDrafts, currentGroupIds, queryClient])

  const [reviewing, setReviewing] = useState(false)
  const reviewTrigger = useRef<HTMLButtonElement>(null)
  const documents = new Map(groups.map((group) => [group.id as string, group.document]))
  const conflicts = findConflicts(
    [...groups.map((group) => group.id), ...crossTopic.otherGroups.map((item) => item.groupId)],
    allDrafts,
    (id) => documents.get(id) ?? queryClient.getQueryData<ConfigDocument>(keys.config(id)),
  )

  const hasCrossTopic = crossTopic.otherChanges > 0
  const crossTopicStepUp = crossTopic.otherGroups.some(
    (item) => isGroupId(item.groupId) && requiresStepUp(item.groupId),
  )
  const badgeAllStepUp = allStepUp || crossTopicStepUp
  const badgeMixedStepUp = !badgeAllStepUp && mixedStepUp
  const hoistsStepUp = allReadOnly || badgeAllStepUp
  const totalChanges = draft.changes + crossTopic.otherChanges

  const discardAll = () => {
    setSaveAllError(null)
    draft.discard()
    for (const item of crossTopic.otherGroups) clearDraft(item.groupId, new Set(Object.keys(item.draft)))
    for (const topic of serviceTopics) {
      for (const groupId of Object.keys(topic.fields)) {
        if (currentGroupIds.has(groupId)) continue
        const typed = ownedDraft(topic, groupId, allDrafts.get(entryFile(groupId)))
        clearDraft(entryFile(groupId), new Set(Object.keys(typed)))
        const unreadEntries = allDrafts.get(unreadFile(groupId))
        if (unreadEntries !== undefined) {
          const drop = Object.entries(unreadEntries)
            .filter(
              ([, value]) =>
                typeof value === "object" &&
                value !== null &&
                "path" in value &&
                typeof value.path === "string" &&
                topicOfField(groupId, value.path)?.id === topic.id,
            )
            .map(([key]) => key)
          if (drop.length > 0) clearDraft(unreadFile(groupId), new Set(drop))
        }
      }
    }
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
          const cleanedSnapshot = isGroupId(groupId)
            ? pruneChanges(settingGroup(groupId).schema, structuredClone(snapshot))
            : snapshot
          const preparedChanges =
            groupId === "smp/milestones" ? enrichMilestonesChanges(cleanedSnapshot) : cleanedSnapshot
          extraEntries.push({
            groupId,
            snapshot,
            request: { service: doc.service, name: doc.name, revision, changes: preparedChanges },
          })
        } catch (error) {
          const failedTopic = topicForGroup(serviceTopics, groupId)
          setSaveAllError({
            topic: topicName(serviceTopics, groupId),
            topicId: failedTopic?.id,
            message: errorMessage(error),
          })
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
        for (const item of result.groups) {
          if (item.reload.status === "RESTART_REQUIRED") markRestartPending(item.document.service)
        }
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
          const failedTopic = refusalGroup === null ? undefined : topicForGroup(serviceTopics, refusalGroup)
          setSaveAllError({
            message,
            topic: refusalGroup === null ? undefined : topicName(serviceTopics, refusalGroup),
            topicId: failedTopic?.id,
          })
        }
      }
    } finally {
      setSavingAll(false)
    }
  }

  const [errorJump, setErrorJump] = useState<{ id: string; seq: number } | null>(null)
  const [prevFocus, setPrevFocus] = useState(focus)
  if (focus !== prevFocus) {
    setPrevFocus(focus)
    setErrorJump(null)
  }
  const focusTarget = useMemo(() => errorJump ?? { id: focus, seq: 0 }, [errorJump, focus])
  const jumpToErrorField = (id: string) => {
    onJumpToErrorField?.(id)
    if (focusField(id)) return
    setErrorJump((prev) => ({ id, seq: (prev?.seq ?? 0) + 1 }))
  }

  useEffect(() => {
    if (loading) return undefined
    const targetId = focusTarget.id
    focusField(targetId)
    // Re-apply after layout, dialog teardown, record selection and router scroll restoration settle.
    let frame =
      targetId !== undefined
        ? window.requestAnimationFrame(() => {
            if (!focusField(targetId)) {
              frame = window.requestAnimationFrame(() => focusField(targetId))
            }
          })
        : 0
    const stop = onFieldJump(() => {
      setErrorJump(null)
      window.cancelAnimationFrame(frame)
      frame = window.requestAnimationFrame(() => focusField(focus))
    })
    return () => {
      stop()
      window.cancelAnimationFrame(frame)
    }
  }, [loading, focus, focusTarget])

  const hoisted = hoistsRestart ? <RestartHoistedContext value={true}>{children}</RestartHoistedContext> : children
  const permissioned = hoistsStepUp ? <StepUpHoistedContext value={true}>{hoisted}</StepUpHoistedContext> : hoisted
  const owned =
    resolvedOwner !== "steward" ? (
      <OwnerHoistedContext value={resolvedOwner}>{permissioned}</OwnerHoistedContext>
    ) : (
      permissioned
    )
  const content = (
    <FocusedFieldContext value={focusTarget.id}>
      <FocusedFieldTargetContext value={focusTarget}>{owned}</FocusedFieldTargetContext>
    </FocusedFieldContext>
  )

  const padX = embedded || hideHeader ? "px-0" : "px-4"

  const body = loading ? (
    <div className={cn("flex flex-col gap-3 py-4", padX)}>
      <SkeletonText className="text-heading" width="medium" />
      <SkeletonText className="text-body" width="long" />
      <SkeletonText className="text-body" width="long" />
    </div>
  ) : missing ? (
    <div className={cn("py-4", padX, !embedded && "min-h-0 flex-1 overflow-y-auto")}>
      <EmptyState
        title={t("steward.settings-kit.not-published", { service: serviceTitle(groups[0]?.group.service ?? "") })}
      />
    </div>
  ) : failure ? (
    <div className={cn("py-4", padX, !embedded && "min-h-0 flex-1 overflow-y-auto")}>
      <Failure error={failure} />
    </div>
  ) : fill ? (
    <div className="flex min-h-0 flex-1 flex-col">{content}</div>
  ) : embedded ? (
    <div className={cn("flex flex-col py-4", SECTION_GAP, padX)}>{content}</div>
  ) : (
    <div data-slot="settings-scroll" className="min-w-0 xl:min-h-0 xl:flex-1 xl:overflow-y-auto">
      <div className={cn("flex flex-col py-4", PAGE_WIDTH.reading, SECTION_GAP, padX)}>{content}</div>
    </div>
  )

  const conflicted = conflicts.length > 0
  const blockingError = conflicted
    ? t("steward.settings-kit.conflict-blocks")
    : (draft.error ?? (crossTopic.error ? `${crossTopic.error.topicTitle}: ${crossTopic.error.message}` : null))
  const errorField = draft.errorField
  const onJumpToError = conflicted
    ? () => setReviewing(true)
    : errorField !== undefined
      ? () => jumpToErrorField(errorField)
      : crossTopic.error && jumpToTopic
        ? () => jumpToTopic(crossTopic.error!.topicId, crossTopic.error!.controlId)
        : undefined
  const onJumpToSaveErrorTopic =
    saveAllError?.topicId && jumpToTopic ? () => jumpToTopic(saveAllError.topicId!) : undefined

  const workspaceOwnerLabel = ownerLabel(resolvedOwner)
  const hasMetadata = groups.length > 0 || workspaceOwnerLabel !== undefined || scopeText !== ""
  const metadataLine = hasMetadata ? (
    <div
      data-slot="settings-workspace-meta"
      className="flex flex-wrap items-center gap-x-3 gap-y-0.5 text-caption text-muted-foreground"
    >
      {scopeText !== "" ? <span>{t("steward.settings-kit.scope-badge", { scope: scopeText })}</span> : null}
      {groups.length > 0 ? (
        allReadOnly ? (
          <span>{t("steward.settings.read-only")}</span>
        ) : (
          <>
            <Tip
              content={
                badgeAllStepUp
                  ? t("steward.settings-kit.permission-step-up-tip")
                  : badgeMixedStepUp
                    ? t("steward.settings-kit.permission-step-up-mixed-tip")
                    : t("steward.settings-kit.permission-admin-tip")
              }
              className="items-center text-caption text-muted-foreground pointer-coarse:min-h-control pointer-coarse:min-w-control pointer-coarse:justify-center"
            >
              <span>
                {badgeAllStepUp
                  ? t("steward.settings-kit.permission-step-up")
                  : badgeMixedStepUp
                    ? t("steward.settings-kit.permission-step-up-mixed")
                    : t("steward.settings-kit.permission-admin")}
              </span>
            </Tip>
            {partialReadOnly ? <span>{t("steward.settings.read-only")}</span> : null}
          </>
        )
      ) : null}
      {allRestartRequired ? (
        <span>{t("steward.settings-kit.restart-badge")}</span>
      ) : allLive ? (
        <span>{t("steward.settings-kit.live-badge")}</span>
      ) : null}
      {workspaceOwnerLabel ? <span>{workspaceOwnerLabel}</span> : null}
    </div>
  ) : null

  const saveBarElement = (
    <SaveBar
      scope={{ files: groups.map((group) => group.id), label: title }}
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
      error={blockingError}
      saveError={saveAllError?.message ?? draft.saveError}
      saveErrorTopic={saveAllError?.topic}
      onJumpToError={onJumpToError}
      onJumpToSaveErrorTopic={onJumpToSaveErrorTopic}
      onDiscard={() => {
        if (beforeDiscard && !beforeDiscard(discardAll)) return
        discardAll()
      }}
      onSave={() => {
        if (beforeSave && !beforeSave(() => void saveAll())) return
        void saveAll()
      }}
      extraActions={
        conflicted ? (
          <Button ref={reviewTrigger} type="button" variant="outline" onClick={() => setReviewing(true)}>
            {t("steward.settings-kit.review-conflict")}
          </Button>
        ) : undefined
      }
      saveLabel={hasCrossTopic ? t("steward.form.save-all") : undefined}
      discardLabel={hasCrossTopic ? t("steward.form.discard-all") : undefined}
      className={
        saveBarHost
          ? undefined
          : embedded
            ? "rounded-lg border border-border"
            : "max-xl:sticky max-xl:bottom-0 max-xl:z-20"
      }
    />
  )

  return (
    <section
      id={sectionId}
      tabIndex={-1}
      data-slot="settings-workspace"
      aria-labelledby={hideHeader ? undefined : headingId}
      aria-label={hideHeader ? title : undefined}
      className={cn(
        "flex min-w-0 flex-col outline-none",
        !embedded && "bg-background",
        !embedded && "xl:min-h-0 xl:flex-1",
      )}
    >
      {hideHeader ? (
        metadataLine ? (
          <div className={cn("flex min-h-control shrink-0 items-center border-b border-border py-2", padX)}>
            {metadataLine}
          </div>
        ) : null
      ) : (
        <header
          className={cn(
            "flex min-h-page-head shrink-0 flex-wrap items-center justify-between gap-x-4 gap-y-1 border-b border-border py-2",
            padX,
          )}
        >
          <div className="flex min-w-0 flex-col gap-0.5">
            <h2
              id={headingId}
              data-slot="settings-workspace-title"
              tabIndex={-1}
              className="text-heading text-foreground outline-none"
            >
              {title}
            </h2>
            {metadataLine}
          </div>
          {headerActions ? <div className="flex shrink-0 items-center gap-2">{headerActions}</div> : null}
        </header>
      )}
      {workspaceOwnerTip ? (
        <div
          className={cn(
            "border-b border-border bg-card py-2 text-caption text-muted-foreground",
            embedded || hideHeader ? "rounded-md border px-3 mt-3" : "px-4",
          )}
        >
          {workspaceOwnerTip}
        </div>
      ) : null}
      {refused.map((group) => (
        <div
          key={`${group.id}-problem`}
          role="alert"
          className={cn(
            "flex shrink-0 items-center gap-2 border-b border-border bg-card py-2 text-body text-destructive-text",
            embedded || hideHeader ? "rounded-md border px-3 mt-3" : "px-4",
          )}
        >
          {t("steward.settings.refused", { problem: group.document?.problem ?? "" })}
        </div>
      ))}
      {restarting.map((service) => (
        <div
          key={service}
          role="status"
          className={cn(
            "flex shrink-0 flex-wrap items-center justify-between gap-2 border-b border-border bg-card py-2",
            embedded || hideHeader ? "rounded-md border px-3 mt-3" : "px-4",
          )}
        >
          <span className="text-body text-foreground">
            {t("steward.settings-kit.restart-band", { service: serviceTitle(service) })}
          </span>
          <RecreateButton service={service} />
        </div>
      ))}
      {body}
      {saveBarHost ? createPortal(saveBarElement, saveBarHost) : saveBarElement}
      <ConflictReview
        conflicts={conflicts}
        open={reviewing && conflicted}
        onOpenChange={setReviewing}
        triggerRef={reviewTrigger}
        fallbackFocusIds={[headingId, sectionId]}
      />
    </section>
  )
}

/** The draft values of `groupId` whose field `topic` owns, as `topicOfField` assigns each field one topic. */
function ownedDraft(
  topic: SettingsTopic,
  groupId: string,
  held: Record<string, unknown> | undefined,
): Record<string, unknown> {
  const owned: Record<string, unknown> = {}
  for (const [path, value] of Object.entries(held ?? {})) {
    if (topicOfField(groupId, path)?.id === topic.id) owned[path] = value
  }
  return owned
}
