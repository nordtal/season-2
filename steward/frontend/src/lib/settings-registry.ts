/**
 * Which dedicated UI edits each setting group and each of its fields, and where that UI lives.
 * `every-setting-has-a-control.test.ts` compares it with `settings.gen.json`, so a new field without a control fails
 * the build.
 */
import { fieldId, type GroupId } from "@/lib/setting-groups"
import { t } from "@/lib/texts"

export type TopicId = "gameplay" | "awards" | "border"

export type SettingsSection = "world" | "play" | "rewards" | "appearance" | "season" | "service"

/** Purpose groups for the Settings sidebar, ordered by what an admin looks for. */
export const SETTINGS_SECTIONS: readonly { id: SettingsSection; title: () => string }[] = [
  { id: "world", title: () => t("steward.settings-kit.section-world") },
  { id: "play", title: () => t("steward.settings-kit.section-play") },
  { id: "rewards", title: () => t("steward.settings-kit.section-rewards") },
  { id: "appearance", title: () => t("steward.settings-kit.section-appearance") },
  { id: "season", title: () => t("steward.settings-kit.section-season") },
  { id: "service", title: () => t("steward.settings-kit.section-service") },
]

export type SettingsTopic = {
  id: TopicId
  /** The service whose Settings tab lists the topic. */
  service: string
  /** The purpose group in the Settings sidebar that holds the topic. */
  section: SettingsSection
  title: () => string
  /** The file under `src/` that draws the topic, in which the guard looks for each field's control. */
  source: string
  /** Each group the topic edits with the fields it has a control for, a list's record fields under `list.*`. */
  fields: Partial<Record<GroupId, readonly string[]>>
}

export const TOPICS: readonly SettingsTopic[] = [
  {
    id: "gameplay",
    service: "smp",
    section: "play",
    title: () => t("steward.settings-kit.topic-gameplay"),
    source: "components/steward/settings-topics/gameplay.tsx",
    fields: {
      "smp/deaths-and-graves": ["death-penalty", "death-penalty-listed", "death-causes-listed", "grave-max-age-hours"],
      "smp/rails": [
        "acceleration",
        "top-speed",
        "station-width",
        "junction-switch",
        "crawl-speed",
        "spawn-station.*.world",
        "spawn-station.*.x",
        "spawn-station.*.y",
        "spawn-station.*.z",
      ],
      "smp/tunnel-miner": ["time-factor"],
      "smp/boards": ["boards.*.kind", "boards.*.world", "boards.*.x", "boards.*.y", "boards.*.z", "boards.*.yaw"],
    },
  },
  {
    id: "awards",
    service: "smp",
    section: "rewards",
    title: () => t("steward.settings-kit.topic-awards"),
    source: "components/steward/settings-topics/awards.tsx",
    fields: {
      "smp/advancement-awards": [
        "advancement-awards.*.advancement",
        "advancement-awards.*.aura",
        "advancement-awards.*.spins",
      ],
    },
  },
  {
    id: "border",
    service: "smp",
    section: "world",
    title: () => t("steward.settings-kit.topic-border"),
    source: "components/steward/settings-topics/border.tsx",
    fields: {
      "smp/border": [
        "start-border-diameter",
        "nether-border-diameter",
        "end-border-diameter",
        "border-centre.x",
        "border-centre.z",
        "border-expansion-blocks-per-second",
      ],
      "smp/custom-border": [
        "worlds.*.world",
        "worlds.*.enabled",
        "worlds.*.polygons.*.name",
        "worlds.*.polygons.*.corners.*.x",
        "worlds.*.polygons.*.corners.*.z",
      ],
    },
  },
]

const GROUP_SECTION: Partial<Record<string, SettingsSection>> = {
  "smp/worlds": "world",
  "smp/distances": "world",
  "smp/spawn": "world",
  "smp/spawn-exceptions": "world",
  "smp/duels": "play",
  "smp/milestones": "rewards",
  "smp/wheel": "rewards",
  "smp/colours": "appearance",
  "smp/sounds": "appearance",
  "smp/nametags": "appearance",
  "limbo/config": "world",
  "limbo/distances": "world",
  "limbo/colours": "appearance",
  "hunger-games/config": "world",
  "hunger-games/distances": "world",
  "hunger-games/colours": "appearance",
  "hunger-games/sounds": "appearance",
  "network/season": "season",
  "network/language-and-time": "season",
  "network/players": "season",
  "network/prestige": "season",
  "network/prices": "season",
  "proxy/pack": "appearance",
  "proxy/colours": "appearance",
  "proxy/gate": "service",
  "proxy/network": "service",
  "proxy/queue": "service",
  "discord-bot/access": "service",
  "discord-bot/onboarding": "service",
  "discord-bot/bot": "service",
  "steward/steward": "service",
  "steward/alerts": "service",
  "steward/web": "service",
  "steward-agent/runs": "service",
}

/** The purpose group that lists `group` in the Settings sidebar. */
export function sectionOfGroup(group: string): SettingsSection {
  return GROUP_SECTION[group] ?? "service"
}

/**
 * The groups the generated form still draws. The list only shrinks: a group leaves it when a topic takes it, and the
 * list goes with the generated form.
 */
export const GENERATED_FORM_GROUPS: readonly GroupId[] = [
  "smp/worlds",
  "smp/distances",
  "smp/spawn",
  "smp/spawn-exceptions",
  "smp/milestones",
  "smp/wheel",
  "smp/duels",
  "smp/colours",
  "smp/sounds",
  "smp/nametags",
  "limbo/config",
  "limbo/distances",
  "limbo/colours",
  "proxy/queue",
  "network/players",
  "network/season",
  "network/language-and-time",
  "network/prestige",
  "proxy/gate",
  "proxy/network",
  "proxy/pack",
  "proxy/colours",
  "network/npc-dialogue",
  "network/prices",
  "discord-bot/access",
  "discord-bot/onboarding",
  "discord-bot/bot",
  "steward/steward",
  "steward/alerts",
  "steward/web",
  "steward-agent/runs",
]

const TOPIC_FILE = "topic:"

/** What the Settings tab's `?file=` holds while a topic is open. */
export function topicFile(topic: TopicId): string {
  return `${TOPIC_FILE}${topic}`
}

export function topicOfFile(file: string | undefined): SettingsTopic | undefined {
  return file?.startsWith(TOPIC_FILE) ? TOPICS.find((topic) => topicFile(topic.id) === file) : undefined
}

/** The topic that edits the group `service/name`, or none while the generated form still draws it. */
export function topicOfGroup(group: string): SettingsTopic | undefined {
  return TOPICS.find((topic) => Object.hasOwn(topic.fields, group))
}

export function topicsOf(service: string): SettingsTopic[] {
  return TOPICS.filter((topic) => topic.service === service)
}

/** The `?file=` and `?field=` that open the control of `path` of a group in its topic. */
export function topicLink(topic: SettingsTopic, group: string, path: string): { file: string; field: string } {
  return { file: topicFile(topic.id), field: fieldId(group, path) }
}
