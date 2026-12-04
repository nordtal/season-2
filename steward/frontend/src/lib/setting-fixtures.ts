import type { ConfigChoiceLabels, ConfigDocument, ConfigEnvOverride, ConfigLocation } from "@/lib/api"
import { leafPaths, settingGroup, valueAt, type GroupId } from "@/lib/setting-groups"
import type { JsonObject } from "@/lib/setting-rules"

/** A group's document as Steward answers it, holding the group's defaults with `values` over them. */
export function documentOf(
  id: GroupId,
  values: JsonObject = {},
  revision = "r1",
  extra?: {
    environment?: string[]
    environmentOverrides?: Record<string, ConfigEnvOverride>
    overriddenPaths?: string[]
    choiceLabels?: Record<string, ConfigChoiceLabels>
  },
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
    overriddenPaths:
      extra?.overriddenPaths ?? leafPaths(group.schema).filter((path) => valueAt(values, path) !== undefined),
    environment: extra?.environment ?? [],
    environmentOverrides: extra?.environmentOverrides ?? {},
    choiceLabels: extra?.choiceLabels,
  }
}

/** A group as the group list answers it, with `overrides` as its changed values and `environment` as env-pinned paths. */
export function locationOf(
  id: GroupId,
  overrides: Record<string, unknown> = {},
  environment: string[] = [],
  environmentOverrides: Record<string, ConfigEnvOverride> = {},
): ConfigLocation {
  const group = settingGroup(id)
  return {
    service: group.service,
    name: group.name,
    path: id,
    label: group.name,
    live: group.live,
    readable: true,
    writable: true,
    overrides,
    environment,
    environmentOverrides,
  }
}
