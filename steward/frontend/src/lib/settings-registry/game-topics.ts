/** Hunger Games, Limbo and NPC settings topics. */
import type { SettingsTopic } from "@/lib/settings-registry/types"

/** Game-server topics listed under a service Settings tab. */
export const GAME_SERVICE_TOPICS: readonly SettingsTopic[] = [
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
