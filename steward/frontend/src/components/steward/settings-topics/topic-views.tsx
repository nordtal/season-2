import type { ComponentType } from "react"

import { AwardsSettings } from "@/components/steward/settings-topics/awards"
import { BorderSettings } from "@/components/steward/settings-topics/border"
import { GameplaySettings } from "@/components/steward/settings-topics/gameplay"
import type { TopicId } from "@/lib/settings-registry"

export type TopicViewProps = {
  title: string
  /** The id of the control a link opened the topic for. */
  focus?: string
}

/** The dedicated UI of every topic of the registry. A topic without one does not compile. */
export const TOPIC_VIEWS: Record<TopicId, ComponentType<TopicViewProps>> = {
  gameplay: GameplaySettings,
  awards: AwardsSettings,
  border: BorderSettings,
}
