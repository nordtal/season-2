import { useCallback, useEffect, useState } from "react"
import { Navigate, useNavigate, useSearch } from "@tanstack/react-router"

import { TEMPLATE_ID } from "@/lib/announcements"

import { DOCUMENT_LEAF } from "@/lib/settings-tree"
import { useDocuments, useMessageTexts } from "@/lib/queries"
import { onPendingTextJump, takePendingTextJump } from "@/lib/settings-search"
import { t } from "@/lib/texts"
import { PAGE_GAP } from "@/app/frames"
import { PageHead } from "@/components/steward/page-head"
import { QueryState } from "@/components/steward/query-state"
import type { Target } from "@/components/steward/settings-view"
import { TEXTS_FILE } from "@/components/steward/texts"
import { TranslationsView, type StateOptions, type TranslationsState } from "@/components/steward/translations-view"

export type TranslationsSearch = { service?: string } & TranslationsState

/** Keeps the service filter, the area listed and the open document or text, each only when it is a word. */
export function translationsSearch(search: Record<string, unknown>): TranslationsSearch {
  return Object.fromEntries(
    (["service", "area", "document", "text"] as const).flatMap((name) => {
      const value = search[name]
      return typeof value === "string" && value !== "" ? [[name, value]] : []
    }),
  )
}

/** A counter and not state, because the number only has to differ from the last one. */
let jumps = 0

export function TranslationsPage() {
  const search = useSearch({ from: "/translations" })
  const navigate = useNavigate({ from: "/translations" })
  const { service, ...state } = search
  const onState = useCallback(
    (next: TranslationsState, options?: StateOptions) =>
      void navigate({
        search: (kept) => ({ ...kept, ...next, ...(options?.clearService ? { service: undefined } : {}) }),
        replace: options?.replace,
      }),
    [navigate],
  )
  // The announcement template has one home, under Announcements, so an old link to it lands there.
  if (state.document === TEMPLATE_ID) return <Navigate to="/announcements" search={{ template: "base" }} replace />
  return (
    <Translations
      service={service}
      onService={(next) => void navigate({ search: (kept) => ({ ...kept, service: next }), replace: true })}
      state={state}
      onState={onState}
    />
  )
}

/**
 * Every Discord document and every text of every bundle, listed by area and section. A text or document that the
 * command palette found opens in the language it was found in.
 */
export function Translations({
  service,
  onService,
  state,
  onState,
}: {
  service: string | undefined
  onService: (service: string | undefined) => void
  state: TranslationsState
  onState: (next: TranslationsState, options?: StateOptions) => void
}) {
  const texts = useMessageTexts()
  const documents = useDocuments()
  const [target, setTarget] = useState<Target | null>(null)

  /**
   * A jump from the command palette. Each gets a new number, so the same hit twice lands twice.
   */
  useEffect(() => {
    const land = () => {
      const jump = takePendingTextJump()
      if (!jump) return
      const id = jump.id.startsWith(DOCUMENT_LEAF) ? jump.id.slice(DOCUMENT_LEAF.length) : jump.id
      setTarget({ file: TEXTS_FILE, id, language: jump.language, seq: ++jumps })
    }
    land()
    return onPendingTextJump(land)
  }, [])

  return (
    <div data-viewport-frame="" className={`flex min-h-0 flex-1 flex-col ${PAGE_GAP.workspace}`}>
      <PageHead title={t("steward.shell.page", { page: "translations" })} />
      <QueryState query={texts} rows={8}>
        {(read) => (
          <TranslationsView
            texts={read}
            documents={documents.data}
            service={service}
            onService={onService}
            state={state}
            onState={onState}
            target={target}
          />
        )}
      </QueryState>
    </div>
  )
}
