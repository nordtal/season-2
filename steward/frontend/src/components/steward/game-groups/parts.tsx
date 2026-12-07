import { Tip } from "@/components/steward/status"
import { PlusIcon } from "@/components/ui/icons"
import { useState, type ReactNode } from "react"

import type { ConfigReference } from "@/lib/api"
import { ReferencePicker } from "@/components/steward/reference-picker"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { cn } from "@/lib/utils"
import { t } from "@/lib/texts"

export function Pill({ tip, className, children }: { tip?: string; className?: string; children: ReactNode }) {
  const pill = (
    <span
      className={cn(
        "inline-flex h-6 max-w-full min-w-0 shrink-0 items-center gap-1 rounded-full border border-border bg-control px-2 text-caption text-foreground/80 tabular-nums",
        className,
      )}
    >
      {children}
    </span>
  )
  return tip ? <Tip content={tip}>{pill}</Tip> : pill
}

/** The button that adds one picked value as a new entry. Without a catalogue, it commits on Enter or Add. */
export function AddPicker({
  id,
  label,
  reference,
  service,
  disabled,
  action,
  triggerRef,
  inputClassName,
  onPick,
}: {
  id: string
  label: string
  reference: ConfigReference
  service?: string
  disabled: boolean
  action?: ReactNode
  triggerRef?: React.RefObject<HTMLButtonElement | null>
  inputClassName?: string
  onPick: (value: string) => void
}) {
  const [draft, setDraft] = useState("")
  const excluded = new Set(reference.except ?? [])
  const trimmed = draft.trim()
  const blocked = trimmed === "" || excluded.has(trimmed)
  const commit = () => {
    if (blocked) return
    onPick(trimmed)
    setDraft("")
  }
  return (
    <ReferencePicker
      id={id}
      label={label}
      reference={reference}
      service={service}
      values={[]}
      multi={false}
      disabled={disabled}
      compact
      triggerRef={triggerRef}
      className="h-8 min-h-8 w-auto shrink-0"
      action={action}
      face={
        <>
          <PlusIcon aria-hidden />
          {label}
        </>
      }
      typed={
        <div className="flex min-w-0 items-center gap-1.5">
          <Input
            id={id}
            aria-label={label}
            placeholder={label}
            value={draft}
            disabled={disabled}
            className={cn("h-8 w-40 min-w-0 text-body", inputClassName)}
            onChange={(event) => setDraft(event.target.value)}
            onKeyDown={(event) => {
              if (event.key === "Enter") {
                event.preventDefault()
                commit()
              }
            }}
          />
          <Button
            type="button"
            variant="outline"
            className="h-8 shrink-0"
            disabled={disabled || blocked}
            onClick={commit}
          >
            <PlusIcon aria-hidden />
            {t("steward.settings.add")}
          </Button>
        </div>
      }
      onChange={(values) => {
        if (values[0] !== undefined && !excluded.has(values[0])) onPick(values[0])
      }}
    />
  )
}
