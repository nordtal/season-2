import {
  ApiError,
  type Dialogue,
  type Npc,
  type NpcAnswer,
  type NpcMenu,
  type NpcStep,
  type NpcTextMeasurement,
  type Words,
} from "@/lib/api"
import { measureKey } from "@/lib/queries-npcs"
import { t } from "@/lib/texts"

/** The NPC's name as the page calls it: the English one, as Steward is English. */
export function npcTitle(npc: Npc): string {
  return npc.name.en.trim() || npc.name.de.trim() || t("steward.npcs.unnamed")
}

/** Extracts all structured problem messages from a 400 NPC_REFUSED error body, if present. */
export function serverProblemsOf(error: unknown): string[] {
  if (!(error instanceof ApiError) || !Array.isArray(error.body?.problems)) return []
  return error.body.problems
    .map((entry: unknown) =>
      typeof entry === "object" && entry !== null && "message" in entry && typeof entry.message === "string"
        ? entry.message
        : "",
    )
    .filter((line) => line !== "")
}

/**
 * An NPC's draft as the editor changes it: every edit answers a new NPC, and the canvas geometry follows from the steps alone.
 */

export type Language = "en" | "de"

/** English first, as the editor and problems list order the two texts. */
export const LANGUAGES: readonly Language[] = ["en", "de"]

/** The most answers a step offers, as the panel holds them. */
export const MOST_ANSWERS = 3

/** The most explicit pages a single step holds. */
export const MOST_PAGES = 20

/** The longest text the length check measures. */
export const LONGEST_TEXT = 2000

/** The longest name, as the table holds it. */
export const LONGEST_NAME = 32

/** What follows a text or an answer: the end, a menu or another step. */
export type Then = { to: "end" } | { to: "menu"; menu: string } | { to: "step"; step: string }

export function thenOf(step: NpcStep): Then {
  if (step.menu !== undefined) return { to: "menu", menu: step.menu }
  return step.next === undefined ? { to: "end" } : { to: "step", step: step.next }
}

/** What follows an answer: a direct menu hand-off, another step, or the end of the dialogue. */
export function answerThenOf(answer: NpcAnswer): Then {
  if (answer.menu !== undefined) return { to: "menu", menu: answer.menu }
  return answer.next === undefined ? { to: "end" } : { to: "step", step: answer.next }
}

const NO_WORDS: Words = { de: "", en: "" }

/** A new NPC: no name, no position, and one empty step to start with. */
export function blankNpc(id: string): Npc {
  return {
    id,
    name: NO_WORDS,
    place: { world: "", x: 0, y: 0, z: 0, yaw: 0 },
    pose: "STAND",
    pitch: 1,
    equipment: {},
    dialogue: { start: "step-1", steps: [{ id: "step-1", x: MARGIN, y: MARGIN, pages: [NO_WORDS], answers: [] }] },
    skinModel: "CLASSIC",
    plate: { colour: "BLUE" },
  }
}

function uniqueCopyName(base: string, suffix: string, existing: ReadonlySet<string>): string {
  const trimmed = base.trim()
  const make = (tag: string) => {
    const maxBase = Math.max(0, LONGEST_NAME - tag.length)
    const head = trimmed.length > maxBase ? trimmed.slice(0, maxBase).trimEnd() : trimmed
    return `${head}${tag}`
  }
  const first = make(suffix)
  if (!existing.has(first.toLowerCase())) return first
  for (let index = 2; index < 100; index++) {
    const candidate = make(`${suffix.slice(0, -1)} ${index})`)
    if (!existing.has(candidate.toLowerCase())) return candidate
  }
  return first
}

/**
 * Builds an unpublished copy of `source` with a fresh id, unique copy name, and cleared position so it never stacks on
 * the original live NPC.
 */
export function duplicateNpcDraft(source: Npc, id: string, existing: readonly Npc[]): Npc {
  const enNames = new Set(existing.map((npc) => npc.name.en.trim().toLowerCase()))
  const deNames = new Set(existing.map((npc) => npc.name.de.trim().toLowerCase()))
  return {
    ...source,
    id,
    name: {
      en: uniqueCopyName(source.name.en, " (Copy)", enNames),
      de: uniqueCopyName(source.name.de, " (Kopie)", deNames),
    },
    place: { world: "", x: 0, y: 0, z: 0, yaw: 0 },
  }
}

