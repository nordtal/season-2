import { useEffect, useRef, type ReactNode, type Ref } from "react"
import { cn } from "@/lib/utils"

/**
 * Standard 48 px page head: title, optional state badge, optional back control, actions (at most one primary),
 * and an optional underlined tab strip row.
 */
export function PageHead({
  title,
  state,
  back,
  actions,
  tabs,
  className,
  ref,
}: {
  title: ReactNode
  state?: ReactNode
  back?: ReactNode
  actions?: ReactNode
  tabs?: ReactNode
  className?: string
  ref?: Ref<HTMLElement>
}) {
  const tabsRef = useRef<HTMLDivElement>(null)
  const hasTabs = Boolean(tabs)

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
    }
    revealActive()
    const observer = new MutationObserver(revealActive)
    observer.observe(strip, {
      childList: true,
      subtree: true,
      attributes: true,
      attributeFilter: ["aria-selected", "data-state"],
    })
    return () => observer.disconnect()
  }, [hasTabs])

  return (
    <header ref={ref} data-slot="page-head" className={cn("flex flex-col border-b border-border", className)}>
      <div className="flex min-h-page-head flex-wrap items-center justify-between gap-x-4 gap-y-1.5 py-1.5">
        <div className="flex min-w-0 flex-wrap items-center gap-x-2.5 gap-y-1">
          {back ? <div className="-ml-1.5 shrink-0">{back}</div> : null}
          <h1 className="truncate font-heading text-title font-semibold tracking-tight text-foreground">{title}</h1>
          {state ? <div className="flex shrink-0 flex-wrap items-center gap-2">{state}</div> : null}
        </div>
        {actions ? <div className="flex max-w-full shrink-0 flex-wrap items-center gap-2">{actions}</div> : null}
      </div>
      {tabs ? (
        <div ref={tabsRef} className="-mb-px flex min-w-0 items-center overflow-x-auto">
          {tabs}
        </div>
      ) : null}
    </header>
  )
}
