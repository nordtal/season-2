import { describe, expect, it } from "vitest"

import type { Npc, NpcMenu, NpcStep } from "@/lib/api"
import {
  addAnswer,
  addPage,
  addStep,
  addStepAt,
  answerThenOf,
  arranged,
  blankNpc,
  deleteStep,
  duplicateNpcDraft,
  inReadingOrder,
  missingCount,
  moveAnswer,
  movePage,
  moveStep,
  NODE_WIDTH,
  nodeHeight,
  ordered,
  overlapping,
  placeStep,
  problemsOf,
  removeAnswer,
  removePage,
  sameNpc,
  setAnswerThen,
  setStepPageText,
  setThen,
  stepNumbers,
  warningsOf,
} from "@/lib/npc"
import { measureKey } from "@/lib/queries-npcs"
import { isSlim } from "@/lib/npc-skin"

function step(id: string, change: Partial<NpcStep> = {}): NpcStep {
  return { id, x: 0, y: 0, pages: [{ de: `${id} de`, en: `${id} en` }], answers: [], ...change }
}

function npcOf(steps: NpcStep[], start = steps[0].id): Npc {
  return {
    ...blankNpc("00000000-0000-0000-0000-000000000001"),
    name: { de: "Runa", en: "Runa" },
    place: { world: "world", x: 1, y: 64, z: 1, yaw: 0 },
    dialogue: { start, steps },
  }
}

const said = { de: "ja", en: "yes" }
const menus: NpcMenu[] = [{ key: "wheel", hint: { en: "Open wheel", de: "Rad" } }]

describe("what follows a step", () => {
  it("replaces the next step by a menu, the menu by a step, and the menu by the end", () => {
    const opened = setThen(npcOf([step("a", { next: "b" }), step("b")]), "a", { to: "menu", menu: "wheel" })
    expect(opened.dialogue.steps[0]).toEqual(step("a", { menu: "wheel" }))
    const relinked = setThen(opened, "a", { to: "step", step: "b" })
    expect(relinked.dialogue.steps[0]).toEqual(step("a", { next: "b" }))
    expect(setThen(opened, "a", { to: "end" }).dialogue.steps[0]).toEqual(step("a"))
  })

  it("gives the first answer the step its text went on to, and gives it back with the last answer", () => {
    const asked = addAnswer(npcOf([step("a", { next: "b" }), step("b")]), "a")
    expect(asked.dialogue.steps[0].next).toBeUndefined()
    expect(asked.dialogue.steps[0].answers).toEqual([{ text: { de: "", en: "" }, next: "b" }])
    expect(removeAnswer(asked, "a", 0).dialogue.steps[0]).toEqual(step("a", { next: "b" }))
  })

  it("drops the menu of a step that gets an answer, and stops at three answers", () => {
    let asked = addAnswer(npcOf([step("a", { menu: "wheel" })]), "a")
    expect(asked.dialogue.steps[0].menu).toBeUndefined()
    for (let more = 0; more < 5; more++) asked = addAnswer(asked, "a")
    expect(asked.dialogue.steps[0].answers).toHaveLength(3)
  })

  it("ends an answer that led to a step when the end is picked", () => {
    const npc = npcOf([step("a", { answers: [{ text: said, next: "b" }] }), step("b")])
    expect(setAnswerThen(npc, "a", 0, { to: "end" }).dialogue.steps[0].answers).toEqual([{ text: said }])
  })
})

