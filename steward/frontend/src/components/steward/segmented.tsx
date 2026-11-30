import { useRef, type KeyboardEvent, type ReactNode } from "react"
import { cn } from "@/lib/utils"

export type SegmentedOption<T extends string> = {
  value: T
  label: ReactNode
  disabled?: boolean
}

/** Compact option switch with an unmistakable selected state and roving keyboard focus. */
export function Segmented<T extends string>({
  value,
  options,
  onChange,
  ariaLabel,
  className,
}: {
  value: T
  options: readonly SegmentedOption<T>[]
  onChange: (next: T) => void
  ariaLabel: string
  className?: string
}) {
  const buttons = useRef<(HTMLButtonElement | null)[]>([])
  const enabledIndices = options.map((option, index) => (option.disabled ? -1 : index)).filter((index) => index >= 0)
  const selectedIndex = options.findIndex((option) => option.value === value && !option.disabled)
  const tabTarget = selectedIndex >= 0 ? selectedIndex : (enabledIndices[0] ?? -1)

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

  return (
    <div
      role="radiogroup"
      aria-label={ariaLabel}
      data-slot="segmented"
      className={cn("inline-flex items-center gap-0.5 rounded-lg border border-border bg-card p-0.5", className)}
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
              "inline-flex min-h-7 pointer-coarse:min-h-control items-center justify-center gap-1.5 rounded-md px-2.5 text-label font-medium whitespace-nowrap transition-colors focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none disabled:pointer-events-none disabled:opacity-50",
              selected ? "bg-control text-foreground ring-1 ring-input" : "text-muted-foreground hover:text-foreground",
            )}
          >
            {option.label}
          </button>
        )
      })}
    </div>
  )
}
