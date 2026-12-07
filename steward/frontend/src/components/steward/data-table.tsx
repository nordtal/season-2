import { ArrowDownIcon, ArrowUpIcon } from "@/components/ui/icons"
import { useEffect, useRef, type CSSProperties, type MouseEvent, type ReactNode, type RefObject } from "react"
import { cn } from "@/lib/utils"

import { useListKeyboard } from "@/lib/list-keyboard"
import { t } from "@/lib/texts"
import { SkeletonText } from "@/components/steward/query-state"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table"

/** A value's place on a phone card: a line counted from 1, and its start, its end or the whole line. */
export type Slot = { line: number; side: "start" | "end" | "wide"; labelled?: boolean }

/** `action` stands beside every line of the card; `null` leaves the value out of the card. */
export type Placement = Slot | "action" | null

export type Column<T> = {
  /** The heading, and the label of a `labelled` slot. Empty for an action column. */
  head: string
  /**
   * Takes the room the other columns leave, and wraps. Beside it every other column is as wide as its content; a table
   * without one shares its spare width out over all its columns.
   */
  grow?: boolean
  end?: boolean
  phone: Placement | ((row: T) => Placement)
  render: (row: T) => ReactNode
  /** What the cell shows before there is a row. */
  waiting?: ReactNode
  className?: string
  /** Optional classes applied to the column's header cell, such as hiding a secondary column below xl. */
  headClassName?: string
  /** Names the order its heading picks, where the table is sortable. */
  sortKey?: string
  /** Direction used when an unsorted column header is activated first. Defaults to descending. */
  initialDirection?: "asc" | "desc"
}

/** The order of a sortable table, which the page applies before it pages. */
export type Sort = { key: string; descending: boolean }

function placement(placed: Placement): Record<string, string | number | CSSProperties | undefined> {
  if (placed === null) return { "data-phone": "off" }
  if (placed === "action") return { "data-phone": "action" }
  const style: CSSProperties & { "--phone-line": number } = { "--phone-line": placed.line }
  return {
    "data-phone": placed.side,
    "data-labelled": placed.labelled ? "" : undefined,
    style,
  }
}

function lines<T>(columns: Column<T>[], row?: T): number {
  return Math.max(
    1,
    ...columns.map((column) => {
      const placed = typeof column.phone === "function" ? (row !== undefined ? column.phone(row) : null) : column.phone
      return typeof placed === "object" ? (placed?.line ?? 1) : 1
    }),
  )
}

/**
 * Every list in Steward. Below `--container-rows` each row is a card whose values sit in the slots their columns name.
 *
 * While `rows` is undefined it draws `waiting` rows of each column's `waiting`. The page's one main list sets
 * `keyboard`, so `J` and `K` walk its rows, `Enter` opens the selected one and `/` focuses `keyboard.searchRef`.
 */
