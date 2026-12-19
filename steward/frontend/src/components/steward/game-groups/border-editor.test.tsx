import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import {
  AreaEditorPanel,
  areaSeedFingerprint,
  EDGE_MARGIN,
  edgeDistance,
  LIVE_POLL_INTERVAL_MS,
  mergeInGameShapes,
  parseAreaDraftAnswer,
  polygonSelfIntersects,
  shapesOf,
  validateAreaShape,
  writeSeedRecord,
  type AreaShape,
  type LiveDraft,
} from "@/components/steward/game-groups/border-editor"
import { TooltipProvider } from "@/components/ui/tooltip"
import { json } from "@/components/steward/settings-topics/topic-fixtures"

afterEach(() => {
  cleanup()
  window.sessionStorage.clear()
  vi.unstubAllGlobals()
})

const TRIANGLE: AreaShape = {
  name: "Plaza",
  corners: [
    { x: 100, z: 100 },
    { x: 200, z: 100 },
    { x: 150, z: 200 },
  ],
  bottom: 0,
  top: 0,
}

describe("border-editor helpers", () => {
  it("measures a shape's distance to the nearest edge of the overworld's map", () => {
    const corners = [
      { x: 100, z: 500 },
      { x: 500, z: 500 },
      { x: 500, z: 10200 },
    ]
    expect(edgeDistance({ name: "Coast", corners, bottom: 0, top: 0 })).toBe(39)
    expect(EDGE_MARGIN).toBe(160)
  })

  it("validates draft shapes returned in a CommandRun with shapesOf", () => {
    const answer = { world: "nordtal", shapes: [{ name: "A", corners: [{ x: 1, z: 2 }], bottom: 0, top: 0 }] }
    expect(shapesOf({ id: "smp:1", status: "DONE", answer })).toEqual(answer)
    expect(shapesOf({ id: "smp:1", status: "DONE", answer: { world: "nordtal", shapes: ["bad"] } })).toBeUndefined()
  })

  it("merges edit shapes slot-for-slot without reordering other worlds and inserts create shapes after the world", () => {
    type Item = { name: string; world: string; corners: { x: number; z: number }[] }
    const existing: Item[] = [
      { name: "First", world: "nordtal", corners: TRIANGLE.corners },
      { name: "NetherKeep", world: "nether", corners: TRIANGLE.corners },
      { name: "Second", world: "nordtal", corners: TRIANGLE.corners },
    ]
    const editResult = mergeInGameShapes(
      existing,
      [0, 2],
      "nordtal",
      "edit",
      [
        { ...TRIANGLE, name: "FirstEdited" },
        { ...TRIANGLE, name: "Second" },
        { ...TRIANGLE, name: "AddedThird" },
      ],
      (item) => item.world,
      (shape) => ({ name: shape.name, world: "nordtal", corners: shape.corners }),
    )
    expect(editResult.next.map((item) => `${item.world}:${item.name}`)).toEqual([
      "nordtal:FirstEdited",
      "nether:NetherKeep",
      "nordtal:Second",
      "nordtal:AddedThird",
    ])
    expect(editResult.firstAffectedIndex).toBe(0)

    const createResult = mergeInGameShapes(
      existing,
      undefined,
      "nordtal",
      "create",
      [{ ...TRIANGLE, name: "BrandNew" }],
      (item) => item.world,
      (shape) => ({ name: shape.name, world: "nordtal", corners: shape.corners }),
    )
    expect(createResult.next.map((item) => `${item.world}:${item.name}`)).toEqual([
      "nordtal:First",
      "nether:NetherKeep",
      "nordtal:Second",
      "nordtal:BrandNew",
    ])
    expect(createResult.firstAffectedIndex).toBe(3)
  })

  it("detects self-intersecting, out-of-bounds and inverted-height shapes matching Polygons.java", () => {
    expect(
      polygonSelfIntersects([
        { x: 0, z: 0 },
        { x: 10, z: 10 },
        { x: 10, z: 0 },
        { x: 0, z: 10 },
      ]),
    ).toBe(true)
    expect(
      polygonSelfIntersects([
        { x: 0, z: 0 },
        { x: 10, z: 0 },
        { x: 10, z: 0 },
        { x: 0, z: 10 },
      ]),
    ).toBe(true)
    expect(
      polygonSelfIntersects([
        { x: 0, z: 0 },
        { x: 60, z: 0 },
        { x: 60, z: 40 },
        { x: 30, z: 40 },
        { x: 30, z: 20 },
        { x: 0, z: 20 },
      ]),
    ).toBe(false)

    const problems = validateAreaShape(
      {
        corners: [
          { x: -5, z: 0 },
          { x: 100, z: 100 },
          { x: 100, z: 0 },
          { x: 0, z: 100 },
        ],
        bottom: 120,
        top: 60,
      },
      { heights: true, overworld: true },
    )
    expect(problems.map((p) => p.kind)).toEqual(["outside-map", "self-intersects", "inverted-height"])
  })

  it("parses optional live player coordinates from nested or flat protocol answers", () => {
    const nested = parseAreaDraftAnswer({
      id: "smp:1",
      status: "DONE",
      answer: {
        status: "ok",
        draftId: "d-1",
        world: "nordtal",
        revision: 2,
        shapes: [TRIANGLE],
        player: { x: 120.4, y: 64.9, z: 240.2, world: "nordtal" },
      },
    })
    expect(nested?.player).toEqual({ x: 120, y: 65, z: 240, world: "nordtal" })

    const flat = parseAreaDraftAnswer({
      id: "smp:2",
      status: "DONE",
      answer: {
        status: "ok",
        draftId: "d-1",
        world: "nordtal",
        revision: 2,
        shapes: [TRIANGLE],
        playerX: 50,
        playerZ: 75,
      },
    })
    expect(flat?.player).toEqual({ x: 50, z: 75, world: "nordtal" })
  })
})

