import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query"

import {
  api,
  type AnnouncementCreated,
  type AnnouncementDraft,
  type AnnouncementList,
  type AnnouncementSchedule,
  type AnnouncementTemplateCreated,
  type AnnouncementTemplateDraft,
  type AnnouncementsAsked,
} from "@/lib/api"
import { live } from "@/lib/live"
import { doneRun } from "@/lib/queries-commands"
import { keys } from "@/lib/query-keys"

/** The drafts, sent announcements, saved templates, default channels and inline template document. */
export function useAnnouncements(enabled = true) {
  return useQuery({
    queryKey: keys.announcements,
    queryFn: () => api<AnnouncementList>("/api/announcements"),
    ...live("ANNOUNCEMENTS", "REQUESTS"),
    enabled,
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

/** Saves a draft (204). */
export function useSaveAnnouncement() {
  return useAnnouncementWrite(({ id, draft }: { id: number; draft: AnnouncementDraft }) =>
    api<void>(`/api/announcements/${id}`, { method: "PUT", body: draft }),
  )
}

/** Edits a sent announcement in place on Discord (202) and awaits every channel edit. */
export function useEditSentAnnouncement() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: async ({ id, draft }: { id: number; draft: AnnouncementDraft }) => {
      const asked = await api<AnnouncementsAsked>(`/api/announcements/${id}/edit`, {
        method: "POST",
        body: draft,
      })
      void client.invalidateQueries({ queryKey: keys.announcements })
      const runs = await Promise.allSettled(Object.values(asked.ids).map((line) => doneRun(client, line)))
      const failed = runs.find((run) => run.status === "rejected")
      if (failed) throw failed.reason
    },
    onSettled: () => {
      void client.invalidateQueries({ queryKey: keys.announcements })
      void client.invalidateQueries({ queryKey: ["journal"] })
    },
  })
}

export function useDeleteAnnouncement() {
  return useAnnouncementWrite((id: number) => api<void>(`/api/announcements/${id}`, { method: "DELETE" }))
}

export function useDuplicateAnnouncement() {
  return useAnnouncementWrite((id: number) =>
    api<AnnouncementCreated>(`/api/announcements/${id}/duplicate`, { method: "POST" }),
  )
}

export function useScheduleAnnouncement() {
  return useAnnouncementWrite(({ id, schedule }: { id: number; schedule: AnnouncementSchedule }) =>
    api<void>(`/api/announcements/${id}/schedule`, { method: "PUT", body: schedule }),
  )
}

export function useCreateAnnouncementTemplate() {
  return useAnnouncementWrite((draft: AnnouncementTemplateDraft) =>
    api<AnnouncementTemplateCreated>("/api/announcement-templates", { method: "POST", body: draft }),
  )
}

export function useSaveAnnouncementTemplate() {
  return useAnnouncementWrite(({ id, draft }: { id: number; draft: AnnouncementTemplateDraft }) =>
    api<void>(`/api/announcement-templates/${id}`, { method: "PUT", body: draft }),
  )
}

export function useDeleteAnnouncementTemplate() {
  return useAnnouncementWrite((id: number) => api<void>(`/api/announcement-templates/${id}`, { method: "DELETE" }))
}

/**
 * Sends an announcement, or posts again the languages a send could not post, and waits until the bot answered each.
 * It fails with the reason of the first language the bot did not post.
 */
export function useSendAnnouncement() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: async (id: number) => {
      const asked = await api<AnnouncementsAsked>(`/api/announcements/${id}/send`, { method: "POST" })
      void client.invalidateQueries({ queryKey: keys.announcements })
      const runs = await Promise.allSettled(Object.values(asked.ids).map((line) => doneRun(client, line)))
      const failed = runs.find((run) => run.status === "rejected")
      if (failed) throw failed.reason
    },
    onSettled: () => {
      void client.invalidateQueries({ queryKey: keys.announcements })
      void client.invalidateQueries({ queryKey: keys.translationBlocks })
      void client.invalidateQueries({ queryKey: ["journal"] })
    },
  })
}
