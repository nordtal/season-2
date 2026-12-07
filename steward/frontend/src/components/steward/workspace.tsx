import { useId, useImperativeHandle, useLayoutEffect, useRef, useState, type ReactNode, type Ref } from "react"

import { Segmented } from "@/components/steward/segmented"
import {
  fitPaneWidths,
  PANE_WIDTH,
  readPaneWidths,
  WorkspaceSplitter,
  type SidePane,
} from "@/components/steward/workspace-splitter"
import { cn } from "@/lib/utils"
import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogHeader,
  ResponsiveDialogTitle,
} from "@/components/ui/responsive-dialog"
import { t } from "@/lib/texts"
import { atMost, useTier } from "@/lib/viewport"

export function WorkspacePreview({
  heading,
  slot,
  languages,
  action,
  headerClassName,
  children,
}: {
  heading: string
  slot: string
  languages: ReactNode
  action?: ReactNode
  headerClassName?: string
  children: ReactNode
}) {
  return (
    <div data-slot={slot} className="@container flex h-full min-h-0 flex-col bg-background">
      <div
        data-slot="workspace-preview-head"
        className={cn(
          "flex min-h-page-head shrink-0 flex-wrap items-center justify-between gap-x-2 gap-y-1 border-b border-border px-4 py-2",
          headerClassName,
        )}
      >
        <span className="text-subhead text-foreground">{heading}</span>
        <div className="ms-auto flex items-center gap-2">
          {languages}
          {action}
        </div>
      </div>
      <div className="min-h-0 flex-1 overflow-y-auto p-4">{children}</div>
    </div>
  )
}

/** The one pane a phone shows of a workspace. */
export type WorkspaceScreen = "LIST" | "EDITOR" | "PREVIEW"

/** How a workspace lays out its three panes at the current width. */
export type WorkspaceLayout = {
  /** One pane at a time, picked with a segmented control. */
  phone: boolean
  /** The list opens in a drawer instead of a docked column. */
  drawerList: boolean
  /** The preview takes the list's column while it is open, instead of a column of its own. */
  togglePreview: boolean
}

/** The workspace layout of the viewport's tier. */
export function useWorkspaceLayout(): WorkspaceLayout {
  const tier = useTier()
  return { phone: tier === "phone", drawerList: atMost(tier, "tablet"), togglePreview: atMost(tier, "laptop") }
}

/**
 * The three-pane editor of Translations and Announcements: a list, an editor and a preview side by side on a wide
 * screen, the list in a drawer on a narrower one, and one pane at a time on a phone.
 */
