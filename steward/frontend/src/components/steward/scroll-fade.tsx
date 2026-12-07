import { useCallback, useEffect, useRef, useState, type RefObject } from "react"

export type ScrollAxis = "horizontal" | "vertical"
export type ScrollFade = { start: boolean; end: boolean }

type ScrollFadeOptions = {
  /** Extra attribute names whose mutations should also re-check overflow and invoke `onChange`. */
  attributeFilter?: string[]
  /** Callback invoked on mount and on every observed DOM mutation batch, before recalculating fade edges. */
  onChange?: () => void
}

/** Tracks start and end overflow fade edges along `axis` for a scrolling container ref or mounted element. */
export function useScrollFade(
  target: RefObject<HTMLElement | null> | HTMLElement | null,
  axis: ScrollAxis,
  enabled = true,
  options?: ScrollFadeOptions,
): {
  fade: ScrollFade
  onScroll: () => void
} {
  const [fade, setFade] = useState<ScrollFade>({ start: false, end: false })
  const onChangeRef = useRef(options?.onChange)
  useEffect(() => {
    onChangeRef.current = options?.onChange
  })
  const attributeFilter = options?.attributeFilter

  const resolveNode = useCallback(() => (target && "current" in target ? target.current : target), [target])

  const onScroll = useCallback(() => {
    const node = resolveNode()
    if (!node) return
    const start = axis === "horizontal" ? node.scrollLeft > 1 : node.scrollTop > 1
    const end =
      axis === "horizontal"
        ? node.scrollLeft + node.clientWidth < node.scrollWidth - 1
        : node.scrollTop + node.clientHeight < node.scrollHeight - 1
    setFade((previous) => (previous.start === start && previous.end === end ? previous : { start, end }))
  }, [axis, resolveNode])

  useEffect(() => {
    const node = resolveNode()
    if (!enabled || !node) return undefined
    const sync = () => {
      onChangeRef.current?.()
      onScroll()
    }
    sync()
    const resize = typeof ResizeObserver === "undefined" ? null : new ResizeObserver(onScroll)
    resize?.observe(node)
    const mutation = typeof MutationObserver === "undefined" ? null : new MutationObserver(sync)
    if (mutation) {
      mutation.observe(
        node,
        attributeFilter
          ? { childList: true, subtree: true, attributes: true, attributeFilter }
          : { childList: true, subtree: true },
      )
    }
    return () => {
      resize?.disconnect()
      mutation?.disconnect()
    }
  }, [attributeFilter, enabled, onScroll, resolveNode])

  return { fade, onScroll }
}
