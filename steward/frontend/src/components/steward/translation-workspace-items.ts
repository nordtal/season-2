import { useMemo } from "react"

import { customBlockItemsOf, type useAdminBlockDrafts } from "@/components/steward/building-blocks"
import type { TextsModel } from "@/components/steward/texts"
import { haystackOf, liveDraftStatus, statusFlagsOf, type WorkspaceItem } from "@/components/steward/translations-list"
import type { DocumentList, MessageTexts, TranslationBlock } from "@/lib/api"
import { ENGLISH } from "@/lib/message-text"
import { servicePlace } from "@/lib/services"
import { isBuildingBlock } from "@/lib/text-places"
import { areasOf, untranslated } from "@/lib/translation-items"

export function useTranslationWorkspaceItems(
  model: TextsModel,
  texts: MessageTexts,
  documents: DocumentList | undefined,
  blocks: TranslationBlock[] | undefined,
  adminBlockDrafts: ReturnType<typeof useAdminBlockDrafts>,
) {
  const adminBlockDraftKeys = useMemo(() => new Set(Object.keys(adminBlockDrafts)), [adminBlockDrafts])
  const areas = useMemo(() => areasOf(model.nodes), [model.nodes])
  const { languagesOf, draft, draftIds, drafts, shared } = model

  const languages = useMemo(
    () => [
      ...new Set([
        ENGLISH,
        ...texts.languages,
        ...shared.languages,
        ...texts.texts.flatMap((text) => languagesOf(text.entry.bundle)),
      ]),
    ],
    [texts.languages, texts.texts, shared.languages, languagesOf],
  )

  const availableServices = useMemo(
    () =>
      [...new Set([...texts.texts, ...(documents?.documents ?? [])].flatMap((shown) => shown.services))].toSorted(
        (a, b) => servicePlace(a) - servicePlace(b) || a.localeCompare(b),
      ),
    [texts.texts, documents?.documents],
  )

  const allItems = useMemo<WorkspaceItem[]>(() => {
    const nonEnglish = languages.filter((lang) => lang !== ENGLISH)
    const packagedItems: WorkspaceItem[] = areas.flatMap((area) =>
      area.sections.flatMap((section) =>
        section.items.map((item): WorkspaceItem => {
          const isDraft = item.card.kind === "text" ? draftIds.has(item.id) : drafts[item.id] !== undefined
          const serverStatus = item.card.kind === "text" ? item.card.text.status : item.card.view.status
          const missingFallback = nonEnglish.some((lang) => untranslated(item.card, lang, languagesOf))
          const fallbackFromApi = shared.fallenBack.has(item.id)
          const itemKind: WorkspaceItem["itemKind"] =
            item.card.kind === "document" ? "DOCUMENT" : isBuildingBlock(item.card.text.entry) ? "BLOCK" : "TEXT"
          const services = item.card.kind === "text" ? item.card.text.services : item.card.view.services
          const status = liveDraftStatus(
            statusFlagsOf(serverStatus, isDraft, fallbackFromApi, missingFallback),
            item,
            draft[item.id],
            languagesOf,
          )
          return {
            ...item,
            area,
            section,
            surface: area.id,
            services,
            itemKind,
            status,
            haystack: haystackOf(item, section.label, area.label),
          }
        }),
      ),
    )
    return [...packagedItems, ...customBlockItemsOf(blocks, areas, languages, adminBlockDraftKeys)]
  }, [adminBlockDraftKeys, areas, blocks, draft, draftIds, drafts, languages, languagesOf, shared.fallenBack])

  return { allItems, availableServices, languages }
}