/** A value's JSON with its keys in order, so two NPCs that hold the same compare equal. */
function canonical(value: unknown): string {
  return JSON.stringify(value, (_, inner: unknown) =>
    typeof inner === "object" && inner !== null && !Array.isArray(inner)
      ? Object.fromEntries(Object.entries(inner).toSorted(([a], [b]) => a.localeCompare(b)))
      : inner,
  )
}

/** Whether a draft holds exactly what is published. */
export function sameNpc(a: Npc, b: Npc): boolean {
  return canonical(a) === canonical(b)
}

function withSteps(npc: Npc, steps: NpcStep[], start = npc.dialogue.start): Npc {
  return { ...npc, dialogue: { start, steps } }
}

function editStep(npc: Npc, id: string, edit: (step: NpcStep) => NpcStep): Npc {
  return withSteps(
    npc,
    npc.dialogue.steps.map((step) => (step.id === id ? edit(step) : step)),
  )
}

export function stepOf(dialogue: Dialogue, id: string | undefined): NpcStep | undefined {
  return dialogue.steps.find((step) => step.id === id)
}

export function setStepPageText(npc: Npc, id: string, pageIndex: number, language: Language, text: string): Npc {
  return editStep(npc, id, (step) => ({
    ...step,
    pages: step.pages.map((page, at) => (at === pageIndex ? { ...page, [language]: text } : page)),
  }))
}

/** Appends a blank explicit page to a step, up to `MOST_PAGES`. */
export function addPage(npc: Npc, id: string): Npc {
  return editStep(npc, id, (step) =>
    step.pages.length >= MOST_PAGES ? step : { ...step, pages: [...step.pages, NO_WORDS] },
  )
}

/** Removes an explicit page from a step; the last remaining page stays. */
export function removePage(npc: Npc, id: string, pageIndex: number): Npc {
  return editStep(npc, id, (step) =>
    step.pages.length <= 1 ? step : { ...step, pages: step.pages.filter((_, at) => at !== pageIndex) },
  )
}

/** Moves an explicit page from `from` to `to` within a step. */
export function movePage(npc: Npc, id: string, from: number, to: number): Npc {
  return editStep(npc, id, (step) => {
    if (from === to || from < 0 || to < 0 || from >= step.pages.length || to >= step.pages.length) return step
    const pages = [...step.pages]
    const [moved] = pages.splice(from, 1)
    pages.splice(to, 0, moved)
    return { ...step, pages }
  })
}

/** Sets what follows a step's text. A step with answers keeps them, since its answers say what follows. */
export function setThen(npc: Npc, id: string, then: Then): Npc {
  return editStep(npc, id, (step) => {
    const { next: _next, menu: _menu, ...rest } = step
    if (then.to === "menu") return { ...rest, menu: then.menu }
    return then.to === "step" ? { ...rest, next: then.step } : rest
  })
}

function editAnswer(npc: Npc, id: string, index: number, edit: (answer: NpcAnswer) => NpcAnswer): Npc {
  return editStep(npc, id, (step) => ({
    ...step,
    answers: step.answers.map((answer, at) => (at === index ? edit(answer) : answer)),
  }))
}

export function setAnswerText(npc: Npc, id: string, index: number, language: Language, text: string): Npc {
  return editAnswer(npc, id, index, (answer) => ({ ...answer, text: { ...answer.text, [language]: text } }))
}

/** Sets where an answer leads: a step, a direct menu hand-off, or the end of the dialogue. */
export function setAnswerThen(npc: Npc, id: string, index: number, then: Then): Npc {
  return editAnswer(npc, id, index, (answer) => {
    if (then.to === "menu") return { text: answer.text, menu: then.menu }
    return then.to === "step" ? { text: answer.text, next: then.step } : { text: answer.text }
  })
}

