import { useEffect, useRef, useState } from "react"

import { ShortcutKeys } from "@/components/steward/kbd"
import { useScrollFade } from "@/components/steward/scroll-fade"
import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogDescription,
  ResponsiveDialogHeader,
  ResponsiveDialogTitle,
} from "@/components/ui/responsive-dialog"
import { hasOpenModal, useRegisteredShortcuts, useShortcut, type ShortcutScope } from "@/lib/shortcuts"
import { t } from "@/lib/texts"

const SCOPES: readonly ShortcutScope[] = ["Global", "Navigation", "List", "Editor"]

/** Keyboard shortcuts reference sheet opened with `?`. */
export function ShortcutsSheet() {
  const [open, setOpen] = useState(false)
  const openRef = useRef(open)
  const listRef = useRef<HTMLDivElement>(null)
  const { fade, onScroll } = useScrollFade(listRef, "vertical")
  useEffect(() => {
    openRef.current = open
  }, [open])

  const shortcuts = useRegisteredShortcuts()

  useShortcut({
    id: "global.shortcuts-sheet",
    keys: "?",
    label: t("steward.shortcuts.title"),
    scope: "Global",
    allowInModal: true,
    when: () => openRef.current || !hasOpenModal(),
    run: () => setOpen((was) => !was),
  })

  return (
    <ResponsiveDialog open={open} onOpenChange={setOpen}>
      <ResponsiveDialogContent className="sm:max-w-lg">
        <ResponsiveDialogHeader>
          <ResponsiveDialogTitle>{t("steward.shortcuts.title")}</ResponsiveDialogTitle>
          <ResponsiveDialogDescription className="sr-only">
            {t("steward.shortcuts.description")}
          </ResponsiveDialogDescription>
        </ResponsiveDialogHeader>
        <div className="relative min-h-0">
          <div ref={listRef} onScroll={onScroll} className="flex max-h-list flex-col gap-4 overflow-y-auto pr-1 pb-4">
            {SCOPES.map((scope) => {
              const items = shortcuts.filter((item) => item.scope === scope)
              if (items.length === 0) return null
              return (
                <section key={scope} className="flex flex-col gap-1.5">
                  <h2 className="text-subhead text-muted-foreground">
                    {t("steward.shortcuts.scope", { scope: scope.toLowerCase() })}
                  </h2>
                  <ul className="flex flex-col divide-y divide-border border-y border-border">
                    {items.map((item) => (
                      <li key={item.id} className="flex min-h-row items-center justify-between gap-4 py-1.5">
                        <span className="min-w-0 truncate text-body text-foreground">{item.label}</span>
                        <ShortcutKeys keys={item.keys} className="shrink-0" />
                      </li>
                    ))}
                  </ul>
                </section>
              )
            })}
          </div>
          {fade.start ? (
            <div
              aria-hidden
              className="pointer-events-none absolute inset-x-0 top-0 h-4 bg-gradient-to-b from-popover to-transparent"
            />
          ) : null}
          {fade.end ? (
            <div
              aria-hidden
              className="pointer-events-none absolute inset-x-0 bottom-0 h-6 bg-gradient-to-t from-popover to-transparent"
            />
          ) : null}
        </div>
      </ResponsiveDialogContent>
    </ResponsiveDialog>
  )
}
