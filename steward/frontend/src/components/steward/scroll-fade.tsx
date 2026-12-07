import { useCallback, useEffect, useRef, useState, type RefObject } from "react"

export type ScrollAxis = "horizontal" | "vertical"
export type ScrollFade = { start: boolean; end: boolean }

type ScrollFadeOptions = {
  /** Extra attribute names whose mutations should also re-check overflow and invoke `onChange`. */
  attributeFilter?: string[]
  /** Callback invoked on mount and whenever observed DOM mutations settle, before recalculating fade edges. */
  onChange?: () => void
}

/** Tracks start and end overflow fade edges along `axis` for a scrolling container. */
export function useScrollFade(
  ref: RefObject<HTMLElement | null>,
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
  const attrKey = options?.attributeFilter?.join(",") ?? ""

  const onScroll = useCallback(() => {
    const node = ref.current
    if (!node) return
    const start = axis === "horizontal" ? node.scrollLeft > 1 : node.scrollTop > 1
    const end =
      axis === "horizontal"
        ? node.scrollLeft + node.clientWidth < node.scrollWidth - 1
        : node.scrollTop + node.clientHeight < node.scrollHeight - 1
    setFade((previous) => (previous.start === start && previous.end === end ? previous : { start, end }))
  }, [axis, ref])

  useEffect(() => {
    const node = ref.current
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
      const attributeFilter = attrKey ? attrKey.split(",") : undefined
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
  }, [attrKey, enabled, onScroll, ref])

  return { fade, onScroll }
}
