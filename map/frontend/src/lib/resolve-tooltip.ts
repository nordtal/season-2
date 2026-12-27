import { computeActiveTagPosition } from "@/components/map-markers"
import type { MarkerLayout } from "./separate"
import type { LivePlayer, PlayerCluster, TooltipTarget, Viewport, WorldDocument } from "./types"
import { borderOutsideSides, worldToScreen } from "./viewport"

export type TooltipSelection =
  | { kind: "spawn"; triggerId: string }
  | { kind: "npc"; id: string; triggerId: string }
  | { kind: "station"; id: string; triggerId: string }
  | { kind: "player"; id: string; triggerId: string }
  | { kind: "cluster"; id: string; memberIds?: string[]; triggerId: string }
  | { kind: "border"; worldX: number; worldZ: number; gap: number; triggerId: string }
  | { kind: "border-tag"; triggerId: string }

function findClusterForSelection(clusters: readonly PlayerCluster[], id: string): PlayerCluster | null {
  return clusters.find((c) => c.id === id) ?? null
}

/** Resolves any tooltip selection to its current drawn screen anchor using viewport projection and separation offsets. */
export function resolveTooltipTarget(
  selection: TooltipSelection | null,
  world: WorldDocument | null,
  players: readonly LivePlayer[],
  viewport: Viewport,
  markerLayout: MarkerLayout,
  coarse = false,
): TooltipTarget | null {
  if (!selection || !world) return null
  const markerAnchor = (wx: number, wz: number, id: string): [number, number] => {
    const [sx, sy] = worldToScreen(wx, wz, viewport)
    const delta = markerLayout.offsets.get(id)
    return delta ? [sx + delta[0], sy + delta[1]] : [sx, sy]
  }
  if (selection.kind === "border") {
    if (!world.border) return null
    const [sx, sy] = worldToScreen(selection.worldX, selection.worldZ, viewport)
    const sides = borderOutsideSides(sx, sy, world.border, viewport)
    return {
      kind: "border",
      anchorX: sx,
      anchorY: sy,
      gap: selection.gap,
      sides,
      triggerId: selection.triggerId,
    }
  }
  if (selection.kind === "border-tag") {
    const pos = computeActiveTagPosition(
      world.border,
      viewport,
      world.spawn,
      markerLayout.rects,
      coarse,
      markerLayout.visualRects,
    )
    if (!pos) return null
    return {
      kind: "border",
      anchorX: pos[0],
      anchorY: pos[1],
      gap: 18,
      sides: ["top", "bottom", "right", "left"],
      triggerId: selection.triggerId,
    }
  }
  if (selection.kind === "spawn") {
    const [sx, sy] = markerAnchor(world.spawn.x, world.spawn.z, "spawn")
    return { kind: "spawn", anchorX: sx, anchorY: sy, triggerId: selection.triggerId }
  }
  if (selection.kind === "npc") {
    const npc = world.npcs.find((n) => n.id === selection.id)
    if (!npc) return null
    const [sx, sy] = markerAnchor(npc.x, npc.z, selection.triggerId)
    return { kind: "npc", npc, anchorX: sx, anchorY: sy, triggerId: selection.triggerId }
  }
  if (selection.kind === "station") {
    const station = world.stations.find((s) => s.id === selection.id)
    if (!station) return null
    const [sx, sy] = markerAnchor(station.x, station.z, selection.triggerId)
    return { kind: "station", station, anchorX: sx, anchorY: sy, triggerId: selection.triggerId }
  }
  if (selection.kind === "cluster") {
    const cluster = findClusterForSelection(markerLayout.clusters, selection.id)
    if (!cluster) return null
    const [sx, sy] = markerAnchor(cluster.x, cluster.z, cluster.id)
    return { kind: "cluster", cluster, anchorX: sx, anchorY: sy, triggerId: cluster.id }
  }
  const player = players.find((p) => p.id === selection.id)
  if (!player) return null
  if (markerLayout.clusteredPlayerIds.has(player.id)) {
    const cluster = markerLayout.clusters.find((c) => c.players.some((m) => m.id === player.id))
    if (cluster) {
      const [sx, sy] = markerAnchor(cluster.x, cluster.z, cluster.id)
      return {
        kind: "cluster",
        cluster,
        anchorX: sx,
        anchorY: sy,
        triggerId: cluster.id,
        highlightPlayerId: player.id,
      }
    }
  }
  const [sx, sy] = markerAnchor(player.x, player.z, selection.triggerId)
  return { kind: "player", player, anchorX: sx, anchorY: sy, triggerId: selection.triggerId }
}

export interface WheelAccumulator {
  accum: number
  lastTime: number
}

const WHEEL_STEP_THRESHOLD = 60
const WHEEL_RESET_MS = 200

/** Accumulates normalized wheel deltaY and emits at most one discrete zoom step when crossing the threshold. */
export function consumeWheelStep(state: WheelAccumulator, deltaY: number, deltaMode: number, now: number): 1 | -1 | 0 {
  if (deltaY === 0) return 0
  const rawDelta = deltaMode === 1 ? deltaY * 40 : deltaMode === 2 ? deltaY * 400 : deltaY
  if (now - state.lastTime > WHEEL_RESET_MS || Math.sign(rawDelta) !== Math.sign(state.accum)) {
    state.accum = 0
  }
  state.lastTime = now
  if (Math.abs(rawDelta) >= WHEEL_STEP_THRESHOLD) {
    state.accum = 0
    return rawDelta < 0 ? 1 : -1
  }
  state.accum += rawDelta
  if (Math.abs(state.accum) >= WHEEL_STEP_THRESHOLD) {
    const direction: 1 | -1 = state.accum < 0 ? 1 : -1
    state.accum -= Math.sign(state.accum) * WHEEL_STEP_THRESHOLD
    return direction
  }
  return 0
}
