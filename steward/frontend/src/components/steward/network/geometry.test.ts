import { describe, expect, it } from "vitest"

import { PLAN } from "./plan"
import {
  GROUP_GAP,
  GROUP_PADDING,
  NODE,
  type Placed,
  allSpots,
  geometryOf,
  groupBox,
  groupMemberSpots,
  laneX,
  place,
  regionsOf,
} from "./place"
import { NETWORK_MAP } from "@/lib/query-fixtures"

import { layoutFaults, topologyOf } from "./topology"
import { type Box, curve, inside, overlaps, resolvedSources, samplePath } from "./wires"

/**
 * Every assertion runs at `minWidth`, at `maxWidth` and at two widths between, where overlaps can surface.
 */
const WIDTHS = [860, 920, 980, 1040] as const

const LAYOUTS = WIDTHS.map((width) => [`${width}px`, place(PLAN, width)] as const)

const TOPOLOGY = topologyOf(NETWORK_MAP)
const TRAFFIC = TOPOLOGY.edges.filter((edge) => edge.kind === "traffic")

const SLACK = -4

function crossings(d: string, boxes: Record<string, Box>, allowed: string[]): string[] {
  const hit = new Set<string>()
  for (const point of samplePath(d)) {
    for (const [id, box] of Object.entries(boxes)) {
      if (allowed.includes(id)) continue
      if (inside(box, point, SLACK)) hit.add(id)
    }
  }
  return [...hit]
}

