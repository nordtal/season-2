import {
  keepPreviousData,
  type QueryClient,
  useIsMutating,
  useMutation,
  useQueries,
  useQuery,
  useQueryClient,
} from "@tanstack/react-query"

import {
  api,
  ApiError,
  shapedAs,
  isGlyphInfoList,
  type ConfigBatchSaved,
  type ConfigChanges,
  type ConfigDocument,
  type ConfigGroupSaveRequest,
  type ConfigSaved,
  type ConfigLocation,
  type SystemEnvironment,
  type Document,
  type DocumentDeclaration,
  type DocumentDrawing,
  type DocumentList,
  type AnnouncementList,
  type DocumentVersion,
  type Uploaded,
  type MessageChanges,
  type MessageSaveResult,
  type MessageTexts,
  type MessageVersion,
  type MessageExamples,
  type MessageSyntax,
  type MessageFallback,
  type MessageProblem,
  type AdminBlock,
  type AdminBlockDraft,
  type Evaluation,
  type BlockVersion,
  type Catalog,
  type TranslationHit,
  type PluginFiles,
  type PluginFileSaved,
  type PluginFileView,
  type GameData,
} from "@/lib/api"
import { TEMPLATE, templateOf } from "@/lib/announcements"
import { live } from "@/lib/live"
import { registerPackWatch } from "@/lib/pack-watch"
import type { Json } from "@/lib/setting-rules"
import { SECOND, keys } from "@/lib/query-keys"
import { useDebounced } from "@/lib/use-debounced"

export function useConfigs(enabled = true) {
  return useQuery({
    queryKey: keys.configs,
    queryFn: () => api<ConfigLocation[]>("/api/setting-groups"),
    ...live("SETTINGS"),
    enabled,
  })
}

export function configDocumentOptions(file: string) {
  return {
    queryKey: keys.config(file),
    queryFn: () => api<ConfigDocument>(`/api/setting-groups/${encodePath(file)}`),
    ...live("SETTINGS"),
  }
}

export function useConfig(file: string, enabled = true) {
  return useQuery({
    ...configDocumentOptions(file),
    enabled: enabled && Boolean(file),
  })
}

function encodePath(file: string): string {
  return file.split("/").map(encodeURIComponent).join("/")
}

function invalidateRestartPending(client: QueryClient, services: Iterable<string>) {
  const unique = new Set(services)
  if (unique.size === 0) return
  void client.invalidateQueries({ queryKey: keys.services })
  if (unique.has("network")) {
    void client.invalidateQueries({ queryKey: ["service"] })
    return
  }
  for (const service of unique) {
    void client.invalidateQueries({ queryKey: keys.service(service) })
  }
}

/** A save against an older revision is answered with 409 and does not overwrite. */
export function useSaveConfig(file: string) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: ({
      revision,
      changes,
      counterpartRevision,
    }: {
      revision: string
      changes: ConfigChanges | Record<string, Json>
      counterpartRevision?: string
    }) =>
      api<ConfigSaved>(`/api/setting-groups/${encodePath(file)}`, {
        method: "PUT",
        body: counterpartRevision ? { revision, changes, counterpartRevision } : { revision, changes },
      }),
    onSuccess: (saved) => {
      client.setQueryData(keys.config(file), saved.document)
      if (saved.packWatch) registerPackWatch(saved.packWatch)
      // The group list carries each group's changed values, which the save just changed.
      void client.invalidateQueries({ queryKey: keys.configs })
      void client.invalidateQueries({ queryKey: keys.schedule })
      if (saved.reload.status === "RESTART_REQUIRED") {
        invalidateRestartPending(client, [saved.document.service])
      }
      if (file === "smp/milestones" || file === "smp/custom-border") {
        void client.invalidateQueries({ queryKey: keys.milestonesEditor })
        void client.invalidateQueries({ queryKey: keys.smpTrack })
      }
    },
    onError: (failure) => {
      /** A 409 means that the cached copy is stale, so the group is read again. */
      if (failure instanceof ApiError && failure.status === 409) {
        void client.invalidateQueries({ queryKey: keys.config(file) })
        if (file === "smp/milestones" || file === "smp/custom-border") {
          void client.invalidateQueries({ queryKey: keys.milestonesEditor })
        }
      }
    },
  })
}

