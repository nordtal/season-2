import { DIALOGUE_FILE, NETWORK, NETWORK_PAGE } from "@/components/steward/settings"
import type { ConfigLocation } from "@/lib/api"
import { topicFile, topicOfGroup } from "@/lib/settings-registry"
import { t } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"

export type SettingTarget =
  | { label: string; to: "/npcs" }
  | { label: string; to: "/network"; search: { tab: "settings"; file: string } }
  | { label: string; to: "/system"; search: { tab: "settings"; file: string } }
  | { label: string; to: "/services/$name"; params: { name: string }; search: { tab: "settings"; file: string } }

/** Returns the route, label and default settings file that open a setting group. */
export function settingHome(location: ConfigLocation): SettingTarget {
  if (location.path === DIALOGUE_FILE) {
    return { label: t("steward.shell.page", { page: "npcs" }), to: "/npcs" }
  }
  const service = location.service || "steward"
  const topic = topicOfGroup(location.path)
  const file = topic ? topicFile(topic.id) : location.path
  if (location.path === "network/backup") {
    return {
      label: t("steward.shell.page", { page: "system" }),
      to: "/system",
      search: { tab: "settings", file },
    }
  }
  if (service === NETWORK || service === NETWORK_PAGE) {
    return {
      label: t("steward.shell.page", { page: "network" }),
      to: "/network",
      search: { tab: "settings", file },
    }
  }
  if (service === "steward" || service === "steward-agent") {
    return {
      label: t("steward.shell.page", { page: "system" }),
      to: "/system",
      search: { tab: "settings", file },
    }
  }
  return {
    label: serviceTitle(service),
    to: "/services/$name",
    params: { name: service },
    search: { tab: "settings", file },
  }
}
