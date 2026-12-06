import { createContext, useContext, useEffect, useRef } from "react"

import { onFieldJump } from "@/lib/field-jump"

/** The id of the control a link, search hit or SaveBar error jump asked the workspace to focus, if any. */
export const FocusedFieldContext = createContext<string | undefined>(undefined)

/** Target object replaced on each in-workspace jump so repeating a jump to the same id still re-selects. */
export const FocusedFieldTargetContext = createContext<{ id: string | undefined; seq: number } | undefined>(undefined)

/** Returns the index of the record of `list` in `group` that the control `focus` belongs to, if it is one. */
export function recordIndexAt(focus: string | undefined, group: string, list: string): number | undefined {
  const prefix = `${group}:${list}.`
  if (focus === undefined || !focus.startsWith(prefix)) return undefined
  const index = /^(\d+)\./.exec(focus.slice(prefix.length))?.[1]
  return index === undefined ? undefined : Number(index)
}

/**
 * Returns the numeric indices of nested `lists` in `group` that `focus` traverses, stopping before the first list that
 * does not appear in `focus`. Returns `undefined` when `focus` does not enter `lists[0]`.
 */
export function recordIndicesAt(
  focus: string | undefined,
  group: string,
  lists: readonly string[],
): number[] | undefined {
  if (focus === undefined || lists.length === 0) return undefined
  const groupPrefix = `${group}:`
  if (!focus.startsWith(groupPrefix)) return undefined
  let rest = focus.slice(groupPrefix.length)
  const indices: number[] = []
  for (const list of lists) {
    const prefix = `${list}.`
    if (!rest.startsWith(prefix)) break
    const match = /^(\d+)(?:\.(.*))?$/.exec(rest.slice(prefix.length))
    if (!match) break
    indices.push(Number(match[1]))
    rest = match[2] ?? ""
  }
  return indices.length > 0 ? indices : undefined
}

/**
 * Selects the record of `list` that a jump to one of its fields names, so the field is on the page when the workspace
 * focuses it, once for each focus asked. A list whose records are all on the page needs no selection.
 */
export function useSelectedRecordAtFocus(group: string, list: string, select: (index: number) => void) {
  const focus = useContext(FocusedFieldContext)
  const target = useContext(FocusedFieldTargetContext)
  const latest = useRef(select)
  useEffect(() => {
    latest.current = select
  })
  // A link to the control the URL already names changes no focus, so each jump asks again.
  useEffect(() => {
    const apply = () => {
      const id = target ? target.id : focus
      const index = recordIndexAt(id, group, list)
      if (index !== undefined) latest.current(index)
    }
    apply()
    return onFieldJump(apply)
  }, [focus, target, group, list])
}

/**
 * Selects a nested record path (such as `worlds` -> `polygons` -> `corners`) when a search hit or error jump targets
 * a field inside it, so the plan editor opens the matching world, area, and corner before focus settles.
 */
export function useSelectedNestedRecordAtFocus(
  group: string,
  lists: readonly string[],
  select: (indices: number[]) => void,
) {
  const focus = useContext(FocusedFieldContext)
  const target = useContext(FocusedFieldTargetContext)
  const latest = useRef(select)
  useEffect(() => {
    latest.current = select
  })
  const key = lists.join(".")
  useEffect(() => {
    const parts = key.split(".")
    const apply = () => {
      const id = target ? target.id : focus
      const indices = recordIndicesAt(id, group, parts)
      if (indices !== undefined) latest.current(indices)
    }
    apply()
    return onFieldJump(apply)
  }, [focus, target, group, key])
}
