import { ArrowDownIcon, ArrowUpIcon, CopyIcon, TrashIcon } from "@/components/ui/icons"
import {
  cloneElement,
  isValidElement,
  useId,
  useState,
  type CSSProperties,
  type KeyboardEvent,
  type ReactNode,
} from "react"

import { EmptyState } from "@/components/steward/empty-state"
import { RowActions, type RowAction as RowMenuAction } from "@/components/steward/row-actions"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

export type ListColumn<R> = {
  key: string
  header: string
  /** The column's share of the row, as a grid track such as `minmax(0,1fr)` or a field width token. */
  track: string
  /** Gives this column its own full row below `sm` so narrow numeric siblings align on one row underneath. */
  mobileFull?: boolean
  render: (row: R, index: number) => ReactNode
}

/**
 * A list of records as a table whose cells edit in place. Enter moves down a column, Alt with an arrow key moves the
 * row, and a row is dragged by its position cell.
 */
export function ListEditor<R>({
  id,
  label,
  rows,
  columns,
  rowKey,
  rowName,
  disabled = false,
  empty,
  emptyAction,
  selected,
  onSelect,
  onMove,
  onDuplicate,
  onRemove,
  compactActions = false,
  stickyHeader = false,
  className,
}: {
  id?: string
  label: string
  rows: R[]
  columns: ListColumn<R>[]
  rowKey: (row: R, index: number) => string
  rowName: (row: R, index: number) => string
  disabled?: boolean
  empty: string
  /** What starts the list while it holds nothing. */
  emptyAction?: ReactNode
  selected?: number
  onSelect?: (index: number) => void
  onMove?: (from: number, to: number) => void
  onDuplicate?: (index: number) => void
  onRemove?: (index: number) => void
  /** Packs row actions into a single menu button so narrow tables keep room for inputs. */
  compactActions?: boolean
  /** Keeps the desktop column header visible while scrolling tall tables. */
  stickyHeader?: boolean
  className?: string
}) {
  const generatedId = useId()
  const [dragged, setDragged] = useState<number | null>(null)
  const actions = (onMove ? 2 : 0) + (onDuplicate ? 1 : 0) + (onRemove ? 1 : 0)
  const tracks = [
    onMove ? (compactActions ? "1.5rem" : "2rem") : null,
    ...columns.map((column) => column.track),
    actions > 0 ? "max-content" : null,
  ]
    .filter((track) => track !== null)
    .join(" ")

  const onKeyDown = (event: KeyboardEvent<HTMLDivElement>) => {
    if (!(event.target instanceof HTMLElement)) return
    const row = event.target.closest<HTMLElement>("[data-row]")
    const cell = event.target.closest<HTMLElement>("[data-cell]")
    if (row === null) return
    const index = Number(row.dataset.row)
    const step = event.key === "ArrowUp" ? -1 : event.key === "ArrowDown" ? 1 : 0
    if (event.altKey && step !== 0 && onMove && !disabled) {
      const to = index + step
      if (to < 0 || to >= rows.length) return
      event.preventDefault()
      onMove(index, to)
      const column = cell?.dataset.cell
      // React clears `currentTarget` once the handler returns, before the moved row is drawn.
      const table = event.currentTarget
      requestAnimationFrame(() => focusCell(table, to, column))
      return
    }
    if (event.key === "Enter" && event.target instanceof HTMLInputElement && cell !== null) {
      event.preventDefault()
      focusCell(event.currentTarget, index + (event.shiftKey ? -1 : 1), cell.dataset.cell)
    }
  }

  if (rows.length === 0) return <EmptyState title={empty} action={emptyAction} className={className} />

  const listStyle: CSSProperties & { "--list-tracks": string } = { "--list-tracks": tracks }

  return (
    <div
      id={id}
      role="table"
      aria-label={label}
      tabIndex={-1}
      data-slot="list-editor"
      className={cn(
        "flex min-w-0 flex-col text-body outline-none sm:grid sm:grid-cols-[var(--list-tracks)]",
        compactActions ? "sm:gap-x-2" : "sm:gap-x-3",
        className,
      )}
      style={listStyle}
      onKeyDown={onKeyDown}
    >
      <div
        role="row"
        className={cn(
          "max-sm:sr-only border-b border-border pb-1.5 sm:col-span-full sm:grid sm:grid-cols-subgrid",
          stickyHeader && "sm:sticky sm:top-0 sm:z-10 sm:bg-background sm:pt-1",
        )}
      >
        {onMove ? <span role="columnheader" aria-label={t("steward.settings-kit.position")} /> : null}
        {columns.map((column) => (
          <span key={column.key} role="columnheader" className="truncate text-label font-medium text-muted-foreground">
            {column.header}
          </span>
        ))}
        {actions > 0 ? <span role="columnheader" aria-label={t("steward.settings-kit.row-actions")} /> : null}
      </div>
      {rows.map((row, index) => {
        const name = rowName(row, index)
        return (
          <div
            key={rowKey(row, index)}
            role="row"
            data-row={index}
            aria-selected={selected === undefined ? undefined : selected === index}
            className={cn(
              "flex flex-wrap items-end gap-x-3 gap-y-2 border-b border-border py-2.5 sm:col-span-full sm:grid sm:min-h-row sm:grid-cols-subgrid sm:items-center sm:gap-y-0 sm:py-1",
              selected === index && "bg-control",
              dragged !== null && dragged !== index && "transition-colors",
            )}
            onFocusCapture={() => onSelect?.(index)}
            onDragOver={(event) => {
              if (dragged !== null) event.preventDefault()
            }}
            onDrop={() => {
              if (dragged !== null && dragged !== index) onMove?.(dragged, index)
              setDragged(null)
            }}
          >
            {onMove ? (
              <span
                role="cell"
                draggable={!disabled}
                onDragStart={() => setDragged(index)}
                onDragEnd={() => setDragged(null)}
                className="max-sm:sr-only cursor-grab text-center text-caption text-muted-foreground tnum select-none sm:block"
              >
                {index + 1}
              </span>
            ) : null}
            {columns.map((column) => {
              const { controlId, content } = bindCellControl(
                column.render(row, index),
                `${generatedId}-${index}-${column.key}`,
              )
              return (
                <div
                  key={column.key}
                  role="cell"
                  data-cell={column.key}
                  className={cn(
                    "relative min-w-0",
                    column.mobileFull ? "max-sm:basis-full" : "max-sm:min-w-20 max-sm:flex-1",
                  )}
                >
                  {controlId !== undefined ? (
                    <label
                      htmlFor={controlId}
                      className="mb-1 block text-caption font-medium text-muted-foreground sm:sr-only"
                    >
                      {column.header}
                    </label>
                  ) : (
                    <span className="mb-1 block text-caption font-medium text-muted-foreground sm:hidden">
                      {column.header}
                    </span>
                  )}
                  {content}
                </div>
              )
            })}
            {actions > 0 ? (
              <div
                role="cell"
                className={cn(
                  "flex items-center justify-end gap-0.5 max-sm:w-full",
                  onMove && "max-sm:justify-between",
                )}
              >
                {onMove ? (
                  <span aria-hidden="true" className="text-caption text-muted-foreground tnum sm:hidden">
                    #{index + 1}
                  </span>
                ) : null}
                <div className="flex items-center justify-end gap-0.5">
                  {compactActions ? (
                    <RowActions
                      label={t("steward.settings-kit.row-actions")}
                      disabled={disabled}
                      size="sm"
                      actions={
                        [
                          ...(onMove
                            ? [
                                {
                                  key: "move-up",
                                  label: t("steward.game.move-up", { name }),
                                  icon: <ArrowUpIcon aria-hidden />,
                                  disabled: disabled || index === 0,
                                  onSelect: () => onMove(index, index - 1),
                                },
                                {
                                  key: "move-down",
                                  label: t("steward.game.move-down", { name }),
                                  icon: <ArrowDownIcon aria-hidden />,
                                  disabled: disabled || index === rows.length - 1,
                                  onSelect: () => onMove(index, index + 1),
                                },
                              ]
                            : []),
                          ...(onDuplicate
                            ? [
                                {
                                  key: "duplicate",
                                  label: t("steward.settings-kit.duplicate", { name }),
                                  icon: <CopyIcon aria-hidden />,
                                  disabled,
                                  onSelect: () => onDuplicate(index),
                                },
                              ]
                            : []),
                          ...(onRemove
                            ? [
                                {
                                  key: "remove",
                                  label: t("steward.form.remove-named", { name }),
                                  icon: <TrashIcon aria-hidden />,
                                  disabled,
                                  destructive: true,
                                  onSelect: () => onRemove(index),
                                },
                              ]
                            : []),
                        ] satisfies RowMenuAction[]
                      }
                    />
                  ) : (
                    <>
                      {onMove ? (
                        <>
                          <RowAction
                            label={t("steward.game.move-up", { name })}
                            disabled={disabled || index === 0}
                            onClick={() => onMove(index, index - 1)}
                          >
                            <ArrowUpIcon aria-hidden />
                          </RowAction>
                          <RowAction
                            label={t("steward.game.move-down", { name })}
                            disabled={disabled || index === rows.length - 1}
                            onClick={() => onMove(index, index + 1)}
                          >
                            <ArrowDownIcon aria-hidden />
                          </RowAction>
                        </>
                      ) : null}
                      {onDuplicate ? (
                        <RowAction
                          label={t("steward.settings-kit.duplicate", { name })}
                          disabled={disabled}
                          onClick={() => onDuplicate(index)}
                        >
                          <CopyIcon aria-hidden />
                        </RowAction>
                      ) : null}
                      {onRemove ? (
                        <RowAction
                          label={t("steward.form.remove-named", { name })}
                          disabled={disabled}
                          onClick={() => onRemove(index)}
                        >
                          <TrashIcon aria-hidden />
                        </RowAction>
                      ) : null}
                    </>
                  )}
                </div>
              </div>
            ) : null}
          </div>
        )
      })}
    </div>
  )
}

