import { useSaveShortcut } from "@/lib/draft-scope"
import { Link, Outlet, useNavigate, useRouter, useRouterState } from "@tanstack/react-router"
import { ListIcon, MagnifyingGlassIcon, SidebarIcon, XIcon } from "@/components/ui/icons"
import { createContext, useEffect, useRef, useState, type Ref } from "react"

import { NavList } from "@/app/app-sidebar"
import { useCrumbs, useDocumentTitle } from "@/app/breadcrumbs"
import { navigation, useNavigation } from "@/app/navigation"
import { PhonePendingIndicator, SidebarPendingIndicator } from "@/app/pending-indicator"
import { StewardMark } from "@/app/steward-mark"
import { UserMenu } from "@/app/user-menu"
import { ActiveRunStrip } from "@/components/steward/active-run-strip"
import { ShortcutKeys } from "@/components/steward/kbd"
import { Hint } from "@/components/steward/status"
import { ScrollArea } from "@/components/ui/scroll-area"
import { useSidebar } from "@/components/ui/sidebar"
import type { Me } from "@/lib/api"
import { prefersReducedMotion } from "@/lib/motion"
import { registerShortcut, useShortcut } from "@/lib/shortcuts"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

/** The phone's navigation bar slot, where a page puts a control that would otherwise float over its content. Empty off a phone. */
export const PhoneBarSlot = createContext<HTMLElement | null>(null)

/** Explicit page-width archetypes: full width for tables, streams and workspaces, reading measure for form bodies. */
export const PAGE_WIDTH = {
  full: "w-full max-w-page",
  reading: "w-full max-w-4xl",
} as const

/** Standard spacing between `PageHead` and page body: 16 px on standard pages and 12 px on viewport workspaces. */
export const PAGE_GAP = {
  standard: "gap-4",
  workspace: "gap-3",
} as const

/** Standard spacing between major sections inside a page body. */
export const SECTION_GAP = "gap-6"

export const CONTROL =
  "flex size-control shrink-0 items-center justify-center rounded-md text-muted-foreground transition-colors duration-(--duration-base) ease-out hover:bg-control hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"

const MOTION = "duration-(--duration-shell) ease-out motion-reduce:duration-0"

/**
 * The outer shell frame. On desktop it renders the darkest frame with a 15 rem sidebar (collapsing to a 3.5 rem
 * icon rail below 1280 px or on Ctrl+B) beside a rounded workspace sheet inset by 8 px. On a phone it renders a
 * flush workspace above a docked bottom bar that reserves its own height.
 */
export function AppFrame({ me }: { me: Me }) {
  const nav = useNav()
  useDocumentTitle(useCrumbs())
  useNavigationShortcuts()
  useSaveShortcut()

  useShortcut(
    {
      id: "shell.close-navigation",
      keys: "Escape",
      label: t("steward.shell.close-navigation"),
      scope: "Navigation",
      run: () => nav.close(),
    },
    (nav.isMobile && nav.shown) || (nav.compact && nav.shown),
  )

  return (
    <div className="relative flex h-(--app-height) w-full bg-frame">
      <SkipLink />
      {nav.isMobile ? <PhoneFrame me={me} nav={nav} /> : <DesktopFrame me={me} nav={nav} />}
    </div>
  )
}

const HUNGER_GAMES_ENTRY = "service-hunger-games"
const DISCORD_BOT_ENTRY = "service-discord-bot"

function useNavigationShortcuts() {
  const navigate = useNavigate()
  const navGroups = useNavigation()
  // Optional service entries, and so their chords, exist only while the service is configured.
  const hungerGames = navGroups.some((group) => group.entries.some((entry) => entry.id === HUNGER_GAMES_ENTRY))
  const discordBot = navGroups.some((group) => group.entries.some((entry) => entry.id === DISCORD_BOT_ENTRY))
  useEffect(() => {
    const configured = [
      ...(hungerGames ? [{ service: "hunger-games" }] : []),
      ...(discordBot ? [{ service: "discord-bot" }] : []),
    ]
    const cleanups: (() => void)[] = []
    for (const group of navigation(configured)) {
      for (const entry of group.entries) {
        if (!entry.shortcut) continue
        cleanups.push(
          registerShortcut({
            id: `nav.${entry.id}`,
            keys: entry.shortcut,
            label: t("steward.shell.go-to", { page: entry.label }),
            scope: "Navigation",
            run: () => void navigate({ to: entry.to, params: entry.params }),
          }),
        )
      }
    }
    return () => {
      for (const cleanup of cleanups) cleanup()
    }
  }, [navigate, hungerGames, discordBot])
}

type Nav = ReturnType<typeof useNav>