/** Moves an answer from `from` to `to` within a step. */
export function moveAnswer(npc: Npc, id: string, from: number, to: number): Npc {
  return editStep(npc, id, (step) => {
    if (from === to || from < 0 || to < 0 || from >= step.answers.length || to >= step.answers.length) return step
    const answers = [...step.answers]
    const [moved] = answers.splice(from, 1)
    answers.splice(to, 0, moved)
    return { ...step, answers }
  })
}

/**
 * Adds an empty answer. The first answer takes over the step's next step or menu hand-off, because a step with answers
 * carries its branching on the answers themselves.
 */
export function addAnswer(npc: Npc, id: string): Npc {
  return editStep(npc, id, (step) => {
    if (step.answers.length >= MOST_ANSWERS) return step
    const { next, menu, ...rest } = step
    const answer: NpcAnswer =
      step.answers.length === 0 && menu !== undefined
        ? { text: NO_WORDS, menu }
        : step.answers.length === 0 && next !== undefined
          ? { text: NO_WORDS, next }
          : { text: NO_WORDS }
    return { ...rest, answers: [...step.answers, answer] }
  })
}

/** Removes an answer. The step whose last answer goes takes over where that answer led. */
export function removeAnswer(npc: Npc, id: string, index: number): Npc {
  return editStep(npc, id, (step) => {
    const answers = step.answers.filter((_, at) => at !== index)
    const last = step.answers.length === 1 ? step.answers[0] : undefined
    if (last?.menu !== undefined) return { ...step, answers, menu: last.menu }
    return last?.next === undefined ? { ...step, answers } : { ...step, answers, next: last.next }
  })
}

export function setStart(npc: Npc, id: string): Npc {
  return withSteps(npc, npc.dialogue.steps, id)
}

export type Point = { x: number; y: number }
export type NodeSize = { width: number; height: number }
export type NodeSizes = ReadonlyMap<string, NodeSize>

/** The canvas: every step is a card of one width, and its height follows from its rows when unmeasured. */
export const NODE_WIDTH = 272
export const MARGIN = 24
export const GAP_X = 64
export const GAP_Y = 28
const HEADER_HEIGHT = 44
const BODY_HEIGHT = 85
const LEAST_BODY_HEIGHT = 35
const ROWS_PADDING = 17
const MOST_ROW_HEIGHT = 52
const LEAST_ROW_HEIGHT = 32
const ROW_GAP = 4

/**
 * The most a step's card can take before it is measured: header, the three lines its text is clamped to, and rows of
 * the two lines an answer is clamped to. An upper bound, so a step placed from it never covers the rendered card.
 */
export function nodeHeight(step: NpcStep): number {
  const rows = Math.max(1, step.answers.length)
  return HEADER_HEIGHT + BODY_HEIGHT + ROWS_PADDING + rows * MOST_ROW_HEIGHT + (rows - 1) * ROW_GAP
}

/** The least a step's card can take: one line of text and rows of one line. */
function leastHeight(step: NpcStep): number {
  const rows = Math.max(1, step.answers.length)
  return HEADER_HEIGHT + LEAST_BODY_HEIGHT + ROWS_PADDING + rows * LEAST_ROW_HEIGHT + (rows - 1) * ROW_GAP
}

export function sizeOf(step: NpcStep, sizes?: NodeSizes): NodeSize {
  const measured = sizes?.get(step.id)
  if (measured && measured.width > 0 && measured.height > 0) return measured
  return { width: NODE_WIDTH, height: nodeHeight(step) }
}

function rectsOverlap(
  ax: number,
  ay: number,
  aw: number,
  ah: number,
  bx: number,
  by: number,
  bw: number,
  bh: number,
  pad = 0,
): boolean {
  return ax < bx + bw + pad && bx < ax + aw + pad && ay < by + bh + pad && by < ay + ah + pad
}

