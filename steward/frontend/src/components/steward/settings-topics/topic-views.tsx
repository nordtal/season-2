import type { ComponentType } from "react"

import { AlertsSettings } from "@/components/steward/settings-topics/alerts"
import { AppearanceSettings } from "@/components/steward/settings-topics/appearance"
import { AwardsSettings } from "@/components/steward/settings-topics/awards"
import { BackupPolicySettings } from "@/components/steward/settings-topics/backup-policy"
import { BorderSettings } from "@/components/steward/settings-topics/border"
import { DiscordAccessSettings } from "@/components/steward/settings-topics/discord-access"
import { DiscordOnboardingSettings } from "@/components/steward/settings-topics/discord-onboarding"
import { DuelsSettings } from "@/components/steward/settings-topics/duels"
import { GameplaySettings } from "@/components/steward/settings-topics/gameplay"
import { HungerGamesSettings } from "@/components/steward/settings-topics/hunger-games"
import { LanguagesSettings } from "@/components/steward/settings-topics/languages"
import { LimboSettings } from "@/components/steward/settings-topics/limbo"
import { MilestonesSettings } from "@/components/steward/settings-topics/milestones"
import { NametagsSettings } from "@/components/steward/settings-topics/nametags"
import { NpcDialogueSettings } from "@/components/steward/settings-topics/npc-dialogue"
import { PrestigeSettings } from "@/components/steward/settings-topics/prestige"
import { PaymentSettings } from "@/components/steward/settings-topics/payments"
import { ProxyGateSettings } from "@/components/steward/settings-topics/proxy-gate"
import { SeasonSettings } from "@/components/steward/settings-topics/season"
import { SpawnSettings } from "@/components/steward/settings-topics/spawn"
import { StewardAgentSettings } from "@/components/steward/settings-topics/steward-agent"
import { StewardWebSettings } from "@/components/steward/settings-topics/steward-web"
import { UpdateScheduleSettings } from "@/components/steward/settings-topics/update-schedule"
import { WheelSettings } from "@/components/steward/settings-topics/wheel"
import { WorldsSettings } from "@/components/steward/settings-topics/worlds"
import type { TopicId } from "@/lib/settings-registry"

export type TopicViewProps = {
  title: string
  /** The id of the control a link opened the topic for. */
  focus?: string
  /** Draws the topic in the flow of its home page instead of the Settings tab's fixed frame. */
  embedded?: boolean
  /** Omits the workspace's own header when the hosting tab already names the topic. */
  hideHeader?: boolean
}

/** The dedicated UI of every topic of the registry. A topic without one does not compile. */
export const TOPIC_VIEWS: Record<TopicId, ComponentType<TopicViewProps>> = {
  gameplay: GameplaySettings,
  awards: AwardsSettings,
  border: BorderSettings,
  spawn: SpawnSettings,
  duels: DuelsSettings,
  milestones: MilestonesSettings,
  wheel: WheelSettings,
  worlds: WorldsSettings,
  nametags: NametagsSettings,
  limbo: LimboSettings,
  "hunger-games": HungerGamesSettings,
  season: SeasonSettings,
  languages: LanguagesSettings,
  payments: PaymentSettings,
  prestige: PrestigeSettings,
  appearance: AppearanceSettings,
  "proxy-gate": ProxyGateSettings,
  "npc-dialogue": NpcDialogueSettings,
  "discord-access": DiscordAccessSettings,
  "discord-onboarding": DiscordOnboardingSettings,
  alerts: AlertsSettings,
  "backup-policy": BackupPolicySettings,
  "steward-web": StewardWebSettings,
  "steward-agent": StewardAgentSettings,
  updates: UpdateScheduleSettings,
}
