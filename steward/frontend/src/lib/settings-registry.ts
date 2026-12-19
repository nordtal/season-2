/**
 * Which dedicated UI edits each setting group and each of its fields, and where that UI lives.
 * `every-setting-has-a-control.test.ts` compares it with `settings.gen.json`, so a new field without a control fails
 * the build.
 */
import { isGroupId } from "@/lib/setting-groups"
import { GAME_HOME_TOPICS, GAME_SERVICE_TOPICS } from "@/lib/settings-registry/game-topics"
import { NETWORK_HOME_TOPICS, NETWORK_SERVICE_TOPICS } from "@/lib/settings-registry/network-topics"
import { PLATFORM_HOME_TOPICS, PLATFORM_SERVICE_TOPICS } from "@/lib/settings-registry/platform-topics"
import { SMP_TOPICS } from "@/lib/settings-registry/smp-topics"
import type { SettingOwner, SettingsTopic, TopicId } from "@/lib/settings-registry/types"
import { t } from "@/lib/texts"

export {
  requiresStepUp,
  SETTINGS_SECTIONS,
  STEP_UP_GROUPS,
  type SettingOwner,
  type SettingPage,
  type SettingsSection,
  type SettingsTopic,
  type TopicId,
} from "@/lib/settings-registry/types"

/** Every topic, in the order an admin reaches for it, which orders each Settings sidebar and picks its first topic. */
export const TOPICS: readonly SettingsTopic[] = [
  ...NETWORK_SERVICE_TOPICS,
  ...SMP_TOPICS,
  ...GAME_SERVICE_TOPICS,
  ...PLATFORM_SERVICE_TOPICS,
  ...NETWORK_HOME_TOPICS,
  ...PLATFORM_HOME_TOPICS,
  ...GAME_HOME_TOPICS,
]

const TOPIC_FILE = "topic:"

/** What the Settings tab's `?file=` holds while a topic is open. */
export function topicFile(topic: TopicId): string {
  return `${TOPIC_FILE}${topic}`
}

export function topicOfFile(file: string | undefined): SettingsTopic | undefined {
  return file?.startsWith(TOPIC_FILE) ? TOPICS.find((topic) => topicFile(topic.id) === file) : undefined
}

/** The first topic that edits the group `service/name`. */
export function topicOfGroup(group: string): SettingsTopic | undefined {
  return TOPICS.find((topic) => Object.hasOwn(topic.fields, group))
}

/** The topic whose exact set of setting groups matches `groupIds`, if any. */
export function topicOfGroups(groupIds: readonly string[]): SettingsTopic | undefined {
  if (groupIds.length === 0) return undefined
  const wanted = new Set(groupIds)
  return TOPICS.find((topic) => {
    const keys = Object.keys(topic.fields)
    return keys.length === wanted.size && keys.every((key) => wanted.has(key))
  })
}

/** The topic that edits `path` of `group`, matching a list's record fields through their `*` segments. */
export function topicOfField(group: string, path: string): SettingsTopic | undefined {
  if (!isGroupId(group)) return undefined
  const pattern = path.replace(/\.\d+(?=\.|$)/g, ".*")
  return (
    TOPICS.find((topic) =>
      (topic.fields[group] ?? []).some(
        (field) => field === pattern || pattern.startsWith(`${field}.`) || field.startsWith(`${pattern}.`),
      ),
    ) ?? topicOfGroup(group)
  )
}

/** The topics a service's Settings tab lists: every topic of the service without a home of its own. */
export function topicsOf(service: string): SettingsTopic[] {
  return TOPICS.filter((topic) => topic.service === service && topic.home === undefined)
}

/** The canonical owner of a settings topic. */
export function topicOwner(topic: SettingsTopic): SettingOwner {
  return topic.owner ?? "steward"
}

/** The canonical owner of `path` inside `group`, checking per-field overrides before the topic owner. */
export function fieldOwner(group: string, path: string): SettingOwner {
  if (!isGroupId(group)) return "steward"
  const topic = topicOfField(group, path)
  if (!topic) return "steward"
  const pattern = path.replace(/\.\d+(?=\.|$)/g, ".*")
  const explicit = topic.fieldOwners?.[group]
  if (explicit) {
    for (const [field, owner] of Object.entries(explicit)) {
      if (owner && (field === pattern || pattern.startsWith(`${field}.`) || field.startsWith(`${pattern}.`))) {
        return owner
      }
    }
  }
  return topicOwner(topic)
}

/** Short label for a non-Steward owner, or undefined for Steward-owned settings. */
export function ownerLabel(owner: SettingOwner): string | undefined {
  if (owner === "provisioning") return t("steward.settings-kit.owner-provisioning")
  if (owner === "repository") return t("steward.settings-kit.owner-repository")
  return undefined
}

/** Honest note explaining where a non-Steward setting lives and why it remains editable here. */
export function ownerTip(owner: SettingOwner): string | undefined {
  if (owner === "provisioning") return t("steward.settings-kit.owner-provisioning-tip")
  if (owner === "repository") return t("steward.settings-kit.owner-repository-tip")
  return undefined
}
