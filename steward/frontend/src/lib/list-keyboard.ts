import { useEffect, useRef, useState, type RefObject } from "react"

import { useShortcut } from "@/lib/shortcuts"
import { t } from "@/lib/texts"

/** Whether a menu, a list box or a popover is open, whose own keys a list's shortcuts must leave alone. */
export function hasOpenMenuOrListbox(eventTarget: EventTarget | null): boolean {
  if (
    typeof document !== "undefined" &&
    document.querySelector(
      '[role="listbox"], [role="menu"], [data-slot="select-content"], [data-slot="dropdown-menu-content"], [data-slot="popover-content"]',
    ) !== null
  ) {
    return true
  }
  return (
    eventTarget instanceof HTMLElement &&
    Boolean(
      eventTarget.closest(
        '[role="listbox"], [role="menu"], [role="combobox"][aria-expanded="true"], [aria-haspopup][aria-expanded="true"]',
      ),
    )
  )
}

function free(event: KeyboardEvent): boolean {
  return !hasOpenMenuOrListbox(event.target)
}

const OWN_ENTER =
  'button, a, input, select, textarea, [role="button"], [role="menuitem"], [role="option"], [role="tab"]'

/** Whether `Enter` belongs to the list: pressed on the page or a row, never on a control that answers it itself. */
function listEnter(target: EventTarget | null): boolean {
  if (hasOpenMenuOrListbox(target)) return false
  if (target === null || target === document.body || target === document.documentElement) return true
  return target instanceof HTMLElement && target.closest(OWN_ENTER) === null
}

/**
 * The page's one list that `J` and `K` (or the arrows) walk, `Enter` opens and `/` searches. Returns the key of the
 * row the keys selected, which the list marks, and a setter for a row that a click selects.
 */
export function useListKeyboard<T>({
  rows,
  rowKey,
  onOpen,
  searchRef,
  onSelect,
  onClamp,
  enabled = true,
}: {
  rows: readonly T[] | undefined
  rowKey: (row: T) => string | number
  onOpen: (row: T) => void
  searchRef?: RefObject<HTMLInputElement | null>
  /** Runs once a key moved the selection, so the list can focus the row. */
  onSelect?: (key: string | number) => void
  /** Runs when the chosen row disappeared from the list and selection clamped to another row. */
  onClamp?: (key: string | number) => void
  enabled?: boolean
}): [string | number | null, (key: string | number | null) => void] {
  const [chosen, setChosen] = useState<{ key: string | number; index: number; clamped: number } | null>(null)
  const onClampRef = useRef(onClamp)
  useEffect(() => {
    onClampRef.current = onClamp
  })
  const listed = rows ?? []
  const foundIndex = chosen === null ? -1 : listed.findIndex((row) => rowKey(row) === chosen.key)
  const clampedIndex =
    chosen === null || listed.length === 0
      ? -1
      : foundIndex >= 0
        ? foundIndex
        : Math.max(0, Math.min(chosen.index, listed.length - 1))
  const selected = clampedIndex >= 0 ? rowKey(listed[clampedIndex]) : null

  if (chosen !== null && rows !== undefined && rows.length === 0) {
    setChosen(null)
  } else if (chosen !== null && selected !== null && (chosen.key !== selected || chosen.index !== clampedIndex)) {
    const vanished = chosen.key !== selected
    setChosen({ key: selected, index: clampedIndex, clamped: vanished ? chosen.clamped + 1 : chosen.clamped })
  }

  const clampedCount = chosen?.clamped ?? 0
  useEffect(() => {
    if (clampedCount > 0 && selected !== null) {
      onClampRef.current?.(selected)
    }
  }, [clampedCount, selected])

  const select = (key: string | number | null) => {
    if (key === null) {
      setChosen(null)
      return
    }
    const index = listed.findIndex((row) => rowKey(row) === key)
    const nextIndex = index >= 0 ? index : 0
    setChosen((previous) =>
      previous !== null && previous.key === key && previous.index === nextIndex
        ? previous
        : { key, index: nextIndex, clamped: 0 },
    )
  }

  const move = (delta: 1 | -1) => {
    if (listed.length === 0) return
    const current = clampedIndex
    const index =
      current < 0 ? (delta > 0 ? 0 : listed.length - 1) : Math.max(0, Math.min(listed.length - 1, current + delta))
    const key = rowKey(listed[index])
    setChosen({ key, index, clamped: 0 })
    onSelect?.(key)
  }

  useShortcut(
    {
      id: "list.search",
      keys: "/",
      label: t("steward.shell.list-search"),
      scope: "List",
      when: free,
      run: () => searchRef?.current?.focus(),
    },
    enabled && searchRef !== undefined,
  )
  useShortcut(
    {
      id: "list.next",
      keys: "j",
      label: t("steward.shell.list-move"),
      scope: "List",
      when: free,
      run: () => move(1),
    },
    enabled,
  )
  useShortcut(
    {
      id: "list.next-arrow",
      keys: "ArrowDown",
      label: t("steward.shell.list-move"),
      scope: "List",
      when: free,
      run: () => move(1),
    },
    enabled,
  )
  useShortcut(
    {
      id: "list.previous",
      keys: "k",
      label: t("steward.shell.list-move"),
      scope: "List",
      when: free,
      run: () => move(-1),
    },
    enabled,
  )
  useShortcut(
    {
      id: "list.previous-arrow",
      keys: "ArrowUp",
      label: t("steward.shell.list-move"),
      scope: "List",
      when: free,
      run: () => move(-1),
    },
    enabled,
  )
  useShortcut(
    {
      id: "list.open",
      keys: "Enter",
      label: t("steward.shell.list-open"),
      scope: "List",
      when: (event) => selected !== null && listEnter(event.target),
      run: () => {
        const row = listed.find((each) => rowKey(each) === selected)
        if (row !== undefined) onOpen(row)
      },
    },
    enabled,
  )
  return [selected, select]
}
