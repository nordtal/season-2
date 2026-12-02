import { DIALOGUE_FILE, NETWORK, NETWORK_PAGE } from "@/components/steward/settings"
import type { ConfigLocation } from "@/lib/api"
import { fieldId } from "@/lib/setting-groups"
import { topicFile, topicOfGroup } from "@/lib/settings-registry"
import { t } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"

export type SettingTarget =
  | { label: string; to: "/npcs"; search: { tab: "defaults"; field?: string } }
  | { label: string; to: "/network"; search: { tab: "settings"; file: string; field?: string } }
  | { label: string; to: "/system"; search: { tab: "settings"; file: string; field?: string } }
  | {
      label: string
      to: "/services/$name"
      params: { name: string }
      search: { tab: "settings"; file: string; field?: string }
    }

export type EmbeddedHome = { label: string; hash: string } & (
  | { to: "/payments" | "/journal"; search?: never }
  | { to: "/operations"; search: { tab: "storage" } }
)

/** Returns the operational pages that also embed controls for `groupPath`. */
export function embeddedHomes(groupPath: string): EmbeddedHome[] {
  if (groupPath === "network/prices") {
    return [{ label: t("steward.shell.page", { page: "payments" }), to: "/payments", hash: "prices" }]
  }
  if (groupPath === "network/backup") {
    return [
      {
        label: t("steward.shell.page", { page: "operations" }),
        to: "/operations",
        search: { tab: "storage" },
        hash: "backup-settings",
      },
    ]
  }
  if (groupPath === "steward/steward") {
    return [
      {
        label: t("steward.shell.page", { page: "operations" }),
        to: "/operations",
        search: { tab: "storage" },
        hash: "update-schedule",
      },
      { label: t("steward.shell.page", { page: "payments" }), to: "/payments", hash: "prices" },
    ]
  }
  if (groupPath === "steward/alerts") {
    return [{ label: t("steward.shell.page", { page: "journal" }), to: "/journal", hash: "alert-thresholds" }]
  }
  return []
}

/** Returns the route, label and default settings file (and optional field) that open a setting group or field. */
export function settingHome(location: ConfigLocation, fieldPath?: string): SettingTarget {
  const field = fieldPath ? fieldId(location.path, fieldPath) : undefined
  if (location.path === DIALOGUE_FILE) {
    return { label: t("steward.shell.page", { page: "npcs" }), to: "/npcs", search: { tab: "defaults", field } }
  }
  const service = location.service || "steward"
  const topic = topicOfGroup(location.path)
  const file = topic ? topicFile(topic.id) : location.path
  const search = field ? { tab: "settings" as const, file, field } : { tab: "settings" as const, file }
  if (location.path === "network/backup") {
    return {
      label: t("steward.shell.page", { page: "system" }),
      to: "/system",
      search,
    }
  }
  if (service === NETWORK || service === NETWORK_PAGE) {
    return {
      label: t("steward.shell.page", { page: "network" }),
      to: "/network",
      search,
    }
  }
  if (service === "steward" || service === "steward-agent") {
    return {
      label: t("steward.shell.page", { page: "system" }),
      to: "/system",
      search,
    }
  }
  return {
    label: serviceTitle(service),
    to: "/services/$name",
    params: { name: service },
    search,
  }
}