export function DataTable<T>({
  columns,
  rows,
  rowKey,
  waiting = 8,
  onRowClick,
  selectedKey,
  sort,
  onSortChange,
  keyboard,
}: {
  columns: Column<T>[]
  rows: T[] | undefined
  rowKey: (row: T) => string | number
  waiting?: number
  onRowClick?: (row: T) => void
  selectedKey?: string | number | null
  sort?: Sort
  onSortChange?: (sort: Sort) => void
  keyboard?: { searchRef?: RefObject<HTMLInputElement | null> }
}) {
  const cardLines: CSSProperties & { "--phone-lines": number } = { "--phone-lines": lines(columns) }
  // The pointer that pressed last, as the tooltip reads it: a click itself does not say so in every browser.
  const pressedBy = useRef("")
  const selectedRowRef = useRef<HTMLTableRowElement | null>(null)
  /** Tracks whether keyboard focus sits inside the selected row so live row removal restores focus without stealing it. */
  const rowFocused = useRef(false)
  /** A key moved the selection, so the row takes the focus once it renders as selected. */
  const focusSelected = useRef(false)
  const [keyed, setKeyed] = useListKeyboard({
    rows,
    rowKey,
    onOpen: (row) => onRowClick?.(row),
    searchRef: keyboard?.searchRef,
    enabled: keyboard !== undefined && onRowClick !== undefined,
    onSelect: () => {
      focusSelected.current = true
    },
    onClamp: () => {
      const active = document.activeElement
      const lostFocus = active === null || active === document.body || active === document.documentElement
      if (rowFocused.current && lostFocus) {
        focusSelected.current = true
      }
    },
  })
  const shownKey = selectedKey ?? keyed
  useEffect(() => {
    const row = selectedRowRef.current
    if (shownKey === null || row === null) {
      rowFocused.current = false
      return
    }
    if (typeof row.scrollIntoView === "function") row.scrollIntoView({ block: "nearest" })
    if (!focusSelected.current) return
    focusSelected.current = false
    ;(row.querySelector<HTMLElement>("a[href]") ?? row).focus()
  }, [shownKey])
  const sortableColumns = columns.filter(
    (column): column is Column<T> & { sortKey: string } => column.sortKey !== undefined,
  )
  return (
    <div className="@container flex flex-col gap-2">
      {sortableColumns.length > 0 && onSortChange ? (
        <CardSortBar columns={sortableColumns} sort={sort} onSortChange={onSortChange} />
      ) : null}
      <Table className="steward-table">
        <TableHeader>
          <TableRow>
            {columns.map((column, index) => (
              <TableHead
                key={index}
                className={cn(!column.grow && "w-px", column.end && "text-right", column.headClassName)}
                aria-sort={
                  column.sortKey !== undefined && onSortChange
                    ? sort?.key === column.sortKey
                      ? sort.descending
                        ? "descending"
                        : "ascending"
                      : "none"
                    : undefined
                }
              >
                {column.sortKey !== undefined && onSortChange ? (
                  <SortButton
                    head={column.head}
                    end={column.end}
                    descending={sort?.key === column.sortKey ? sort.descending : undefined}
                    initialDirection={column.initialDirection}
                    onClick={() =>
                      onSortChange({
                        key: column.sortKey ?? "",
                        descending:
                          sort !== undefined && sort.key === column.sortKey
                            ? !sort.descending
                            : column.initialDirection !== "asc",
                      })
                    }
                  />
                ) : (
                  column.head
                )}
              </TableHead>
            ))}
          </TableRow>
        </TableHeader>
        <TableBody>
          {rows === undefined
            ? Array.from({ length: waiting }, (_, index) => (
                <TableRow key={index} style={cardLines}>
                  {columns.map((column, columnIndex) => (
                    <TableCell
                      key={columnIndex}
                      data-label={column.head || undefined}
                      className={cn(column.end && "text-right", column.headClassName)}
                      {...placement(typeof column.phone === "function" ? null : column.phone)}
                    >
                      {column.waiting ?? (column.head ? <SkeletonText width="medium" /> : null)}
                    </TableCell>
                  ))}
                </TableRow>
              ))
            : rows.map((row) => {
                const key = rowKey(row)
                const selected = shownKey !== null && key === shownKey
                const rowCardLines: CSSProperties & { "--phone-lines": number } = {
                  "--phone-lines": lines(columns, row),
                }
                return (
                  <TableRow
                    key={key}
                    ref={selected ? selectedRowRef : undefined}
                    style={rowCardLines}
                    aria-selected={selected || undefined}
                    data-selected={selected ? "" : undefined}
                    tabIndex={keyboard && selected ? -1 : undefined}
                    onFocus={
                      keyboard
                        ? () => {
                            rowFocused.current = true
                            setKeyed(key)
                          }
                        : undefined
                    }
                    onBlur={
                      keyboard
                        ? (event) => {
                            const next = event.relatedTarget
                            if (!(next instanceof Node) || !event.currentTarget.contains(next)) {
                              rowFocused.current = false
                            }
                          }
                        : undefined
                    }
                    className={cn(
                      onRowClick
                        ? "cursor-pointer hover:bg-control/60"
                        : "hover:bg-transparent has-aria-expanded:bg-control",
                      selected && "bg-control hover:bg-control-hover",
                    )}
                    onPointerDown={onRowClick ? (event) => (pressedBy.current = event.pointerType) : undefined}
                    onClick={
                      onRowClick
                        ? (event) => rowClicked(event, pressedBy.current === "touch") && onRowClick(row)
                        : undefined
                    }
                  >
                    {columns.map((column, columnIndex) => (
                      <TableCell
                        key={columnIndex}
                        data-label={column.head || undefined}
                        className={cn(column.grow && "whitespace-normal", column.end && "text-right", column.className)}
                        {...placement(typeof column.phone === "function" ? column.phone(row) : column.phone)}
                      >
                        {column.render(row)}
                      </TableCell>
                    ))}
                  </TableRow>
                )
              })}
        </TableBody>
      </Table>
    </div>
  )
}

