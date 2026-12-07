import { useCallback, useEffect, useState, type RefObject } from "react"

export type HorizontalFade = { left: boolean; right: boolean }
export type VerticalFade = { top: boolean; bottom: boolean }

/** Tracks horizontal overflow fade edges for a scrolling strip (`PageHead` tabs, milestone cards). */
export function useHorizontalScrollFade(
  ref: RefObject<HTMLElement | null>,
  enabled = true,
): {
  fade: HorizontalFade
  onScroll: () => void
} {
  const [fade, setFade] = useState<HorizontalFade>({ left: false, right: false })

  const onScroll = useCallback(() => {
    const node = ref.current
    if (!node) return
    const left = node.scrollLeft > 1
    const right = node.scrollLeft + node.clientWidth < node.scrollWidth - 1
    setFade((previous) => (previous.left === left && previous.right === right ? previous : { left, right }))
  }, [ref])

  useEffect(() => {
    const node = ref.current
    if (!enabled || !node) return undefined
    onScroll()
    const resize = typeof ResizeObserver === "undefined" ? null : new ResizeObserver(onScroll)
    resize?.observe(node)
    const mutation = typeof MutationObserver === "undefined" ? null : new MutationObserver(onScroll)
    mutation?.observe(node, { childList: true, subtree: true })
    return () => {
      resize?.disconnect()
      mutation?.disconnect()
    }
  }, [enabled, onScroll, ref])

  return { fade, onScroll }
}

/** Tracks vertical overflow fade edges for scrollable overlays (command palette, filter popovers). */
export function useVerticalScrollFade(
  ref: RefObject<HTMLElement | null>,
  enabled = true,
): {
  fade: VerticalFade
  onScroll: () => void
} {
  const [fade, setFade] = useState<VerticalFade>({ top: false, bottom: false })

  const onScroll = useCallback(() => {
    const node = ref.current
    if (!node) return
    const top = node.scrollTop > 1
    const bottom = node.scrollTop + node.clientHeight < node.scrollHeight - 1
    setFade((previous) => (previous.top === top && previous.bottom === bottom ? previous : { top, bottom }))
  }, [ref])

  useEffect(() => {
    const node = ref.current
    if (!enabled || !node) return undefined
    onScroll()
    const resize = typeof ResizeObserver === "undefined" ? null : new ResizeObserver(onScroll)
    resize?.observe(node)
    const mutation = typeof MutationObserver === "undefined" ? null : new MutationObserver(onScroll)
    mutation?.observe(node, { childList: true, subtree: true })
    return () => {
      resize?.disconnect()
      mutation?.disconnect()
    }
  }, [enabled, onScroll, ref])

  return { fade, onScroll }
}
