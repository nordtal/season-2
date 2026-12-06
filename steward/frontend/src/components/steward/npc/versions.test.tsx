import { describe, expect, it } from "vitest"

import type { NpcVersion } from "@/lib/api"
import { blankNpc } from "@/lib/npc"
import { diffNpcVersions } from "@/components/steward/npc/versions"

function versionOf(number: number, over: Partial<NpcVersion> = {}): NpcVersion {
  const npc = {
    ...blankNpc("00000000-0000-0000-0000-000000000001"),
    name: { en: "Runa", de: "Runa" },
    place: { world: "world", x: 1, y: 64, z: 2, yaw: 90 },
  }
  return {
    number,
    npc,
    dialogue: npc.dialogue,
    removal: false,
    actor: { kind: "PERSON", person: "123456789012345678" },
    actorName: "Till",
    saved: "2026-10-01T12:00:00Z",
    ...over,
  }
}

function withAnswer(number: number, de: string): NpcVersion {
  const current = versionOf(number)
  const npc = current.npc!
  const steps = npc.dialogue.steps.map((step) => ({
    ...step,
    answers: [{ text: { en: "Continue", de } }],
  }))
  return { ...current, npc: { ...npc, dialogue: { ...npc.dialogue, steps } } }
}

describe("diffNpcVersions", () => {
  it("detects changed fields, equipment, and dialogue steps between versions", () => {
    const v1 = versionOf(1)
    const v2Npc = {
      ...v1.npc!,
      name: { en: "Warden Runa", de: "Runa" },
      equipment: { HAND: { item: "minecraft:diamond_sword", data: "" } },
      dialogue: {
        start: "step-1",
        steps: [
          {
            id: "step-1",
            x: 0,
            y: 0,
            pages: [{ en: "Welcome!", de: "German welcome" }],
            answers: [{ text: { en: "Wheel", de: "German wheel" }, menu: "wheel" }],
          },
        ],
      },
    }
    const v2 = versionOf(2, { npc: v2Npc, dialogue: v2Npc.dialogue })
    const diffs = diffNpcVersions(v2, v1)
    expect(diffs.map((entry) => entry.field)).toEqual(["English name", "Equipment (HAND)", "Step 1"])
    expect(diffs[0]).toEqual({ field: "English name", before: "Runa", after: "Warden Runa" })
    expect(diffs[1]).toEqual({ field: "Equipment (HAND)", before: "Empty", after: "Diamond sword" })
  })

  it("discloses raw IDs when two distinct items share a display name and detects item-data-only changes", () => {
    const v1 = versionOf(1, {
      npc: {
        ...versionOf(1).npc!,
        equipment: {
          HAND: { item: "minecraft:stone", data: "" },
          HEAD: { item: "minecraft:diamond_helmet", data: "AAA" },
        },
      },
    })
    const v2 = versionOf(2, {
      npc: {
        ...versionOf(1).npc!,
        equipment: {
          HAND: { item: "nordtal:stone", data: "" },
          HEAD: { item: "minecraft:diamond_helmet", data: "BBB" },
        },
      },
    })
    const diffs = diffNpcVersions(v2, v1)
    expect(diffs).toEqual([
      { field: "Equipment (HEAD)", before: "Diamond helmet", after: "Diamond helmet (item data updated)" },
      { field: "Equipment (HAND)", before: "Stone (minecraft:stone)", after: "Stone (nordtal:stone)" },
    ])
  })
  it("includes the old and new German text when only a German answer changes", () => {
    const changes = diffNpcVersions(withAnswer(2, "Weitergehen"), withAnswer(1, "Weiter"))
    expect(changes).toEqual([
      expect.objectContaining({
        before: expect.stringContaining("Weiter →"),
        after: expect.stringContaining("Weitergehen"),
      }),
    ])
  })
  it("names a plate change by colour and symbol and keeps each side's colour for its swatch", () => {
    const v1 = versionOf(1)
    const v2 = versionOf(2, { npc: { ...v1.npc!, plate: { colour: "TEAL", icon: "PIN" } } })
    expect(diffNpcVersions(v2, v1)).toEqual([
      {
        field: "Name plate",
        before: "Blue",
        after: "Teal, Pin",
        beforeColour: "BLUE",
        afterColour: "TEAL",
      },
    ])
  })
})
