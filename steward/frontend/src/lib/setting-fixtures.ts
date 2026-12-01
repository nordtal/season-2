import type { ConfigChoiceLabels, ConfigDocument } from "@/lib/api"
import { settingGroup, type GroupId } from "@/lib/setting-groups"
import type { JsonObject } from "@/lib/setting-rules"

/** A group's document as Steward answers it, holding the group's defaults with `values` over them. */
export function documentOf(
  id: GroupId,
  values: JsonObject = {},
  revision = "r1",
  extra?: { environment?: string[]; overriddenPaths?: string[]; choiceLabels?: Record<string, ConfigChoiceLabels> },
): ConfigDocument {
  const group = settingGroup(id)
  return {
    service: group.service,
    name: group.name,
    path: id,
    label: group.name,
    live: group.live,
    readable: true,
    writable: true,
    revision,
    values: { ...structuredClone(group.defaults), ...values },
    overriddenPaths: extra?.overriddenPaths ?? Object.keys(values),
    environment: extra?.environment ?? [],
    choiceLabels: extra?.choiceLabels,
  }
}
