import { SpinnerIcon } from "@/components/ui/icons"

import { ShortcutKeys } from "@/components/steward/kbd"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { useShortcut } from "@/lib/shortcuts"
import { cn } from "@/lib/utils"

/**
 * Docked 48 px footer bar for views with a draft: shows change count, any blocking error with a jump action,
 * Discard, and Save bound to Ctrl/Cmd+S.
 */
export function SaveBar({
  changes,
  saving = false,
  error,
  onJumpToError,
  onDiscard,
  onSave,
  saveLabel = "Save",
  savingLabel = "Saving",
  discardLabel = "Discard",
  shortcutId = "editor.save",
  className,
}: {
  changes: number
  saving?: boolean
  error?: string | null
  onJumpToError?: () => void
  onDiscard: () => void
  onSave: () => void
  saveLabel?: string
  savingLabel?: string
  discardLabel?: string
  shortcutId?: string
  className?: string
}) {
  const canSave = changes > 0 && !saving && !error

  useShortcut(
    {
      id: shortcutId,
      keys: "Mod+S",
      label: "Save changes",
      scope: "Editor",
      allowInInput: true,
      when: () => canSave,
      run: () => onSave(),
    },
    changes > 0,
  )

  if (changes === 0 && !error) return null

  return (
    <div
      data-slot="save-bar"
      className={cn(
        "flex min-h-savebar shrink-0 flex-wrap items-center justify-between gap-3 border-t border-border bg-card px-4 py-2",
        className,
      )}
    >
      <div className="flex min-w-0 items-center gap-3">
        <span className="text-label font-medium text-foreground tnum">
          {changes === 1 ? "1 unsaved change" : `${changes} unsaved changes`}
        </span>
        {error ? (
          onJumpToError ? (
            <button
              type="button"
              onClick={onJumpToError}
              className="truncate text-label text-destructive underline-offset-4 hover:underline focus-visible:outline-none"
            >
              {error}
            </button>
          ) : (
            <span role="alert" className="truncate text-label text-destructive">
              {error}
            </span>
          )
        ) : null}
      </div>
      <div className="flex shrink-0 items-center gap-2">
        <Button type="button" variant="ghost" size="sm" disabled={saving} onClick={onDiscard}>
          {discardLabel}
        </Button>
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