describe.each(LAYOUTS)("%s", (_name, placed: Placed) => {
  it("places every served service, exactly once, and the box the traffic comes from", () => {
    expect(
      layoutFaults(
        allSpots(placed).map((spot) => spot.id),
        TOPOLOGY.names,
      ),
    ).toEqual([])
  })

  it("keeps the diagram height within the 320 px compact band limit", () => {
    expect(placed.height).toBeLessThanOrEqual(320)
  })

  it("keeps every card and every group's frame inside the canvas", () => {
    const { width, height } = geometryOf(placed)
    for (const [id, box] of Object.entries(regionsOf(placed))) {
      expect(`${id} left ${box.x}`).toBe(`${id} left ${Math.max(box.x, 0)}`)
      expect(`${id} right ${box.x + box.width}`).toBe(`${id} right ${Math.min(box.x + box.width, width)}`)
      expect(`${id} top ${box.y}`).toBe(`${id} top ${Math.max(box.y, 0)}`)
      expect(`${id} bottom ${box.y + box.height}`).toBe(`${id} bottom ${Math.min(box.y + box.height, height)}`)
    }
  })

  it("never lets two cards or group frames touch", () => {
    /** Only top-level shapes, because a member's box sits inside its group's frame on purpose. */
    const regions = regionsOf(placed)
    const ids = Object.keys(regions)
    for (let a = 0; a < ids.length; a++) {
      for (let b = a + 1; b < ids.length; b++) {
        const pair = `${ids[a]} and ${ids[b]}`
        expect(overlaps(regions[ids[a]], regions[ids[b]]) ? pair : "clear").toBe("clear")
      }
    }
  })

  it("draws no edge through a card or group it does not belong to", () => {
    const geometry = geometryOf(placed)
    const regions = regionsOf(placed)
    const seen = new Set<string>()
    for (const edge of TOPOLOGY.edges) {
      const fromKey = geometry.memberOf[edge.from] ?? edge.from
      const toKey = geometry.memberOf[edge.to] ?? edge.to
      const from = regions[fromKey]
      const to = regions[toKey]
      if (!from || !to) continue
      const key = `${fromKey}-${toKey}`
      if (seen.has(key)) continue
      seen.add(key)
      const d = curve(from, to, placed.bows?.[key] ?? 0)
      const through = crossings(d, regions, [fromKey, toKey])
      expect(`${key} through ${through.join(", ")}`).toBe(`${key} through `)
    }
  })

  it("places players at the left entry and discord-bot on the far right", () => {
    const players = placed.spots.find((spot) => spot.id === "players")
    const bot = placed.spots.find((spot) => spot.id === "discord-bot")
    if (!players || !bot) throw new Error("players or discord-bot is missing")
    const afterPlayers = allSpots(placed).filter((spot) => spot.id !== "players")
    const beforeBot = allSpots(placed).filter((spot) => spot.id !== "discord-bot")
    expect(afterPlayers.every((spot) => spot.x > players.x)).toBe(true)
    expect(beforeBot.every((spot) => spot.x < bot.x)).toBe(true)
  })

  it("aligns caddy and proxy vertically", () => {
    const { boxes } = geometryOf(placed)
    expect(boxes.caddy.x).toBe(boxes.proxy.x)
  })

  it("has exactly two groups: the three Paper services, and what only steward calls", () => {
    expect(placed.groups).toHaveLength(2)
    const byMember = new Map(placed.groups.map((group) => [group.id, new Set(group.members)]))
    const paper = [...byMember.values()].find((members) => members.has("smp"))
    const deploy = [...byMember.values()].find((members) => members.has("steward-agent"))
    expect(paper && [...paper].toSorted()).toEqual(["hunger-games", "limbo", "smp"])
    expect(deploy && [...deploy].toSorted()).toEqual(["steward-agent", "steward-bunq"])
  })

  it("packs a group's members horizontally GROUP_GAP apart under one frame padded by GROUP_PADDING", () => {
    for (const group of placed.groups) {
      const members = groupMemberSpots(group)
      for (let i = 1; i < members.length; i++) {
        expect(members[i].x - members[i - 1].x - NODE.width).toBe(GROUP_GAP)
        expect(members[i].y).toBe(members[0].y)
      }

      const box = groupBox(group)
      const left = Math.min(...members.map((spot) => spot.x)) - NODE.width / 2
      const right = Math.max(...members.map((spot) => spot.x)) + NODE.width / 2
      const top = Math.min(...members.map((spot) => spot.y)) - NODE.height / 2
      const bottom = Math.max(...members.map((spot) => spot.y)) + NODE.height / 2
      expect(box.x).toBe(left - GROUP_PADDING)
      expect(box.y).toBe(top - GROUP_PADDING)
      expect(box.width).toBe(right - left + GROUP_PADDING * 2)
      expect(box.height).toBe(bottom - top + GROUP_PADDING * 2)
    }
  })

  it("draws exactly one traffic edge into each group, and one data edge out of the Paper group", () => {
    const geometry = geometryOf(placed)
    const paperGroup = geometry.memberOf.smp
    const deployGroup = geometry.memberOf["steward-agent"]
    expect(paperGroup).toBeTruthy()
    expect(deployGroup).toBeTruthy()

    const traffic = new Set<string>()
    for (const edge of TRAFFIC) {
      const from = geometry.memberOf[edge.from] ?? edge.from
      const to = geometry.memberOf[edge.to] ?? edge.to
      if (to === paperGroup || to === deployGroup) traffic.add(`${from}-${to}`)
    }
    const intoPaper = [...traffic].filter((key) => key.endsWith(`-${paperGroup}`))
    const intoDeploy = [...traffic].filter((key) => key.endsWith(`-${deployGroup}`))
    expect(intoPaper).toHaveLength(1)
    expect(intoDeploy).toHaveLength(1)

    const resolved = resolvedSources(TOPOLOGY.storers, geometry)
    const keys = resolved.map((entry) => entry.key)
    expect(keys.filter((key) => key === paperGroup)).toHaveLength(1)
    expect(keys.filter((key) => key === deployGroup)).toHaveLength(0)
  })
})

describe("stretching", () => {
  it("leaves every card the same size at every width", () => {
    for (const [, placed] of LAYOUTS) {
      for (const box of Object.values(geometryOf(placed).boxes)) {
        expect(`${box.width}x${box.height}`).toBe(`${NODE.width}x${NODE.height}`)
      }
    }
  })

  it("moves the lanes apart as the canvas grows", () => {
    const gaps = WIDTHS.map((width) => laneX(1, width) - laneX(0, width))
    for (let i = 1; i < gaps.length; i++) {
      expect(gaps[i]).toBeGreaterThan(gaps[i - 1])
    }
    expect(gaps[gaps.length - 1] - gaps[0]).toBe(WIDTHS[WIDTHS.length - 1] - WIDTHS[0])
  })
})
