import type { KeyboardEvent, ReactNode } from "react"

import { EmptyState } from "@/components/steward/empty-state"
import { Inspector } from "@/components/steward/inspector"
import { ListRow } from "@/components/steward/list-row"
import { cn } from "@/lib/utils"

/**
 * A list of rich records beside a panel that edits the selected one in place. Arrow keys move through the list. A
 * `sticky` one keeps the list and the panel in view while a long record scrolls.
 */
export function ListInspector<R>({
  id,
  label,
  rows,
  rowKey,
  rowLabel,
  renderLeading,
  renderLabel,
  renderDetail,
  selected,
  onSelect,
  empty,
  actions,
  inspectorTitle,
  inspectorActions,
  children,
  sticky = false,
  className,
}: {
  id?: string
  label: string
  rows: R[]
  rowKey: (row: R, index: number) => string
  rowLabel?: (row: R, index: number) => ReactNode
  renderLeading?: (row: R, index: number) => ReactNode
  renderLabel?: (row: R, index: number) => ReactNode
  renderDetail?: (row: R, index: number) => ReactNode
  selected: number | null
  onSelect: (index: number) => void
  empty: string
  /** The list's own actions, such as Add. */
  actions?: ReactNode
  inspectorTitle: ReactNode
  inspectorActions?: ReactNode
  /** The fields of the selected record. */
  children: ReactNode
  sticky?: boolean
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
    <div className="@container/list-inspector min-w-0">
      <div
        data-slot="list-inspector"
        className={cn(
          "grid min-w-0 grid-cols-1 gap-4 @list-inspector/list-inspector:grid-cols-list-inspector",
          sticky && "items-start",
          className,
        )}
      >
        <div
          className={cn(
            "flex min-w-0 flex-col gap-2 @list-inspector/list-inspector:border-r @list-inspector/list-inspector:border-border @list-inspector/list-inspector:pr-4",
            sticky &&
              "@list-inspector/list-inspector:sticky @list-inspector/list-inspector:top-0 @list-inspector/list-inspector:max-h-list @list-inspector/list-inspector:overflow-y-auto",
          )}
        >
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
                    leading={renderLeading?.(row, index)}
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
            className={cn(
              "rounded-lg border border-border lg:w-full",
              sticky && "@list-inspector/list-inspector:sticky @list-inspector/list-inspector:top-0",
            )}
          >
            {children}
          </Inspector>
        ) : null}
      </div>
    </div>
  )
}
