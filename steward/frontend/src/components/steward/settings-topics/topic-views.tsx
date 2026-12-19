import type { ComponentType } from "react"

import { lazyTopic, TopicSkeleton, type TopicViewProps } from "@/components/steward/settings-topics/topic-loader"
import type { TopicId } from "@/lib/settings-registry"

export { TopicSkeleton, type TopicViewProps }

/** The dedicated UI of every topic of the registry, loaded on demand. A topic without one does not compile. */
export const TOPIC_VIEWS: Record<TopicId, ComponentType<TopicViewProps>> = {
  gameplay: lazyTopic(() => import("@/components/steward/settings-topics/gameplay"), "GameplaySettings"),
  awards: lazyTopic(() => import("@/components/steward/settings-topics/awards"), "AwardsSettings"),
  border: lazyTopic(() => import("@/components/steward/settings-topics/border"), "BorderSettings"),
  spawn: lazyTopic(() => import("@/components/steward/settings-topics/spawn"), "SpawnSettings"),
  duels: lazyTopic(() => import("@/components/steward/settings-topics/duels"), "DuelsSettings"),
  milestones: lazyTopic(() => import("@/components/steward/settings-topics/milestones"), "MilestonesSettings"),
  wheel: lazyTopic(() => import("@/components/steward/settings-topics/wheel"), "WheelSettings"),
  worlds: lazyTopic(() => import("@/components/steward/settings-topics/worlds"), "WorldsSettings"),
  nametags: lazyTopic(() => import("@/components/steward/settings-topics/nametags"), "NametagsSettings"),
  limbo: lazyTopic(() => import("@/components/steward/settings-topics/limbo"), "LimboSettings"),
  "hunger-games": lazyTopic(() => import("@/components/steward/settings-topics/hunger-games"), "HungerGamesSettings"),
  season: lazyTopic(() => import("@/components/steward/settings-topics/season"), "SeasonSettings"),
  languages: lazyTopic(() => import("@/components/steward/settings-topics/languages"), "LanguagesSettings"),
  payments: lazyTopic(() => import("@/components/steward/settings-topics/payments"), "PaymentSettings"),
  prestige: lazyTopic(() => import("@/components/steward/settings-topics/prestige"), "PrestigeSettings"),
  appearance: lazyTopic(() => import("@/components/steward/settings-topics/appearance"), "AppearanceSettings"),
  "proxy-gate": lazyTopic(() => import("@/components/steward/settings-topics/proxy-gate"), "ProxyGateSettings"),
  "npc-dialogue": lazyTopic(() => import("@/components/steward/settings-topics/npc-dialogue"), "NpcDialogueSettings"),
  "discord-access": lazyTopic(
    () => import("@/components/steward/settings-topics/discord-access"),
    "DiscordAccessSettings",
  ),
  "discord-onboarding": lazyTopic(
    () => import("@/components/steward/settings-topics/discord-onboarding"),
    "DiscordOnboardingSettings",
  ),
  alerts: lazyTopic(() => import("@/components/steward/settings-topics/alerts"), "AlertsSettings"),
  "backup-policy": lazyTopic(
    () => import("@/components/steward/settings-topics/backup-policy"),
    "BackupPolicySettings",
  ),
  "steward-web": lazyTopic(() => import("@/components/steward/settings-topics/steward-web"), "StewardWebSettings"),
  "steward-agent": lazyTopic(
    () => import("@/components/steward/settings-topics/steward-agent"),
    "StewardAgentSettings",
  ),
  updates: lazyTopic(() => import("@/components/steward/settings-topics/update-schedule"), "UpdateScheduleSettings"),
}
