export interface Point2 {
  x: number
  z: number
}

export interface TerrainBounds {
  minX: number
  minZ: number
  maxX: number
  maxZ: number
}

export interface TerrainInfo {
  generation: string | null
  tileSize: number
  levels: number[]
  bounds: TerrainBounds
}

export interface BorderInfo {
  name: string
  points: [number, number][]
}

export interface ProgressStep {
  state: "done" | "active" | "pending"
  share?: number
}

export interface ObjectiveProgress {
  name: string
  share: number
  icon?: string | null
}

export interface ActiveMilestone {
  name: string
  icon?: string | null
  objectives: ObjectiveProgress[]
}

export interface ProgressInfo {
  steps: ProgressStep[]
  active: ActiveMilestone | null
}

export interface GameIcons {
  url: string
  columns: number
  slots: Record<string, number>
}

export interface NpcMarker {
  id: string
  name: string
  x: number
  z: number
  colour: string
  symbol: string | null
  head: string | null
}

export interface StationMarker {
  id: string
  name: string
  x: number
  z: number
}

export interface LivePlayer {
  id: string
  name: string
  x: number
  z: number
  flag: string | null
  country: string | null
}

export interface PlayerCluster {
  id: string
  x: number
  z: number
  players: LivePlayer[]
}

export interface WorldDocument {
  terrain: TerrainInfo
  spawn: Point2
  border: BorderInfo | null
  nextBorder: BorderInfo | null
  progress: ProgressInfo | null
  icons?: GameIcons | null
  npcs: NpcMarker[]
  stations: StationMarker[]
  rails: [number, number][][]
}

export interface AuthStatus {
  granted: boolean
  denied: boolean
  canSignIn: boolean
  demoControls: boolean
}

export interface Viewport {
  x: number
  z: number
  scale: number
  width: number
  height: number
}

export type TooltipSide = "top" | "bottom" | "right" | "left"

export type TooltipTarget =
  | { kind: "spawn"; anchorX: number; anchorY: number; triggerId: string }
  | { kind: "npc"; npc: NpcMarker; anchorX: number; anchorY: number; triggerId: string }
  | { kind: "station"; station: StationMarker; anchorX: number; anchorY: number; triggerId: string }
  | { kind: "player"; player: LivePlayer; anchorX: number; anchorY: number; triggerId: string }
  | {
      kind: "cluster"
      cluster: PlayerCluster
      anchorX: number
      anchorY: number
      triggerId: string
      highlightPlayerId?: string
    }
  | {
      kind: "border"
      anchorX: number
      anchorY: number
      gap: number
      sides: TooltipSide[]
      triggerId: string
    }

export const SYMBOL_INDEX: Record<string, number> = {
  STAR: 0,
  PIN: 1,
  RAIL: 2,
  MEDAL: 3,
  FLAG: 4,
  WHEEL: 5,
  SWORDS: 6,
  SHIELD: 7,
  HAND_IN: 8,
  CHEST: 9,
  EYE: 10,
  PICKAXE: 11,
  BOX: 12,
  HEART: 13,
}

declare module "react" {
  interface CSSProperties {
    "--i"?: number
    "--k"?: number
    "--tone"?: string
  }
}

/** Builds the inline custom properties used by the 7x7 pixel symbol sprite sheet. */
export function symbolStyle(index: number, scale: number): { "--i": number; "--k": number } {
  return { "--i": index, "--k": scale }
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null
}

/** Validates an {@link AuthStatus} JSON payload from {@code /api/map/me}. */
export function isAuthStatus(value: unknown): value is AuthStatus {
  return (
    isRecord(value) &&
    typeof value.granted === "boolean" &&
    typeof value.denied === "boolean" &&
    typeof value.canSignIn === "boolean" &&
    typeof value.demoControls === "boolean"
  )
}

/** Validates a {@link WorldDocument} JSON payload from {@code /api/map/world} or SSE. */
export function isWorldDocument(value: unknown): value is WorldDocument {
  return (
    isRecord(value) &&
    isRecord(value.terrain) &&
    isRecord(value.spawn) &&
    Array.isArray(value.npcs) &&
    Array.isArray(value.stations) &&
    Array.isArray(value.rails)
  )
}

/** Validates a {@link LivePlayer} array from the SSE {@code players} event. */
export function isLivePlayerList(value: unknown): value is LivePlayer[] {
  return (
    Array.isArray(value) &&
    value.every(
      (item) =>
        isRecord(item) &&
        typeof item.id === "string" &&
        typeof item.name === "string" &&
        typeof item.x === "number" &&
        typeof item.z === "number",
    )
  )
}
