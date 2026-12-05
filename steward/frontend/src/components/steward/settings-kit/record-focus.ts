import { createContext, useContext, useEffect, useRef } from "react"

import { onFieldJump } from "@/lib/field-jump"

/** The id of the control a link or a search hit asked the workspace to focus, if any. */
export const FocusedFieldContext = createContext<string | undefined>(undefined)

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
  const latest = useRef(select)
  useEffect(() => {
    latest.current = select
  })
  // A link to the control the URL already names changes no focus, so each jump asks again.
  useEffect(() => {
    const apply = () => {
      const index = recordIndexAt(focus, group, list)
      if (index !== undefined) latest.current(index)
    }
    apply()
    return onFieldJump(apply)
  }, [focus, group, list])
}
