"use client"

import * as React from "react"
import { cn } from "@/lib/utils"

import { atMost, useTier, type Tier } from "@/lib/viewport"
import { TooltipProvider } from "@/components/ui/tooltip"
import { useShortcut } from "@/lib/shortcuts"
import { t } from "@/lib/texts"

const SIDEBAR_COOKIE_NAME = "sidebar_state"
const SIDEBAR_COOKIE_MAX_AGE = 60 * 60 * 24 * 7

type SidebarContextProps = {
  open: boolean
  setOpen: (open: boolean) => void
  openMobile: boolean
  setOpenMobile: (open: boolean) => void
  isMobile: boolean
  compact: boolean
  compactExpanded: boolean
  setCompactExpanded: (open: boolean) => void
  /** The widest tier at which the sidebar collapses to its icon rail. */
  setCompactThrough: (tier: Tier) => void
  shown: boolean
  toggleSidebar: () => void
}

const SidebarContext = React.createContext<SidebarContextProps | null>(null)

function useSidebar() {
  const context = React.useContext(SidebarContext)
  if (!context) {
    throw new Error("useSidebar must be used within a SidebarProvider.")
  }

  return context
}

function SidebarProvider({
  defaultOpen = true,
  open: openProp,
  onOpenChange: setOpenProp,
  className,
  children,
  ...props
}: React.ComponentProps<"div"> & {
  defaultOpen?: boolean
  open?: boolean
  onOpenChange?: (open: boolean) => void
}) {
  const tier = useTier()
  const isMobile = tier === "phone"
  const [compactThrough, setCompactThrough] = React.useState<Tier>("tablet")
  const compact = atMost(tier, compactThrough)
  const [openMobile, setOpenMobile] = React.useState(false)
  const [compactExpanded, setCompactExpanded] = React.useState(false)

  const [_open, _setOpen] = React.useState(defaultOpen)
  const open = openProp ?? _open
  const setOpen = React.useCallback(
    (value: boolean | ((value: boolean) => boolean)) => {
      const openState = typeof value === "function" ? value(open) : value
      if (setOpenProp) {
        setOpenProp(openState)
      } else {
        _setOpen(openState)
      }

      document.cookie = `${SIDEBAR_COOKIE_NAME}=${openState}; path=/; max-age=${SIDEBAR_COOKIE_MAX_AGE}`
    },
    [setOpenProp, open],
  )

  const shown = isMobile ? openMobile : compact ? compactExpanded : open

  const toggleSidebar = React.useCallback(() => {
    if (isMobile) setOpenMobile((wasOpen) => !wasOpen)
    else if (compact) setCompactExpanded((wasOpen) => !wasOpen)
    else setOpen((wasOpen) => !wasOpen)
  }, [isMobile, compact, setOpen])

  useShortcut({
    id: "global.toggle-sidebar",
    keys: "Mod+B",
    label: t("steward.shell.navigation"),
    scope: "Global",
    allowInInput: true,
    run: () => toggleSidebar(),
  })

  const contextValue = React.useMemo<SidebarContextProps>(
    () => ({
      open,
      setOpen,
      isMobile,
      openMobile,
      setOpenMobile,
      compact,
      compactExpanded,
      setCompactExpanded,
      setCompactThrough,
      shown,
      toggleSidebar,
    }),
    [open, setOpen, isMobile, openMobile, compact, compactExpanded, setCompactThrough, shown, toggleSidebar],
  )

  return (
    <SidebarContext.Provider value={contextValue}>
      <TooltipProvider delayDuration={0}>
        <div data-slot="sidebar-wrapper" className={cn("flex min-h-(--app-height) w-full", className)} {...props}>
          {children}
        </div>
      </TooltipProvider>
    </SidebarContext.Provider>
  )
}

export { SidebarProvider, useSidebar }
