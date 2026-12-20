import { useMemo, useState } from "react"
import { useNavigate } from "@tanstack/react-router"

import { SECTION_GAP } from "@/app/frames"
import { DraftDot } from "@/components/steward/draft-dot"
import { EmptyState } from "@/components/steward/empty-state"
import { Panel } from "@/components/steward/panel"
import { QueryState, SkeletonText } from "@/components/steward/query-state"
import { BatchRecreateButton, RecreateButton } from "@/components/steward/recreate"
import { ServiceName } from "@/components/steward/service-name"
import { ServiceState, Tip } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { CaretRightIcon, LockIcon, TrashIcon } from "@/components/ui/icons"
import {
  ResponsiveAlertDialog,
  ResponsiveAlertDialogCancel,
  ResponsiveAlertDialogContent,
  ResponsiveAlertDialogDescription,
  ResponsiveAlertDialogFooter,
  ResponsiveAlertDialogHeader,
  ResponsiveAlertDialogTitle,
} from "@/components/ui/responsive-dialog"
import type { ConfigLocation, RestartReason } from "@/lib/api"
import { draftPlaces, openDraftPlace, pluginDraftTarget, type DraftPlace } from "@/lib/draft-scope"
import { clearDraft, useAllDrafts } from "@/lib/drafts"
import { count, dateTime, relative } from "@/lib/format"
import { useConfigs, useServices } from "@/lib/queries"
import { pendingRestartServices, recreatablePendingServices, type RecreateSkipReason } from "@/lib/restart-pending"
import { useRunLock } from "@/lib/run-lock"
import {
  entryFile,
  isGroupId,
  isJson,
  isSettingReset,
  nodeAt,
  settingEditValue,
  settingGroup,
  unreadFile,
  valueAt,
} from "@/lib/setting-groups"
import { openSettingHome, settingHome } from "@/lib/setting-home"
import type { Json } from "@/lib/setting-rules"
import { requiresStepUp, topicOfField, topicOfGroup, type TopicId } from "@/lib/settings-registry"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import { fileTitle } from "@/lib/words"

function formatValue(value: Json | undefined): string {
  if (value === undefined || value === null || value === "") return t("steward.settings-kit.conflict-empty")
  if (typeof value === "string") return value
  if (typeof value === "number" || typeof value === "boolean") return String(value)
  if (Array.isArray(value) && value.every((entry) => typeof entry !== "object" || entry === null)) {
    return value.length === 0 ? t("steward.settings-kit.conflict-empty") : value.map(String).join(", ")
  }
  return JSON.stringify(value)
}

function fallbackLocation(groupPath: string): ConfigLocation {
  const [service = "", name = ""] = groupPath.split("/")
  return {
    service,
    name,
    path: groupPath,
    label: name,
    live: true,
    readable: true,
    writable: true,
    overrides: {},
    environment: [],
    environmentOverrides: {},
  }
}

function savedFieldValue(groupPath: string, fieldPath: string, location: ConfigLocation | undefined): Json | undefined {
  if (!isGroupId(groupPath)) return undefined
  const group = settingGroup(groupPath)
  if (location !== undefined) {
    if (location.environment.includes(fieldPath)) {
      const envVal = location.environmentOverrides?.[fieldPath]?.value
      if (isJson(envVal)) return envVal
    }
    if (Object.hasOwn(location.overrides, fieldPath)) {
      const override = location.overrides[fieldPath]
      if (isJson(override)) return override
    }
  }
  return valueAt(group.defaults, fieldPath)
}

function discardPlace(place: DraftPlace, allDrafts: ReadonlyMap<string, Record<string, unknown>>) {
  if (place.paths && isGroupId(place.file)) {
    const pathSet = new Set(place.paths)
    clearDraft(place.file, pathSet)
    const topicIds = new Set<TopicId>()
    for (const path of place.paths) {
      const topic = topicOfField(place.file, path)
      if (topic) topicIds.add(topic.id)
    }
    const entries = allDrafts.get(entryFile(place.file))
    if (entries !== undefined) {
      const drop = Object.keys(entries).filter((key) => {
        if (pathSet.has(key)) return true
        const topic = topicOfField(place.file, key)
        return topic !== undefined && topicIds.has(topic.id)
      })
      if (drop.length > 0) clearDraft(entryFile(place.file), new Set(drop))
    }
    const unread = allDrafts.get(unreadFile(place.file))
    if (unread !== undefined) {
      const drop = Object.entries(unread)
        .filter(([, value]) => {
          if (typeof value !== "object" || value === null || !("path" in value) || typeof value.path !== "string") {
            return false
          }
          if (pathSet.has(value.path)) return true
          const topic = topicOfField(place.file, value.path)
          return topic !== undefined && topicIds.has(topic.id)
        })
        .map(([key]) => key)
      if (drop.length > 0) clearDraft(unreadFile(place.file), new Set(drop))
    }
    return
  }
  clearDraft(place.file)
}

