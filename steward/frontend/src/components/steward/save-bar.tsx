import { SpinnerIcon } from "@/components/ui/icons"
import type { ReactNode } from "react"

import { ShortcutKeys } from "@/components/steward/kbd"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { DRAFT_SCOPE_ATTRIBUTE, useDraftScope } from "@/lib/draft-scope"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

export function EditorFooter({
  children,
  status,
  scopeId,
  className,
}: {
  children: ReactNode
  status?: ReactNode
  scopeId?: string
  className?: string
}) {
  return (
    <div
      data-slot="save-bar"
      {...{ [DRAFT_SCOPE_ATTRIBUTE]: scopeId }}
      className={cn(
        "@container flex min-h-savebar shrink-0 flex-wrap items-center justify-between gap-x-3 gap-y-1 border-t border-border bg-card px-4 py-2",
        className,
      )}
    >
      {status ? (
        <div className="flex min-w-0 flex-1 basis-48 flex-wrap items-center gap-x-3 gap-y-1">{status}</div>
      ) : null}
      <div className="ms-auto flex min-w-0 max-w-full flex-wrap items-center justify-end gap-2 [&_button]:whitespace-nowrap">
        {children}
      </div>
    </div>
  )
}

/**
 * The one docked 48 px footer bar of every draft: its change count, any blocking error with a jump to it, Discard and
 * Save. It registers the draft's scope, so the shell's Ctrl/Cmd+S saves it.
 */
export function SaveBar({
  scope,
  changes,
  summaryLabel,
  status,
  alwaysVisible = false,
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
  className,
}: {
  /** The draft store file this bar saves and the name the shell lists it under. */
  scope: { files: readonly string[]; label: string }
  changes: number
  /** Overrides the default change count label (e.g. for cross-topic unsaved changes). */
  summaryLabel?: string
  status?: ReactNode
  alwaysVisible?: boolean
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
  className?: string
}) {
  const visible = changes > 0 || Boolean(error) || Boolean(saveError)
  const canSave = changes > 0 && !saving && !error

  // Registered while the bar shows, so a blocked or running save still keeps Ctrl/Cmd+S from the browser.
  const scopeId = useDraftScope({
    files: scope.files,
    label: scope.label,
    changes: visible ? Math.max(changes, 1) : 0,
    errors: error ? [error] : [],
    save: () => {
      if (canSave) onSave()
      else if (error && !saving) onJumpToError?.()
    },
    discard: onDiscard,
  })

  if (!visible && !alwaysVisible) return null

  return (
    <EditorFooter
      scopeId={scopeId}
      className={className}
      status={
        visible || status || summaryLabel !== undefined ? (
          <>
            {status ? (
              <span role="status" className="text-caption text-muted-foreground">
                {status}
              </span>
            ) : null}
            {changes > 0 || summaryLabel !== undefined ? (
              <span className="min-w-0 break-words text-body font-medium text-foreground tnum">
                {summaryLabel ?? t("steward.form.changed", { count: changes })}
              </span>
            ) : null}
            {error ? (
              onJumpToError ? (
                <button
                  type="button"
                  onClick={onJumpToError}
                  className="min-w-0 break-words rounded-sm text-left text-body text-destructive-text underline-offset-4 hover:underline focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
                >
                  {error}
                </button>
              ) : (
                <span role="alert" className="min-w-0 break-words text-body text-destructive-text">
                  {error}
                </span>
              )
            ) : null}
            {saveError ? (
              <div role="alert" className="min-w-0 break-words text-body text-destructive-text">
                {saveErrorTopic ? (
                  onJumpToSaveErrorTopic ? (
                    <button
                      type="button"
                      onClick={onJumpToSaveErrorTopic}
                      className="block rounded-sm text-left font-medium underline underline-offset-4 hover:text-destructive-text focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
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
          </>
        ) : undefined
      }
    >
      <Button type="button" variant="ghost" disabled={saving || (alwaysVisible && changes === 0)} onClick={onDiscard}>
        {discardLabel}
      </Button>
      {extraActions}
      <Hint
        tip={
          error ? (
            error
          ) : (
            <span className="inline-flex items-center gap-1.5">
              <span>{saveLabel}</span>
              <ShortcutKeys keys="Mod+S" />
            </span>
          )
        }
      >
        <Button type="button" variant="default" disabled={!canSave} onClick={onSave}>
          {saving ? <SpinnerIcon aria-hidden className="animate-spin" /> : null}
          {saving ? savingLabel : saveLabel}
        </Button>
      </Hint>
    </EditorFooter>
  )
}