describe("adding, moving, placing and deleting steps", () => {
  it("puts a new step to the right where it covers no other", () => {
    const first = addStep(npcOf([step("a")]), "a")
    const second = addStep(first.npc, "a")
    expect(first.id).not.toBe(second.id)
    expect(overlapping(second.npc.dialogue)).toBe(false)
    expect(second.npc.dialogue.steps[2].x).toBe(second.npc.dialogue.steps[1].x)
  })

  it("allows negative integer coordinates and nudges only the dropped step on overlap", () => {
    const moved = moveStep(npcOf([step("a")]), "a", -120.4, -45.7)
    expect(moved.dialogue.steps[0].x).toBe(-120)
    expect(moved.dialogue.steps[0].y).toBe(-46)

    const two = npcOf([step("a", { x: 100, y: 100 }), step("b", { x: 500, y: 100 })])
    const nudged = placeStep(two, "b", 110, 110)
    expect(nudged.dialogue.steps[0].x).toBe(100)
    expect(nudged.dialogue.steps[0].y).toBe(100)
    expect(overlapping(nudged.dialogue)).toBe(false)

    // Measured heights govern nudging: a drop leaving at least GAP_Y/2 (14px) clearance stays at the dropped position.
    const sizes = new Map([
      ["a", { width: NODE_WIDTH, height: 120 }],
      ["b", { width: NODE_WIDTH, height: 120 }],
    ])
    const kept = placeStep(two, "b", 100, 234, sizes)
    expect(kept.dialogue.steps[1].x).toBe(100)
    expect(kept.dialogue.steps[1].y).toBe(234)
  })

  it("adds a linked step below a measured step taller than its estimate", () => {
    const base = npcOf([step("a", { x: 0, y: 0 }), step("b", { x: NODE_WIDTH + 64, y: 0 })])
    const sizes = new Map([
      ["a", { width: NODE_WIDTH, height: 140 }],
      ["b", { width: NODE_WIDTH, height: 260 }],
    ])
    const added = addStep(base, "a", sizes)
    const placed = added.npc.dialogue.steps[2]
    expect(placed.x).toBe(NODE_WIDTH + 64)
    expect(placed.y).toBeGreaterThanOrEqual(260)
  })

  it("estimates an unmeasured card at its tallest, whatever its texts", () => {
    const short = step("a", { pages: [{ en: "Hi", de: "x" }], answers: [{ text: { en: "Yes", de: "x" } }] })
    const wide = step("b", {
      pages: [{ en: "W".repeat(90), de: "x" }],
      answers: [{ text: { en: "W".repeat(14), de: "x" } }],
    })
    expect(nodeHeight(short)).toBe(nodeHeight(wide))
    expect(nodeHeight(wide)).toBe(44 + 85 + 17 + 52)
  })

  it("leaves a saved layout that only an unmeasured estimate would overlap", () => {
    const saved = npcOf([step("a", { x: 24, y: 24 }), step("b", { x: 24, y: 184 })])
    expect(overlapping(saved.dialogue)).toBe(false)
    expect(overlapping(npcOf([step("a"), step("b")]).dialogue)).toBe(true)
  })

  it("adds a step at given coordinates without overlapping existing steps", () => {
    const base = npcOf([step("a", { x: 0, y: 0 })])
    const added = addStepAt(base, -400.2, 20.6)
    expect(added.npc.dialogue.steps[1].x).toBe(-400)
    expect(added.npc.dialogue.steps[1].y).toBe(21)
    const onTop = addStepAt(base, 10, 10)
    expect(overlapping(onTop.npc.dialogue)).toBe(false)
  })

  it("ends whatever led to a deleted step and moves the start off it", () => {
    const npc = npcOf([step("a", { next: "b" }), step("b"), step("c", { answers: [{ text: said, next: "b" }] })])
    const without = deleteStep(npc, "b")
    expect(without.dialogue.steps).toEqual([step("a"), step("c", { answers: [{ text: said }] })])
    expect(deleteStep(npc, "a").dialogue.start).toBe("b")
  })

  it("keeps the last step", () => {
    const npc = npcOf([step("a")])
    expect(deleteStep(npc, "a")).toBe(npc)
  })
})

