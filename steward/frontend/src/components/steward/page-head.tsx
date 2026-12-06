import { useCallback, useEffect, useRef, useState, type ReactNode, type Ref } from "react"
import { cn } from "@/lib/utils"

/**
 * Standard 48 px page head: title, optional state badge, optional back control, actions (at most one primary),
 * and an optional underlined tab strip row.
 */
export function PageHead({
  title,
  headingLevel = 1,
  state,
  back,
  actions,
  tabs,
  details,
  className,
  ref,
}: {
  title: ReactNode
  headingLevel?: 1 | 2
  state?: ReactNode
  back?: ReactNode
  actions?: ReactNode
  tabs?: ReactNode
  details?: ReactNode
  className?: string
  ref?: Ref<HTMLElement>
}) {
  const Heading = headingLevel === 1 ? "h1" : "h2"
  const tabsRef = useRef<HTMLDivElement>(null)
  const hasTabs = Boolean(tabs)
  const [fade, setFade] = useState({ left: false, right: false })

  const updateFade = useCallback(() => {
    const strip = tabsRef.current
    if (!strip) return
    const left = strip.scrollLeft > 1
    const right = strip.scrollLeft + strip.clientWidth < strip.scrollWidth - 1
    setFade((previous) => (previous.left === left && previous.right === right ? previous : { left, right }))
  }, [])

  useEffect(() => {
    const strip = tabsRef.current
    if (!hasTabs || !strip) return undefined
    const revealActive = () => {
      const active = strip.querySelector<HTMLElement>(
        '[role="tab"][aria-selected="true"], [role="tab"][data-state="active"]',
      )
      if (active && typeof active.scrollIntoView === "function") {
        active.scrollIntoView({ block: "nearest", inline: "nearest" })
      }
      updateFade()
    }
    revealActive()
    const observer = new MutationObserver(revealActive)
    observer.observe(strip, {
      childList: true,
      subtree: true,
      attributes: true,
      attributeFilter: ["aria-selected", "data-state"],
    })
    const resize = typeof ResizeObserver === "undefined" ? null : new ResizeObserver(updateFade)
    resize?.observe(strip)
    return () => {
      observer.disconnect()
      resize?.disconnect()
    }
  }, [hasTabs, updateFade])

  return (
    <header ref={ref} data-slot="page-head" className={cn("flex flex-col border-b border-border", className)}>
      <div className="flex min-h-page-head flex-wrap items-center justify-between gap-x-4 gap-y-1.5 py-1.5">
        <div className="flex min-w-0 max-w-full flex-wrap items-center gap-x-2.5 gap-y-1">
          {back ? <div className="-ml-1.5 shrink-0">{back}</div> : null}
          <Heading className="min-w-0 max-w-full font-heading text-title leading-tight font-semibold wrap-anywhere tracking-tight text-foreground">
            {title}
          </Heading>
          {state ? <div className="flex max-w-full min-w-0 flex-wrap items-center gap-2">{state}</div> : null}
        </div>
        {actions ? <div className="flex max-w-full shrink-0 flex-wrap items-center gap-2">{actions}</div> : null}
      </div>
      {details}
      {tabs ? (
        <div className="relative -mb-px min-w-0">
          <div ref={tabsRef} onScroll={updateFade} className="flex min-w-0 items-center overflow-x-auto max-sm:pb-1">
            {tabs}
          </div>
          {fade.left ? (
            <div
              aria-hidden
              data-slot="tabs-fade-left"
              className="pointer-events-none absolute inset-y-0 left-0 w-6 bg-gradient-to-r from-background to-transparent"
            />
          ) : null}
          {fade.right ? (
            <div
              aria-hidden
              data-slot="tabs-fade-right"
              className="pointer-events-none absolute inset-y-0 right-0 w-6 bg-gradient-to-l from-background to-transparent"
            />
          ) : null}
        </div>
      ) : null}
    </header>
  )
}
