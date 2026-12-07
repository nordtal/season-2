import { useRef } from "react"

export const PANE_WIDTH = {
  list: { min: 220, max: 440, initial: 288 },
  preview: { min: 260, max: 560, initial: 320 },
} as const

export type SidePane = keyof typeof PANE_WIDTH
export type PaneWidths = Record<SidePane, number>

export function readPaneWidths(key: string): PaneWidths {
  try {
    const saved: unknown = JSON.parse(localStorage.getItem(key) ?? "{}")
    if (typeof saved === "object" && saved !== null) {
      return {
        list: savedWidth("list", "list" in saved ? saved.list : undefined),
        preview: savedWidth("preview", "preview" in saved ? saved.preview : undefined),
      }
    }
  } catch {
    // Storage can be disabled or contain an earlier format.
  }
  return { list: PANE_WIDTH.list.initial, preview: PANE_WIDTH.preview.initial }
}

function savedWidth(pane: SidePane, value: unknown): number {
  const { min, max, initial } = PANE_WIDTH[pane]
  return typeof value === "number" && Number.isFinite(value) ? Math.min(max, Math.max(min, value)) : initial
}

export function fitPaneWidths(widths: PaneWidths, budget: number, list: boolean, preview: boolean): PaneWidths {
  const fitted = { list: list ? widths.list : 0, preview: preview ? widths.preview : 0 }
  let excess = Math.max(0, fitted.list + fitted.preview - budget)
  for (const pane of ["preview", "list"] as const) {
    const reduction = Math.min(excess, Math.max(0, fitted[pane] - PANE_WIDTH[pane].min))
    fitted[pane] -= reduction
    excess -= reduction
  }
  return fitted
}

export function WorkspaceSplitter({
  pane,
  label,
  side,
  controls,
  width,
  max,
  onResize,
}: {
  pane: SidePane
  label: string
  side: "left" | "right"
  controls: string
  width: number
  max: number
  onResize: (width: number) => void
}) {
  const drag = useRef<{ pointer: number; x: number; width: number } | null>(null)
  const { min, initial } = PANE_WIDTH[pane]
  const direction = side === "left" ? 1 : -1
  const resize = (next: number) => onResize(Math.max(min, Math.min(max, Math.round(next))))

  return (
    <div
      role="separator"
      tabIndex={0}
      aria-orientation="vertical"
      aria-label={label}
      aria-controls={controls}
      aria-valuemin={min}
      aria-valuemax={max}
      aria-valuenow={width}
      className="relative z-10 w-px shrink-0 cursor-col-resize touch-none bg-border outline-none select-none before:pointer-events-none before:absolute before:inset-y-1 before:left-1/2 before:w-0.5 before:-translate-x-1/2 before:rounded-full after:absolute after:inset-y-0 after:-left-1.5 after:w-3 hover:bg-primary focus-visible:bg-ring focus-visible:before:ring-2 focus-visible:before:ring-ring active:bg-primary pointer-coarse:after:-left-3 pointer-coarse:after:w-6"
      onPointerDown={(event) => {
        if (event.button !== 0 || drag.current) return
        event.currentTarget.focus()
        event.currentTarget.setPointerCapture(event.pointerId)
        drag.current = { pointer: event.pointerId, x: event.clientX, width }
      }}
      onPointerMove={(event) => {
        const start = drag.current
        if (start?.pointer === event.pointerId) resize(start.width + direction * (event.clientX - start.x))
      }}
      onLostPointerCapture={() => {
        drag.current = null
      }}
      onDoubleClick={() => resize(initial)}
      onKeyDown={(event) => {
        const step = (event.shiftKey ? 48 : 16) * direction
        const sizes: Record<string, number> = {
          ArrowLeft: width - step,
          ArrowRight: width + step,
          Home: min,
          End: max,
          Enter: initial,
          "0": initial,
        }
        const next = Object.hasOwn(sizes, event.key) ? sizes[event.key] : undefined
        if (next === undefined) return
        event.preventDefault()
        event.stopPropagation()
        resize(next)
      }}
    />
  )
}
