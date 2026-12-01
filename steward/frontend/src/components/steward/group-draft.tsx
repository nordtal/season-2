import { Button } from "@/components/ui/button"
import { t } from "@/lib/texts"

export function SaveDraft({
  count,
  invalid = 0,
  writable,
  pending,
  onSave,
  onDiscard,
}: {
  count: number
  /** Values that their fields cannot take; Save waits until none is left. */
  invalid?: number
  writable: boolean
  pending: boolean
  onSave: () => void
  onDiscard: () => void
}) {
  if (count === 0 || !writable) return null
  return (
    <>
      {invalid > 0 ? (
        <span
          id="save-draft-invalid"
          className="pointer-events-auto rounded-md bg-background/95 px-2 py-1 text-xs text-destructive"
        >
          {t("steward.settings.invalid-fields", { count: invalid })}
        </span>
      ) : null}
      <Button type="button" variant="secondary" className="pointer-events-auto" disabled={pending} onClick={onDiscard}>
        {t("steward.form.discard")}
      </Button>
      <Button
        type="button"
        className="pointer-events-auto"
        disabled={pending || invalid > 0}
        aria-describedby={invalid > 0 ? "save-draft-invalid" : undefined}
        onClick={onSave}
      >
        {pending ? t("steward.form.saving") : t("steward.form.save-count", { count })}
      </Button>
    </>
  )
}
