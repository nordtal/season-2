import { fireEvent, screen, waitFor } from "@testing-library/react"
import { afterEach, describe, expect, it } from "vitest"

import { SpawnSettings } from "@/components/steward/settings-topics/spawn"
import { backend, draw, json, resetTopics } from "@/components/steward/settings-topics/topic-fixtures"

afterEach(resetTopics)

describe("SpawnExceptions in-game cancel handling", { timeout: 15_000 }, () => {
  const door = {
    world: "nordtal",
    x: 1,
    y: 64,
    z: 1,
    label: "Gate door",
    kind: "DOOR",
    facing: "NORTH",
    "default-state": "CLOSED",
    "reset-mode": "STAY",
    "reset-minutes": 0,
    "reset-seconds": 0,
    "icon-side": "FRONT",
  } as const

  const hatch = {
    ...door,
    x: 3,
    label: "Hatch",
    kind: "TRAPDOOR",
    "reset-mode": "AUTO_RESET",
    "reset-minutes": 2,
    "icon-side": "BOTH",
  } as const

  function stubCaptureResponses(readAnswers: Record<string, unknown>[]) {
    let seq = 1
    let readIndex = 0
    const readCalls: unknown[] = []
    const closeCalls: unknown[] = []
    const runs = new Map<string, Record<string, unknown>>()
    const askRun = (payload: Record<string, unknown>) => {
      const id = `smp:${seq++}`
      runs.set(id, { id, ...payload })
      return json({ id, status: "PENDING" })
    }

    backend({ held: { "smp/spawn-exceptions": { entries: [door, hatch] } } })
    const origFetch = globalThis.fetch
    globalThis.fetch = async (input, init) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url
      const body = typeof init?.body === "string" ? JSON.parse(init.body) : undefined
      if (url === "/api/smp/spawn-exceptions-draft") {
        if (body?.step === "READ") {
          readCalls.push(body)
          const next = readAnswers[Math.min(readIndex++, readAnswers.length - 1)]
          return askRun({ status: "DONE", answer: next })
        }
        if (body?.step === "CLOSE") {
          closeCalls.push(body)
          return askRun({ status: "DONE", answer: { status: "closed", draftId: "exc-1" } })
        }
      }
      if (url.startsWith("/api/commands/")) {
        const stored = runs.get(url.slice("/api/commands/".length))
        if (stored) return json(stored)
      }
      return origFetch(input, init)
    }
    return { readCalls, closeCalls }
  }

  it("resets without wiping existing exceptions when Apply to draft reads closed after an in-game cancel", async () => {
    const { closeCalls } = stubCaptureResponses([
      {
        status: "ok",
        draftId: "exc-1",
        revision: 1,
        entries: [{ world: "nordtal", x: 1, y: 64, z: 1, kind: "DOOR", facing: "NORTH", defaultOpen: false }],
      },
      { status: "closed", draftId: "exc-1", entries: [] },
    ])

    draw(<SpawnSettings title="Spawn" />)
    const applyButton = await screen.findByRole("button", { name: "Apply to draft" })

    fireEvent.click(applyButton)
    expect(await screen.findByText("The game draft closed. Changes in the game were not applied.")).toBeTruthy()
    await waitFor(() => expect(screen.getByRole("button", { name: "Select in the game" })).toBeTruthy())
    expect(screen.getByRole("option", { name: /Gate door/ })).toBeTruthy()
    expect(screen.getByRole("option", { name: /Hatch/ })).toBeTruthy()
    expect(closeCalls).toHaveLength(0)
  })

  it("resets capture state on window focus when READ answers closed after an in-game cancel", async () => {
    const { readCalls } = stubCaptureResponses([
      {
        status: "ok",
        draftId: "exc-1",
        revision: 1,
        entries: [{ world: "nordtal", x: 1, y: 64, z: 1, kind: "DOOR", facing: "NORTH", defaultOpen: false }],
      },
      { status: "closed", draftId: "exc-1", entries: [] },
    ])

    draw(<SpawnSettings title="Spawn" />)
    await screen.findByRole("button", { name: "Apply to draft" })

    fireEvent.focus(window)
    expect(await screen.findByText("The game draft closed. Changes in the game were not applied.")).toBeTruthy()
    await waitFor(() => expect(screen.getByRole("button", { name: "Select in the game" })).toBeTruthy())
    expect(readCalls[1]).toEqual({ step: "READ", draftId: "exc-1" })
    expect(screen.getByRole("option", { name: /Gate door/ })).toBeTruthy()
    expect(screen.getByRole("option", { name: /Hatch/ })).toBeTruthy()
  })
})
