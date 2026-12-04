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

/** Whether the focus is where navigation left it: nowhere, on the content or on the page title the shell focuses. */
function navigationFocus(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement) || target === document.body) return true
  const main = document.querySelector("main")
  return target === main || (target.tagName === "H1" && main?.contains(target) === true)
}

/** Remembers the activating link on its list history entry and restores its focus on return. */
export function useListReturn(ready: boolean) {
  const router = useRouter()
  const row = useLocation({ select: (location) => location.state.listRow })
  const href = useLocation({ select: (location) => location.href })
  const root = useRef<HTMLDivElement>(null)
  const moved = useRef(false)
  // The row this list marked itself, which belongs to the return and not to this visit.
  const marked = useRef<string>(undefined)

  useEffect(() => {
    if (!row) return undefined
    moved.current = false
    const release = (event: Event) => {
      if (event.type !== "focusin" || !navigationFocus(event.target)) moved.current = true
    }
    const signals = ["focusin", "pointerdown", "keydown"] as const
    for (const signal of signals) document.addEventListener(signal, release, true)
    return () => {
      for (const signal of signals) document.removeEventListener(signal, release, true)
    }
  }, [row])

  useEffect(() => {
    const location = router.history.location
    if (!row || row === marked.current || !ready || !root.current) return
    if (location.href !== href || location.state.listRow !== row) return
    const { listRow: _row, ...state } = location.state
    router.history.replace(location.href, state)
    if (moved.current || !navigationFocus(document.activeElement)) return
    const target = Array.from(root.current.querySelectorAll<HTMLAnchorElement>("a[data-list-row]")).find(
      (link) => link.dataset.listRow === row,
    )
    const fallback = root.current.querySelector<HTMLInputElement>('input[type="search"]')
    ;(target ?? fallback ?? root.current).focus({ preventScroll: true })
  }, [href, ready, router, row])

  const mark = (id: string) => {
    const location = router.history.location
    marked.current = id
    router.history.replace(location.href, { ...location.state, listRow: id })
    // The browser history batches writes, so the link's push would otherwise swallow this replace.
    router.history.flush()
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