function mockFetch(handlers: {
  openAnswer?: Record<string, unknown>
  readAnswer?: Record<string, unknown> | null
  addAnswer?: Record<string, unknown>
  addError?: boolean
  closeAnswer?: Record<string, unknown>
}) {
  const runs = new Map<string, Record<string, unknown>>()
  let seq = 1
  const askRun = (payload: Record<string, unknown>) => {
    const id = `smp:${seq++}`
    runs.set(id, { id, ...payload })
    return json({ id, status: "PENDING" })
  }
  const calls: { url: string; body: unknown }[] = []
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string, init?: { body?: string }) => {
      const body = init?.body ? JSON.parse(init.body) : undefined
      calls.push({ url, body })
      if (url === "/api/smp/capture") return json({ taker: "READY" })
      if (url === "/api/smp/area-editor") return askRun({ status: "DONE", answer: handlers.openAnswer ?? {} })
      if (url === "/api/smp/area-draft") {
        const step = body?.step
        if (step === "READ") {
          return askRun(
            handlers.readAnswer
              ? { status: "DONE", answer: handlers.readAnswer }
              : { status: "REFUSED", reason: "NO_AREA_DRAFT" },
          )
        }
        if (step === "ADD") {
          if (handlers.addError) throw new Error("network down")
          return askRun({ status: "DONE", answer: handlers.addAnswer ?? { status: "ok" } })
        }
        if (step === "CLOSE") return askRun({ status: "DONE", answer: handlers.closeAnswer ?? { status: "ok" } })
      }
      if (url.startsWith("/api/commands/")) return json(runs.get(url.slice("/api/commands/".length)))
      return json({ error: "unexpected" }, 404)
    }),
  )
  return calls
}

function renderPanel(props: Partial<Parameters<typeof AreaEditorPanel>[0]> = {}) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const onDraftChange = vi.fn<(draft: LiveDraft | null) => void>()
  const onApply = vi.fn<() => () => void>(() => () => {})
  const view = render(
    <QueryClientProvider client={client}>
      <TooltipProvider>
        <AreaEditorPanel
          purpose="smp/spawn/protected-areas"
          world="nordtal"
          shapesForWorld={() => [TRIANGLE]}
          heights
          disabled={false}
          liveDraft={null}
          onDraftChange={onDraftChange}
          onApply={onApply}
          {...props}
        />
      </TooltipProvider>
    </QueryClientProvider>,
  )
  return { ...view, onDraftChange, onApply }
}

