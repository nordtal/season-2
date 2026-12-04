import { useMemo } from "react"

import { customBlockItemsOf, type useAdminBlockDrafts } from "@/components/steward/building-blocks"
import type { TextsModel } from "@/components/steward/texts"
import type { ItemStatusFlags, WorkspaceItem } from "@/components/steward/translations-list"
import type { MessageDraft } from "@/components/steward/message-editor/message-editor"
import type { Document, DocumentList, MessageTexts, TranslationBlock, TranslationStatus } from "@/lib/api"
import { documentId, documentOf, type PageCard } from "@/lib/documents"
import { ENGLISH, overrideOf, packagedOf, type Language } from "@/lib/message-text"
import { servicePlace } from "@/lib/services"
import { isBuildingBlock } from "@/lib/text-places"
import { areasOf, documentWords, untranslated, type Item } from "@/lib/translation-items"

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

/** Combines server status metadata with local draft state for one item. */
export function statusFlagsOf(
  server: TranslationStatus | undefined,
  draft: boolean,
  fallbackFromApi: boolean,
  missingFallback: boolean,
): ItemStatusFlags {
  return {
    changed: server?.changed ?? false,
    missing: server ? server.missing : missingFallback,
    identical: server?.identical ?? false,
    fallenBack: server ? server.fallenBack : fallbackFromApi,
    draft,
  }
}

/** Builds the lowercase local search haystack for a translation item. */
export function haystackOf(item: Item, sectionLabel: string, areaLabel: string): string {
  const parts: string[] = [item.id, item.name, sectionLabel, areaLabel, ...item.trail]
  if (item.card.kind === "text") {
    const entry = item.card.text.entry
    parts.push(entry.bundle, entry.key)
    for (const variants of Object.values(entry.texts)) parts.push(...variants)
    for (const variants of Object.values(entry.overrides)) parts.push(...variants)
  } else {
    parts.push(item.card.view.declaration.name, item.card.view.declaration.area)
    const doc = documentOf(item.card.view)
    parts.push(documentWords(doc, ENGLISH), documentWords(doc, "de"))
  }
  return parts.join("\n").toLowerCase()
}

/** Recomputes missing/identical status flags live from an unsaved short-text draft. */
export function liveDraftStatus(
  base: ItemStatusFlags,
  item: Item,
  entryDraft: MessageDraft | undefined,
  languagesOf: (bundle: string) => Language[],
): ItemStatusFlags {
  if (item.card.kind !== "text" || !entryDraft) return base
  const entry = item.card.text.entry
  const entryLanguages = languagesOf(entry.bundle)
  const primaryOf = (lang: Language) => {
    const typed = entryDraft[lang]
    const packaged = packagedOf(entry, lang)
    const override = overrideOf(entry, lang)
    const variants = typed === undefined ? (override ?? packaged) : (typed ?? packaged)
    return variants[0] ?? ""
  }
  const enPrimary = primaryOf(ENGLISH)
  const missing = entryLanguages.some((lang) => primaryOf(lang).trim() === "")
  const identical = entryLanguages.some(
    (lang) =>
      lang !== ENGLISH && primaryOf(lang).trim() !== "" && enPrimary.trim() !== "" && primaryOf(lang) === enPrimary,
  )
  return { ...base, missing, identical }
}

export function documentFor(model: TextsModel, card: PageCard & { kind: "document" }): Document {
  return model.drafts[documentId(card.view.declaration)] ?? documentOf(card.view)
}
