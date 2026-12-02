import type { ReactNode, Ref } from "react"

import { Segmented } from "@/components/steward/segmented"
import { SplitView } from "@/components/steward/split-view"
import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogHeader,
  ResponsiveDialogTitle,
} from "@/components/ui/responsive-dialog"
import { t } from "@/lib/texts"
import { atMost, useTier } from "@/lib/viewport"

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
  return (
    <div className="flex h-translations-workspace min-h-0 flex-col overflow-hidden rounded-lg border border-border bg-background">
      {phone ? (
        <>
          <div className="flex shrink-0 items-center justify-between gap-2 border-b border-border bg-card px-3 py-2">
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
          <div className="flex min-h-0 flex-1 flex-col overflow-hidden">
            {screen === "LIST" ? (
              list
            ) : screen === "EDITOR" && editorRef === undefined ? (
              editor
            ) : screen === "EDITOR" ? (
              <div
                ref={editorRef}
                role="region"
                aria-label={t("steward.texts.editor")}
                tabIndex={-1}
                className="flex min-h-0 flex-1 flex-col"
              >
                {editor}
              </div>
            ) : (
              preview
            )}
          </div>
        </>
      ) : (
        <SplitView
          className="min-h-0 flex-1"
          sidebar={
            drawerList ? undefined : togglePreview && previewOpen && preview ? (
              <div className="flex h-full min-h-0 w-translations-preview flex-col">{preview}</div>
            ) : (
              <div className="flex h-full min-h-0 w-translations-list flex-col">{list}</div>
            )
          }
          inspector={
            preview && (!togglePreview || (drawerList && previewOpen)) ? (
              <div className="flex h-80 min-h-0 w-full flex-col lg:h-full lg:w-translations-preview">{preview}</div>
            ) : undefined
          }
        >
          {editor}
        </SplitView>
      )}

      {!phone && drawerList ? (
        <ResponsiveDialog open={listDrawerOpen} onOpenChange={onListDrawerOpenChange}>
          <ResponsiveDialogContent showCloseButton={true} className="flex h-list flex-col gap-0 p-0 sm:max-w-md">
            <ResponsiveDialogHeader className="border-b border-border px-3 py-2.5 pr-10 text-left">
              <ResponsiveDialogTitle className="text-label font-medium">{title}</ResponsiveDialogTitle>
            </ResponsiveDialogHeader>
            <div className="min-h-0 flex-1">{list}</div>
          </ResponsiveDialogContent>
        </ResponsiveDialog>
      ) : null}
    </div>
  )
}
