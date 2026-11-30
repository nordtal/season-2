import { Link, Outlet, useNavigate } from "@tanstack/react-router"
import { ListIcon, MagnifyingGlassIcon, SidebarIcon, XIcon } from "@/components/ui/icons"
import { createContext, useState } from "react"

import { NavList } from "@/app/app-sidebar"
import { useCrumbs, useDocumentTitle } from "@/app/breadcrumbs"
import { StewardMark } from "@/app/steward-mark"
import { UserMenu } from "@/app/user-menu"
import { ShortcutKeys } from "@/components/steward/kbd"
import { Hint } from "@/components/steward/status"
import { ScrollArea } from "@/components/ui/scroll-area"
import { useSidebar } from "@/components/ui/sidebar"
import { useIsCompactDesktop } from "@/hooks/use-mobile"
import type { Me } from "@/lib/api"
import { useShortcut } from "@/lib/shortcuts"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

/** The phone's navigation bar slot, where a page puts a control that would otherwise float over its content. Empty off a phone. */
export const PhoneBarSlot = createContext<HTMLElement | null>(null)

export const CONTROL =
  "flex size-control shrink-0 items-center justify-center rounded-md text-muted-foreground transition-colors duration-150 ease-out hover:bg-card hover:text-foreground focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"

const MOTION = "duration-200 ease-out motion-reduce:duration-0"

/**
 * The outer shell frame. On desktop it renders the darkest frame with a 15 rem sidebar (collapsing to a 3.5 rem
 * icon rail below 1024 px or on Ctrl+B) beside a rounded workspace sheet inset by 8 px. On a phone it renders a
 * flush workspace above a docked bottom bar that reserves its own height.
 */
export function AppFrame({ me }: { me: Me }) {
  const nav = useNav()
  useDocumentTitle(useCrumbs())
  useNavigationShortcuts()

  return (
    <div className="relative flex h-(--app-height) w-full bg-frame">
      {nav.isMobile ? <PhoneFrame me={me} nav={nav} /> : <DesktopFrame me={me} nav={nav} />}
    </div>
  )
}

function useNavigationShortcuts() {
  const navigate = useNavigate()
  useShortcut({
    id: "nav.overview",
    keys: "g o",
    label: "Go to Overview",
    scope: "Navigation",
    run: () => void navigate({ to: "/" }),
  })
  useShortcut({
    id: "nav.journal",
    keys: "g j",
    label: "Go to Journal",
    scope: "Navigation",
    run: () => void navigate({ to: "/journal" }),
  })
  useShortcut({
    id: "nav.updates",
    keys: "g u",
    label: "Go to Updates",
    scope: "Navigation",
    run: () => void navigate({ to: "/operations/updates" }),
  })
  useShortcut({
    id: "nav.backups",
    keys: "g b",
    label: "Go to Backups",
    scope: "Navigation",
    run: () => void navigate({ to: "/operations/backups" }),
  })
  useShortcut({
    id: "nav.translations",
    keys: "g t",
    label: "Go to Translations",
    scope: "Navigation",
    run: () => void navigate({ to: "/translations" }),
  })
  useShortcut({
    id: "nav.access",
    keys: "g a",
    label: "Go to Access",
    scope: "Navigation",
    run: () => void navigate({ to: "/access" }),
  })
  useShortcut({
    id: "nav.payments",
    keys: "g p",
    label: "Go to Payments",
    scope: "Navigation",
    run: () => void navigate({ to: "/payments" }),
  })
}

type Nav = ReturnType<typeof useNav>

function useNav() {
  const { open, openMobile, isMobile, setOpenMobile, toggleSidebar } = useSidebar()
  const compact = useIsCompactDesktop()
  const [compactExpanded, setCompactExpanded] = useState(false)

  const shown = isMobile ? openMobile : compact ? compactExpanded : open
  const toggle = isMobile ? toggleSidebar : compact ? () => setCompactExpanded((was) => !was) : toggleSidebar

  return {
    shown,
    isMobile,
    compact,
    toggle,
    follow: () => {
      if (isMobile) setOpenMobile(false)
      else if (compact) setCompactExpanded(false)
    },
    close: () => {
      setOpenMobile(false)
      setCompactExpanded(false)
    },
  }
}