/** Compact sort controls shown whenever the table switches into card mode below `--container-rows`. */
function CardSortBar<T>({
  columns,
  sort,
  onSortChange,
}: {
  columns: (Column<T> & { sortKey: string })[]
  sort: Sort | undefined
  onSortChange: (sort: Sort) => void
}) {
  const activeColumn = columns.find((column) => column.sortKey === sort?.key) ?? columns[0]
  const activeKey = activeColumn.sortKey
  const descending = sort?.key === activeKey ? sort.descending : activeColumn.initialDirection !== "asc"
  const directionLabel = descending ? t("steward.table.sort-ascending") : t("steward.table.sort-descending")
  const DirectionIcon = descending ? ArrowDownIcon : ArrowUpIcon

  return (
    <div data-slot="table-card-sort" className="flex items-center gap-2 @rows:hidden">
      <Select
        value={activeKey}
        onValueChange={(nextKey) => {
          const picked = columns.find((column) => column.sortKey === nextKey)
          onSortChange({
            key: nextKey,
            descending:
              sort !== undefined && sort.key === nextKey ? sort.descending : picked?.initialDirection !== "asc",
          })
        }}
      >
        <SelectTrigger aria-label={t("steward.table.sort-by")} className="w-40">
          <SelectValue />
        </SelectTrigger>
        <SelectContent>
          {columns.map((column) => (
            <SelectItem key={column.sortKey} value={column.sortKey}>
              {column.head}
            </SelectItem>
          ))}
        </SelectContent>
      </Select>
      <Hint tip={directionLabel}>
        <Button
          type="button"
          variant="outline"
          size="icon"
          aria-label={directionLabel}
          onClick={() => onSortChange({ key: activeKey, descending: !descending })}
        >
          <DirectionIcon aria-hidden />
        </Button>
      </Hint>
    </div>
  )
}

/** What a click opens on its own, so the row leaves the click to it. */
const OWN_CLICK = "a, button, input, select, textarea, label, [role=menuitem], [role=option], [role=checkbox]"

/** A tooltip's trigger, which a tap opens on a touch screen. */
const TIP = "[data-state][tabindex]"

/**
 * Whether a click belongs to the row itself. A click inside a dialog or a menu the row opened reaches the row through
 * React's tree although the dialog is elsewhere in the page, so it does not count, nor a click on a control in the row,
 * a tap that opens a tooltip, or the end of a text selection.
 */
function rowClicked(event: MouseEvent<HTMLTableRowElement>, touch: boolean): boolean {
  const target = event.target
  const row = event.currentTarget
  if (!(target instanceof Element) || !row.contains(target)) return false
  if (window.getSelection()?.isCollapsed === false) return false
  const own = target.closest(OWN_CLICK)
  if (own !== null && row.contains(own)) return false
  const tip = target.closest(TIP)
  return !(touch && tip !== null && row.contains(tip))
}

/** A heading that sorts. Its arrow shows while the order is its own, or on hover. The first press sorts from the top. */
export function SortButton({
  head,
  end,
  descending,
  initialDirection = "desc",
  onClick,
}: {
  head: string
  end?: boolean
  descending: boolean | undefined
  initialDirection?: "asc" | "desc"
  onClick: () => void
}) {
  const showUp = descending === false || (descending === undefined && initialDirection === "asc")
  const icons = { Arrow: showUp ? ArrowUpIcon : ArrowDownIcon }
  const arrow = (
    <icons.Arrow
      aria-hidden
      className={cn(
        "size-3 shrink-0",
        descending === undefined && "opacity-0 group-hover/sort:opacity-60 group-focus-visible/sort:opacity-60",
      )}
    />
  )
  return (
    <button
      type="button"
      onClick={onClick}
      className="group/sort -mx-1.5 inline-flex h-6 items-center gap-1 rounded-md px-1.5 outline-none transition-colors pointer-coarse:min-h-control hover:text-foreground active:bg-control-hover focus-visible:ring-2 focus-visible:ring-ring pointer-coarse:focus-visible:ring-inset"
    >
      {end ? arrow : null}
      {head}
      {end ? null : arrow}
    </button>
  )
}
