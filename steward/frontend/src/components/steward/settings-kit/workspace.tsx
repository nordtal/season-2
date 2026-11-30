import { useEffect, type ReactNode } from "react"

import { EmptyState } from "@/components/steward/empty-state"
import { Failure, SkeletonText } from "@/components/steward/query-state"
import { RecreateButton } from "@/components/steward/recreate"
import { SaveBar } from "@/components/steward/save-bar"
import { Badge } from "@/components/ui/badge"
import { ScrollArea } from "@/components/ui/scroll-area"
import { ApiError } from "@/lib/api"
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
  children,
}: {
  title: string
  groups: SavableGroup[]
  /** The id of the control a link opened this topic for. */
  focus?: string
  /** A workspace such as a plan fills the frame and scrolls its own panes. A form scrolls as one. */
  fill?: boolean
  children: ReactNode
}) {
  const loading = groups.some((group) => group.loading)
  const failure = groups.find((group) => group.failure !== null)?.failure ?? null
  const missing = failure instanceof ApiError && failure.status === 404
  const draft = combined(groups)
  const restarting = [...new Set(groups.filter((group) => group.restartDue).map((group) => group.group.service))]
  const live = groups.every((group) => group.group.live)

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
  ) : (
    <ScrollArea className="min-h-0 flex-1">
      <div className="flex flex-col gap-8 p-4">{children}</div>
    </ScrollArea>
  )

  return (
    <section
      data-slot="settings-workspace"
      aria-label={title}
      className={cn(
        "flex min-w-0 flex-col overflow-hidden rounded-lg border border-border bg-background",
        "lg:h-settings-workspace lg:min-h-96",
      )}
    >
      <header className="flex min-h-control shrink-0 flex-wrap items-center gap-2 border-b border-border px-4 py-2">
        <h2 className="font-heading text-heading font-semibold tracking-tight">{title}</h2>
        <Badge variant="outline">
          {live ? t("steward.settings.applies-on-save") : t("steward.settings.applies-after-restart")}
        </Badge>
      </header>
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
        saving={draft.saving}
        error={draft.error}
        onJumpToError={draft.errorField === undefined ? undefined : () => focusField(draft.errorField)}
        onDiscard={draft.discard}
        onSave={draft.save}
        className="max-lg:sticky max-lg:bottom-0"
      />
    </section>
  )
}
