import type { UseNavigateResult } from "@tanstack/react-router"

import type { ConfigLocation } from "@/lib/api"
import { requestFieldJump } from "@/lib/field-jump"
import { fieldId } from "@/lib/setting-groups"
import { topicFile, topicOfField, topicOfGroup, type SettingPage, type SettingsTopic } from "@/lib/settings-registry"
import { t } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"

/** The service under which the network's own settings are published. Every process reads them. */
export const NETWORK = "network"

/** The service whose Settings tab lists the network's settings too. */
export const NETWORK_PAGE = "proxy"

type Field = { field?: string }

/** The one place that edits a setting group or one of its fields: an operational page, or a service's Settings tab. */
export type SettingTarget =
  | { label: string; to: "/npcs"; search: { tab: "defaults" } & Field }
  | { label: string; to: "/payments"; search: { tab: "settings" } & Field }
  | { label: string; to: "/operations"; search: { tab: "storage" } & Field }
  | { label: string; to: "/journal"; search: { tab: "alerts" } & Field }
  | { label: string; to: "/network"; search: { tab: "settings"; file: string } & Field }
  | { label: string; to: "/system"; search: { tab: "settings"; file: string } & Field }
  | {
      label: string
      to: "/services/$name"
      params: { name: string }
      search: { tab: "settings"; file: string } & Field
    }

function withField<T extends object>(search: T, field: string | undefined): T & Field {
  return field ? { ...search, field } : search
}

function pageTarget(page: SettingPage, field: string | undefined): SettingTarget {
  if (page === "npcs") {
    return {
      label: t("steward.shell.page", { page }),
      to: "/npcs",
      search: withField({ tab: "defaults" as const }, field),
    }
  }
  if (page === "payments") {
    return {
      label: t("steward.shell.page", { page }),
      to: "/payments",
      search: withField({ tab: "settings" as const }, field),
    }
  }
  if (page === "journal") {
    return {
      label: t("steward.shell.page", { page }),
      to: "/journal",
      search: withField({ tab: "alerts" as const }, field),
    }
  }
  return {
    label: t("steward.shell.page", { page: "operations" }),
    to: "/operations",
    search: withField({ tab: "storage" as const }, field),
  }
}

function serviceTarget(service: string, file: string, field: string | undefined): SettingTarget {
  const search = withField({ tab: "settings" as const, file }, field)
  if (service === NETWORK || service === NETWORK_PAGE) {
    return { label: t("steward.shell.page", { page: "network" }), to: "/network", search }
  }
  if (service === "steward" || service === "steward-agent") {
    return { label: t("steward.shell.page", { page: "system" }), to: "/system", search }
  }
  return { label: serviceTitle(service), to: "/services/$name", params: { name: service }, search }
}

/** Returns where a settings topic lives without focusing an individual field. */
export function topicHome(topic: SettingsTopic): SettingTarget {
  if (topic.home) return pageTarget(topic.home, undefined)
  return serviceTarget(topic.service || "steward", topicFile(topic.id), undefined)
}

/** Returns where a setting group, or one field of it, is edited, with the control to focus. */
export function settingHome(location: ConfigLocation, fieldPath?: string): SettingTarget {
  const field = fieldPath ? fieldId(location.path, fieldPath) : undefined
  const topic = fieldPath ? topicOfField(location.path, fieldPath) : topicOfGroup(location.path)
  if (topic?.home) return pageTarget(topic.home, field)
  const service = location.service || "steward"
  return serviceTarget(service, topic ? topicFile(topic.id) : location.path, field)
}

/** Opens a setting's home, and jumps to its control again when the page already shows it. */
export function openSettingHome(navigate: UseNavigateResult<string>, target: SettingTarget): void {
  requestFieldJump()
  switch (target.to) {
    case "/npcs":
      void navigate({ to: target.to, search: target.search })
      return
    case "/payments":
      void navigate({ to: target.to, search: target.search })
      return
    case "/operations":
      void navigate({ to: target.to, search: target.search })
      return
    case "/journal":
      void navigate({ to: target.to, search: target.search })
      return
    case "/network":
      void navigate({ to: target.to, search: target.search })
      return
    case "/system":
      void navigate({ to: target.to, search: target.search })
      return
    case "/services/$name":
      void navigate({ to: target.to, params: target.params, search: target.search })
  }
}

export { homeSearch } from "@/lib/route-search"
