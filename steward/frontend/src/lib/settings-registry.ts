/**
 * Which dedicated UI edits each setting group and each of its fields, and where that UI lives.
 * `every-setting-has-a-control.test.ts` compares it with `settings.gen.json`, so a new field without a control fails
 * the build.
 */
import { isGroupId, type GroupId } from "@/lib/setting-groups"
import { t, type PlainTextKey } from "@/lib/texts"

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

/** Every topic, in the order an admin reaches for it, which orders each Settings sidebar and picks its first topic. */
export const TOPICS: readonly SettingsTopic[] = [
  {
    id: "season",
    service: "network",
    section: "season",
    title: "steward.settings-kit.topic-season",
    source: "components/steward/settings-topics/season.tsx",
    fields: {
      "network/season": ["number", "name", "server-address", "discord-invite"],
      "network/players": ["max-players", "command-allowlist"],
    },
  },
  {
    id: "languages",
    service: "network",
    section: "season",
    title: "steward.settings-kit.topic-languages",
    source: "components/steward/settings-topics/languages.tsx",
    fields: {
      "network/language-and-time": ["languages", "default-time-zone"],
    },
  },
  {
    id: "appearance",
    service: "network",
    section: "appearance",
    title: "steward.settings-kit.topic-appearance",
    source: "components/steward/settings-topics/appearance.tsx",
    fields: {
      "network/colours": ["good", "bad", "warn", "neutral", "muted", "accent", "brand", "emphasis", "faint"],
      "network/sounds": [
        "small-success.key",
        "small-success.volume",
        "small-success.pitch",
        "big-success.key",
        "big-success.volume",
        "big-success.pitch",
        "refused.key",
        "refused.volume",
        "refused.pitch",
        "loss.key",
        "loss.volume",
        "loss.pitch",
        "surface-open.key",
        "surface-open.volume",
        "surface-open.pitch",
        "surface-close.key",
        "surface-close.volume",
        "surface-close.pitch",
        "select.key",
        "select.volume",
        "select.pitch",
        "travel.key",
        "travel.volume",
        "travel.pitch",
        "countdown-tick.key",
        "countdown-tick.volume",
        "countdown-tick.pitch",
        "network-event.key",
        "network-event.volume",
        "network-event.pitch",
        "staging.key",
        "staging.volume",
        "staging.pitch",
        "reclaimed.key",
        "reclaimed.volume",
        "reclaimed.pitch",
        "switch.key",
        "switch.volume",
        "switch.pitch",
        "pop.key",
        "pop.volume",
        "pop.pitch",
        "departure.key",
        "departure.volume",
        "departure.pitch",
      ],
    },
  },
  {
    id: "prestige",
    service: "network",
    section: "rewards",
    title: "steward.settings-kit.topic-prestige",
    source: "components/steward/settings-topics/prestige.tsx",
    fields: {
      "network/prestige": [
        "admin",
        "hours.tier-01",
        "hours.tier-02",
        "hours.tier-03",
        "hours.tier-04",
        "hours.tier-05",
        "hours.tier-06",
        "hours.tier-07",
        "hours.tier-08",
        "hours.tier-09",
        "hours.tier-10",
        "hours.tier-11",
        "hours.tier-12",
        "hours.tier-13",
        "colours.tier-01",
        "colours.tier-02",
        "colours.tier-03",
        "colours.tier-04",
        "colours.tier-05",
        "colours.tier-06",
        "colours.tier-07",
        "colours.tier-08",
        "colours.tier-09",
        "colours.tier-10",
        "colours.tier-11",
        "colours.tier-12",
        "colours.tier-13",
      ],
    },
  },
  {
    id: "proxy-gate",
    service: "proxy",
    section: "service",
    title: "steward.settings-kit.topic-proxy-gate",
    source: "components/steward/settings-topics/proxy-gate.tsx",
    fieldOwners: {
      "proxy/gate": {
        "playtime-flush-interval-seconds": "repository",
        "limbo-sweep-interval-seconds": "repository",
        "limbo-ready-grace-seconds": "repository",
      },
    },
    fields: {
      "proxy/gate": [
        "link-code-ttl-minutes",
        "fallback-cache-window-minutes",
        "expiry-warning-lead-minutes",
        "playtime-flush-interval-seconds",
        "limbo-sweep-interval-seconds",
        "limbo-ready-grace-seconds",
      ],
      "proxy/queue": ["smp-interval-seconds"],
      "proxy/pack": ["enabled", "force", "apply-timeout-seconds"],
    },
  },
  {
    id: "worlds",
    service: "smp",
    section: "world",
    title: "steward.settings-kit.topic-worlds",
    source: "components/steward/settings-topics/worlds.tsx",
    fields: {
      "smp/worlds": ["world-nordtal", "world-nether", "world-end", "extra-worlds", "required-datapacks"],
      "smp/distances": ["view-distance", "simulation-distance"],
    },
  },
  {
    id: "border",
    service: "smp",
    section: "world",
    title: "steward.settings-kit.topic-border",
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
  {
    id: "spawn",
    service: "smp",
    section: "world",
    title: "steward.settings-kit.topic-spawn",
    source: "components/steward/settings-topics/spawn.tsx",
    extraSources: ["components/steward/settings-topics/spawn-exceptions.tsx"],
    fields: {
      "smp/spawn": [
        "protected-areas.*.name",
        "protected-areas.*.world",
        "protected-areas.*.min-y",
        "protected-areas.*.max-y",
        "protected-areas.*.corners.*.x",
        "protected-areas.*.corners.*.z",
        "nordtal-spawn.world",
        "nordtal-spawn.x",
        "nordtal-spawn.y",
        "nordtal-spawn.z",
        "nordtal-spawn.yaw",
        "nordtal-spawn.pitch",
      ],
      "smp/spawn-exceptions": [
        "entries.*.world",
        "entries.*.x",
        "entries.*.y",
        "entries.*.z",
        "entries.*.label",
        "entries.*.kind",
        "entries.*.facing",
        "entries.*.default-state",
        "entries.*.reset-mode",
        "entries.*.reset-minutes",
        "entries.*.reset-seconds",
        "entries.*.icon-side",
      ],
    },
  },
  {
    id: "gameplay",
    service: "smp",
    section: "play",
    title: "steward.settings-kit.topic-gameplay",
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
    id: "duels",
    service: "smp",
    section: "play",
    title: "steward.settings-kit.topic-duels",
    source: "components/steward/settings-topics/duels.tsx",
    extraSources: ["components/steward/settings-topics/duel-kits.tsx"],
    fields: {
      "smp/duels": [
        "negotiation-area.*.name",
        "negotiation-area.*.world",
        "negotiation-area.*.min-y",
        "negotiation-area.*.max-y",
        "negotiation-area.*.corners.*.x",
        "negotiation-area.*.corners.*.z",
        "arena.*.name",
        "arena.*.world",
        "arena.*.min-y",
        "arena.*.max-y",
        "arena.*.corners.*.x",
        "arena.*.corners.*.z",
        "fighter-start-first.world",
        "fighter-start-first.x",
        "fighter-start-first.y",
        "fighter-start-first.z",
        "fighter-start-first.yaw",
        "fighter-start-first.pitch",
        "fighter-start-second.world",
        "fighter-start-second.x",
        "fighter-start-second.y",
        "fighter-start-second.z",
        "fighter-start-second.yaw",
        "fighter-start-second.pitch",
        "exit.world",
        "exit.x",
        "exit.y",
        "exit.z",
        "exit.yaw",
        "exit.pitch",
        "duel-kits.*.name",
        "duel-kits.*.name-de",
        "duel-kits.*.icon",
        "duel-kits.*.loadout.*.item",
        "duel-kits.*.loadout.*.amount",
        "duel-kits.*.loadout.*.data",
      ],
    },
  },
  {
    id: "milestones",
    service: "smp",
    section: "rewards",
    title: "steward.settings-kit.topic-milestones",
    source: "components/steward/settings-topics/milestones.tsx",
    extraSources: [
      "components/steward/settings-topics/milestone-inspector.tsx",
      "components/steward/settings-topics/milestone-objectives.tsx",
      "components/steward/settings-topics/milestone-track-list.tsx",
    ],
    autoManaged: {
      "smp/milestones": ["milestones.*.key", "milestones.*.objectives.*.key"],
    },
    fields: {
      "smp/milestones": [
        "milestones.*.key",
        "milestones.*.name",
        "milestones.*.name-de",
        "milestones.*.unlocks",
        "milestones.*.border-regions",
        "milestones.*.admin-unlocked",
        "milestones.*.objectives.*.key",
        "milestones.*.objectives.*.name",
        "milestones.*.objectives.*.name-de",
        "milestones.*.objectives.*.type",
        "milestones.*.objectives.*.target",
        "milestones.*.objectives.*.aura-budget",
        "milestones.*.objectives.*.spin-budget",
        "milestones.*.objectives.*.items",
        "milestones.*.objectives.*.statistic",
        "milestones.*.objectives.*.subjects",
        "milestones.*.objectives.*.advancement",
        "milestones.*.objectives.*.reward-item.*.item",
        "milestones.*.objectives.*.reward-item.*.amount",
        "milestones.*.objectives.*.reward-item.*.data",
        "milestones.*.objectives.*.reward-item.*.structure",
      ],
    },
  },
  {
    id: "awards",
    service: "smp",
    section: "rewards",
    title: "steward.settings-kit.topic-awards",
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
    id: "wheel",
    service: "smp",
    section: "rewards",
    title: "steward.settings-kit.topic-wheel",
    source: "components/steward/settings-topics/wheel.tsx",
    fields: {
      "smp/wheel": [
        "wheel-blocks.*.world",
        "wheel-blocks.*.x",
        "wheel-blocks.*.y",
        "wheel-blocks.*.z",
        "wheel-prizes.*.item",
        "wheel-prizes.*.amount",
        "wheel-prizes.*.weight",
        "wheel-prizes.*.data",
        "wheel-prizes.*.structure",
      ],
    },
  },
  {
    id: "nametags",
    service: "smp",
    section: "appearance",
    owner: "repository",
    title: "steward.settings-kit.topic-nametags",
    source: "components/steward/settings-topics/nametags.tsx",
    fields: {
      "smp/nametags": [
        "show-to-self",
        "update-interval",
        "visibility-distance",
        "text-shadow",
        "see-through",
        "sneak-text-opacity",
        "text-alignment",
        "background",
        "billboard",
        "offset.x",
        "offset.y",
        "offset.z",
        "scale.x",
        "scale.y",
        "scale.z",
      ],
    },
  },
  {
    id: "hunger-games",
    service: "hunger-games",
    section: "world",
    title: "steward.settings-kit.topic-hunger-games",
    source: "components/steward/settings-topics/hunger-games.tsx",
    fields: {
      "hunger-games/config": [
        "countdown-seconds",
        "soft-minimum-participants",
        "border-start-diameter",
        "border-end-diameter",
        "border-wall-speed-blocks-per-second",
        "border-quiet-period-seconds",
        "border-passive-shrink-blocks-per-hour",
        "pvp-protection-seconds",
        "spawn-tower-radius",
        "spawn-tower-height",
        "world-name",
        "lobby.x",
        "lobby.y",
        "lobby.z",
        "lobby.broadcast-interval-seconds",
        "lobby.map-grid-columns",
        "lobby.map-grid-rows",
        "lobby.map-frame-origin-x",
        "lobby.map-frame-origin-y",
        "lobby.map-frame-origin-z",
        "loot-points.*.label",
        "loot-points.*.x",
        "loot-points.*.y",
        "loot-points.*.z",
        "refill-tiers.*.delay-minutes",
        "refill-tiers.*.items",
      ],
      "hunger-games/distances": ["view-distance", "simulation-distance"],
    },
  },
  {
    id: "limbo",
    service: "limbo",
    section: "world",
    title: "steward.settings-kit.topic-limbo",
    source: "components/steward/settings-topics/limbo.tsx",
    fields: {
      "limbo/config": ["world-name", "spawn-y", "title-refresh-seconds", "blindness"],
      "limbo/distances": ["view-distance", "simulation-distance"],
    },
  },
  {
    id: "discord-access",
    service: "discord-bot",
    section: "service",
    title: "steward.settings-kit.topic-discord-access",
    source: "components/steward/settings-topics/discord-access.tsx",
    fieldOwners: {
      "discord-bot/bot": {
        "steward-url": "provisioning",
      },
    },
    fields: {
      "discord-bot/access": [
        "role-names.access",
        "role-names.donor",
        "role-names.admin",
        "channels.admin",
        "languages.*.tag",
        "languages.*.role-name",
        "languages.*.link-channel",
        "languages.*.hunger-games-channel",
        "languages.*.status-channel",
        "languages.*.announcement-channel",
        "languages.*.category",
        "languages.*.rules-channel",
        "languages.*.emoji",
        "payment.request-ttl-hours",
        "expiry-reminder-lead-days",
        "role-reconcile-interval-minutes",
        "link-code-attempts-per-hour",
      ],
      "discord-bot/bot": ["steward-url"],
    },
  },
  {
    id: "discord-onboarding",
    service: "discord-bot",
    section: "service",
    title: "steward.settings-kit.topic-discord-onboarding",
    source: "components/steward/settings-topics/discord-onboarding.tsx",
    fields: {
      "discord-bot/onboarding": [
        "channel",
        "change-language-channel",
        "lock",
        "lock-role",
        "countries.*.key",
        "countries.*.name",
        "countries.*.zone",
        "countries.*.language",
        "countries.*.emoji",
        "countries.*.glyph",
      ],
    },
  },
  {
    id: "steward-web",
    service: "steward",
    section: "service",
    owner: "provisioning",
    title: "steward.settings-kit.topic-steward-web",
    source: "components/steward/settings-topics/steward-web.tsx",
    fields: {
      "steward/web": [
        "public-url",
        "discord.client-id",
        "discord.guild-id",
        "discord.root-id",
        "session-days",
        "avatars.minecraft-head-base-url",
        "webauthn.relying-party-id",
        "web-push.public-key",
        "web-push.subject",
        "google-drive.client-id",
      ],
    },
  },
  {
    id: "steward-agent",
    service: "steward",
    section: "service",
    owner: "provisioning",
    title: "steward.settings-kit.topic-steward-agent",
    source: "components/steward/settings-topics/steward-agent.tsx",
    fields: {
      "steward/steward": ["http-timeout-seconds"],
      "steward-agent/runs": ["http-timeout-seconds", "download-timeout-seconds", "bootstrap", "mojang-assets"],
    },
  },
  {
    id: "payments",
    service: "network",
    section: "season",
    home: "payments",
    title: "steward.payments.prices-and-bunq",
    source: "components/steward/settings-topics/payments.tsx",
    fields: {
      "network/prices": ["tiers.*.days", "tiers.*.price-cents", "donation-cents"],
      "steward/steward": ["bunq.poll-interval-seconds", "bunq.recent-payment-count"],
    },
  },
  {
    id: "backup-policy",
    service: "steward",
    section: "service",
    home: "backups",
    title: "steward.settings-kit.topic-backup-policy",
    source: "components/steward/settings-topics/backup-policy.tsx",
    fieldOwners: {
      "network/backup": {
        "database-service": "provisioning",
      },
    },
    fields: {
      "network/backup": [
        "at",
        "days",
        "retention.daily",
        "retention.weekly",
        "retention.monthly",
        "retention.collapse-after-days",
        "database-service",
        "budget-percent",
        "keep-free-percent",
        "patience-minutes",
      ],
    },
  },
  {
    id: "updates",
    service: "steward",
    section: "service",
    home: "updates",
    title: "steward.settings-kit.steward-updates",
    source: "components/steward/settings-topics/update-schedule.tsx",
    fields: {
      "steward/steward": ["update.at", "update.days"],
    },
  },
  {
    id: "alerts",
    service: "steward",
    section: "service",
    home: "journal",
    title: "steward.settings-kit.topic-alerts",
    source: "components/steward/settings-topics/alerts.tsx",
    fields: {
      "steward/alerts": ["disk-percent", "memory-percent", "backup-age-hours"],
    },
  },
  {
    id: "npc-dialogue",
    service: "npcs",
    section: "play",
    home: "npcs",
    title: "steward.npcs.dialogue-settings",
    source: "components/steward/settings-topics/npc-dialogue.tsx",
    fields: {
      "network/npc-dialogue": ["typing-speed", "zoom", "end-distance", "end-angle", "tick-pitch"],
    },
  },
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
