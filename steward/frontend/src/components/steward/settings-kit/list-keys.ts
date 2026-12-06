import { useRef, useState } from "react"

import { sameJson } from "@/lib/setting-groups"
import type { Json } from "@/lib/setting-rules"

function savedKey(index: number): string {
  return `saved:${index}`
}

function savedIndexOf(key: string | undefined): number | null {
  if (key === undefined || !key.startsWith("saved:")) return null
  const index = Number(key.slice("saved:".length))
  return Number.isInteger(index) && index >= 0 ? index : null
}

function sameRows<T extends Json>(left: readonly T[], right: readonly T[]): boolean {
  return left.length === right.length && left.every((row, index) => sameJson(row, right[index]))
}

function initialKeys<T extends Json>(rows: readonly T[], saved: readonly T[]): string[] {
  if (sameRows(rows, saved)) return rows.map((_, index) => savedKey(index))
  const used = new Set<number>()
  let fresh = 0
  return rows.map((row, index) => {
    const atSame = saved[index]
    if (atSame !== undefined && !used.has(index) && sameJson(row, atSame)) {
      used.add(index)
      return savedKey(index)
    }
    const found = saved.findIndex((candidate, candidateIndex) => !used.has(candidateIndex) && sameJson(row, candidate))
    if (found >= 0) {
      used.add(found)
      return savedKey(found)
    }
    return `init:${fresh++}`
  })
}

/**
 * Tracks a stable client key for each entry of a list setting so React identity and saved-value comparison follow a row
 * across insertions and removals instead of shifting by array index.
 */
export function useListKeys<T extends Json>(
  rows: readonly T[],
  saved: readonly T[],
  revision: string | undefined,
  dirty: boolean,
) {
  const nextId = useRef(0)
  const [state, setState] = useState<{ keys: string[]; revision: string | undefined }>(() => ({
    keys: initialKeys(rows, saved),
    revision,
  }))
  let keys = state.keys
  if (state.revision !== revision || (!dirty && sameRows(rows, saved) && !keys.every((k, i) => k === savedKey(i)))) {
    keys = initialKeys(rows, saved)
    setState({ keys, revision })
  } else if (keys.length !== rows.length) {
    keys = initialKeys(rows, saved)
    setState({ keys, revision })
  }

  return {
    keyAt: (index: number) => keys[index] ?? `row:${index}`,
    savedAt: (index: number): T | undefined => {
      const savedIndex = savedIndexOf(keys[index])
      return savedIndex === null ? undefined : saved[savedIndex]
    },
    onAppend: () => {
      const created = `new:${++nextId.current}`
      setState({ keys: [...keys, created], revision })
    },
    onRemove: (index: number) => {
      setState({ keys: keys.filter((_, at) => at !== index), revision })
    },
    onMove: (from: number, to: number) => {
      if (from === to || from < 0 || to < 0 || from >= keys.length || to >= keys.length) return
      const next = [...keys]
      const [moved] = next.splice(from, 1)
      if (moved === undefined) return
      next.splice(to, 0, moved)
      setState({ keys: next, revision })
    },
  }
}