const NATIVE_CONTROLS = new Set(["input", "select", "textarea"])

function bindCellControl(
  rendered: ReactNode,
  fallbackId: string,
): { controlId: string | undefined; content: ReactNode } {
  if (!isValidElement<{ id?: string }>(rendered)) return { controlId: undefined, content: rendered }
  const existingId = typeof rendered.props.id === "string" && rendered.props.id !== "" ? rendered.props.id : undefined
  if (typeof rendered.type === "string") {
    if (!NATIVE_CONTROLS.has(rendered.type)) return { controlId: undefined, content: rendered }
    if (existingId !== undefined) return { controlId: existingId, content: rendered }
    return { controlId: fallbackId, content: cloneElement(rendered, { id: fallbackId }) }
  }
  return { controlId: existingId, content: rendered }
}

function focusCell(table: HTMLElement, row: number, column: string | undefined) {
  if (column === undefined) return
  table.querySelector<HTMLElement>(`[data-row="${row}"] [data-cell="${column}"] :is(input, button)`)?.focus()
}

function RowAction({
  label,
  disabled,
  onClick,
  children,
}: {
  label: string
  disabled: boolean
  onClick: () => void
  children: ReactNode
}) {
  return (
    <Hint tip={label}>
      <Button type="button" variant="ghost" size="icon-sm" aria-label={label} disabled={disabled} onClick={onClick}>
        {children}
      </Button>
    </Hint>
  )
}

/** The list with the entry at `from` moved to `to`. */
export function moved<R>(rows: R[], from: number, to: number): R[] {
  const next = [...rows]
  const [row] = next.splice(from, 1)
  if (row !== undefined) next.splice(to, 0, row)
  return next
}