/** Saves several groups atomically in one transaction. A 409 refreshes every group in the batch. */
export function useSaveConfigBatch() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: (groups: ConfigGroupSaveRequest[]) =>
      api<ConfigBatchSaved>("/api/setting-groups", {
        method: "PUT",
        body: { groups },
      }),
    onSuccess: (saved) => {
      for (const item of saved.groups) {
        client.setQueryData(keys.config(item.document.path), item.document)
      }
      if (saved.packWatch) registerPackWatch(saved.packWatch)
      void client.invalidateQueries({ queryKey: keys.configs })
      void client.invalidateQueries({ queryKey: keys.schedule })
      invalidateRestartPending(
        client,
        saved.groups.filter((item) => item.reload.status === "RESTART_REQUIRED").map((item) => item.document.service),
      )
      if (
        saved.groups.some(
          (item) => item.document.path === "smp/milestones" || item.document.path === "smp/custom-border",
        )
      ) {
        void client.invalidateQueries({ queryKey: keys.milestonesEditor })
        void client.invalidateQueries({ queryKey: keys.smpTrack })
      }
    },
    onError: (failure, groups) => {
      if (failure instanceof ApiError && failure.status === 409) {
        for (const item of groups) {
          void client.invalidateQueries({ queryKey: keys.config(`${item.service}/${item.name}`) })
        }
        if (
          groups.some((item) => item.service === "smp" && (item.name === "milestones" || item.name === "custom-border"))
        ) {
          void client.invalidateQueries({ queryKey: keys.milestonesEditor })
        }
      }
    },
  })
}

/** Read-only deploy constants and configured flags for Steward's environment-only secrets. */
export function useSystemEnvironment(enabled = true) {
  return useQuery({
    queryKey: ["system-environment"] as const,
    queryFn: () => api<SystemEnvironment>("/api/system/environment"),
    staleTime: 5 * 60 * SECOND,
    enabled,
  })
}

function pluginFilesPath(service: string): string {
  return `/api/services/${encodeURIComponent(service)}/plugin-files`
}

function pluginFilePath(service: string, plugin: string, path: string): string {
  const query = new URLSearchParams({ plugin, path })
  return `/api/services/${encodeURIComponent(service)}/plugin-file?${query}`
}

/** A 404 means no plugins folder. Every other failure gets one retry. */
export function retryUnless404(count: number, error: Error): boolean {
  return !(error instanceof ApiError && error.status === 404) && count < 1
}

export function usePluginFiles(service: string, enabled = true) {
  return useQuery({
    queryKey: keys.pluginFiles(service),
    queryFn: () => api<PluginFiles>(pluginFilesPath(service)),
    ...live("RUNS"),
    retry: retryUnless404,
    enabled,
  })
}

export function usePluginFilesOf(services: string[], enabled: boolean) {
  return useQueries({
    queries: services.map((service) => ({
      queryKey: keys.pluginFiles(service),
      queryFn: () => api<PluginFiles>(pluginFilesPath(service)),
      staleTime: 5 * 60 * SECOND,
      retry: retryUnless404,
      enabled,
    })),
  })
}

export function usePluginFile(service: string, plugin: string, path: string) {
  return useQuery({
    queryKey: keys.pluginFile(service, plugin, path),
    queryFn: () => api<PluginFileView>(pluginFilePath(service, plugin, path)),
  })
}

/** The whole text or the form's changes. A save against an older revision is answered with 409 and does not overwrite. */
export function useSavePluginFile(service: string, plugin: string, path: string) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: (edit: { revision: string; changes?: ConfigChanges; text?: string }) =>
      api<PluginFileSaved>(pluginFilePath(service, plugin, path), { method: "PUT", body: edit }),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: keys.pluginFiles(service) })
      invalidateRestartPending(client, [service])
    },
    onError: (failure) => {
      if (failure instanceof ApiError && failure.status === 409) {
        void client.invalidateQueries({ queryKey: keys.pluginFile(service, plugin, path) })
      }
    },
  })
}

export function useMessageTexts(enabled = true) {
  return useQuery({
    queryKey: keys.messageTexts,
    queryFn: () => api<MessageTexts>("/api/messages"),
    enabled,
  })
}

/** Every packaged and admin building block with its parameters and rendered examples. */
export function useTranslationBlocks(enabled = true) {
  return useQuery({
    queryKey: keys.translationBlocks,
    queryFn: () => api<Catalog>("/api/translation-blocks"),
    staleTime: 60 * SECOND,
    ...live("CONTENT", "NPCS", "ANNOUNCEMENTS"),
    enabled,
  })
}

/** Creates or updates an admin building block (`snippets.*`) and refreshes the catalog and text caches. */
export function useSaveTranslationBlock() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: ({ key, draft, revision }: { key: string; draft: AdminBlockDraft; revision?: string }) =>
      api<Catalog>(`/api/translation-blocks/${encodeURIComponent(key)}`, {
        method: "PUT",
        body: draft,
        headers: revision ? { "If-Match": revision } : undefined,
      }),
    onSuccess: (catalog, { key }) => {
      client.setQueryData(keys.translationBlocks, catalog)
      void client.invalidateQueries({ queryKey: keys.blockVersions(key) })
      void client.invalidateQueries({ queryKey: keys.messageTexts })
      void client.invalidateQueries({ queryKey: keys.documents })
    },
  })
}

