/**
 * The links that ask to jump to a settings control, so a second jump to the control the URL already names scrolls and
 * highlights it again although the URL stays the same.
 */
const listeners = new Set<() => void>()

/** Tells every open settings view that a link asked to jump to a control. */
export function requestFieldJump() {
  for (const listener of listeners) listener()
}

/** Calls `listener` on each jump a link asks for, until the returned function stops it. */
export function onFieldJump(listener: () => void): () => void {
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
}
