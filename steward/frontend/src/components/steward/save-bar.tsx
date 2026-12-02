import { SpinnerIcon } from "@/components/ui/icons"
import { useId, type ReactNode } from "react"

import { ShortcutKeys } from "@/components/steward/kbd"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { useShortcut } from "@/lib/shortcuts"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

/**
 * Docked 48 px footer bar for views with a draft: shows change count, any blocking error with a jump action,
 * Discard, and Save bound to Ctrl/Cmd+S.
 */
export function SaveBar({
  changes,
  summaryLabel,
  saving = false,
  error,
  saveError,
  saveErrorTopic,
  onJumpToError,
  onJumpToSaveErrorTopic,
  onDiscard,
  onSave,
  saveLabel = t("steward.form.save"),
  savingLabel = t("steward.form.saving"),
  discardLabel = t("steward.form.discard"),
  extraActions,
  shortcutId,
  className,
}: {
  changes: number
  /** Overrides the default change count label (e.g. for cross-topic unsaved changes). */
  summaryLabel?: string
  saving?: boolean
  error?: string | null
  /** A failed save that names no field, shown without blocking a retry. */
  saveError?: string | null
  saveErrorTopic?: string
  onJumpToError?: () => void
  onJumpToSaveErrorTopic?: () => void
  onDiscard: () => void
  onSave: () => void
  saveLabel?: string
  savingLabel?: string
  discardLabel?: string
  extraActions?: ReactNode
  shortcutId?: string
  className?: string
}) {
  const instanceId = useId()
  const resolvedShortcutId = shortcutId ?? `editor.save.${instanceId}`
  const visible = changes > 0 || Boolean(error) || Boolean(saveError)
  const canSave = changes > 0 && !saving && !error

  // Keep Ctrl/Cmd+S bound while the bar is visible so a blocked or in-flight save never triggers the browser's save dialog.
  useShortcut(
    {
      id: resolvedShortcutId,
      keys: "Mod+S",
      label: saveLabel,
      scope: "Editor",
      allowInInput: true,
      run: () => {
        if (canSave) onSave()
        else if (error && !saving) onJumpToError?.()
      },
    },
    visible,
  )

  if (!visible) return null

  return (
    <div
      data-slot="save-bar"
      className={cn(
        "flex min-h-savebar shrink-0 flex-wrap items-center justify-between gap-3 border-t border-border bg-card px-4 py-2",
        className,
      )}
    >
      <div className="flex min-w-0 grow basis-full flex-wrap items-center gap-x-3 gap-y-1 sm:basis-0">
        {changes > 0 || summaryLabel !== undefined ? (
          <span className="min-w-0 break-words text-label font-medium text-foreground tnum">
            {summaryLabel ?? t("steward.form.changed", { count: changes })}
          </span>
        ) : null}
        {error ? (
          onJumpToError ? (
            <button
              type="button"
              onClick={onJumpToError}
              className="min-w-0 break-words rounded-sm text-left text-label text-destructive underline-offset-4 hover:underline focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
            >
              {error}
            </button>
          ) : (
            <span role="alert" className="min-w-0 break-words text-label text-destructive">
              {error}
            </span>
          )
        ) : null}
        {saveError ? (
          <div role="alert" className="min-w-0 break-words text-label text-destructive">
            {saveErrorTopic ? (
              onJumpToSaveErrorTopic ? (
                <button
                  type="button"
                  onClick={onJumpToSaveErrorTopic}
                  className="block rounded-sm text-left font-medium underline underline-offset-4 hover:text-destructive/80 focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
                >
                  {saveErrorTopic}
                </button>
              ) : (
                <div className="font-medium">{saveErrorTopic}</div>
              )
            ) : null}
            <div>{saveError}</div>
          </div>
        ) : null}
      </div>
      <div className="ml-auto flex max-w-full flex-wrap items-center justify-end gap-2">
        <Button type="button" variant="ghost" size="sm" disabled={saving} onClick={onDiscard}>
          {discardLabel}
        </Button>
        {extraActions}
        <Hint
          tip={
            <span className="inline-flex items-center gap-1.5">
              <span>{saveLabel}</span>
              <ShortcutKeys keys="Mod+S" />
            </span>
          }
        >
          <Button type="button" variant="default" size="sm" disabled={!canSave} onClick={onSave}>
            {saving ? <SpinnerIcon aria-hidden className="animate-spin" /> : null}
            {saving ? savingLabel : saveLabel}
          </Button>
        </Hint>
      </div>
    </div>
  )
}