function DesktopFrame({ me, nav }: { me: Me; nav: Nav }) {
  const { shown, toggle, follow } = nav
  const collapsed = !shown

  return (
    <>
      <aside
        aria-label={t("steward.shell.navigation")}
        className={cn(
          "flex shrink-0 flex-col bg-sidebar transition-[width]",
          MOTION,
          collapsed ? "w-rail" : "w-sidebar",
        )}
      >
        <div
          className={cn(
            "flex shrink-0 items-center",
            collapsed ? "flex-col gap-1 px-2 pt-3 pb-2" : "justify-between gap-1 px-3 pt-3 pb-2",
          )}
        >
          <Brand collapsed={collapsed} />
          <div className={cn("flex shrink-0 items-center gap-0.5", collapsed && "flex-col")}>
            <SearchButton />
            <NavToggle shown={shown} onToggle={toggle} glyph="panel" />
          </div>
        </div>

        <ScrollArea className="min-h-0 flex-1">
          <div className={cn("pb-3", collapsed ? "px-2 pt-1" : "px-2.5 pt-1")}>
            <NavList collapsed={collapsed} onFollow={follow} />
          </div>
        </ScrollArea>

        <div
          className={cn(
            "flex shrink-0 items-center border-t border-sidebar-border py-2",
            collapsed ? "justify-center px-2" : "justify-between gap-2 px-3",
          )}
        >
          <UserMenu me={me} align="start" plain />
          {collapsed ? null : (
            <span className="min-w-0 flex-1 truncate text-label text-muted-foreground">{me.name}</span>
          )}
        </div>
      </aside>

      {/* Workspace sheet inset by 8 px on desktop, sitting one surface level above the frame. */}
      <div className="flex min-h-0 min-w-0 flex-1 flex-col p-2 pl-0 [--content-bottom:max(1.5rem,env(safe-area-inset-bottom))] [--content-top:0px]">
        <div className="flex min-h-0 min-w-0 flex-1 flex-col overflow-hidden rounded-xl border border-border bg-background">
          <Content className="px-6 pt-3" />
        </div>
      </div>
    </>
  )
}

function PhoneFrame({ me, nav }: { me: Me; nav: Nav }) {
  const { shown, toggle, follow, close } = nav
  const [slot, setSlot] = useState<HTMLElement | null>(null)

  return (
    <div className="relative flex min-h-0 w-full flex-1 flex-col bg-background">
      <div className="flex min-h-0 min-w-0 flex-1 flex-col">
        <PhoneBarSlot value={slot}>
          <Content className="px-4 pt-[calc(env(safe-area-inset-top)+var(--blur-clearance)+(--spacing(3)))] [--content-bottom:1.5rem]" />
        </PhoneBarSlot>
      </div>

      {shown ? (
        <div aria-hidden onClick={close} className="absolute inset-0 z-30 bg-overlay/50 transition-opacity" />
      ) : null}

      {/* Docked bottom bar: sits in normal flex flow so it reserves its height and never covers page content. */}
      <div className="relative z-40 flex shrink-0 flex-col border-t border-border bg-frame pb-[env(safe-area-inset-bottom)]">
        <div
          className={cn(
            "grid grid-cols-1 transition-[grid-template-rows]",
            MOTION,
            shown ? "grid-rows-[1fr]" : "grid-rows-[0fr]",
          )}
          aria-hidden={!shown}
          inert={!shown}
        >
          <div className="min-h-0 overflow-hidden">
            <div className="max-h-[calc(var(--app-height)*0.66)] overflow-y-auto border-b border-sidebar-border px-3 pt-3 pb-2">
              <NavList onFollow={follow} />
            </div>
          </div>
        </div>
        <div className="flex items-center gap-1 px-2 py-1.5">
          <NavToggle shown={shown} onToggle={toggle} glyph="menu" />
          {/* A larger target for the same toggle. Keyboard and screen reader navigation skip it. */}
          <button
            type="button"
            onClick={toggle}
            tabIndex={-1}
            aria-hidden
            className="flex h-control min-w-0 flex-1 items-center gap-2 px-1 text-left text-body font-semibold tracking-tight text-foreground"
          >
            <BrandFace version={shown} />
          </button>
          <span ref={setSlot} className="contents" />
          <SearchButton />
          <UserMenu me={me} plain />
        </div>
      </div>
    </div>
  )
}

