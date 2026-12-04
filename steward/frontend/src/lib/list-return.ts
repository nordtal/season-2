import { useEffect, useRef, type MouseEvent } from "react"
import { useLocation, useRouter } from "@tanstack/react-router"

declare module "@tanstack/react-router" {
  interface HistoryState {
    listRow?: string
    listOrigin?: string
  }
}

/** A primary activation that follows the link in this tab. */
function followsHere(event: MouseEvent<HTMLAnchorElement>): boolean {
  return (
    !event.defaultPrevented &&
    event.button === 0 &&
    !event.altKey &&
    !event.metaKey &&
    !event.ctrlKey &&
    !event.shiftKey
  )
}

/** Remembers the activating link on its list history entry and restores its focus on return. */
export function useListReturn(ready: boolean) {
  const router = useRouter()
  const row = useLocation({ select: (location) => location.state.listRow })
  const href = useLocation({ select: (location) => location.href })
  const root = useRef<HTMLDivElement>(null)
  const moved = useRef(false)

  useEffect(() => {
    if (!row) return undefined
    moved.current = false
    const release = () => {
      moved.current = true
    }
    const signals = ["focusin", "pointerdown", "keydown"] as const
    for (const signal of signals) document.addEventListener(signal, release, true)
    return () => {
      for (const signal of signals) document.removeEventListener(signal, release, true)
    }
  }, [row])

  useEffect(() => {
    const location = router.history.location
    if (!row || !ready || !root.current || location.href !== href || location.state.listRow !== row) return
    const { listRow: _row, ...state } = location.state
    router.history.replace(location.href, state)
    if (moved.current || (document.activeElement && document.activeElement !== document.body)) return
    const target = Array.from(root.current.querySelectorAll<HTMLAnchorElement>("a[data-list-row]")).find(
      (link) => link.dataset.listRow === row,
    )
    const fallback = root.current.querySelector<HTMLInputElement>('input[type="search"]')
    ;(target ?? fallback ?? root.current).focus({ preventScroll: true })
  }, [href, ready, router, row])

  const mark = (id: string) => {
    const location = router.history.location
    router.history.replace(location.href, { ...location.state, listRow: id })
  }

  return {
    root,
    state: { listOrigin: href },
    mark,
    onLink: (id: string, event: MouseEvent<HTMLAnchorElement>) => {
      if (followsHere(event)) mark(id)
    },
  }
}

/** Uses the originating list entry, including its cursor trail, when the detail was opened from that list. */
export function useListBack(pathname: string) {
  const location = useLocation()
  const router = useRouter()
  const origin = location.state.listOrigin
  const search =
    origin && origin.split(/[?#]/, 1)[0] === pathname
      ? router.options.parseSearch(origin.slice(pathname.length).split("#", 1)[0])
      : undefined

  return {
    search,
    onClick: (event: MouseEvent<HTMLAnchorElement>) => {
      if (!search || !router.history.canGoBack() || !followsHere(event)) return
      event.preventDefault()
      router.history.back()
    },
  }
}
