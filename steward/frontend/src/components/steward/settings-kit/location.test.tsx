import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import {
  BLOCK,
  LocationSummaryRow,
  type LocationValue,
  SPOT_FACING,
  type LocationShape,
} from "@/components/steward/settings-kit/location"

function json(body: unknown): Response {
  return new Response(JSON.stringify(body), { status: 200, headers: { "Content-Type": "application/json" } })
}

/** Steward with a ready taker whose take answers `answer` once `release` is called. */
function steward(answer: Record<string, unknown>) {
  const gate: { release?: () => void } = {}
  const answered = new Promise<void>((resolve) => {
    gate.release = resolve
  })
  const release = () => gate.release?.()
  vi.stubGlobal(
    "fetch",
    vi.fn<(url: string, init?: { method?: string }) => Promise<Response>>(async (url, init) => {
      const method = init?.method ?? "GET"
      if (url === "/api/smp/capture") return json({ taker: "READY" })
      if (url === "/api/smp/take-position" && method === "POST") return json({ id: "smp:9", status: "PENDING" })
      if (url === "/api/commands/smp:9" && method === "DELETE") return new Response(null, { status: 204 })
      if (url === "/api/commands/smp:9") {
        await answered
        return json({ id: "smp:9", status: "DONE", answer })
      }
      if (url === "/api/game-data") return json({ datapacks: [], registries: {}, tags: {}, worlds: {} })
      if (url.startsWith("/api/setting-groups/")) return json({ values: {}, environmentOverrides: {} })
      throw new Error(`the row asked for ${url}, which this test did not expect`)
    }),
  )
  return { release }
}

function draw(shape: LocationShape, value: LocationValue, saved: LocationValue = value) {
  const onApply = vi.fn<(changes: Partial<LocationValue>) => void>()
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <LocationSummaryRow name="Spawn point" labelled shape={shape} value={value} saved={saved} onApply={onApply} />
    </QueryClientProvider>,
  )
  return onApply
}

async function openDialog() {
  fireEvent.click(screen.getByRole("button", { name: "Edit Spawn point" }))
  return screen.findByRole("dialog")
}

const SPOT = { world: "nordtal", x: 3971.5, y: 85, z: 2165.5, yaw: -90, pitch: 0 }

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe("LocationSummaryRow", () => {
  it("shows the values as tokens and applies only the fields the dialog changed", async () => {
    steward({})
    const onApply = draw(SPOT_FACING, SPOT)
    expect(screen.getByText("X 3971.5")).toBeTruthy()
    expect(screen.getByText("Yaw -90 degrees")).toBeTruthy()
    const dialog = await openDialog()
    fireEvent.change(within(dialog).getByLabelText("X"), { target: { value: "3975" } })
    fireEvent.click(within(dialog).getByRole("button", { name: "Apply" }))
    expect(onApply).toHaveBeenCalledWith({ x: 3975 })
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull())
    expect(document.activeElement).toBe(screen.getByRole("button", { name: "Edit Spawn point" }))
  })

  it("refuses a fraction on a block and focuses the field when Ctrl+S is pressed", async () => {
    steward({})
    const onApply = draw(BLOCK, { world: "nordtal", x: 1, y: 64, z: 2 })
    const dialog = await openDialog()
    const x = within(dialog).getByLabelText("X")
    fireEvent.change(x, { target: { value: "12.5" } })
    expect(within(dialog).getByText("Use a whole number")).toBeTruthy()
    expect(within(dialog).getByRole("button", { name: "Apply" })).toHaveProperty("disabled", true)
    fireEvent.keyDown(within(dialog).getByLabelText("Y"), { key: "s", ctrlKey: true })
    expect(document.activeElement).toBe(x)
    expect(onApply).not.toHaveBeenCalled()
  })

  it("reverts one field to its saved value and marks the row while it differs", async () => {
    steward({})
    const onApply = draw(SPOT_FACING, { ...SPOT, x: 10 }, SPOT)
    expect(screen.getByRole("button", { name: "Revert Spawn point" })).toBeTruthy()
    const dialog = await openDialog()
    fireEvent.click(within(dialog).getByRole("button", { name: "Revert X to 3971.5" }))
    expect(within(dialog).getByLabelText("X")).toHaveProperty("value", "3971.5")
    fireEvent.click(within(dialog).getByRole("button", { name: "Apply" }))
    expect(onApply).toHaveBeenCalledWith({ x: 3971.5 })
  })

  it("fills the fields from the game and announces it", async () => {
    const { release } = steward({ world: "nordtal_nether", x: 10.25, y: 70, z: -4, yaw: 45, pitch: 10 })
    draw(SPOT_FACING, SPOT)
    const dialog = await openDialog()
    const take = within(dialog).getByRole("button", { name: "Take my position" })
    await waitFor(() => expect(take).toHaveProperty("disabled", false))
    fireEvent.click(take)
    release()
    await waitFor(() => expect(within(dialog).getByLabelText("X")).toHaveProperty("value", "10.25"))
    expect(within(dialog).getByText("Position captured")).toBeTruthy()
    expect(within(dialog).getByLabelText("Yaw")).toHaveProperty("value", "45")
  })

  it("drops a position that arrives after the admin typed into a field", async () => {
    const { release } = steward({ world: "nordtal", x: 10, y: 70, z: -4, yaw: 45, pitch: 10 })
    draw(SPOT_FACING, SPOT)
    const dialog = await openDialog()
    const take = within(dialog).getByRole("button", { name: "Take my position" })
    await waitFor(() => expect(take).toHaveProperty("disabled", false))
    fireEvent.click(take)
    fireEvent.change(within(dialog).getByLabelText("Z"), { target: { value: "7" } })
    release()
    await waitFor(() =>
      expect(within(dialog).getByText("Position not used because you edited the fields")).toBeTruthy(),
    )
    expect(within(dialog).getByLabelText("X")).toHaveProperty("value", "3971.5")
    expect(within(dialog).getByLabelText("Z")).toHaveProperty("value", "7")
  })
})