function Content({ className }: { className: string }) {
  return (
    <ScrollArea className="min-h-0 flex-1">
      <main className={cn("mx-auto w-full max-w-page pb-(--content-bottom)", className)}>
        <Outlet />
      </main>
    </ScrollArea>
  )
}

function NavToggle({ shown, onToggle, glyph }: { shown: boolean; onToggle: () => void; glyph: "panel" | "menu" }) {
  const button = (
    <button
      type="button"
      onClick={onToggle}
      aria-label={t("steward.shell.navigation")}
      aria-expanded={shown}
      className={cn(CONTROL, shown && "text-foreground")}
    >
      {glyph === "panel" ? (
        <SidebarIcon className="size-4" aria-hidden />
      ) : (
        <span className="relative size-4.5" aria-hidden>
          <ListIcon
            className={cn(
              "absolute inset-0 size-full transition-[opacity,rotate]",
              MOTION,
              shown ? "rotate-90 opacity-0" : "opacity-100",
            )}
          />
          <XIcon
            className={cn(
              "absolute inset-0 size-full transition-[opacity,rotate]",
              MOTION,
              shown ? "opacity-100" : "-rotate-90 opacity-0",
            )}
          />
        </span>
      )}
    </button>
  )

  if (glyph === "menu") return button
  return (
    <Hint
      tip={
        <span className="inline-flex items-center gap-1.5">
          <span>{t("steward.shell.navigation")}</span>
          <ShortcutKeys keys="Mod+B" />
        </span>
      }
    >
      {button}
    </Hint>
  )
}

function Brand({ collapsed }: { collapsed: boolean }) {
  const link = (
    <Link
      to="/"
      aria-label={collapsed ? t("steward.shell.steward") : undefined}
      className={cn(
        "flex h-control min-w-0 shrink-0 items-center gap-2 rounded-md text-body font-semibold tracking-tight text-foreground transition-colors duration-150 ease-out hover:text-primary-text focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none",
        collapsed ? "size-control justify-center" : "px-1",
      )}
    >
      <BrandFace version={!collapsed} collapsed={collapsed} />
    </Link>
  )
  return collapsed ? (
    <Hint tip={t("steward.shell.steward")} side="right">
      {link}
    </Hint>
  ) : (
    link
  )
}

/** A build without a release, such as the dev server's, shows no version. */
function BrandFace({ version, collapsed = false }: { version: boolean; collapsed?: boolean }) {
  const release = import.meta.env.VITE_VERSION
  return (
    <>
      <StewardMark className="size-5 shrink-0" />
      {collapsed ? null : (
        <span className="flex min-w-0 flex-col">
          <span className="truncate">{t("steward.shell.steward")}</span>
          {release && version ? (
            <span className="truncate text-caption leading-3 font-normal tracking-normal text-muted-foreground tabular-nums">
              {t("steward.shell.version", { version: release })}
            </span>
          ) : null}
        </span>
      )}
    </>
  )
}

/** Opens the command palette by sending its key, which a phone cannot type. */
export function openCommandPalette() {
  window.dispatchEvent(new KeyboardEvent("keydown", { key: "k", ctrlKey: true, bubbles: true }))
}

function SearchButton() {
  return (
    <Hint
      tip={
        <span className="inline-flex items-center gap-1.5">
          <span>{t("steward.shell.search-pages")}</span>
          <ShortcutKeys keys="Mod+K" />
        </span>
      }
    >
      <button
        type="button"
        onClick={openCommandPalette}
        aria-label={t("steward.shell.search-pages")}
        className={CONTROL}
      >
        <MagnifyingGlassIcon className="size-4" aria-hidden />
      </button>
    </Hint>
  )
}
