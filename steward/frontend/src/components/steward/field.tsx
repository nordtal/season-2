import { QuestionIcon } from "@/components/ui/icons"
import { cloneElement, isValidElement, useId, useState, type ReactNode } from "react"

import { Hint } from "@/components/steward/status"
import { DraftDot } from "@/components/steward/draft-dot"
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

export type FieldWidth = "xs" | "sm" | "md" | "lg" | "full"

const WIDTH_CLASS: Record<FieldWidth, string> = {
  xs: "w-field-xs max-w-full",
  sm: "w-field-sm max-w-full",
  md: "w-field-md max-w-full",
  lg: "w-field-lg max-w-full",
  full: "flex-1",
}

type ControlProps = {
  id?: string
  className?: string
  "aria-invalid"?: boolean
  "aria-describedby"?: string
}

/** Keyboard-reachable indicator dot showing a setting has a saved override differing from its default. */
export function SavedOverrideDot({ id }: { id?: string }) {
  const label = t("steward.settings-kit.saved-override")
  return (
    <Hint tip={label}>
      <button
        id={id}
        type="button"
        data-tip-trigger=""
        aria-label={label}
        className="inline-flex size-4 shrink-0 items-center justify-center rounded-sm outline-none tap-target focus-visible:ring-2 focus-visible:ring-ring"
      >
        <span aria-hidden className="size-1.5 rounded-full bg-muted-foreground" />
      </button>
    </Hint>
  )
}

/**
 * Form field with a consistent label above the control, width sized to its value, optional hint,
 * draft marker, inline unit suffix and validation error.
 */
export function Field({
  id,
  label,
  badge,
  hint,
  help,
  explanation,
  note,
  unit,
  width = "full",
  changed = false,
  overridden = false,
  changeLabel,
  status,
  error,
  action,
  children,
  className,
}: {
  id?: string
  label: ReactNode
  /** Quiet metadata badge placed beside the label, such as a non-Steward setting owner. */
  badge?: ReactNode
  /** Short hint shown in a tooltip on the label's help icon. */
  hint?: ReactNode
  /** Optional guidance behind a help button beside the label. */
  help?: ReactNode
  /** Essential consequence shown below the control, for a change that can break something. */
  explanation?: ReactNode
  /** Quiet note beside the field, such as when a change only applies after a restart. */
  note?: ReactNode
  /** Suffix drawn inside the field's right edge (e.g. "ms", "blocks", "%"). */
  unit?: string
  width?: FieldWidth
  /** Marks an edited value. */
  changed?: boolean
  /** Marks a saved database override with a compact dot beside the label. */
  overridden?: boolean
  changeLabel?: string
  status?: ReactNode
  error?: ReactNode
  /** Action placed beside the label row, anchored with the override dot. */
  action?: ReactNode
  children: ReactNode
  className?: string
}) {
  const generatedId = useId()
  const childId = isValidElement<ControlProps>(children) ? children.props.id : undefined
  const fieldId = id ?? childId ?? generatedId
  const badgeId = badge ? `${fieldId}-badge` : undefined
  const overrideId = !changed && overridden ? `${fieldId}-override` : undefined
  const explanationId = explanation ? `${fieldId}-explanation` : undefined
  const noteId = note ? `${fieldId}-note` : undefined
  const errorId = error ? `${fieldId}-error` : undefined
  const statusId = status ? `${fieldId}-status` : undefined
  const describedBy =
    [badgeId, overrideId, statusId, explanationId, noteId, errorId].filter(Boolean).join(" ") || undefined

  const control = isValidElement<ControlProps>(children)
    ? cloneElement(children, {
        id: fieldId,
        "aria-invalid": error ? true : children.props["aria-invalid"],
        "aria-describedby": [children.props["aria-describedby"], describedBy].filter(Boolean).join(" ") || undefined,
        className: cn(children.props.className, unit && "pr-16"),
      })
    : children

  return (
    <div
      data-slot="field"
      className={cn(
        "flex min-w-0 flex-col gap-1.5 rounded-md transition-shadow data-[field-highlight=true]:ring-2 data-[field-highlight=true]:ring-primary data-[field-highlight=true]:ring-offset-2 data-[field-highlight=true]:ring-offset-background",
        className,
      )}
    >
      <div className="flex min-h-6 min-w-0 flex-wrap items-center gap-1.5 pointer-coarse:gap-3">
        <label htmlFor={fieldId} className="min-w-0 break-words text-body font-medium text-foreground">
          {label}
        </label>
        {changed ? <DraftDot label={changeLabel} /> : overridden ? <SavedOverrideDot id={overrideId} /> : null}
        {action}
        {badge ? (
          <span id={badgeId} className="inline-flex items-center">
            {badge}
          </span>
        ) : null}
        {hint ? (
          <Hint tip={hint}>
            <span
              tabIndex={0}
              data-tip-trigger=""
              className="inline-flex size-6 shrink-0 items-center justify-center rounded-sm text-muted-foreground tap-target hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
            >
              <QuestionIcon className="size-3" aria-hidden />
            </span>
          </Hint>
        ) : null}
        {help ? <FieldHelp setting={typeof label === "string" ? label : ""}>{help}</FieldHelp> : null}
      </div>
      <div className="flex min-w-0 items-center gap-1">
        <div className={cn("relative min-w-0", WIDTH_CLASS[width], width === "full" && "w-full")}>
          {control}
          {unit ? (
            <span
              aria-hidden
              className="pointer-events-none absolute inset-y-0 right-2.5 flex items-center text-caption text-muted-foreground"
            >
              {unit}
            </span>
          ) : null}
        </div>
      </div>
      {status ? (
        <p id={statusId} className="wrap-anywhere text-caption text-muted-foreground">
          {status}
        </p>
      ) : null}
      {explanation ? (
        <p id={explanationId} className="wrap-anywhere text-caption text-muted-foreground">
          {explanation}
        </p>
      ) : null}
      {note ? (
        <p id={noteId} className="wrap-anywhere text-caption text-muted-foreground">
          {note}
        </p>
      ) : null}
      {error ? (
        <p id={errorId} role="alert" className="wrap-anywhere text-caption text-destructive-text">
          {error}
        </p>
      ) : null}
    </div>
  )
}

/**
 * The help button beside a field's label. Hover and focus name it, a press opens the help until Escape or a press
 * outside, which returns focus to the button.
 */
function FieldHelp({ setting, children }: { setting: string; children: ReactNode }) {
  const [open, setOpen] = useState(false)
  const name = t("steward.settings-kit.help-for", { setting })
  return (
    <Popover open={open} onOpenChange={setOpen}>
      <Hint tip={open ? undefined : name}>
        <PopoverTrigger asChild>
          <button
            type="button"
            aria-label={name}
            className="inline-flex size-6 shrink-0 items-center justify-center rounded-sm text-muted-foreground hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none pointer-coarse:size-control"
          >
            <QuestionIcon className="size-3" aria-hidden />
          </button>
        </PopoverTrigger>
      </Hint>
      <PopoverContent align="start" className="text-caption text-popover-foreground">
        {children}
      </PopoverContent>
    </Popover>
  )
}