/** Nudges a single box to the nearest free integer position when it overlaps another step. */
function freePlace(others: NpcStep[], x: number, y: number, size: NodeSize, sizes?: NodeSizes): Point {
  const startX = Math.round(x)
  const startY = Math.round(y)
  const clear = (cx: number, cy: number) =>
    others.every((other) => {
      const otherSize = sizeOf(other, sizes)
      return !rectsOverlap(
        cx,
        cy,
        size.width,
        size.height,
        other.x,
        other.y,
        otherSize.width,
        otherSize.height,
        GAP_Y / 2,
      )
    })
  if (clear(startX, startY)) return { x: startX, y: startY }
  const step = 24
  for (let ring = 1; ring <= 40; ring++) {
    let best: Point | undefined
    let bestDist = Infinity
    for (let dx = -ring; dx <= ring; dx++) {
      for (let dy = -ring; dy <= ring; dy++) {
        if (Math.abs(dx) !== ring && Math.abs(dy) !== ring) continue
        const cx = startX + dx * step
        const cy = startY + dy * step
        if (!clear(cx, cy)) continue
        const dist = Math.hypot(cx - startX, cy - startY)
        if (dist < bestDist) {
          bestDist = dist
          best = { x: cx, y: cy }
        }
      }
    }
    if (best !== undefined) return best
  }
  return { x: startX, y: startY }
}

/** Moves a step to whole pixels, allowing negative coordinates. */
export function moveStep(npc: Npc, id: string, x: number, y: number): Npc {
  return editStep(npc, id, (step) => ({ ...step, x: Math.round(x), y: Math.round(y) }))
}

/** Places a dropped step at integer coordinates, nudging only the dropped step if it overlaps another. */
export function placeStep(npc: Npc, id: string, x: number, y: number, sizes?: NodeSizes): Npc {
  const target = stepOf(npc.dialogue, id)
  if (target === undefined) return npc
  const others = npc.dialogue.steps.filter((each) => each.id !== id)
  const placed = freePlace(others, x, y, sizeOf(target, sizes), sizes)
  return editStep(npc, id, (step) => ({ ...step, x: placed.x, y: placed.y }))
}

function freeId(dialogue: Dialogue): string {
  const taken = new Set(dialogue.steps.map((step) => step.id))
  let number = dialogue.steps.length + 1
  while (taken.has(`step-${number}`)) number++
  return `step-${number}`
}

/**
 * Adds an empty step to the right of `from` (or at the margin) and moves it down until it covers no other step.
 */
export function addStep(npc: Npc, from: string | undefined, sizes?: NodeSizes): { npc: Npc; id: string } {
  const id = freeId(npc.dialogue)
  const origin = stepOf(npc.dialogue, from)
  const x = origin === undefined ? MARGIN : origin.x + sizeOf(origin, sizes).width + GAP_X
  let y = origin === undefined ? MARGIN : origin.y
  const height = nodeHeight({ id, x, y, pages: [NO_WORDS], answers: [] })
  for (let moved = true; moved;) {
    moved = false
    for (const other of npc.dialogue.steps) {
      const otherSize = sizeOf(other, sizes)
      if (rectsOverlap(x, y, NODE_WIDTH, height, other.x, other.y, otherSize.width, otherSize.height, GAP_Y / 2)) {
        y = other.y + otherSize.height + GAP_Y
        moved = true
      }
    }
  }
  const step: NpcStep = { id, x: Math.round(x), y: Math.round(y), pages: [NO_WORDS], answers: [] }
  return { npc: withSteps(npc, [...npc.dialogue.steps, step]), id }
}

/** Adds an empty step at canvas coordinates `(x, y)`, nudging if it overlaps an existing step. */
export function addStepAt(npc: Npc, x: number, y: number, sizes?: NodeSizes): { npc: Npc; id: string } {
  const id = freeId(npc.dialogue)
  const blank: NpcStep = { id, x: 0, y: 0, pages: [NO_WORDS], answers: [] }
  const placed = freePlace(npc.dialogue.steps, x, y, { width: NODE_WIDTH, height: nodeHeight(blank) }, sizes)
  const step: NpcStep = { ...blank, x: placed.x, y: placed.y }
  return { npc: withSteps(npc, [...npc.dialogue.steps, step]), id }
}

/**
 * Deletes a step. Whatever led to it ends the dialogue instead, and a dialogue that started there starts at its first
 * remaining step. The last step stays.
 */