/** Deletes an unused admin building block (`snippets.*`) and refreshes the catalog. */
export function useDeleteTranslationBlock() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: ({ key, revision }: { key: string; revision: string }) =>
      api<Catalog>(`/api/translation-blocks/${encodeURIComponent(key)}`, {
        method: "DELETE",
        headers: { "If-Match": revision },
      }),
    onSuccess: (catalog, { key }) => {
      client.setQueryData(keys.translationBlocks, catalog)
      void client.invalidateQueries({ queryKey: keys.blockVersions(key) })
    },
  })
}

/** Every saved version of an admin building block, newest first. */
export function useTranslationBlockVersions(key: string, enabled: boolean) {
  return useQuery({
    queryKey: keys.blockVersions(key),
    queryFn: () => api<BlockVersion[]>(`/api/translation-blocks/${encodeURIComponent(key)}/versions`),
    enabled,
  })
}

/** Restores a previous version of an admin building block. */
export function useRestoreTranslationBlockVersion() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: ({ key, id, revision }: { key: string; id: number; revision: string }) =>
      api<Catalog>(`/api/translation-blocks/${encodeURIComponent(key)}/versions/${id}/restore`, {
        method: "POST",
        headers: { "If-Match": revision },
      }),
    onSuccess: (catalog, { key }) => {
      client.setQueryData(keys.translationBlocks, catalog)
      void client.invalidateQueries({ queryKey: keys.blockVersions(key) })
      void client.invalidateQueries({ queryKey: keys.messageTexts })
      void client.invalidateQueries({ queryKey: keys.documents })
    },
  })
}

/** Every saved version of a packaged message or building block in one language, newest first. */
export function useMessageVersions(bundle: string, key: string, language: string, enabled: boolean) {
  return useQuery({
    queryKey: keys.messageVersions(bundle, key, language),
    queryFn: () => {
      const query = new URLSearchParams({ bundle, key, language })
      return api<MessageVersion[]>(`/api/message-versions?${query}`)
    },
    enabled,
  })
}

/** Previews every field affected by a packaged or admin building-block edit. */
export function useMessageChanges(body: MessageChanges | { adminBlock: AdminBlock } | null) {
  const serialized = useDebounced(body ? JSON.stringify(body) : "", 300)
  const renderingRevision = useTranslationBlocks().data?.renderingRevision
  return useQuery({
    queryKey: [...keys.messageChanges(serialized), renderingRevision],
    ...live("CONTENT", "NPCS", "ANNOUNCEMENTS"),
    queryFn: () => api<Evaluation>("/api/message-changes", { method: "POST", body: JSON.parse(serialized) }),
    enabled: body !== null && serialized !== "",
    placeholderData: keepPreviousData,
  })
}

/** How long the typing pauses before the server is asked, so a word costs one search and not one per letter. */
const SEARCH_PAUSE_MS = 250

/** Every text and document the server finds for `query`, the best first. While the next answer is read, the last stays. */
export function useTranslationSearch(query: string, enabled = true) {
  const trimmed = useDebounced(query.trim(), SEARCH_PAUSE_MS)
  return useQuery({
    queryKey: keys.translationSearch(trimmed),
    queryFn: () => api<TranslationHit[]>(`/api/translation-search?query=${encodeURIComponent(trimmed)}`),
    enabled: enabled && trimmed.length > 0,
    placeholderData: keepPreviousData,
  })
}

export function useDocuments(enabled = true) {
  return useQuery({
    queryKey: keys.documents,
    queryFn: () => api<DocumentList>("/api/documents"),
    enabled,
  })
}

/** Draws a draft with the bot's renderer. While the next draft is drawn, the last drawing stays. */
export function useDocumentDrawing(
  declaration: DocumentDeclaration,
  document: Document,
  language: string,
  enabled = true,
) {
  const draft = JSON.stringify(document)
  const renderingRevision = useTranslationBlocks().data?.renderingRevision
  return useQuery({
    queryKey: [
      ...keys.documentDrawing(`${declaration.namespace}/${declaration.name}`, language, draft),
      declaration,
      renderingRevision,
    ],
    queryFn: () =>
      api<DocumentDrawing>("/api/documents/render", { method: "POST", body: { declaration, document, language } }),
    placeholderData: keepPreviousData,
    staleTime: Infinity,
    enabled,
  })
}

/** Every save of a document, the newest first. */
export function useDocumentVersions(declaration: DocumentDeclaration, enabled: boolean) {
  const path = documentPath(declaration)
  return useQuery({
    queryKey: keys.documentVersions(path),
    queryFn: () => api<DocumentVersion[]>(`/api/documents/${path}/versions`),
    enabled,
  })
}

/**
 * Saves an admin's document over the packaged one, or with `null` makes the packaged one live again. The answer replaces
 * the list, the save is a new version, and the bot edits its messages.
 */
