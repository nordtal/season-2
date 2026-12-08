import { useRef, type KeyboardEvent, type ReactNode } from "react"
import { cn } from "@/lib/utils"

import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"

export type SegmentedOption<T extends string> = {
  value: T
  label: ReactNode
  /** Specific label used when the control collapses into a phone select (e.g. "All statuses" instead of "All"). */
  compactLabel?: ReactNode
  disabled?: boolean
}

const COMPACT_THRESHOLD = 4

/** Shared rounded track classes for segmented option switches. */
export const SEGMENTED_TRACK_CLASS =
  "relative inline-flex items-center overflow-hidden rounded-md bg-card after:pointer-events-none after:absolute after:inset-0 after:rounded-md after:ring-1 after:ring-inset after:ring-border"

/** Shared segment button states with rounded outer corners and non-clipping inset focus rings. */
export function segmentedButtonClass(selected: boolean): string {
  return cn(
    "relative inline-flex items-center justify-center gap-1.5 font-medium whitespace-nowrap transition-colors first:rounded-l-md last:rounded-r-md focus-visible:z-10 focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-inset focus-visible:outline-none active:bg-control-hover disabled:pointer-events-none disabled:opacity-50",
    selected ? "bg-control text-foreground" : "text-muted-foreground hover:text-foreground",
  )
}

/** Compact option switch with an unmistakable selected state, roving keyboard focus, and a narrow-screen select fallback. */
export function Segmented<T extends string>({
  value,
  options,
  onChange,
  ariaLabel,
  fullWidth = false,
  className,
}: {
  value: T
  options: readonly SegmentedOption<T>[]
  onChange: (next: T) => void
  ariaLabel: string
  /** Stretches each option to an equal share of the track width. */
  fullWidth?: boolean
  className?: string
}) {
  const buttons = useRef<(HTMLButtonElement | null)[]>([])
  const enabledIndices = options.map((option, index) => (option.disabled ? -1 : index)).filter((index) => index >= 0)
  const selectedIndex = options.findIndex((option) => option.value === value && !option.disabled)
  const tabTarget = selectedIndex >= 0 ? selectedIndex : (enabledIndices[0] ?? -1)
  const collapseOnPhone = options.length > COMPACT_THRESHOLD

  const move = (currentIndex: number, delta: number) => {
    const position = enabledIndices.indexOf(currentIndex)
    if (position < 0 || enabledIndices.length === 0) return
    const nextIndex = enabledIndices[(position + delta + enabledIndices.length) % enabledIndices.length]
    const nextOption = options[nextIndex]
    if (!nextOption) return
    onChange(nextOption.value)
    buttons.current[nextIndex]?.focus()
  }

  const handleKeyDown = (index: number, event: KeyboardEvent<HTMLButtonElement>) => {
    if (event.key === "ArrowRight" || event.key === "ArrowDown") {
      event.preventDefault()
      move(index, 1)
    } else if (event.key === "ArrowLeft" || event.key === "ArrowUp") {
      event.preventDefault()
      move(index, -1)
    } else if (event.key === "Home" && enabledIndices.length > 0) {
      event.preventDefault()
      const first = enabledIndices[0]
      onChange(options[first].value)
      buttons.current[first]?.focus()
    } else if (event.key === "End" && enabledIndices.length > 0) {
      event.preventDefault()
      const last = enabledIndices[enabledIndices.length - 1]
      onChange(options[last].value)
      buttons.current[last]?.focus()
    }
  }

  const radiogroup = (
    <div
      role="radiogroup"
      aria-label={ariaLabel}
      data-slot="segmented"
      className={cn(
        SEGMENTED_TRACK_CLASS,
        "flex-wrap",
        fullWidth && "flex w-full flex-nowrap",
        collapseOnPhone && "hidden sm:inline-flex",
        className,
      )}
    >
      {options.map((option, index) => {
        const selected = option.value === value
        return (
          <button
            key={option.value}
            ref={(element) => {
              buttons.current[index] = element
            }}
            type="button"
            role="radio"
            aria-checked={selected}
            tabIndex={index === tabTarget ? 0 : -1}
            disabled={option.disabled}
            onClick={() => onChange(option.value)}
            onKeyDown={(event) => handleKeyDown(index, event)}
            className={cn(
              segmentedButtonClass(selected),
              "h-8 pointer-coarse:min-h-control px-2 text-body",
              fullWidth && "min-w-0 flex-1",
            )}
          >
            {option.label}
          </button>
        )
      })}
    </div>
  )

  if (!collapseOnPhone) return radiogroup

  const currentIndex = options.findIndex((option) => option.value === value)
  return (
    <>
      <div data-slot="segmented-select" className="sm:hidden">
        <Select
          value={String(currentIndex >= 0 ? currentIndex : 0)}
          onValueChange={(raw) => {
            const next = options[Number(raw)]
            if (next && !next.disabled) onChange(next.value)
          }}
        >
          <SelectTrigger aria-label={ariaLabel} className="w-40">
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {options.map((option, index) => (
              <SelectItem key={option.value} value={String(index)} disabled={option.disabled}>
                <span className="inline-flex items-center gap-1.5">{option.compactLabel ?? option.label}</span>
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </div>
      {radiogroup}
    </>
  )
}