describe("AreaEditorPanel (SMP 6 and 6.1)", () => {
  it("shows Edit in the game and New area in the game without an inline name input, and disables Edit when empty", async () => {
    mockFetch({})
    renderPanel({ shapesForWorld: () => [] })

    expect(screen.queryByRole("textbox")).toBeNull()
    expect(screen.getByRole("button", { name: "Edit in the game" })).toHaveProperty("disabled", true)
    expect(screen.getByText("No areas in this world yet")).toBeTruthy()
    expect(screen.getByRole("button", { name: "New area in the game" })).toHaveProperty("disabled", false)
  })

  it("opens a modal dialog with Start in the game and sends create OPEN then ADD", async () => {
    const calls = mockFetch({
      openAnswer: {
        status: "ok",
        draftId: "d-create",
        purpose: "smp/spawn/protected-areas",
        mode: "create",
        world: "nordtal",
        heights: true,
        revision: 1,
        shapes: [],
      },
      addAnswer: {
        status: "ok",
        draftId: "d-create",
        purpose: "smp/spawn/protected-areas",
        mode: "create",
        world: "nordtal",
        heights: true,
        revision: 2,
        shapes: [TRIANGLE],
      },
    })
    const { onDraftChange } = renderPanel({ shapesForWorld: () => [] })

    fireEvent.click(screen.getByRole("button", { name: "New area in the game" }))
    const input = await screen.findByLabelText("Name")
    fireEvent.change(input, { target: { value: "Plaza" } })
    fireEvent.click(screen.getByRole("button", { name: "Start in the game" }))

    await waitFor(() =>
      expect(
        calls.some(
          (c) =>
            c.url === "/api/smp/area-editor" &&
            typeof c.body === "object" &&
            c.body !== null &&
            "mode" in c.body &&
            c.body.mode === "create",
        ),
      ).toBe(true),
    )
    await waitFor(() =>
      expect(
        calls.some(
          (c) =>
            c.url === "/api/smp/area-draft" &&
            typeof c.body === "object" &&
            c.body !== null &&
            "step" in c.body &&
            c.body.step === "ADD",
        ),
      ).toBe(true),
    )
    expect(onDraftChange).toHaveBeenCalled()
  })

  it("names playerWorld on wrong-world ADD refusal and reports network ADD errors separately", async () => {
    mockFetch({
      openAnswer: {
        status: "ok",
        draftId: "d-wrong",
        purpose: "smp/spawn/protected-areas",
        mode: "create",
        world: "nordtal",
        heights: true,
        revision: 1,
        shapes: [],
      },
      addAnswer: { status: "wrong-world", draftId: "d-wrong", playerWorld: "nordtal_nether" },
    })
    renderPanel({ shapesForWorld: () => [] })

    fireEvent.click(screen.getByRole("button", { name: "New area in the game" }))
    fireEvent.change(await screen.findByLabelText("Name"), { target: { value: "Plaza" } })
    fireEvent.click(screen.getByRole("button", { name: "Start in the game" }))

    expect(
      await screen.findByText("Draft open and empty. You are in nordtal_nether. Go to nordtal and add the area again."),
    ).toBeTruthy()

    cleanup()
    window.sessionStorage.clear()
    mockFetch({
      openAnswer: {
        status: "ok",
        draftId: "d-net",
        purpose: "smp/spawn/protected-areas",
        mode: "create",
        world: "nordtal",
        heights: true,
        revision: 1,
        shapes: [],
      },
      addError: true,
    })
    renderPanel({ shapesForWorld: () => [] })
    fireEvent.click(screen.getByRole("button", { name: "New area in the game" }))
    fireEvent.change(await screen.findByLabelText("Name"), { target: { value: "Plaza" } })
    fireEvent.click(screen.getByRole("button", { name: "Start in the game" }))

    expect(await screen.findByText("The draft in the game did not answer")).toBeTruthy()
    expect(screen.queryByText(/Go to nordtal/)).toBeNull()
  })

  it("omits visibility text, leaves only Discard game draft after seed mismatch, and blocks foreign tabs", async () => {
    const activeDraft: LiveDraft = {
      draftId: "d-owned",
      purpose: "smp/spawn/protected-areas",
      mode: "edit",
      world: "nordtal",
      revision: 2,
      shapes: [{ ...TRIANGLE, name: "Edited" }],
    }
    writeSeedRecord({
      draftId: "d-owned",
      purpose: "smp/spawn/protected-areas",
      mode: "edit",
      world: "nordtal",
      seedFingerprint: areaSeedFingerprint([{ ...TRIANGLE, name: "StaleSeed" }]),
      slots: [0],
    })
    mockFetch({
      readAnswer: {
        status: "ok",
        draftId: "d-owned",
        purpose: "smp/spawn/protected-areas",
        mode: "edit",
        world: "nordtal",
        revision: 2,
        shapes: [{ ...TRIANGLE, name: "Edited" }],
      },
    })
    const { onApply } = renderPanel({ liveDraft: activeDraft })

    expect(screen.getByText("Game draft open in")).toBeTruthy()
    expect(screen.queryByText(/Only you see it/)).toBeNull()

    fireEvent.click(screen.getByRole("button", { name: "Apply to draft" }))
    expect(
      await screen.findByText(
        "The areas changed after the game draft opened. The game draft cannot be applied to them.",
      ),
    ).toBeTruthy()
    expect(onApply).not.toHaveBeenCalled()
    expect(screen.queryByRole("button", { name: "Apply to draft" })).toBeNull()
    expect(screen.queryByRole("button", { name: "New area" })).toBeNull()
    expect(screen.getByRole("button", { name: "Discard game draft" })).toBeTruthy()

    // A different tab without the matching seed record only sees Close game draft.
    cleanup()
    window.sessionStorage.clear()
    renderPanel({ liveDraft: activeDraft })
    expect(screen.getByText(/A game draft is open from another tab/)).toBeTruthy()
    expect(screen.queryByRole("button", { name: "Apply to draft" })).toBeNull()
    expect(screen.getByRole("button", { name: "Close game draft" })).toBeTruthy()
  })

  it("rolls back the merge when CLOSE answers changed", async () => {
    const undo = vi.fn<() => void>()
    const activeDraft: LiveDraft = {
      draftId: "d-race",
      purpose: "smp/custom-border/areas",
      mode: "edit",
      world: "nordtal",
      revision: 2,
      shapes: [{ ...TRIANGLE, name: "Edited" }],
    }
    writeSeedRecord({
      draftId: "d-race",
      purpose: "smp/custom-border/areas",
      mode: "edit",
      world: "nordtal",
      seedFingerprint: areaSeedFingerprint([TRIANGLE]),
      slots: [0],
    })
    mockFetch({
      readAnswer: {
        status: "ok",
        draftId: "d-race",
        purpose: "smp/custom-border/areas",
        mode: "edit",
        world: "nordtal",
        revision: 2,
        shapes: [{ ...TRIANGLE, name: "Edited" }],
      },
      closeAnswer: {
        status: "changed",
        draftId: "d-race",
        purpose: "smp/custom-border/areas",
        mode: "edit",
        world: "nordtal",
        revision: 3,
        shapes: [{ ...TRIANGLE, name: "EditedAgain" }],
      },
    })
    renderPanel({ purpose: "smp/custom-border/areas", heights: false, liveDraft: activeDraft, onApply: () => undo })

    fireEvent.click(screen.getByRole("button", { name: "Apply to draft" }))
    expect(await screen.findByText("The game draft changed. Apply again.")).toBeTruthy()
    expect(undo).toHaveBeenCalledTimes(1)
  })

  it("polls in the background without window focus, updates live shapes and clears state when cancelled in-game", async () => {
    expect(LIVE_POLL_INTERVAL_MS).toBeLessThanOrEqual(2000)
    const activeDraft: LiveDraft = {
      draftId: "d-live",
      purpose: "smp/spawn/protected-areas",
      mode: "edit",
      world: "nordtal",
      revision: 1,
      shapes: [{ ...TRIANGLE, bottom: 60, top: 120 }],
    }
    writeSeedRecord({
      draftId: "d-live",
      purpose: "smp/spawn/protected-areas",
      mode: "edit",
      world: "nordtal",
      seedFingerprint: areaSeedFingerprint([TRIANGLE]),
      slots: [0],
    })
    let readCount = 0
    const runs = new Map<string, Record<string, unknown>>()
    let seq = 1
    const askRun = (payload: Record<string, unknown>) => {
      const id = `smp:${seq++}`
      runs.set(id, { id, ...payload })
      return json({ id, status: "PENDING" })
    }
    vi.stubGlobal(
      "fetch",
      vi.fn(async (url: string, init?: { body?: string }) => {
        const body = init?.body ? JSON.parse(init.body) : undefined
        if (url === "/api/smp/capture") return json({ taker: "READY" })
        if (url === "/api/smp/area-draft" && body?.step === "READ") {
          readCount++
          if (readCount <= 2) {
            return askRun({
              status: "DONE",
              answer: {
                status: "ok",
                draftId: "d-live",
                purpose: "smp/spawn/protected-areas",
                mode: "edit",
                world: "nordtal",
                revision: 2,
                shapes: [
                  {
                    name: "Plaza",
                    corners: [
                      { x: 100, z: 100 },
                      { x: 250, z: 100 },
                      { x: 150, z: 200 },
                    ],
                    bottom: 64,
                    top: 128,
                  },
                ],
                player: { x: 140, z: 140, world: "nordtal" },
              },
            })
          }
          return askRun({ status: "DONE", answer: { status: "closed", draftId: "d-live" } })
        }
        if (url.startsWith("/api/commands/")) return json(runs.get(url.slice("/api/commands/".length)))
        return json({ error: "unexpected" }, 404)
      }),
    )

    const { onDraftChange } = renderPanel({ liveDraft: activeDraft, heights: true, overworld: true })
    expect(screen.getByText("Live")).toBeTruthy()
    expect(screen.getByText("Y 60 to 120")).toBeTruthy()

    await waitFor(
      () =>
        expect(onDraftChange).toHaveBeenCalledWith(
          expect.objectContaining({
            revision: 2,
            player: { x: 140, z: 140, world: "nordtal" },
          }),
        ),
      { timeout: 3000 },
    )

    await waitFor(() => expect(onDraftChange).toHaveBeenCalledWith(null), { timeout: 4000 })
    expect(screen.getByText("The game draft closed. Changes in the game were not applied.")).toBeTruthy()
  })

  it("resets cleanly without applying when READ or ADD answers closed after an in-game cancel", async () => {
    const activeDraft: LiveDraft = {
      draftId: "d-closed",
      purpose: "smp/spawn/protected-areas",
      mode: "edit",
      world: "nordtal",
      revision: 1,
      shapes: [TRIANGLE],
    }
    writeSeedRecord({
      draftId: "d-closed",
      purpose: "smp/spawn/protected-areas",
      mode: "edit",
      world: "nordtal",
      seedFingerprint: areaSeedFingerprint([TRIANGLE]),
      slots: [0],
    })
    mockFetch({
      readAnswer: { status: "closed", draftId: "d-closed", world: "" },
    })
    const { onDraftChange, onApply } = renderPanel({ liveDraft: activeDraft })

    fireEvent.click(screen.getByRole("button", { name: "Apply to draft" }))
    expect(await screen.findByText("The game draft closed. Changes in the game were not applied.")).toBeTruthy()
    expect(onDraftChange).toHaveBeenCalledWith(null)
    expect(onApply).not.toHaveBeenCalled()

    cleanup()
    window.sessionStorage.clear()
    writeSeedRecord({
      draftId: "d-closed-add",
      purpose: "smp/spawn/protected-areas",
      mode: "edit",
      world: "nordtal",
      seedFingerprint: areaSeedFingerprint([TRIANGLE]),
      slots: [0],
    })
    mockFetch({
      readAnswer: {
        status: "ok",
        draftId: "d-closed-add",
        purpose: "smp/spawn/protected-areas",
        mode: "edit",
        world: "nordtal",
        revision: 1,
        shapes: [TRIANGLE],
      },
      addAnswer: { status: "closed", draftId: "d-closed-add", world: "" },
    })
    const addView = renderPanel({ liveDraft: { ...activeDraft, draftId: "d-closed-add" } })

    fireEvent.click(screen.getByRole("button", { name: "New area" }))
    fireEvent.change(await screen.findByLabelText("Name"), { target: { value: "North" } })
    fireEvent.click(screen.getByRole("button", { name: "Start in the game" }))

    expect(await screen.findByText("The game draft closed. Changes in the game were not applied.")).toBeTruthy()
    expect(addView.onDraftChange).toHaveBeenCalledWith(null)
  })
})