export function useSaveDocument(declaration: DocumentDeclaration) {
  const client = useQueryClient()
  return useMutation({
    mutationKey: documentSaveKey(declaration),
    mutationFn: ({ document, revision }: { document: Document | null; revision: string }) => {
      const headers = { "If-Match": revision }
      return api<DocumentList>(
        `/api/documents/${documentPath(declaration)}`,
        document ? { method: "PUT", body: document, headers } : { method: "DELETE", headers },
      )
    },
    onSuccess: async (list) => {
      client.setQueryData(keys.documents, list)
      void client.invalidateQueries({ queryKey: keys.documentVersions(documentPath(declaration)) })
      void client.invalidateQueries({ queryKey: keys.translationBlocks })
      if (declaration.namespace === TEMPLATE.namespace && declaration.name === TEMPLATE.name) {
        const template = templateOf(list.documents)
        client.setQueryData<AnnouncementList>(keys.announcements, (current) =>
          current ? { ...current, template } : undefined,
        )
        await client.invalidateQueries({ queryKey: keys.announcements })
      }
    },
  })
}

export function useDocumentSaving(declaration: DocumentDeclaration): boolean {
  return useIsMutating({ mutationKey: documentSaveKey(declaration) }) > 0
}

function documentSaveKey(declaration: DocumentDeclaration) {
  return ["save-document", documentPath(declaration)]
}

function documentPath(declaration: DocumentDeclaration): string {
  return `${encodeURIComponent(declaration.namespace)}/${encodeURIComponent(declaration.name)}`
}

/** Stores an image and answers its `upload://` address. */
export function useUploadImage() {
  return useMutation({
    mutationFn: (file: File) => api<Uploaded>("/api/document-images", { method: "POST", body: file }),
  })
}

/** Saves overrides of any texts of any bundles at once. The answer replaces the cache entry. */
export function useSaveMessageTexts() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: (body: MessageChanges) => {
      let payload = body
      if (!body.revisions) {
        const cached = client.getQueryData<MessageTexts>(keys.messageTexts)
        if (cached?.revisions) {
          const picked: Record<string, string> = {}
          for (const bundle of Object.keys(body.changes)) {
            const revision = cached.revisions[bundle]
            if (revision) picked[bundle] = revision
          }
          if (Object.keys(picked).length > 0) payload = { ...body, revisions: picked }
        }
      }
      return api<MessageSaveResult>("/api/messages", { method: "PUT", body: payload })
    },
    onSuccess: (saved) => {
      client.setQueryData(keys.messageTexts, saved.texts)
      void client.invalidateQueries({ queryKey: keys.messageFallbacks })
      void client.invalidateQueries({ queryKey: keys.translationBlocks })
    },
  })
}

export function useMessageExamples() {
  return useQuery({
    queryKey: keys.messageExamples,
    queryFn: () => api<MessageExamples>("/api/message-examples"),
    staleTime: 5 * 60 * SECOND,
  })
}

export function useMessageSyntax() {
  return useQuery({
    queryKey: keys.messageSyntax,
    queryFn: () => api<MessageSyntax>("/api/message-syntax"),
    staleTime: Infinity,
  })
}

export function useMessageFallbacks(enabled = true) {
  return useQuery({
    queryKey: keys.messageFallbacks,
    queryFn: () => api<MessageFallback[]>("/api/message-fallbacks"),
    ...live("SETTINGS"),
    enabled,
  })
}

export function useMessageCheck(bundle: string, key: string, text: string | null) {
  const renderingRevision = useTranslationBlocks().data?.renderingRevision
  return useQuery({
    queryKey: [...keys.messageCheck(bundle, key, text ?? ""), renderingRevision],
    queryFn: () => {
      const query = new URLSearchParams({ bundle, key, text: text ?? "" })
      return api<MessageProblem[]>(`/api/message-check?${query}`)
    },
    enabled: text !== null,
    staleTime: Infinity,
    placeholderData: keepPreviousData,
  })
}

/** The resource pack's named glyphs, static files with no API call and no session. */
export function useGlyphs() {
  return useQuery({
    queryKey: keys.glyphs,
    queryFn: async () => {
      const response = await fetch("/glyphs/manifest.json")
      if (!response.ok) throw new Error(`${response.status} ${response.statusText}`)
      return shapedAs(await response.json(), isGlyphInfoList, "/glyphs/manifest.json")
    },
    staleTime: Infinity,
  })
}

/** It is about a megabyte, so only the live topic refreshes it, never a timer or a focus event. */
export function useGameData(enabled = true) {
  return useQuery({
    queryKey: keys.gameData,
    queryFn: () => api<GameData>("/api/game-data"),
    meta: { topics: ["GAME_DATA"] },
    staleTime: Infinity,
    refetchOnWindowFocus: false,
    enabled,
  })
}
