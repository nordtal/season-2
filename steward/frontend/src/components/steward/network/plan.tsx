import type { Arrangement } from "./place"

/**
 * Compact horizontal network band (280 px tall): traffic flows left to right across three rows
 * so the diagram stays within 320 px below the services table and latest actions.
 */
export const PLAN: Arrangement = {
  minWidth: 860,
  maxWidth: 1040,
  height: 280,
  spots: [
    { id: "players", lane: 0, y: 140 },

    { id: "caddy", lane: 0.22, y: 48 },
    { id: "proxy", lane: 0.22, y: 232 },

    { id: "steward", lane: 0.44, y: 48 },

    { id: "postgres", lane: 0.58, y: 140 },

    { id: "discord-bot", lane: 1, y: 140 },
  ],
  groups: [
    /** The Paper servers that `proxy` routes to, laid out horizontally along the bottom row. */
    { id: "paper", members: ["limbo", "smp", "hunger-games"], lane: 0.74, y: 232 },
    /** Services that only `steward` calls, laid out horizontally along the top row. */
    { id: "steward-ops", members: ["steward-agent", "steward-bunq"], lane: 0.82, y: 48 },
  ],
}
