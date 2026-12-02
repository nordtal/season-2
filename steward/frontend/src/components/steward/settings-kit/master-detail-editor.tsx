import type { KeyboardEvent, ReactNode } from "react"

import { EmptyState } from "@/components/steward/empty-state"
import { Inspector } from "@/components/steward/inspector"
import { ListRow } from "@/components/steward/list-row"
import { cn } from "@/lib/utils"

/**
 * Sticky master-detail editor for rich list records: a sticky scrollable list on the left beside a sticky detail
 * inspector on the right, with keyboard arrow navigation.
 */
export function MasterDetailEditor<R>({
  id,
  label,
  rows,
  rowKey,
  rowLabel,
  renderLabel,
  renderDetail,
  selected,
  onSelect,
  empty,
  actions,
  inspectorTitle,
  inspectorActions,
  children,
  className,
}: {
  id?: string
  label: string
  rows: R[]
  rowKey: (row: R, index: number) => string
  rowLabel?: (row: R, index: number) => ReactNode
  renderLabel?: (row: R, index: number) => ReactNode
  renderDetail?: (row: R, index: number) => ReactNode
  selected: number | null
  onSelect: (index: number) => void
  empty: string
  actions?: ReactNode
  inspectorTitle: ReactNode
  inspectorActions?: ReactNode
  children: ReactNode
  className?: string
}) {
  const onKeyDown = (event: KeyboardEvent<HTMLDivElement>) => {
    const step = event.key === "ArrowDown" ? 1 : event.key === "ArrowUp" ? -1 : 0
    if (step === 0 || selected === null) return
    const next = selected + step
    if (next < 0 || next >= rows.length) return
    event.preventDefault()
    onSelect(next)
    event.currentTarget.querySelector<HTMLElement>(`[data-index="${next}"]`)?.focus()
  }

  return (
    <div
      data-slot="master-detail-editor"
      className={cn(
        "grid min-w-0 grid-cols-1 items-start gap-4 lg:grid-cols-[minmax(0,1fr)_minmax(0,var(--spacing-inspector))]",
        className,
      )}
    >
      <div className="flex min-w-0 flex-col gap-2 lg:sticky lg:top-0 lg:max-h-settings-workspace lg:overflow-y-auto">
        {rows.length === 0 ? (
          <EmptyState title={empty} action={actions} />
        ) : (
          <>
            <div
              id={id}
              role="listbox"
              aria-label={label}
              tabIndex={-1}
              className="flex flex-col"
              onKeyDown={onKeyDown}
            >
              {rows.map((row, index) => (
                <ListRow
                  key={rowKey(row, index)}
                  role="option"
                  aria-selected={selected === index}
                  data-index={index}
                  selected={selected === index}
                  trailing={renderDetail?.(row, index)}
                  onClick={() => onSelect(index)}
                >
                  {renderLabel ? renderLabel(row, index) : rowLabel?.(row, index)}
                </ListRow>
              ))}
            </div>
            {actions ? <div className="flex items-center gap-2">{actions}</div> : null}
          </>
        )}
      </div>
      {selected !== null && rows[selected] !== undefined ? (
        <Inspector
          title={inspectorTitle}
          actions={inspectorActions}
          className="rounded-lg border border-border lg:sticky lg:top-0 lg:w-full"
        >
          {children}
        </Inspector>
      ) : null}
    </div>
  )
}
