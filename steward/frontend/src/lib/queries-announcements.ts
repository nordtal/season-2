import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query"

import {
  api,
  type AnnouncementCancelRequest,
  type AnnouncementCancelled,
  type AnnouncementCreated,
  type AnnouncementDraft,
  type AnnouncementEditRequest,
  type AnnouncementInspectRequest,
  type AnnouncementList,
  type AnnouncementRemoval,
  type AnnouncementSchedule,
  type AnnouncementSendRequest,
  type AnnouncementTemplateCreated,
  type AnnouncementTemplateDraft,
  type AnnouncementView,
  type AnnouncementsAsked,
} from "@/lib/api"
import { live } from "@/lib/live"
import { keys } from "@/lib/query-keys"

/** The drafts, sent announcements, saved templates, default channels and inline template document. */
export function useAnnouncements(enabled = true) {
  return useQuery({
    queryKey: keys.announcements,
    queryFn: () => api<AnnouncementList>("/api/announcements"),
    ...live("ANNOUNCEMENTS", "REQUESTS", "CONTENT"),
    enabled,
  })
}

/** One announcement by id, including its delivery receipts after removal. */
export function useAnnouncementReceipt(id: number | undefined, enabled = true) {
  return useQuery({
    queryKey: keys.announcement(id ?? 0),
    queryFn: () => api<AnnouncementView>(`/api/announcements/${id}`),
    ...live("ANNOUNCEMENTS", "REQUESTS", "CONTENT"),
    enabled: enabled && id !== undefined,
    retry: false,
  })
}

function useAnnouncementWrite<T, V>(write: (variables: V) => Promise<T>) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: write,
    onSettled: () => {
      void client.invalidateQueries({ queryKey: keys.announcements })
      void client.invalidateQueries({ queryKey: keys.translationBlocks })
    },
  })
}

export function useCreateAnnouncement() {
  return useAnnouncementWrite((draft: AnnouncementDraft) =>
    api<AnnouncementCreated>("/api/announcements", { method: "POST", body: draft }),
  )
}

type AnnouncementRevision = { id: number; revision: string }

function ifMatch(revision: string) {
  return { "If-Match": revision }
}

/** Saves a draft and returns the revision written by this request. */
export function useSaveAnnouncement() {
  return useAnnouncementWrite(async ({ id, draft, revision }: AnnouncementRevision & { draft: AnnouncementDraft }) => {
    let saved = revision
    await api<void>(`/api/announcements/${id}`, {
      method: "PUT",
      body: draft,
      headers: ifMatch(revision),
      onHeaders: (headers) => {
        saved = headers.get("ETag")?.replace(/^"|"$/g, "") ?? saved
      },
    })
    return saved
  })
}

/**
 * Approves an immutable live PATCH on Discord (202) and resolves immediately so editing, testing and concurrent
 * approvals stay responsive while outcomes arrive over the live topic.
 */
export function useEditSentAnnouncement() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: async ({ id, request, revision }: AnnouncementRevision & { request: AnnouncementEditRequest }) =>
      api<AnnouncementsAsked>(`/api/announcements/${id}/edit`, {
        method: "POST",
        body: request,
        headers: ifMatch(revision),
      }),
    onSettled: () => {
      void client.invalidateQueries({ queryKey: keys.announcements })
      void client.invalidateQueries({ queryKey: ["journal"] })
    },
  })
}

/** Requests a fresh Discord readback on posted targets of an announcement (202). */
export function useInspectAnnouncement() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: ({ id, languages }: { id: number } & AnnouncementInspectRequest) =>
      api<void>(`/api/announcements/${id}/inspect`, {
        method: "POST",
        body: languages && languages.length > 0 ? { languages } : undefined,
      }),
    onSettled: () => {
      void client.invalidateQueries({ queryKey: keys.announcements })
    },
  })
}

/** Withdraws unclaimed queued per-language sends before the Discord bot claims them. */
export function useCancelAnnouncement() {
  return useAnnouncementWrite(({ id, revision, languages }: AnnouncementRevision & AnnouncementCancelRequest) =>
    api<AnnouncementCancelled>(`/api/announcements/${id}/cancel`, {
      method: "POST",
      body: languages && languages.length > 0 ? { languages } : undefined,
      headers: ifMatch(revision),
    }),
  )
}

/** Removes an announcement draft after confirming its per-language consequences. */
export function useDeleteAnnouncement() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: ({ id, revision, removal }: AnnouncementRevision & { removal?: AnnouncementRemoval }) =>
      api<void>(`/api/announcements/${id}`, {
        method: "DELETE",
        body: removal,
        headers: ifMatch(revision),
      }),
    onSettled: () => {
      void client.invalidateQueries({ queryKey: keys.announcements })
      void client.invalidateQueries({ queryKey: keys.translationBlocks })
      void client.invalidateQueries({ queryKey: ["journal"] })
    },
  })
}

export function useDuplicateAnnouncement() {
  return useAnnouncementWrite((id: number) =>
    api<AnnouncementCreated>(`/api/announcements/${id}/duplicate`, { method: "POST" }),
  )
}

export function useScheduleAnnouncement() {
  return useAnnouncementWrite(
    async ({ id, schedule, revision }: AnnouncementRevision & { schedule: AnnouncementSchedule }) => {
      let saved: string | undefined
      await api<void>(`/api/announcements/${id}/schedule`, {
        method: "PUT",
        body: schedule,
        headers: ifMatch(revision),
        onHeaders: (headers) => {
          saved = headers.get("ETag")?.replace(/^"|"$/g, "") ?? undefined
        },
      })
      return saved
    },
  )
}

export function useCreateAnnouncementTemplate() {
  return useAnnouncementWrite((draft: AnnouncementTemplateDraft) =>
    api<AnnouncementTemplateCreated>("/api/announcement-templates", { method: "POST", body: draft }),
  )
}

export function useSaveAnnouncementTemplate() {
  return useAnnouncementWrite(({ id, draft, revision }: AnnouncementRevision & { draft: AnnouncementTemplateDraft }) =>
    api<void>(`/api/announcement-templates/${id}`, { method: "PUT", body: draft, headers: ifMatch(revision) }),
  )
}

export function useDeleteAnnouncementTemplate() {
  return useAnnouncementWrite(({ id, revision }: AnnouncementRevision) =>
    api<void>(`/api/announcement-templates/${id}`, { method: "DELETE", headers: ifMatch(revision) }),
  )
}

/**
 * Queues an announcement send, or posts open languages again, and resolves as soon as Steward accepts the request.
 * Per-language delivery outcomes and failures arrive through live announcement queries.
 */
export function useSendAnnouncement() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: async ({ id, revision, languages }: AnnouncementRevision & AnnouncementSendRequest) =>
      api<AnnouncementsAsked>(`/api/announcements/${id}/send`, {
        method: "POST",
        body: languages && languages.length > 0 ? { languages } : undefined,
        headers: ifMatch(revision),
      }),
    onSettled: () => {
      void client.invalidateQueries({ queryKey: keys.announcements })
      void client.invalidateQueries({ queryKey: keys.translationBlocks })
      void client.invalidateQueries({ queryKey: ["journal"] })
    },
  })
}