function useNav() {
  const { shown, isMobile, compact, setOpenMobile, setCompactExpanded, toggleSidebar } = useSidebar()

  return {
    shown,
    isMobile,
    compact,
    toggle: toggleSidebar,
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
  const { shown, compact, toggle, follow, close } = nav
  const collapsed = !shown
  const overlayExpanded = compact && shown
  const [trackCollapsed, setTrackCollapsed] = useState(collapsed)
  const asideRef = useRef<HTMLElement>(null)
  const toggleRef = useRef<HTMLButtonElement>(null)
  const railBrandRef = useRef<HTMLButtonElement>(null)
  const overviewBrandRef = useRef<HTMLAnchorElement>(null)
  const brandOwnsNextFocus = useRef(false)
  const previousFocusRef = useRef<HTMLElement | null>(null)
  const wasOverlayExpandedRef = useRef(false)

  // The spacer waits for the collapse to finish so the sidebar never covers content.
  if ((!collapsed || compact || prefersReducedMotion()) && trackCollapsed !== collapsed) {
    setTrackCollapsed(collapsed)
  }

  const toggleFromSidebar = () => {
    brandOwnsNextFocus.current = true
    toggle()
  }

  useEffect(() => {
    const moveToBrand = brandOwnsNextFocus.current
    brandOwnsNextFocus.current = false
    const active = document.activeElement
    const focusInSidebar = asideRef.current?.contains(active)

    if (overlayExpanded && !wasOverlayExpandedRef.current) {
      previousFocusRef.current =
        !moveToBrand && active instanceof HTMLElement && active !== document.body ? active : null
      if (!moveToBrand && !focusInSidebar) toggleRef.current?.focus()
    } else if (!overlayExpanded && wasOverlayExpandedRef.current) {
      const previous = previousFocusRef.current
      previousFocusRef.current = null
      if (!moveToBrand && (focusInSidebar || active === document.body)) {
        if (previous?.isConnected) previous.focus()
        else (collapsed ? railBrandRef.current : overviewBrandRef.current)?.focus()
      }
    }
    if (moveToBrand) (collapsed ? railBrandRef.current : overviewBrandRef.current)?.focus()
    wasOverlayExpandedRef.current = overlayExpanded
  }, [collapsed, overlayExpanded])

  return (
    <>
      <div
        data-slot="sidebar-spacer"
        className={cn("shrink-0", compact || trackCollapsed ? "w-rail" : "w-sidebar")}
        aria-hidden
      />
      {compact ? (
        <div
          data-slot="sidebar-scrim"
          aria-hidden
          onClick={close}
          className={cn(
            "fixed inset-0 z-30 bg-overlay/50 transition-opacity",
            MOTION,
            overlayExpanded ? "opacity-100" : "pointer-events-none opacity-0",
          )}
        />
      ) : null}
      <aside
        ref={asideRef}
        aria-label={t("steward.shell.navigation")}
        onTransitionEnd={(event) => {
          if (event.target === event.currentTarget && event.propertyName === "width" && collapsed) {
            setTrackCollapsed(true)
          }
        }}
        className={cn(
          "absolute inset-y-0 left-0 flex shrink-0 flex-col overflow-hidden border-r bg-sidebar transition-[width]",
          MOTION,
          compact ? "z-40" : "z-20",
          collapsed ? "w-rail" : "w-sidebar",
          overlayExpanded ? "border-sidebar-border shadow-lg" : "border-transparent",
        )}
      >
        <div className="flex shrink-0 items-center justify-between gap-1 px-3 pt-3 pb-2 pointer-coarse:px-2">
          {collapsed ? (
            <RailBrand buttonRef={railBrandRef} onExpand={toggleFromSidebar} />
          ) : (
            <OverviewBrand linkRef={overviewBrandRef} onFollow={follow} />
          )}
          {collapsed ? null : (
            <NavToggle shown={shown} onToggle={toggleFromSidebar} glyph="panel" buttonRef={toggleRef} />
          )}
        </div>

        <div className="shrink-0 px-3 pb-2 pointer-coarse:px-2">
          <SidebarSearchButton collapsed={collapsed} />
        </div>

        <ScrollArea className="min-h-0 flex-1">
          <div className="px-3 pt-1 pb-3 pointer-coarse:px-2">
            <NavList collapsed={collapsed} onFollow={follow} />
          </div>
        </ScrollArea>

        <SidebarPendingIndicator collapsed={collapsed} onFollow={follow} />

        <div className="flex shrink-0 border-t border-sidebar-border px-3 py-2 pointer-coarse:px-2">
          <UserMenu me={me} align="start" showName={!collapsed} />
        </div>
      </aside>

      <div
        className="flex min-h-0 min-w-0 flex-1 flex-col p-2 pl-0 [--content-bottom:max(1.5rem,env(safe-area-inset-bottom))] [--content-top:0px]"
        aria-hidden={overlayExpanded || undefined}
        inert={overlayExpanded}
      >
        <div className="flex min-h-0 min-w-0 flex-1 flex-col overflow-hidden rounded-xl border border-border bg-background">
          <ActiveRunStrip className="px-6" />
          <Content className="px-6 pt-(--content-inset) [--content-inset:calc(--spacing(1.5))]" />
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
      <div className="flex min-h-0 min-w-0 flex-1 flex-col" aria-hidden={shown || undefined} inert={shown}>
        <ActiveRunStrip className="pt-[calc(env(safe-area-inset-top)+(--spacing(2)))]" />
        <PhoneBarSlot value={slot}>
          <Content className="px-4 pt-(--content-inset) [--content-bottom:1.5rem] [--content-inset:calc(env(safe-area-inset-top)+var(--blur-clearance)+(--spacing(3)))]" />
        </PhoneBarSlot>
      </div>

      <div
        aria-hidden
        onClick={close}
        className={cn(
          "absolute inset-0 z-30 bg-overlay/50 transition-opacity",
          MOTION,
          shown ? "opacity-100" : "pointer-events-none opacity-0",
        )}
      />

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
            <div className="max-h-[calc(var(--app-height)*0.66)] overflow-y-auto border-b border-sidebar-border px-3 pt-3 pb-6">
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
          <PhonePendingIndicator onFollow={close} />
          <SearchButton />
          <UserMenu me={me} />
        </div>
      </div>
    </div>
  )
}

const CONTENT_ID = "content"

function Content({ className }: { className: string }) {
  const pathname = useRouterState({ select: (state) => (state.resolvedLocation ?? state.location).pathname })
  const shown = useRef<string | undefined>(undefined)
  const router = useRouter()
  /** The focus before the page changed. A new page may focus one of its fields while it mounts, before the effect below. */
  const opener = useRef<Element | null>(null)
  useEffect(
    () =>
      router.subscribe("onBeforeNavigate", () => {
        opener.current = document.activeElement
      }),
    [router],
  )
  /**
   * A new page takes the focus to its title once the title renders, unless the page put the focus on one of its own
   * controls first. The control that opened the page, such as a list row, does not count as the page's own.
   */
  useEffect(() => {
    const previous = shown.current
    shown.current = pathname
    if (previous === undefined || previous === pathname) return undefined
    const main = document.getElementById(CONTENT_ID)
    if (!main) return undefined
    const opened = opener.current ?? document.activeElement
    opener.current = null
    const settle = () => {
      const active = document.activeElement
      if (active instanceof HTMLElement && active !== opened && active !== main && main.contains(active)) return true
      const title = main.querySelector<HTMLElement>("h1")
      if (!title) return false
      focusTitle(title)
      return true
    }
    if (settle()) return undefined
    const observer = new MutationObserver(() => {
      if (settle()) observer.disconnect()
    })
    observer.observe(main, { childList: true, subtree: true })
    const timer = window.setTimeout(() => observer.disconnect(), TITLE_WAIT_MS)
    return () => {
      observer.disconnect()
      window.clearTimeout(timer)
    }
  }, [pathname])
  return (
    <ScrollArea data-slot="content-scroll" className="min-h-0 flex-1">
      <main
        id={CONTENT_ID}
        tabIndex={-1}
        className={cn(
          "mx-auto flex min-h-full flex-col pb-(--content-bottom) outline-none",
          PAGE_WIDTH.full,
          className,
        )}
      >
        <Outlet />
      </main>
    </ScrollArea>
  )
}

/** How long a new page may take to render its title before the focus stops waiting for it. */
const TITLE_WAIT_MS = 5000

/** Moves the focus to the page's title, or to the page itself when it has none. */
function focusPageTitle() {
  const main = document.getElementById(CONTENT_ID)
  const title = main?.querySelector<HTMLElement>("h1") ?? main
  if (title) focusTitle(title)
}

function focusTitle(title: HTMLElement) {
  if (title.id !== CONTENT_ID) title.tabIndex = -1
  title.focus({ preventScroll: true })
}

/** The first stop of the keyboard: a link, hidden until it has the focus, that jumps past the navigation. */
function SkipLink() {
  return (
    <a
      href={`#${CONTENT_ID}`}
      onClick={(event) => {
        event.preventDefault()
        focusPageTitle()
      }}
      className="sr-only rounded-md bg-popover px-3 py-2 text-body text-popover-foreground shadow-md outline-none focus:not-sr-only focus:absolute focus:top-2 focus:left-2 focus:z-50 focus-visible:ring-2 focus-visible:ring-ring"
    >
      {t("steward.shell.skip-to-content")}
    </a>
  )
}

function NavToggle({
  shown,
  onToggle,
  glyph,
  side,
  buttonRef,
}: {
  shown: boolean
  onToggle: () => void
  glyph: "panel" | "menu"
  side?: "right" | "top" | "bottom" | "left"
  buttonRef?: Ref<HTMLButtonElement>
}) {
  const button = (
    <button
      ref={buttonRef}
      type="button"
      onClick={onToggle}
      aria-label={t("steward.shell.navigation")}
      aria-expanded={shown}
      className={cn(CONTROL, shown && "text-foreground")}
    >
      {glyph === "panel" ? (
        <SidebarIcon className="size-3" aria-hidden />
      ) : (
        <span className="relative size-3" aria-hidden>
          <ListIcon
            className={cn(
              "absolute inset-0 size-3 transition-[opacity,rotate]",
              MOTION,
              shown ? "rotate-90 opacity-0" : "opacity-100",
            )}
          />
          <XIcon
            className={cn(
              "absolute inset-0 size-3 transition-[opacity,rotate]",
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
      side={side}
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

function RailBrand({ buttonRef, onExpand }: { buttonRef: Ref<HTMLButtonElement>; onExpand: () => void }) {
  const label = t("steward.shell.expand-navigation")
  return (
    <Hint
      side="right"
      tip={
        <span className="inline-flex items-center gap-1.5">
          <span>{label}</span>
          <ShortcutKeys keys="Mod+B" />
        </span>
      }
    >
      <button
        ref={buttonRef}
        type="button"
        aria-label={label}
        aria-expanded={false}
        onClick={onExpand}
        className={CONTROL}
      >
        <BrandFace version={false} collapsed />
      </button>
    </Hint>
  )
}

function OverviewBrand({ linkRef, onFollow }: { linkRef: Ref<HTMLAnchorElement>; onFollow: () => void }) {
  return (
    <Link
      ref={linkRef}
      to="/"
      aria-label={t("steward.shell.steward-overview")}
      onClick={onFollow}
      className="flex h-control min-w-0 items-center overflow-hidden rounded-md pr-1 text-body font-semibold tracking-tight whitespace-nowrap text-foreground transition-colors duration-(--duration-base) ease-out hover:text-primary-text focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
    >
      <span className="flex size-control shrink-0 items-center justify-center">
        <StewardMark className="size-5 shrink-0" />
      </span>
      <BrandText version />
    </Link>
  )
}

/** A build without a release, such as the dev server's, shows no version. */
function BrandText({ version }: { version: boolean }) {
  const release = import.meta.env.VITE_VERSION
  return (
    <span className="flex min-w-0 flex-col pl-1">
      <span className="truncate">{t("steward.shell.steward")}</span>
      {release && version ? (
        <span className="truncate text-caption font-normal tracking-normal text-muted-foreground tabular-nums">
          {t("steward.shell.version", { version: release })}
        </span>
      ) : null}
    </span>
  )
}

function BrandFace({ version, collapsed = false }: { version: boolean; collapsed?: boolean }) {
  return (
    <>
      <StewardMark className="size-5 shrink-0" />
      {collapsed ? null : <BrandText version={version} />}
    </>
  )
}

/** Opens the command palette by sending its key, which a phone cannot type. */
export function openCommandPalette() {
  window.dispatchEvent(new KeyboardEvent("keydown", { key: "k", ctrlKey: true, bubbles: true }))
}

function SidebarSearchButton({ collapsed }: { collapsed: boolean }) {
  const label = t("steward.shell.search-pages")
  return (
    <Hint
      side="right"
      tip={
        collapsed ? (
          <span className="inline-flex items-center gap-1.5">
            <span>{label}</span>
            <ShortcutKeys keys="Mod+K" />
          </span>
        ) : undefined
      }
    >
      <button
        type="button"
        onClick={openCommandPalette}
        aria-label={label}
        className="flex h-control w-full items-center overflow-hidden rounded-md text-muted-foreground transition-colors duration-(--duration-base) ease-out hover:bg-control hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
      >
        <span className="flex size-control shrink-0 items-center justify-center">
          <MagnifyingGlassIcon className="size-3 shrink-0" aria-hidden />
        </span>
        <span
          aria-hidden={collapsed || undefined}
          className={cn(
            "min-w-0 flex-1 overflow-hidden text-left text-body whitespace-nowrap transition-opacity duration-(--duration-fast) ease-out",
            collapsed ? "opacity-0" : "opacity-100 delay-75",
          )}
        >
          {label}
        </span>
        <ShortcutKeys
          keys="Mod+K"
          className={cn(
            "mr-2 shrink-0 transition-opacity duration-(--duration-fast) ease-out",
            collapsed ? "opacity-0" : "opacity-100 delay-75",
          )}
        />
      </button>
    </Hint>
  )
}

function SearchButton({ side }: { side?: "right" | "top" | "bottom" | "left" }) {
  return (
    <Hint
      side={side}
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
        <MagnifyingGlassIcon className="size-3" aria-hidden />
      </button>
    </Hint>
  )
}
