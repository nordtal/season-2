import { lazy, type ComponentType, type LazyExoticComponent } from "react"

import { Skeleton, SkeletonText } from "@/components/steward/query-state"
import type { TopicId } from "@/lib/settings-registry"
import { t } from "@/lib/texts"

export type TopicViewProps = {
  title: string
  /** The id of the control a link opened the topic for. */
  focus?: string
  /** Draws the topic in the flow of its home page instead of the Settings tab's fixed frame. */
  embedded?: boolean
  /** Omits the workspace's own header when the hosting tab already names the topic. */
  hideHeader?: boolean
}

function lazyTopic<K extends string, M extends Record<K, ComponentType<TopicViewProps>>>(
  load: () => Promise<M>,
  key: K,
): LazyExoticComponent<ComponentType<TopicViewProps>> {
  return lazy(() => load().then((mod) => ({ default: mod[key] })))
}

/** Placeholder rendered while a lazy settings topic chunk is loading. */
export function TopicSkeleton() {
  return (
    <div className="flex flex-col gap-4 p-4" role="status" aria-busy="true">
      <span className="sr-only">{t("steward.failure.loading")}</span>
      <SkeletonText className="text-heading" width="medium" />
      <Skeleton className="h-24 w-full rounded-lg" />
      <Skeleton className="h-24 w-full rounded-lg" />
    </div>
  )
}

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