function skipNoteFor(reason: RecreateSkipReason | undefined, lockTitle: string | undefined): string | undefined {
  if (reason === "agent") return t("steward.pending.skip-agent")
  if (reason === "resting") return t("steward.pending.skip-resting")
  if (reason === "locked") return lockTitle
  return undefined
}

/** Global inspection view for unsaved local drafts and server-side services waiting for a container restart. */
export function PendingReview() {
  const navigate = useNavigate()
  const allDrafts = useAllDrafts()
  const configs = useConfigs()
  const services = useServices()
  const runLock = useRunLock()
  const [confirmDiscardAll, setConfirmDiscardAll] = useState(false)

  const places = useMemo(() => draftPlaces(allDrafts), [allDrafts])
  const locationByPath = useMemo(
    () => new Map((configs.data ?? []).map((location) => [location.path, location])),
    [configs.data],
  )
  const pendingServices = useMemo(() => pendingRestartServices(services.data?.services), [services.data])
  const { eligible, skipped } = useMemo(
    () => recreatablePendingServices(services.data?.services, runLock.run),
    [services.data, runLock.run],
  )
  const skipReasonByService = useMemo(
    () => new Map(skipped.map((entry) => [entry.service.service, entry.reason])),
    [skipped],
  )

  const discardAllDrafts = () => {
    for (const file of allDrafts.keys()) clearDraft(file)
    setConfirmDiscardAll(false)
  }

  const openReason = (service: string, reason: RestartReason) => {
    if (reason.kind === "PLUGIN_FILE") {
      openDraftPlace(navigate, { target: pluginDraftTarget(service, `plugin:${service}:${reason.key}`) })
      return
    }
    const location = locationByPath.get(reason.key) ?? fallbackLocation(reason.key)
    openSettingHome(navigate, settingHome(location))
  }

  if (!services.isPending && !services.isError && places.length === 0 && pendingServices.length === 0) {
    return (
      <div data-slot="pending-review">
        <EmptyState title={t("steward.pending.empty")} />
      </div>
    )
  }

  return (
    <div className={cn("flex flex-col", SECTION_GAP)} data-slot="pending-review">
      <Panel
        title={t("steward.pending.drafts-heading")}
        action={
          places.length > 0 ? (
            <Button type="button" variant="outline" size="xs" onClick={() => setConfirmDiscardAll(true)}>
              <TrashIcon className="size-3" aria-hidden />
              <span>{t("steward.pending.discard-all")}</span>
            </Button>
          ) : undefined
        }
      >
        {places.length === 0 ? (
          <p className="text-body text-muted-foreground">{t("steward.pending.no-drafts")}</p>
        ) : (
          <div className="flex flex-col gap-3">
            {places.map((place) => {
              const location = locationByPath.get(place.file)
              const group = isGroupId(place.file) ? settingGroup(place.file) : undefined
              const held = allDrafts.get(place.file) ?? {}
              const stepUp = isGroupId(place.file) && requiresStepUp(place.file)
              const restartRequired = location !== undefined && !location.live
              const cardKey = `${place.file}:${place.paths?.join(",") ?? place.href}`

              return (
                <article key={cardKey} className="overflow-hidden rounded-lg border border-border bg-card">
                  <div className="flex flex-col gap-2 p-4 sm:flex-row sm:items-center sm:justify-between">
                    <div className="flex min-w-0 flex-wrap items-center gap-2">
                      <DraftDot label="" />
                      <h3 className="truncate text-subhead text-foreground">{place.label}</h3>
                      {place.service ? (
                        <ServiceName service={place.service} className="text-caption text-muted-foreground" />
                      ) : null}
                      <span className="text-caption text-muted-foreground tnum">
                        {t("steward.shell.unsaved", { count: place.changes })}
                      </span>
                      {stepUp ? (
                        <Tip content={t("steward.settings-kit.permission-step-up-tip")}>
                          <LockIcon
                            className="size-3 shrink-0 text-muted-foreground"
                            aria-label={t("steward.settings-kit.permission-step-up")}
                          />
                        </Tip>
                      ) : null}
                      {restartRequired ? (
                        <Badge variant="outline" className="shrink-0 font-normal text-muted-foreground">
                          {t("steward.settings-kit.restart-badge")}
                        </Badge>
                      ) : null}
                    </div>
                    <div className="flex shrink-0 flex-wrap items-center gap-2">
                      <Button type="button" variant="outline" size="xs" onClick={() => openDraftPlace(navigate, place)}>
                        {t("steward.pending.open-editor")}
                      </Button>
                      <Button type="button" variant="ghost" size="xs" onClick={() => discardPlace(place, allDrafts)}>
                        {t("steward.form.discard")}
                      </Button>
                    </div>
                  </div>

                  {group && place.paths && place.paths.length > 0 ? (
                    <ul className="divide-y divide-border border-t border-border">
                      {place.paths.map((fieldPath) => {
                        const node = nodeAt(group.schema, fieldPath)
                        const label = node?.label ?? fieldPath
                        const saved = savedFieldValue(place.file, fieldPath, location)
                        const rawDraft = held[fieldPath]
                        const draftText =
                          isJson(rawDraft) && isSettingReset(rawDraft)
                            ? `${t("steward.settings-kit.default-on-save")}: ${formatValue(settingEditValue(rawDraft))}`
                            : formatValue(isJson(rawDraft) ? rawDraft : undefined)
                        const target = settingHome(location ?? fallbackLocation(place.file), fieldPath)

                        return (
                          <li key={fieldPath}>
                            <button
                              type="button"
                              onClick={() => openSettingHome(navigate, target)}
                              className="flex w-full items-center gap-2 px-4 py-2.5 text-left transition-colors hover:bg-control/60 focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring focus-visible:outline-none pointer-coarse:min-h-control"
                            >
                              <div className="flex min-w-0 flex-1 flex-col gap-1">
                                <div className="flex min-w-0 flex-wrap items-baseline gap-x-2 gap-y-0.5">
                                  <span className="text-body font-medium text-foreground">{label}</span>
                                  <span className="break-all font-mono text-caption text-muted-foreground">
                                    {fieldPath}
                                  </span>
                                </div>
                                <dl className="grid grid-cols-1 gap-1.5 sm:grid-cols-2">
                                  <div className="flex min-w-0 flex-col">
                                    <dt className="text-caption text-muted-foreground">
                                      {t("steward.pending.saved-column")}
                                    </dt>
                                    <dd className="wrap-anywhere text-body text-muted-foreground">
                                      {formatValue(saved)}
                                    </dd>
                                  </div>
                                  <div className="flex min-w-0 flex-col">
                                    <dt className="text-caption text-muted-foreground">
                                      {t("steward.pending.draft-column")}
                                    </dt>
                                    <dd className="wrap-anywhere text-body text-foreground">{draftText}</dd>
                                  </div>
                                </dl>
                              </div>
                              <CaretRightIcon className="size-3 shrink-0 text-muted-foreground" aria-hidden />
                            </button>
                          </li>
                        )
                      })}
                    </ul>
                  ) : null}
                </article>
              )
            })}
          </div>
        )}
      </Panel>

      <Panel
        title={t("steward.pending.restarts-heading")}
        action={
          pendingServices.length > 0 ? (
            <BatchRecreateButton
              services={services.data?.services}
              variant="default"
              label={
                eligible.length > 0
                  ? t("steward.pending.restart-all", { count: eligible.length })
                  : t("steward.service-page.apply-and-restart")
              }
            />
          ) : undefined
        }
      >
        <QueryState query={services} rows={3}>
          {(answer) =>
            !answer ? (
              <SkeletonText width="long" />
            ) : pendingServices.length === 0 ? (
              <p className="text-body text-muted-foreground">{t("steward.pending.no-restarts")}</p>
            ) : (
              <div className="flex flex-col gap-3">
                {pendingServices.map((row) => {
                  const pending = row.restartPending
                  if (!pending) return null
                  const skipNote = skipNoteFor(skipReasonByService.get(row.service), runLock.title)

                  return (
                    <article key={row.service} className="overflow-hidden rounded-lg border border-border bg-card">
                      <div className="flex flex-col gap-2 p-4">
                        <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
                          <div className="flex min-w-0 flex-wrap items-center gap-2">
                            <ServiceName service={row.service} className="text-subhead font-medium text-foreground" />
                            <ServiceState service={row} />
                            {row.players !== undefined ? (
                              <span className="inline-flex shrink-0 items-center gap-1 text-caption text-muted-foreground tnum">
                                <TERM_ICON.people className="size-3" aria-hidden />
                                <span className="sr-only">{t("steward.network.players")}</span>
                                <span>{count(row.players)}</span>
                              </span>
                            ) : null}
                            <Tip content={dateTime(pending.since)}>
                              <span className="text-caption text-muted-foreground">
                                {t("steward.pending.waiting-since", { when: relative(pending.since) })}
                              </span>
                            </Tip>
                          </div>
                          <div className="flex shrink-0 items-center gap-2">
                            <RecreateButton service={row.service} label={t("steward.service-page.apply-and-restart")} />
                          </div>
                        </div>

                        {skipNote ? <p className="text-caption text-muted-foreground">{skipNote}</p> : null}
                      </div>

                      {pending.reasons.length > 0 ? (
                        <ul className="divide-y divide-border border-t border-border">
                          {pending.reasons.map((reason) => {
                            const topic = reason.kind === "SETTING" ? topicOfGroup(reason.key) : undefined
                            const heading =
                              reason.kind === "SETTING"
                                ? topic
                                  ? t(topic.title)
                                  : fileTitle(reason.key.split("/")[1] ?? reason.key)
                                : undefined

                            return (
                              <li key={`${reason.kind}:${reason.key}`}>
                                <button
                                  type="button"
                                  onClick={() => openReason(row.service, reason)}
                                  className="flex min-h-row w-full items-center justify-between gap-2 px-4 py-2.5 text-left transition-colors hover:bg-control/60 focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring focus-visible:outline-none pointer-coarse:min-h-control"
                                >
                                  <span className="flex min-w-0 flex-1 flex-col gap-0.5">
                                    {heading ? (
                                      <span className="truncate text-body font-medium text-foreground">{heading}</span>
                                    ) : null}
                                    <span className="break-all font-mono text-caption text-muted-foreground">
                                      {reason.key}
                                    </span>
                                  </span>
                                  <span className="flex shrink-0 items-center gap-2">
                                    <time dateTime={reason.markedAt} className="text-caption text-muted-foreground">
                                      {relative(reason.markedAt)}
                                    </time>
                                    <CaretRightIcon className="size-3 text-muted-foreground" aria-hidden />
                                  </span>
                                </button>
                              </li>
                            )
                          })}
                        </ul>
                      ) : null}
                    </article>
                  )
                })}
              </div>
            )
          }
        </QueryState>
      </Panel>

      <ResponsiveAlertDialog open={confirmDiscardAll} onOpenChange={setConfirmDiscardAll}>
        <ResponsiveAlertDialogContent>
          <ResponsiveAlertDialogHeader>
            <ResponsiveAlertDialogTitle>{t("steward.pending.discard-all-title")}</ResponsiveAlertDialogTitle>
            <ResponsiveAlertDialogDescription>
              {t("steward.pending.discard-all-body", { count: places.length })}
            </ResponsiveAlertDialogDescription>
          </ResponsiveAlertDialogHeader>
          <ResponsiveAlertDialogFooter>
            <ResponsiveAlertDialogCancel>{t("steward.form.cancel")}</ResponsiveAlertDialogCancel>
            <Button type="button" variant="destructive" onClick={discardAllDrafts}>
              {t("steward.pending.discard-all")}
            </Button>
          </ResponsiveAlertDialogFooter>
        </ResponsiveAlertDialogContent>
      </ResponsiveAlertDialog>
    </div>
  )
}