export function deleteStep(npc: Npc, id: string): Npc {
  if (npc.dialogue.steps.length <= 1) return npc
  const steps = npc.dialogue.steps
    .filter((step) => step.id !== id)
    .map((step) => {
      const answers = step.answers.map((answer) => {
        if (answer.next !== id) return answer
        const { next: _next, ...rest } = answer
        return rest
      })
      if (step.next !== id) return { ...step, answers }
      const { next: _next, ...rest } = step
      return { ...rest, answers }
    })
  return withSteps(npc, steps, npc.dialogue.start === id ? steps[0].id : npc.dialogue.start)
}

/** The steps a step leads to, its answers' first and in their order. */
function followers(step: NpcStep): string[] {
  const ids = step.answers.flatMap((answer) => (answer.next === undefined ? [] : [answer.next]))
  return step.next === undefined ? ids : [...ids, step.next]
}

export type Ordered = { step: NpcStep; linked: boolean; depth: number }

/**
 * The steps in the order a player can meet them, from the start and each answer's step before the next answer's. The
 * steps nothing leads to come last, in the order they were added.
 */
export function ordered(dialogue: Dialogue): Ordered[] {
  const seen = new Set<string>()
  const found: Ordered[] = []
  const visit = (id: string, depth: number) => {
    const step = stepOf(dialogue, id)
    if (step === undefined || seen.has(id)) return
    seen.add(id)
    found.push({ step, linked: true, depth })
    followers(step).forEach((next) => visit(next, depth + 1))
  }
  visit(dialogue.start, 0)
  for (const step of dialogue.steps) {
    if (!seen.has(step.id)) found.push({ step, linked: false, depth: 0 })
  }
  return found
}

/**
 * Maps each step id to its 1-based number: its place in the order the steps were added, so linking or adding a step
 * never renumbers another. `inReadingOrder` renumbers them all.
 */
export function stepNumbers(dialogue: Dialogue): Map<string, number> {
  return new Map(dialogue.steps.map((step, index) => [step.id, index + 1]))
}

/** Puts the steps in the order a player meets them, so their numbers follow that order. */
export function inReadingOrder(npc: Npc): Npc {
  return withSteps(
    npc,
    ordered(npc.dialogue).map((entry) => entry.step),
  )
}

/** Blocking problems that keep a draft from publishing or playing. */
export type Problem =
  | { problem: "name"; language: Language }
  | { problem: "place" }
  | { problem: "step-text"; language: Language; step: string; page: number }
  | { problem: "step-tall"; language: Language; step: string; page: number; limit: number }
  | { problem: "answer-text"; language: Language; step: string; answer: number }
  | { problem: "menu-unknown"; step: string; menu: string }
  | { problem: "answer-menu-unknown"; step: string; answer: number; menu: string }

/** Non-blocking warnings shown in the second group of the problems list. */
export type Warning =
  | { warning: "unlinked"; step: string }
  | { warning: "step-wide"; language: Language; step: string; page: number }
  | { warning: "answer-wide"; language: Language; step: string; answer: number }

/**
 * Blocking problems of a draft, English first: NPC name and position, then each step in reading order.
 * An unregistered menu is flagged only when `menus` has loaded.
 */
export function problemsOf(npc: Npc, measured?: Map<string, NpcTextMeasurement>, menus?: NpcMenu[]): Problem[] {
  const problems: Problem[] = []
  for (const language of LANGUAGES) {
    if (npc.name[language].trim() === "") problems.push({ problem: "name", language })
  }
  if (npc.place.world.trim() === "") problems.push({ problem: "place" })
  const menuKeys = menus === undefined ? undefined : new Set(menus.map((menu) => menu.key))
  for (const { step } of ordered(npc.dialogue)) {
    step.pages.forEach((page, index) => {
      const answers = index === step.pages.length - 1 ? step.answers.length : 0
      for (const language of LANGUAGES) {
        if (page[language].trim() === "") {
          problems.push({ problem: "step-text", language, step: step.id, page: index })
        } else {
          const check = measured?.get(measureKey({ text: page[language], kind: "BODY", answers, language }))
          if (check !== undefined && check.lines.length > check.lineLimit) {
            problems.push({ problem: "step-tall", language, step: step.id, page: index, limit: check.lineLimit })
          }
        }
      }
    })
    step.answers.forEach((answer, answerIndex) => {
      for (const language of LANGUAGES) {
        if (answer.text[language].trim() === "") {
          problems.push({ problem: "answer-text", language, step: step.id, answer: answerIndex })
        }
      }
      if (answer.menu !== undefined && menuKeys !== undefined && !menuKeys.has(answer.menu)) {
        problems.push({ problem: "answer-menu-unknown", step: step.id, answer: answerIndex, menu: answer.menu })
      }
    })
    if (step.answers.length === 0 && step.menu !== undefined && menuKeys !== undefined && !menuKeys.has(step.menu)) {
      problems.push({ problem: "menu-unknown", step: step.id, menu: step.menu })
    }
  }
  return problems
}

