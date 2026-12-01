import { Hint } from "@/components/steward/status"
import {
  createContext,
  useContext,
  useLayoutEffect,
  useRef,
  type FocusEvent,
  type KeyboardEvent,
  type ReactNode,
} from "react"
import { ArrowElbowDownLeftIcon, HashStraightIcon } from "@/components/ui/icons"
import { cn } from "@/lib/utils"

import { t } from "@/lib/texts"
import { Button } from "@/components/ui/button"

const InToolbar = createContext(false)

export function ToolButton({
  label,
  pressed,
  disabled,
  onPress,
  children,
}: {
  label: string
  pressed?: boolean
  disabled?: boolean
  onPress?: () => void
  children: ReactNode
}) {
  const inToolbar = useContext(InToolbar)
  return (
    <Hint tip={label}>
      <Button
        type="button"
        tabIndex={inToolbar ? -1 : undefined}
        data-toolbar-item={inToolbar ? "" : undefined}
        size={inToolbar ? "icon-xs" : "icon-sm"}
        variant={pressed ? "secondary" : "ghost"}
        aria-label={label}
        aria-pressed={pressed}
        disabled={disabled}
        className="shrink-0"
        // The selection stays where it is, because a button that took the focus would drop it.
        onMouseDown={(event) => event.preventDefault()}
        onClick={onPress}
      >
        {children}
      </Button>
    </Hint>
  )
}

export function MenuTrigger({
  label,
  pressed,
  disabled,
  children,
  ...props
}: {
  label: string
  pressed?: boolean
  disabled?: boolean
  children: ReactNode
}) {
  const inToolbar = useContext(InToolbar)
  return (
    <Hint tip={label}>
      <Button
        type="button"
        tabIndex={inToolbar ? -1 : undefined}
        data-toolbar-item={inToolbar ? "" : undefined}
        size={inToolbar ? "icon-xs" : "icon-sm"}
        variant={pressed ? "secondary" : "ghost"}
        aria-label={label}
        disabled={disabled}
        className="shrink-0"
        onMouseDown={(event) => event.preventDefault()}
        {...props}
      >
        {children}
      </Button>
    </Hint>
  )
}

export function BreakButton({ onPress, disabled }: { onPress: () => void; disabled?: boolean }) {
  return (
    <ToolButton label={t("steward.message-editor.line-break")} onPress={onPress} disabled={disabled}>
      <ArrowElbowDownLeftIcon aria-hidden />
    </ToolButton>
  )
}

export function NumberButton({ onPress, disabled }: { onPress: () => void; disabled?: boolean }) {
  return (
    <ToolButton label={t("steward.message-editor.the-number")} onPress={onPress} disabled={disabled}>
      <HashStraightIcon aria-hidden />
    </ToolButton>
  )
}

/**
 * Its tools wrap into rows of equal columns, so each one stays in reach at every width. It stays in view while the field
 * scrolls under it, so a phone's keyboard never pushes it out of reach. Inside a hover it has no frame.
 */
export function Toolbar({
  label,
  nested,
  end,
  children,
}: {
  label: string
  nested?: boolean
  /** Drawn after the tools, at the row's end. */
  end?: ReactNode
  children: ReactNode
}) {
  const ref = useRef<HTMLDivElement>(null)

  useLayoutEffect(() => {
    const syncRovingTabStop = () => {
      const root = ref.current
      if (!root) return
      const items = [...root.querySelectorAll<HTMLButtonElement>("button[data-toolbar-item]")]
      const enabled = items.filter((item) => !item.disabled)
      if (enabled.length === 0) return
      const current = enabled.find((item) => item.tabIndex === 0)
      const active = current ?? enabled[0]
      for (const item of items) {
        item.tabIndex = item === active ? 0 : -1
      }
    }
    syncRovingTabStop()
    const root = ref.current
    if (!root || typeof MutationObserver === "undefined") return undefined
    const observer = new MutationObserver(syncRovingTabStop)
    observer.observe(root, { childList: true, subtree: true, attributes: true, attributeFilter: ["disabled"] })
    return () => observer.disconnect()
  }, [])

  const handleFocusCapture = (event: FocusEvent<HTMLDivElement>) => {
    const target = event.target
    if (!(target instanceof HTMLButtonElement) || !target.hasAttribute("data-toolbar-item")) return
    const root = ref.current
    if (!root) return
    for (const item of root.querySelectorAll<HTMLButtonElement>("button[data-toolbar-item]")) {
      item.tabIndex = item === target ? 0 : -1
    }
  }

  const handleKeyDown = (event: KeyboardEvent<HTMLDivElement>) => {
    if (event.key !== "ArrowRight" && event.key !== "ArrowLeft" && event.key !== "Home" && event.key !== "End") return
    const root = ref.current
    if (!root) return
    if (!(event.target instanceof HTMLButtonElement)) return
    const buttons = [...root.querySelectorAll<HTMLButtonElement>("button:not(:disabled)")]
    const currentIndex = buttons.indexOf(event.target)
    if (currentIndex < 0 || buttons.length === 0) return
    event.preventDefault()
    let nextIndex = currentIndex
    if (event.key === "ArrowRight") nextIndex = (currentIndex + 1) % buttons.length
    else if (event.key === "ArrowLeft") nextIndex = (currentIndex - 1 + buttons.length) % buttons.length
    else if (event.key === "Home") nextIndex = 0
    else if (event.key === "End") nextIndex = buttons.length - 1
    buttons[nextIndex]?.focus()
  }

  return (
    <InToolbar value>
      <div
        ref={ref}
        role="toolbar"
        aria-label={label}
        onFocusCapture={handleFocusCapture}
        onKeyDown={handleKeyDown}
        className={cn(
          "flex min-w-0 flex-nowrap items-center gap-0.5 overflow-x-auto",
          !nested && "sticky top-(--content-top,0px) z-10 rounded-t-lg border-b border-input bg-background px-1 py-1",
        )}
      >
        {children}
        {end ? <span className="ml-auto flex shrink-0 pl-1">{end}</span> : null}
      </div>
    </InToolbar>
  )
}
