import { useEffect, useId, type ReactNode } from "react"

import { EmptyState } from "@/components/steward/empty-state"
import { Failure, SkeletonText } from "@/components/steward/query-state"
import { RecreateButton } from "@/components/steward/recreate"
import { SaveBar } from "@/components/steward/save-bar"
import { ScrollArea } from "@/components/ui/scroll-area"
import { announceSave } from "@/lib/announce-save"
import { ApiError } from "@/lib/api"
import { useSaveConfigBatch } from "@/lib/queries-settings"
import { combined, type SavableGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import { serviceTitle } from "@/lib/words"

/** Moves the keyboard to the control with `id` and brings it into view. */
export function focusField(id: string | undefined) {
  if (id === undefined) return
  const control = document.getElementById(id)
  control?.scrollIntoView({ block: "center" })
  control?.focus({ preventScroll: true })
}

/**
 * The frame of one settings topic: its title and how it applies, a band for a change that waits for a restart, the
 * topic's own controls, and one docked SaveBar for every group the topic edits.
 */
export function SettingsWorkspace({
  title,
  groups,
  focus,
  fill = false,
  embedded = false,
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
  children: ReactNode
}) {
  const headingId = useId()
  const loading = groups.some((group) => group.loading)
  const failure = groups.find((group) => group.failure !== null)?.failure ?? null
  const missing = failure instanceof ApiError && failure.status === 404
  const batch = useSaveConfigBatch()
  const draft = combined(groups)
  const refused = groups.filter((group) => group.document?.problem)
  const restarting = [...new Set(groups.filter((group) => group.restartDue).map((group) => group.group.service))]

  const saveAll = () => {
    const entries = groups
      .map((group) => {
        const payload = group.batchPayload()
        return payload === null ? null : { group, ...payload }
      })
      .filter((item): item is NonNullable<typeof item> => item !== null)
    if (entries.length === 0) return
    if (entries.length === 1) {
      entries[0].group.save()
      return
    }
    const totalChanges = entries.reduce((sum, entry) => sum + Object.keys(entry.snapshot).length, 0)
    const label = t("steward.settings.settings-saved", { count: totalChanges })
    entries.forEach((entry) => entry.group.onBatchStarted(entry.snapshot))
    void batch.mutateAsync(entries.map((entry) => entry.request)).then(
      (result) => {
        entries.forEach((entry, index) => {
          const saved = result.groups[index]
          if (saved) entry.group.onBatchSuccess(saved, entry.snapshot)
        })
        const restart = result.groups.find((item) => item.reload.status === "RESTART_REQUIRED")
        const reload = (restart ?? result.groups[0])?.reload
        if (reload !== undefined) announceSave(label, reload)
      },
      (error: unknown) => {
        const err = error instanceof Error ? error : new Error(String(error))
        const named = error instanceof ApiError ? error.body?.group : undefined
        const refusalGroup = typeof named === "string" ? named : null
        const matching = refusalGroup ? entries.filter((entry) => entry.group.id === refusalGroup) : []
        const target = matching.length > 0 ? new Set(matching) : new Set([entries[0]])
        entries.forEach((entry) => entry.group.onBatchError(target.has(entry) ? err : null))
      },
    )
  }

  useEffect(() => {
    if (!loading) focusField(focus)
  }, [loading, focus])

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
    <div className="flex min-h-0 flex-1 flex-col">{children}</div>
  ) : embedded ? (
    <div className="flex flex-col gap-6 p-4">{children}</div>
  ) : (
    <ScrollArea className="min-h-0 flex-1">
      <div className="flex flex-col gap-8 p-4">{children}</div>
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
      <header className="flex min-h-control shrink-0 flex-wrap items-center gap-2 border-b border-border px-4 py-2">
        <h2 id={headingId} className="font-heading text-heading font-semibold tracking-tight">
          {title}
        </h2>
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
        changes={draft.changes}
        saving={draft.saving || batch.isPending}
        error={draft.error}
        saveError={draft.saveError}
        onJumpToError={draft.errorField === undefined ? undefined : () => focusField(draft.errorField)}
        onDiscard={draft.discard}
        onSave={saveAll}
        className={embedded ? undefined : "max-lg:sticky max-lg:bottom-0 max-lg:z-20"}
      />
    </section>
  )
}
