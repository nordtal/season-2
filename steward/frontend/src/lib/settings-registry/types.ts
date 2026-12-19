/** Types, sections and step-up metadata shared by the settings registry modules. */
import { isGroupId, type GroupId } from "@/lib/setting-groups"
import type { PlainTextKey } from "@/lib/texts"

/** Who owns a setting's canonical source: Steward by default, host provisioning, or repository release defaults. */
export type SettingOwner = "steward" | "provisioning" | "repository"

/**
 * The setting groups whose save requires a fresh security key step-up.
 * Matches `Routes.FRESH_KEY_GROUPS` in Steward (`settings-ownership.test.ts` holds both in sync).
 */
export const STEP_UP_GROUPS: ReadonlySet<GroupId> = new Set([
  "steward/steward",
  "steward/web",
  "steward-agent/runs",
  "proxy/pack",
  "network/prices",
  "discord-bot/access",
  "network/players",
  "network/backup",
])

/** Whether saving changes to `group` requires a fresh security key or authenticator check. */
export function requiresStepUp(group: string): boolean {
  return isGroupId(group) && STEP_UP_GROUPS.has(group)
}

export type TopicId =
  | "gameplay"
  | "awards"
  | "border"
  | "spawn"
  | "duels"
  | "milestones"
  | "wheel"
  | "worlds"
  | "nametags"
  | "limbo"
  | "hunger-games"
  | "season"
  | "languages"
  | "payments"
  | "prestige"
  | "appearance"
  | "proxy-gate"
  | "npc-dialogue"
  | "discord-access"
  | "discord-onboarding"
  | "alerts"
  | "backup-policy"
  | "steward-web"
  | "steward-agent"
  | "updates"

/** An operational page that is the one home of a topic, where the topic's effect shows. */
export type SettingPage = "payments" | "backups" | "updates" | "journal" | "npcs"

export type SettingsSection = "world" | "play" | "rewards" | "appearance" | "season" | "service"

/** Purpose groups for the Settings sidebar. A service lists them in the order of its first topic in each. */
export const SETTINGS_SECTIONS: readonly { id: SettingsSection; title: PlainTextKey }[] = [
  { id: "world", title: "steward.settings-kit.section-world" },
  { id: "play", title: "steward.settings-kit.section-play" },
  { id: "rewards", title: "steward.settings-kit.section-rewards" },
  { id: "appearance", title: "steward.settings-kit.section-appearance" },
  { id: "season", title: "steward.settings-kit.section-season" },
  { id: "service", title: "steward.settings-kit.section-service" },
]

export type SettingsTopic = {
  id: TopicId
  /** The service whose Settings tab lists the topic, unless the topic has a `home`. */
  service: string
  /** The purpose group in the Settings sidebar that holds the topic. */
  section: SettingsSection
  /** The operational page that edits the topic instead of a Settings tab. */
  home?: SettingPage
  /** Canonical owner of every setting in the topic, when not Steward. */
  owner?: SettingOwner
  /** Canonical owner of individual fields in a mixed topic, keyed by group and field pattern. */
  fieldOwners?: Partial<Record<GroupId, Partial<Record<string, SettingOwner>>>>
  title: PlainTextKey
  /** The file under `src/` that draws the topic, in which the guard looks for each field's control. */
  source: string
  /** Optional sibling files under `src/` that draw part of the same topic. */
  extraSources?: readonly string[]
  /**
   * Each group the topic edits with the fields it has a control for, a list's record fields under `list.*`. Topics may
   * share a group, and each field belongs to one topic.
   */
  fields: Partial<Record<GroupId, readonly string[]>>
  /** Server-owned fields displayed as read-only details rather than editable inputs. */
  autoManaged?: Partial<Record<GroupId, readonly string[]>>
}