/** Non-blocking warnings of a draft: unlinked steps and texts the panel cuts width-wise. */
export function warningsOf(npc: Npc, measured?: Map<string, NpcTextMeasurement>): Warning[] {
  const warnings: Warning[] = []
  for (const { step, linked } of ordered(npc.dialogue)) {
    if (!linked) warnings.push({ warning: "unlinked", step: step.id })
    step.pages.forEach((page, index) => {
      const answers = index === step.pages.length - 1 ? step.answers.length : 0
      for (const language of LANGUAGES) {
        if (page[language].trim() === "") continue
        const check = measured?.get(measureKey({ text: page[language], kind: "BODY", answers, language }))
        if (check !== undefined && !check.fits && check.lines.length <= check.lineLimit) {
          warnings.push({ warning: "step-wide", language, step: step.id, page: index })
        }
      }
    })
    step.answers.forEach((answer, answerIndex) => {
      for (const language of LANGUAGES) {
        if (answer.text[language].trim() === "") continue
        const check = measured?.get(measureKey({ text: answer.text[language], kind: "ANSWER", answers: 0, language }))
        if (check !== undefined && !check.fits) {
          warnings.push({ warning: "answer-wide", language, step: step.id, answer: answerIndex })
        }
      }
    })
  }
  return warnings
}

/** Count of missing texts on a step across both languages (pages and answers). */
export function missingCount(step: NpcStep): number {
  let count = 0
  for (const page of step.pages) {
    for (const language of LANGUAGES) {
      if (page[language].trim() === "") count++
    }
  }
  for (const answer of step.answers) {
    for (const language of LANGUAGES) {
      if (answer.text[language].trim() === "") count++
    }
  }
  return count
}

/** A step's first page text as a short name: English, or German where there is no English. */
export function labelOf(step: NpcStep): string {
  const first = step.pages[0]
  return first ? first.en.trim() || first.de.trim() : ""
}

/** Whether two steps cover each other on the canvas, as steps saved without a place do. */
export function overlapping(dialogue: Dialogue, sizes?: NodeSizes): boolean {
  // An unmeasured card counts at its least, so a layout that only might overlap is left as it was saved.
  const sizeFor = (step: NpcStep) => sizes?.get(step.id) ?? { width: NODE_WIDTH, height: leastHeight(step) }
  return dialogue.steps.some((a, index) => {
    const aSize = sizeFor(a)
    return dialogue.steps.slice(index + 1).some((b) => {
      const bSize = sizeFor(b)
      return rectsOverlap(a.x, a.y, aSize.width, aSize.height, b.x, b.y, bSize.width, bSize.height)
    })
  })
}

/**
 * Deterministic hierarchical DAG auto-layout: breaks cycles from `start`, assigns longest-path columns so forward edges
 * flow left-to-right, orders each column by parent barycenter with reading-order tie-breaking, and places unlinked
 * steps cleanly below the main graph with zero overlaps.
 */