describe("the order and arrangement of the steps", () => {
  const npc = npcOf(
    [
      step("lost"),
      step("ask", { answers: [{ text: said, next: "work" }, { text: said, next: "valley" }, { text: said }] }),
      step("valley", { next: "ask" }),
      step("work"),
      step("hello", { next: "ask" }),
    ],
    "hello",
  )

  it("follows the dialogue from its start and lists unlinked steps last", () => {
    expect(ordered(npc.dialogue).map((entry) => [entry.step.id, entry.linked])).toEqual([
      ["hello", true],
      ["ask", true],
      ["work", true],
      ["valley", true],
      ["lost", false],
    ])
  })

  it("numbers steps in the order they were added until they are put in reading order", () => {
    expect([...stepNumbers(npc.dialogue).entries()]).toEqual([
      ["lost", 1],
      ["ask", 2],
      ["valley", 3],
      ["work", 4],
      ["hello", 5],
    ])
    const linked = setThen(npc, "lost", { to: "step", step: "work" })
    expect(stepNumbers(linked.dialogue)).toEqual(stepNumbers(npc.dialogue))
    expect([...stepNumbers(inReadingOrder(npc).dialogue).entries()]).toEqual([
      ["hello", 1],
      ["ask", 2],
      ["work", 3],
      ["valley", 4],
      ["lost", 5],
    ])
  })

  it("arranges steps that cover each other into columns that do not", () => {
    expect(overlapping(npc.dialogue)).toBe(true)
    const tidy = arranged(npc)
    expect(overlapping(tidy.dialogue)).toBe(false)
    const at = (id: string) => tidy.dialogue.steps.find((each) => each.id === id)!
    expect(at("ask").x).toBeGreaterThan(at("hello").x + NODE_WIDTH)
    expect(at("valley").y).toBeGreaterThanOrEqual(at("work").y + nodeHeight(at("work")))
  })
})

describe("problems, warnings and missing text counts", () => {
  it("accepts a named, placed NPC whose texts are all there", () => {
    expect(problemsOf(npcOf([step("a")]), undefined, menus)).toEqual([])
  })

  it("lists missing name, position, step text and answer text in English-first order", () => {
    const npc = {
      ...blankNpc("00000000-0000-0000-0000-000000000001"),
      name: { de: "Runa", en: " " },
      dialogue: {
        start: "a",
        steps: [
          step("a", { next: "b" }),
          step("b", { pages: [{ de: "", en: "b" }], answers: [{ text: { de: "x", en: "" } }] }),
        ],
      },
    }
    expect(problemsOf(npc)).toEqual([
      { problem: "name", language: "en" },
      { problem: "place" },
      { problem: "step-text", language: "de", step: "b", page: 0 },
      { problem: "answer-text", language: "en", step: "b", answer: 0 },
    ])
    expect(missingCount(npc.dialogue.steps[1])).toBe(2)
  })

  it("flags an unregistered menu only once menus have loaded", () => {
    const npc = npcOf([step("a", { menu: "missing-menu" })])
    expect(problemsOf(npc, undefined, undefined)).toEqual([])
    expect(problemsOf(npc, undefined, menus)).toEqual([{ problem: "menu-unknown", step: "a", menu: "missing-menu" }])
  })

  it("reports unlinked steps and width-cut texts as non-blocking warnings", () => {
    const npc = npcOf([step("a", { pages: [{ en: "wide", de: "ok" }] }), step("orphan")])
    const measured = new Map([
      [
        measureKey({ text: "wide", kind: "BODY", answers: 0 }),
        { lines: ["wide"], fitted: ["wide"], width: 300, room: 226, lineLimit: 6, fits: false },
      ],
    ])
    expect(problemsOf(npc, measured, menus)).toEqual([])
    expect(warningsOf(npc, measured)).toEqual([
      { warning: "step-wide", language: "en", step: "a", page: 0 },
      { warning: "unlinked", step: "orphan" },
    ])
  })

  it("adds, edits and removes explicit pages while keeping the last page", () => {
    const start = npcOf([step("a")])
    const two = setStepPageText(addPage(start, "a"), "a", 1, "en", "Page two")
    expect(two.dialogue.steps[0].pages).toEqual([
      { de: "a de", en: "a en" },
      { de: "", en: "Page two" },
    ])
    const back = removePage(two, "a", 1)
    expect(back.dialogue.steps[0].pages).toEqual([{ de: "a de", en: "a en" }])
    expect(removePage(back, "a", 0).dialogue.steps[0].pages).toHaveLength(1)
  })

  it("refuses a page that exceeds its measured line limit", () => {
    const npc = npcOf([step("a", { pages: [{ de: "kurz", en: "too tall" }] })])
    const measured = new Map([
      [
        measureKey({ text: "too tall", kind: "BODY", answers: 0 }),
        {
          lines: ["1", "2", "3", "4", "5", "6", "7"],
          fitted: ["1", "2", "3", "4", "5", "6…"],
          width: 100,
          room: 226,
          lineLimit: 6,
          fits: false,
        },
      ],
    ])
    expect(problemsOf(npc, measured)).toEqual([{ problem: "step-tall", language: "en", step: "a", page: 0, limit: 6 }])
  })
})

