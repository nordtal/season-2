import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { ReferencePicker } from "@/components/steward/reference-picker"
import { TakeInButton, type TakenItem } from "@/components/steward/game-groups/take-in"
import type { GameData } from "@/lib/api"

const GAME: GameData = {
  version: "26.2",
  datapacks: [],
  registries: { item: [{ id: "minecraft:diamond_sword", text: "Diamond Sword" }] },
  tags: {},
  worlds: {},
}

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } })
}

function held() {
  const box: { resolve?: () => void } = {}
  const promise = new Promise<void>((resolve) => {
    box.resolve = resolve
  })
  return { promise, arrive: () => box.resolve?.() }
}

function mockBackend(run: Record<string, unknown>, sent: Promise<void> = Promise.resolve()) {
  const withdrawn: string[] = []
  vi.stubGlobal(
    "fetch",
    vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.pathname : input.url
      const method = init?.method ?? "GET"
      if (url === "/api/game-data") return Promise.resolve(json(GAME))
      if (url === "/api/smp/capture-readiness") {
        return Promise.resolve(json({ linked: true, serverOnline: true, playerOnline: true, inGameMode: true }))
      }
      if (url === "/api/smp/take-in" && method === "POST") {
        return sent.then(() => json({ id: "smp:7", status: "PENDING" }))
      }
      if (url === "/api/commands/smp:7" && method === "DELETE") {
        withdrawn.push(url)
        return Promise.resolve(new Response(null, { status: 204 }))
      }
      if (url === "/api/commands/smp:7") {
        return Promise.resolve(json({ id: "smp:7", ...run }))
      }
      return Promise.resolve(json({}))
    }),
  )
  return { withdrawn }
}

function drawPicker(onTaken: (item: TakenItem) => void = () => {}) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <label htmlFor="prize">Prize</label>
      <ReferencePicker
        id="prize"
        label="Prize"
        reference={{ to: "ITEM", optional: false }}
        values={[]}
        multi={false}
        disabled={false}
        typed={<input />}
        action={<TakeInButton purpose="WHEEL_PRIZE" disabled={false} onTaken={onTaken} />}
        onChange={() => {}}
      />
    </QueryClientProvider>,
  )
}

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe("TakeInButton", () => {
  it("turns a waiting take-in into a red Cancel import button, which withdraws it and changes nothing", async () => {
    const { withdrawn } = mockBackend({ status: "RUNNING" })
    const onTaken = vi.fn<(item: TakenItem) => void>()
    drawPicker(onTaken)

    fireEvent.click(await screen.findByRole("button", { name: "Prize" }))
    fireEvent.click(await screen.findByRole("button", { name: "Import from game" }))
    const cancel = await screen.findByRole("button", { name: "Cancel import" })
    expect(cancel.dataset.variant).toBe("destructive")
    fireEvent.click(cancel)
    expect(await screen.findByRole("button", { name: "Import from game" })).toBeTruthy()
    await waitFor(() => expect(withdrawn).toEqual(["/api/commands/smp:7"]))
    expect(onTaken).not.toHaveBeenCalled()
  })

  it("withdraws a waiting take-in when the picker closes", async () => {
    const { withdrawn } = mockBackend({ status: "RUNNING" })
    drawPicker()

    fireEvent.click(await screen.findByRole("button", { name: "Prize" }))
    fireEvent.click(await screen.findByRole("button", { name: "Import from game" }))
    fireEvent.keyDown(await screen.findByRole("button", { name: "Cancel import" }), { key: "Escape" })
    await waitFor(() => expect(withdrawn).toEqual(["/api/commands/smp:7"]))
  })

  it("withdraws a take-in that was still on its way when the picker closed", async () => {
    const { promise, arrive } = held()
    const { withdrawn } = mockBackend({ status: "RUNNING" }, promise)
    drawPicker()

    fireEvent.click(await screen.findByRole("button", { name: "Prize" }))
    const button = await screen.findByRole("button", { name: "Import from game" })
    fireEvent.click(button)
    fireEvent.keyDown(button, { key: "Escape" })
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull())
    arrive()
    await waitFor(() => expect(withdrawn).toEqual(["/api/commands/smp:7"]))
  })
})
