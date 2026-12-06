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