describe("a draft against what is published", () => {
  it("is the same whatever the order of its keys, and differs by one letter", () => {
    const npc = npcOf([step("a")])
    const reordered = { ...npc, name: { en: "Runa", de: "Runa" } }
    expect(sameNpc(npc, reordered)).toBe(true)
    expect(sameNpc(npc, { ...npc, name: { de: "Runa", en: "Runas" } })).toBe(false)
  })
})

describe("reordering, answer menus, duplication and DAG auto-layout", () => {
  it("reorders pages and answers cleanly", () => {
    const base = npcOf([
      step("a", {
        pages: [
          { en: "P1", de: "P1" },
          { en: "P2", de: "P2" },
          { en: "P3", de: "P3" },
        ],
        answers: [
          { text: { en: "A1", de: "A1" }, next: "b" },
          { text: { en: "A2", de: "A2" }, menu: "wheel" },
        ],
      }),
    ])
    const movedPage = movePage(base, "a", 2, 0)
    expect(movedPage.dialogue.steps[0].pages.map((p) => p.en)).toEqual(["P3", "P1", "P2"])
    const movedAnswer = moveAnswer(base, "a", 1, 0)
    expect(movedAnswer.dialogue.steps[0].answers.map((a) => a.text.en)).toEqual(["A2", "A1"])
    expect(answerThenOf(movedAnswer.dialogue.steps[0].answers[0])).toEqual({ to: "menu", menu: "wheel" })
  })

  it("supports direct menu handoffs on answers and flags unknown menus", () => {
    const base = npcOf([step("a", { answers: [{ text: { en: "Spin", de: "Drehen" } }] })])
    const withMenu = setAnswerThen(base, "a", 0, { to: "menu", menu: "wheel" })
    expect(answerThenOf(withMenu.dialogue.steps[0].answers[0])).toEqual({ to: "menu", menu: "wheel" })
    expect(problemsOf(withMenu, undefined, [{ key: "wheel", hint: { en: "Wheel", de: "Rad" } }])).toEqual([])
    expect(problemsOf(withMenu, undefined, [])).toEqual([
      { problem: "answer-menu-unknown", step: "a", answer: 0, menu: "wheel" },
    ])
  })

  it("duplicates an NPC as an unpublished draft with cleared position and unique name", () => {
    const original = npcOf([step("a")])
    const first = duplicateNpcDraft(original, "copy-1", [original])
    expect(first.name.en).toBe("Runa (Copy)")
    expect(first.place.world).toBe("")
    const second = duplicateNpcDraft(original, "copy-2", [original, first])
    expect(second.name.en).toBe("Runa (Copy 2)")
  })

  it("lays out branching DAGs with longest-path columns and zero overlaps", () => {
    const branching = npcOf([
      step("a", {
        answers: [
          { text: { en: "Short", de: "Kurz" }, next: "c" },
          { text: { en: "Long", de: "Lang" }, next: "b" },
        ],
      }),
      step("b", { next: "c" }),
      step("c"),
      step("orphan"),
    ])
    const laidOut = arranged(branching)
    expect(overlapping(laidOut.dialogue)).toBe(false)
    const byId = new Map(laidOut.dialogue.steps.map((s) => [s.id, s]))
    expect(byId.get("a")!.x).toBeLessThan(byId.get("b")!.x)
    expect(byId.get("b")!.x).toBeLessThan(byId.get("c")!.x)
    expect(byId.get("orphan")!.y).toBeGreaterThan(byId.get("a")!.y)
  })
})

describe("the arms of a skin", () => {
  it("reads a skin as slim when the fourth column of its right arm is empty", () => {
    expect(isSlim(() => 0)).toBe(true)
    expect(isSlim((x, y) => (x === 54 && y === 31 ? 255 : 0))).toBe(false)
  })
})
