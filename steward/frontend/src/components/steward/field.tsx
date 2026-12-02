import { InfoIcon } from "@/components/ui/icons"
import { cloneElement, isValidElement, useId, type ReactNode } from "react"

import { Hint } from "@/components/steward/status"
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

/**
 * Form field with a consistent label above the control, width sized to its value, optional hint,
 * changed-from-default marker, inline unit suffix and validation error.
 */
export function Field({
  id,
  label,
  hint,
  explanation,
  note,
  unit,
  width = "full",
  changed = false,
  error,
  action,
  children,
  className,
}: {
  id?: string
  label: ReactNode
  /** Short hint shown in a tooltip on the label's info icon. */
  hint?: ReactNode
  /** Inline explanation shown between label and control only when a change can break something. */
  explanation?: ReactNode
  /** Quiet note beside the field, such as when a change only applies after a restart. */
  note?: ReactNode
  /** Suffix drawn inside the field's right edge (e.g. "ms", "blocks", "%"). */
  unit?: string
  width?: FieldWidth
  /** Marks a value that differs from its default. */
  changed?: boolean
  error?: ReactNode
  /** Action placed beside the control row, above any validation error. */
  action?: ReactNode
  children: ReactNode
  className?: string
}) {
  const generatedId = useId()
  const childId = isValidElement<ControlProps>(children) ? children.props.id : undefined
  const fieldId = id ?? childId ?? generatedId
  const explanationId = explanation ? `${fieldId}-explanation` : undefined
  const noteId = note ? `${fieldId}-note` : undefined
  const errorId = error ? `${fieldId}-error` : undefined
  const describedBy = [explanationId, noteId, errorId].filter(Boolean).join(" ") || undefined

  const control = isValidElement<ControlProps>(children)
    ? cloneElement(children, {
        id: fieldId,
        "aria-invalid": error ? true : children.props["aria-invalid"],
        "aria-describedby": [children.props["aria-describedby"], describedBy].filter(Boolean).join(" ") || undefined,
        className: unit ? cn(children.props.className, "pr-16") : children.props.className,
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
      <div className="flex min-w-0 items-center gap-1.5">
        <label htmlFor={fieldId} className="truncate text-label font-medium text-foreground">
          {label}
        </label>
        {changed ? (
          <span aria-label={t("steward.settings.changed")} className="size-1.5 shrink-0 rounded-full bg-primary" />
        ) : null}
        {hint ? (
          <Hint tip={hint}>
            <span
              tabIndex={0}
              className="inline-flex shrink-0 items-center rounded-sm text-muted-foreground hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
            >
              <InfoIcon className="size-3.5" aria-hidden />
            </span>
          </Hint>
        ) : null}
      </div>
      <div className="flex min-w-0 items-center gap-1">
        <div className={cn("relative min-w-0", WIDTH_CLASS[width])}>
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
        {action}
      </div>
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
        <p id={errorId} role="alert" className="wrap-anywhere text-caption text-destructive">
          {error}
        </p>
      ) : null}
    </div>
  )
}
