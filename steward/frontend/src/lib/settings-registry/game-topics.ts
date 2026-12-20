/** Limbo and NPC settings topics. */
import type { SettingsTopic } from "@/lib/settings-registry/types"

/** Game-server topics listed under a service Settings tab. */
export const GAME_SERVICE_TOPICS: readonly SettingsTopic[] = [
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
]

/** Game topics hosted on their own operational pages. */
export const GAME_HOME_TOPICS: readonly SettingsTopic[] = [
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