export function Workspace({
  title,
  storageKey,
  layout,
  screen,
  onScreenChange,
  previewOpen,
  listDrawerOpen,
  onListDrawerOpenChange,
  list,
  editor,
  preview,
  hasEditor,
  hasPreview,
  editorRef,
}: {
  /** Names the phone's pane switch and the list drawer. */
  title: string
  storageKey: "translations" | "announcements"
  layout: WorkspaceLayout
  screen: WorkspaceScreen
  onScreenChange: (screen: WorkspaceScreen) => void
  previewOpen: boolean
  listDrawerOpen: boolean
  onListDrawerOpenChange: (open: boolean) => void
  list: ReactNode
  editor: ReactNode
  preview: ReactNode
  /** Whether an item is open, which enables the phone's editor and preview panes. */
  hasEditor: boolean
  hasPreview: boolean
  /** Wraps the phone's editor in a region that takes the focus when an item opens. */
  editorRef?: Ref<HTMLDivElement>
}) {
  const { phone, drawerList, togglePreview } = layout
  const horizontal = !phone && !drawerList
  const showLeftPreview = horizontal && togglePreview && previewOpen && Boolean(preview)
  const showList = horizontal && !showLeftPreview
  const showPreview = Boolean(preview) && (phone ? screen === "PREVIEW" : !togglePreview || previewOpen)
  const showRightSplitter = horizontal && showPreview && !showLeftPreview
  const leftPane = showList ? "list" : showLeftPreview ? "preview" : null
  const editorPane = useRef<HTMLDivElement>(null)
  const splitView = useRef<HTMLDivElement>(null)
  const focusedSplit = useRef<HTMLElement | null>(null)
  const listId = useId()
  const previewId = useId()
  const key = `steward:workspace-widths:v1:${storageKey}`
  const [widths, setWidths] = useState(() => readPaneWidths(key))
  const [available, setAvailable] = useState(1166)
  useImperativeHandle<HTMLDivElement | null, HTMLDivElement | null>(editorRef, () => editorPane.current, [])

  useLayoutEffect(() => {
    const element = splitView.current
    if (!element) return undefined
    const measure = () => {
      if (element.clientWidth > 0) setAvailable(element.clientWidth)
    }
    measure()
    if (typeof ResizeObserver === "undefined") return undefined
    const observer = new ResizeObserver(measure)
    observer.observe(element)
    return () => observer.disconnect()
  }, [])

  useLayoutEffect(() => {
    const splitter = focusedSplit.current
    if (!splitter || splitter.isConnected) return
    if (phone && screen !== "EDITOR") {
      onScreenChange("EDITOR")
      return
    }
    focusedSplit.current = null
    editorPane.current?.focus()
  })

  const budget = available - 420 - Number(Boolean(leftPane)) - Number(showRightSplitter)
  const fitted = fitPaneWidths(widths, budget, showList, horizontal && showPreview)
  const splitter = (pane: SidePane, side: "left" | "right") => (
    <WorkspaceSplitter
      key={pane}
      pane={pane}
      label={t(pane === "list" ? "steward.texts.resize-list" : "steward.texts.resize-preview")}
      side={side}
      controls={pane === "list" ? listId : previewId}
      width={fitted[pane]}
      max={Math.max(
        PANE_WIDTH[pane].min,
        Math.min(PANE_WIDTH[pane].max, budget - fitted[pane === "list" ? "preview" : "list"]),
      )}
      onResize={(width) => {
        const next = { ...widths, [pane]: width }
        setWidths(next)
        try {
          localStorage.setItem(key, JSON.stringify(next))
        } catch {
          // The current workspace still keeps the width when storage is disabled.
        }
      }}
    />
  )

  return (
    <div className="flex min-h-0 flex-1 flex-col overflow-hidden rounded-lg border border-border bg-background">
      {phone ? (
        <div className="flex shrink-0 items-center gap-2 border-b border-border bg-card px-3 py-2">
          <Segmented
            value={screen}
            onChange={onScreenChange}
            ariaLabel={title}
            fullWidth
            options={[
              { value: "LIST", label: t("steward.texts.open-list") },
              { value: "EDITOR", label: t("steward.texts.editor"), disabled: !hasEditor },
              { value: "PREVIEW", label: t("steward.texts.preview"), disabled: !hasPreview },
            ]}
          />
        </div>
      ) : null}
      <div
        ref={splitView}
        data-slot="split-view"
        className={cn("flex min-h-0 min-w-0 flex-1 overflow-hidden", horizontal ? "flex-row" : "flex-col")}
        onFocusCapture={(event) => {
          focusedSplit.current = event.target.getAttribute("role") === "separator" ? event.target : null
        }}
        onBlurCapture={(event) => {
          if (event.relatedTarget) focusedSplit.current = null
        }}
      >
        {showList || (phone && screen === "LIST") ? (
          <div
            id={listId}
            className={cn("flex min-h-0 min-w-0 flex-col", phone ? "flex-1" : "shrink-0")}
            style={showList ? { width: fitted.list } : undefined}
          >
            {list}
          </div>
        ) : null}
        {leftPane ? splitter(leftPane, "left") : null}
        <div
          ref={editorPane}
          role="region"
          aria-label={t("steward.texts.editor")}
          tabIndex={-1}
          hidden={phone && screen !== "EDITOR"}
          inert={phone && screen !== "EDITOR"}
          className="min-h-0 min-w-0 flex-1 flex-col not-hidden:flex"
        >
          {editor}
        </div>
        {showRightSplitter ? splitter("preview", "right") : null}
        {showPreview ? (
          <div
            id={previewId}
            className={cn(
              "flex min-h-0 min-w-0 flex-col",
              horizontal ? "shrink-0" : phone ? "flex-1" : "h-80 shrink-0 border-t border-border",
              showLeftPreview && "order-first",
            )}
            style={horizontal ? { width: fitted.preview } : undefined}
          >
            {preview}
          </div>
        ) : null}
      </div>

      {!phone && drawerList ? (
        <ResponsiveDialog open={listDrawerOpen} onOpenChange={onListDrawerOpenChange}>
          <ResponsiveDialogContent showCloseButton={true} className="flex h-list flex-col gap-0 p-0 sm:max-w-md">
            <ResponsiveDialogHeader className="border-b border-border px-3 py-2.5 pr-10 text-left">
              <ResponsiveDialogTitle className="text-body font-medium">{title}</ResponsiveDialogTitle>
            </ResponsiveDialogHeader>
            <div className="min-h-0 flex-1">{list}</div>
          </ResponsiveDialogContent>
        </ResponsiveDialog>
      ) : null}
    </div>
  )
}