export function arranged(npc: Npc, sizes?: NodeSizes): Npc {
  const entries = ordered(npc.dialogue)
  const readingRank = new Map(entries.map((entry, index) => [entry.step.id, index]))
  const byId = new Map(npc.dialogue.steps.map((step) => [step.id, step]))
  const linkedSteps = entries.filter((entry) => entry.linked).map((entry) => entry.step)
  const unlinkedSteps = entries.filter((entry) => !entry.linked).map((entry) => entry.step)

  // Step 1: DFS from start to classify back-edges and collect DAG edges.
  const visiting = new Set<string>()
  const visited = new Set<string>()
  const dagChildren = new Map<string, string[]>()
  const dagParents = new Map<string, string[]>()
  for (const step of linkedSteps) {
    dagChildren.set(step.id, [])
    dagParents.set(step.id, [])
  }
  const dfs = (id: string) => {
    const step = byId.get(id)
    if (!step) return
    visiting.add(id)
    visited.add(id)
    for (const nextId of followers(step)) {
      if (!byId.has(nextId)) continue
      if (visiting.has(nextId)) continue
      dagChildren.get(id)?.push(nextId)
      dagParents.get(nextId)?.push(id)
      if (!visited.has(nextId)) dfs(nextId)
    }
    visiting.delete(id)
  }
  if (byId.has(npc.dialogue.start)) dfs(npc.dialogue.start)

  // Step 2: Longest-path layering (Kahn's topological sort on DAG edges).
  const inDegree = new Map<string, number>()
  const column = new Map<string, number>()
  for (const step of linkedSteps) {
    inDegree.set(step.id, dagParents.get(step.id)?.length ?? 0)
    column.set(step.id, 0)
  }
  const queue = linkedSteps.filter((step) => (inDegree.get(step.id) ?? 0) === 0).map((step) => step.id)
  for (let head = 0; head < queue.length; head++) {
    const current = queue[head]
    const currentCol = column.get(current) ?? 0
    for (const child of dagChildren.get(current) ?? []) {
      column.set(child, Math.max(column.get(child) ?? 0, currentCol + 1))
      const remaining = (inDegree.get(child) ?? 1) - 1
      inDegree.set(child, remaining)
      if (remaining === 0) queue.push(child)
    }
  }

  // Step 3: Group by column and place left-to-right with barycenter ordering.
  const columns = new Map<number, NpcStep[]>()
  for (const step of linkedSteps) {
    const col = column.get(step.id) ?? 0
    const bucket = columns.get(col)
    if (bucket) bucket.push(step)
    else columns.set(col, [step])
  }
  const places = new Map<string, Point>()
  const sortedCols = [...columns.keys()].toSorted((a, b) => a - b)
  let maxBottom = MARGIN
  for (const col of sortedCols) {
    const bucket = columns.get(col) ?? []
    const barycenter = (step: NpcStep): number => {
      const parents = (dagParents.get(step.id) ?? []).filter((p) => places.has(p))
      if (parents.length === 0) return readingRank.get(step.id) ?? 0
      const sum = parents.reduce((acc, parentId) => {
        const pt = places.get(parentId)!
        const parentStep = byId.get(parentId)!
        return acc + pt.y + sizeOf(parentStep, sizes).height / 2
      }, 0)
      return sum / parents.length
    }
    bucket.sort((a, b) => barycenter(a) - barycenter(b) || (readingRank.get(a.id) ?? 0) - (readingRank.get(b.id) ?? 0))
    const x = MARGIN + col * (NODE_WIDTH + GAP_X)
    let y = MARGIN
    for (const step of bucket) {
      const h = sizeOf(step, sizes).height
      const parents = (dagParents.get(step.id) ?? []).filter((p) => places.has(p))
      if (parents.length > 0) {
        const desiredY = Math.round(barycenter(step) - h / 2)
        if (desiredY > y) y = desiredY
      }
      places.set(step.id, { x, y })
      y += h + GAP_Y
      if (y > maxBottom) maxBottom = y
    }
  }

  // Step 4: Place unlinked steps in a clean row below the main graph.
  if (unlinkedSteps.length > 0) {
    const unlinkedY = linkedSteps.length > 0 ? maxBottom + GAP_Y : MARGIN
    let unlinkedX = MARGIN
    for (const step of unlinkedSteps) {
      places.set(step.id, { x: unlinkedX, y: unlinkedY })
      unlinkedX += sizeOf(step, sizes).width + GAP_X
    }
  }

  return withSteps(
    npc,
    npc.dialogue.steps.map((step) => ({ ...step, ...places.get(step.id) })),
  )
}
