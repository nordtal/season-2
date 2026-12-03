import type {
  Document,
  DocumentDeclaration,
  DocumentList,
  DocumentPart,
  DocumentValue,
  DocumentView,
  MessageArg,
  MessageText,
} from "@/lib/api"
import { ENGLISH, type Language } from "@/lib/message-text"

/** One card of the Translations page: a document or a text of a bundle. */
export type PageCard = { kind: "document"; view: DocumentView } | { kind: "text"; text: MessageText }

/** A text of a document: one source per language, or the versions of which one shows at random. */
export type DocumentText = Record<string, string | string[]>

/** Reads one saved document's new revision from the response. */
export function revisionOfDocument(list: DocumentList, declaration: DocumentDeclaration): string | undefined {
  return list.documents.find(
    (item) => item.declaration.namespace === declaration.namespace && item.declaration.name === declaration.name,
  )?.revision
}

/** Returns the document as the bot draws it: the admin's, else the packaged one. */
export function documentOf(view: DocumentView): Document {
  return view.written ?? view.packaged
}

export function documentId(declaration: DocumentDeclaration): string {
  return `${declaration.namespace}/${declaration.name}`
}

function roleOf(name: string): string {
  const dot = name.indexOf(".")
  return dot < 0 ? name : name.slice(0, dot)
}

/** Merges an entry's local placeholders with the top-level globals, skipping any global role shadowed locally. */
export function withGlobalArgs(args: readonly MessageArg[], globals: readonly MessageArg[] = []): MessageArg[] {
  if (globals.length === 0) return [...args]
  const localRoles = new Set(args.filter((arg) => !arg.action && !arg.global).map((arg) => roleOf(arg.name)))
  const seen = new Set(args.map((arg) => arg.name))
  return [...args, ...globals.filter((arg) => !seen.has(arg.name) && !localRoles.has(roleOf(arg.name)))]
}

/** Merges a document's local values, button slot labels and non-shadowed globals into one lookup map. */
export function documentNamed(
  view: DocumentView,
  globals: Record<string, DocumentValue> = {},
): Record<string, DocumentValue> {
  const local: Record<string, DocumentValue> = { ...view.declaration.values, ...view.slotLabels }
  const localRoles = new Set(Object.keys(local).map(roleOf))
  for (const [name, value] of Object.entries(globals)) {
    if (!(name in local) && !localRoles.has(roleOf(name))) {
      local[name] = value
    }
  }
  return local
}

/** Returns every text the document shows, each as its versions in every language. */
export function textsOf(document: Document): DocumentText[] {
  return document.parts.flatMap(textsOfPart)
}

function textsOfPart(part: DocumentPart): DocumentText[] {
  return [
    ...(part.lines ?? []).map((line) => line.text),
    ...[part.button, ...(part.items ?? [])].flatMap((item) =>
      item ? [item.label, item.placeholder, item.option].filter((text) => text !== undefined) : [],
    ),
    ...(part.parts ?? []).flatMap(textsOfPart),
  ]
}

/** Returns the languages the document's texts are written in, English first. */
export function languagesOf(document: Document): Language[] {
  const found = new Set(textsOf(document).flatMap((text) => Object.keys(text)))
  return [ENGLISH, ...[...found].filter((language) => language !== ENGLISH).toSorted()]
}

/** The service a document's order follows: the first of its services in the filter's order. */
function firstService(view: DocumentView): string {
  return view.services.toSorted()[0] ?? ""
}

/**
 * Returns the documents of `service`, or all of them (excluding `discord/announcement`, which lives under
 * Announcements), then each of `texts` as a card of its own. Within an area a document several servers share comes
 * first, then each server's own in the order of the service filter.
 */
export function pageCards(texts: readonly MessageText[], views: readonly DocumentView[], service?: string): PageCard[] {
  const shown = views.filter(
    (view) =>
      !(view.declaration.namespace === "discord" && view.declaration.name === "announcement") &&
      (service === undefined || view.services.includes(service)),
  )
  const areas = [...new Set(shown.map((view) => view.declaration.area))]
  return [
    ...shown
      .toSorted(
        (a, b) =>
          areas.indexOf(a.declaration.area) - areas.indexOf(b.declaration.area) ||
          Number(b.services.length > 1) - Number(a.services.length > 1) ||
          firstService(a).localeCompare(firstService(b)),
      )
      .map((view) => ({ kind: "document" as const, view })),
    ...texts.map((text) => ({ kind: "text" as const, text })),
  ]
}
