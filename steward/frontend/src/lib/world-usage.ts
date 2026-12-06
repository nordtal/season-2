import { GROUP_IDS, isJsonObject, settingGroup, type GroupId, type SettingNode } from "@/lib/setting-groups"
import type { Json, JsonObject } from "@/lib/setting-rules"
import { topicOfField, type TopicId } from "@/lib/settings-registry"

/** One saved settings place that still names a removed world. */
export type WorldUsage = {
  groupId: GroupId
  fieldPath: string
  topicId: TopicId
  count: number
  where: string
}

const USAGE_LABELS: Readonly<Record<string, { singular: string; plural: string }>> = {
  "smp/duels:arena.*.world": { singular: "Duels arena", plural: "Duels arenas" },
  "smp/duels:negotiation-area.*.world": { singular: "Duels negotiation area", plural: "Duels negotiation areas" },
  "smp/duels:fighter-start-first.world": { singular: "Duels fighter start", plural: "Duels fighter starts" },
  "smp/duels:fighter-start-second.world": { singular: "Duels fighter start", plural: "Duels fighter starts" },
  "smp/duels:exit.world": { singular: "Duels exit", plural: "Duels exits" },
  "smp/spawn:protected-areas.*.world": { singular: "Protected area", plural: "Protected areas" },
  "smp/spawn:nordtal-spawn.world": { singular: "Spawn point", plural: "Spawn points" },
  "smp/spawn-exceptions:entries.*.world": { singular: "Spawn exception", plural: "Spawn exceptions" },
  "smp/custom-border:worlds.*.world": { singular: "Custom border", plural: "Custom borders" },
  "smp/rails:spawn-station.*.world": { singular: "Spawn station", plural: "Spawn stations" },
  "smp/boards:boards.*.world": { singular: "Board", plural: "Boards" },
  "smp/wheel:wheel-blocks.*.world": { singular: "Wheel block", plural: "Wheel blocks" },
}

function labelFor(groupId: GroupId, fieldPath: string, node: SettingNode, count: number): string {
  const named = USAGE_LABELS[`${groupId}:${fieldPath}`]
  if (named) return count === 1 ? named.singular : named.plural
  return node.label || fieldPath
}

function collectWorldFields(schema: SettingNode, prefix = ""): { path: string; node: SettingNode }[] {
  const found: { path: string; node: SettingNode }[] = []
  for (const key of schema.order ?? Object.keys(schema.children ?? {})) {
    const child = schema.children?.[key]
    if (child === undefined || child.secret) continue
    const path = prefix === "" ? key : `${prefix}.${key}`
    if (child.refers?.to === "WORLD") {
      found.push({ path, node: child })
    } else if (child.kind === "MAP") {
      found.push(...collectWorldFields(child, path))
    } else if (child.kind === "LIST" && child.children !== undefined) {
      found.push(...collectWorldFields(child, `${path}.*`))
    }
  }
  return found
}

function countMatches(value: Json | undefined, segments: readonly string[], target: string): number {
  if (value === undefined || value === null) return 0
  if (segments.length === 0) return typeof value === "string" && value === target ? 1 : 0
  const [head, ...rest] = segments
  if (head === "*") {
    if (!Array.isArray(value)) return 0
    let total = 0
    for (const item of value) total += countMatches(item, rest, target)
    return total
  }
  if (!isJsonObject(value)) return 0
  return countMatches(value[head], rest, target)
}

/**
 * Pure function returning every saved SMP setting field that still names `world`, derived from the schema's `WORLD`
 * references and each group's saved values.
 */
export function findWorldUsages(world: string, savedByGroup: Partial<Record<GroupId, JsonObject>>): WorldUsage[] {
  if (world === "") return []
  const usages: WorldUsage[] = []
  for (const groupId of GROUP_IDS) {
    if (!groupId.startsWith("smp/")) continue
    const saved = savedByGroup[groupId]
    if (saved === undefined) continue
    const group = settingGroup(groupId)
    for (const { path, node } of collectWorldFields(group.schema)) {
      const count = countMatches(saved, path.split("."), world)
      if (count === 0) continue
      const topic = topicOfField(groupId, path)
      if (topic === undefined) continue
      usages.push({
        groupId,
        fieldPath: path,
        topicId: topic.id,
        count,
        where: labelFor(groupId, path, node, count),
      })
    }
  }
  return usages
}
