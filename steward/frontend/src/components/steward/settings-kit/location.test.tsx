import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import {
  BLOCK,
  LocationSummaryRow,
  SPOT_FACING,
  type LocationShape,
  type LocationValue,
} from "@/components/steward/settings-kit/location"
import { SpawnSettings } from "@/components/steward/settings-topics/spawn"
import { backend, draw as drawTopic, resetTopics, savebar } from "@/components/steward/settings-topics/topic-fixtures"
import { WheelSettings } from "@/components/steward/settings-topics/wheel"
import { TooltipProvider } from "@/components/ui/tooltip"
import type { WorldHeight } from "@/lib/api"

function json(body: unknown): Response {
  return new Response(JSON.stringify(body), { status: 200, headers: { "Content-Type": "application/json" } })
}

/** Steward with a ready taker whose take answers `answer` once `release` is called. */
function steward(answer: Record<string, unknown>, worldHeights: Record<string, WorldHeight> = {}) {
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
      if (url === "/api/game-data") {
        return json({
          datapacks: [],
          registries: {},
          tags: {},
          worlds: {},
          smp: { datapacks: [], exportedAt: "2026-12-05T12:00:00Z", worldHeights },
        })
      }
      if (url.startsWith("/api/setting-groups/")) return json({ values: {}, environmentOverrides: {} })
      throw new Error(`the row asked for ${url}, which this test did not expect`)
    }),
  )
  return { release }
}

function draw(
  shape: LocationShape,
  value: LocationValue,
  saved: LocationValue = value,
  extra?: Partial<Parameters<typeof LocationSummaryRow>[0]>,
) {
  const onApply = vi.fn<(changes: Partial<LocationValue>) => void>()
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <TooltipProvider delayDuration={0}>
        <LocationSummaryRow
          name="Spawn point"
          labelled
          shape={shape}
          value={value}
          saved={saved}
          onApply={onApply}
          {...extra}
        />
      </TooltipProvider>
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
  resetTopics()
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

  it("shows empty-field errors, enforces coordinate bounds, trims world names, and uses font-sans tnum on numbers", async () => {
    steward({})
    const onApply = draw(BLOCK, { world: "nordtal", x: 1, y: 64, z: 2 })
    const dialog = await openDialog()
    const world = await within(dialog).findByLabelText("World")
    const x = within(dialog).getByLabelText("X")
    const y = within(dialog).getByLabelText("Y")
    expect(x.className).toContain("font-sans")
    expect(x.className).toContain("tnum")
    expect(x.className).not.toContain("font-mono")

    fireEvent.change(world, { target: { value: "   " } })
    expect(within(dialog).getByText("Choose a world")).toBeTruthy()
    expect(world.getAttribute("aria-invalid")).toBe("true")
    expect(world.getAttribute("aria-describedby")).toBeTruthy()
    expect(within(dialog).getByRole("button", { name: "Apply" })).toHaveProperty("disabled", true)

    fireEvent.change(world, { target: { value: "  nordtal_nether  " } })
    fireEvent.change(x, { target: { value: "" } })
    expect(within(dialog).getByText("Enter a number")).toBeTruthy()
    expect(x.getAttribute("aria-invalid")).toBe("true")

    fireEvent.change(x, { target: { value: "30000001" } })
    expect(within(dialog).getByText("Use a value from -30,000,000 to 30,000,000")).toBeTruthy()
    fireEvent.change(x, { target: { value: "100" } })

    fireEvent.change(y, { target: { value: "2032" } })
    expect(within(dialog).getByText("Use a value from -2,048 to 2,031")).toBeTruthy()
    fireEvent.change(y, { target: { value: "70" } })

    fireEvent.click(within(dialog).getByRole("button", { name: "Apply" }))
    expect(onApply).toHaveBeenCalledWith({ world: "nordtal_nether", x: 100, y: 70 })
  })

  it("shows an advisory build-height warning when Y is outside the world's exported height while keeping Apply enabled", async () => {
    steward({}, { nordtal: { minY: -64, maxYExclusive: 320 } })
    const onApply = draw(BLOCK, { world: "nordtal", x: 1, y: 64, z: 2 })
    const dialog = await openDialog()
    fireEvent.change(within(dialog).getByLabelText("Y"), { target: { value: "400" } })
    expect(await within(dialog).findByText("Outside the build height of nordtal (-64 to 319)")).toBeTruthy()
    expect(within(dialog).getByRole("button", { name: "Apply" })).toHaveProperty("disabled", false)
    fireEvent.click(within(dialog).getByRole("button", { name: "Apply" }))
    expect(onApply).toHaveBeenCalledWith({ y: 400 })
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

  it("fills the fields from the game, announces it, and clears the stale notice on reopen", async () => {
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

    fireEvent.click(within(dialog).getByRole("button", { name: "Cancel" }))
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull())

    const reopened = await openDialog()
    expect(within(reopened).queryByText("Position captured")).toBeNull()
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

  it("wires container-query classes, DOM ids, env-var pinned hints, removable guard, and focuses server field errors", async () => {
    steward({})
    draw(SPOT_FACING, SPOT, SPOT, {
      id: "smp/spawn:nordtal-spawn",
      fieldIds: ["smp/spawn:nordtal-spawn.world", "smp/spawn:nordtal-spawn.x"],
      pinned: ["x"],
      pinnedVariables: { x: "NORDTAL_SMP_SPAWN_X" },
      fieldErrors: { y: "Y is outside the play area" },
    })
    const edit = document.getElementById("smp/spawn:nordtal-spawn")
    expect(edit).toBeTruthy()
    expect(edit?.closest(".\\@container")).toBeTruthy()
    expect(edit?.getAttribute("data-field-ids")).toContain("smp/spawn:nordtal-spawn.x")
    expect(edit?.closest(".\\@location\\:grid-cols-location")).toBeTruthy()

    const dialog = await openDialog()
    expect(within(dialog).queryByText(/Cannot remove here/)).toBeNull()
    expect(within(dialog).getByText("Y is outside the play area")).toBeTruthy()
    await waitFor(() => expect(document.activeElement).toBe(within(dialog).getByLabelText("Y")))
    const pinnedX = within(dialog).getByLabelText("X")
    expect(pinnedX).toHaveProperty("readOnly", true)
    expect(pinnedX.getAttribute("aria-invalid")).toBeNull()
    fireEvent.focus(pinnedX)
    expect((await screen.findByRole("tooltip")).textContent).toContain("Set by NORDTAL_SMP_SPAWN_X")
  })

  it("omits grid-cols-location when flat and shows pinned-remove only when removable", async () => {
    steward({})
    const { container } = render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <TooltipProvider>
          <LocationSummaryRow
            name="Wheel block 1"
            flat
            shape={BLOCK}
            value={{ world: "nordtal", x: 1, y: 64, z: 2 }}
            saved={{ world: "nordtal", x: 1, y: 64, z: 2 }}
            pinned={["x"]}
            onApply={() => {}}
            onRemove={() => {}}
          />
        </TooltipProvider>
      </QueryClientProvider>,
    )
    expect(container.querySelector(".\\@location\\:grid-cols-location")).toBeNull()
    fireEvent.click(screen.getByRole("button", { name: "Edit Wheel block 1" }))
    const dialog = await screen.findByRole("dialog")
    expect(within(dialog).getByText("Cannot remove here: set by the deployment.")).toBeTruthy()
  })
})

describe("list-backed and Settings-wired locations", { timeout: 15_000 }, () => {
  it("batches multi-field Apply and row Revert on list-backed wheel blocks without dropping fields", async () => {
    const puts = backend({
      held: {
        "smp/wheel": {
          "wheel-blocks": [
            { world: "nordtal", x: 1, y: 64, z: 2 },
            { world: "nordtal", x: 10, y: 65, z: 20 },
            { world: "nordtal", x: 30, y: 66, z: 40 },
          ],
        },
      },
    })
    drawTopic(<WheelSettings title="Wheel" />)

    fireEvent.click(await screen.findByRole("button", { name: "Edit Block 1" }))
    const dialog = await screen.findByRole("dialog")
    fireEvent.change(await within(dialog).findByLabelText("World"), { target: { value: "nordtal_nether" } })
    fireEvent.change(within(dialog).getByLabelText("X"), { target: { value: "5" } })
    fireEvent.change(within(dialog).getByLabelText("Y"), { target: { value: "70" } })
    fireEvent.change(within(dialog).getByLabelText("Z"), { target: { value: "9" } })
    fireEvent.click(within(dialog).getByRole("button", { name: "Apply" }))

    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull())
    expect(screen.getByText("X 5")).toBeTruthy()
    expect(screen.getByText("Y 70")).toBeTruthy()
    expect(screen.getByText("Z 9")).toBeTruthy()
    expect(screen.getByText("nordtal_nether")).toBeTruthy()

    fireEvent.click(screen.getByRole("button", { name: "Revert Block 1" }))
    expect(screen.getByText("X 1")).toBeTruthy()
    expect(screen.getByText("Y 64")).toBeTruthy()
    expect(screen.getByText("Z 2")).toBeTruthy()
    expect(document.querySelector('[data-slot="save-bar"]')).toBeNull()

    fireEvent.click(screen.getByRole("button", { name: "Edit Block 1" }))
    const dialog2 = await screen.findByRole("dialog")
    fireEvent.change(within(dialog2).getByLabelText("X"), { target: { value: "7" } })
    fireEvent.change(within(dialog2).getByLabelText("Z"), { target: { value: "8" } })
    fireEvent.click(within(dialog2).getByRole("button", { name: "Apply" }))

    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))
    await waitFor(() => expect(puts).toHaveLength(1))
    expect(puts[0]?.body).toEqual({
      revision: "r1",
      changes: {
        "wheel-blocks": [
          { world: "nordtal", x: 7, y: 64, z: 8 },
          { world: "nordtal", x: 10, y: 65, z: 20 },
          { world: "nordtal", x: 30, y: 66, z: 40 },
        ],
      },
    })
  })

  it("keeps saved baselines aligned after removing a list-backed block and focuses the new row Edit button after Add block", async () => {
    backend({
      held: {
        "smp/wheel": {
          "wheel-blocks": [
            { world: "nordtal", x: 1, y: 64, z: 2 },
            { world: "nordtal", x: 10, y: 65, z: 20 },
            { world: "nordtal", x: 30, y: 66, z: 40 },
          ],
        },
      },
    })
    drawTopic(<WheelSettings title="Wheel" />)

    fireEvent.click(await screen.findByRole("button", { name: "Remove Block 2" }))
    expect(screen.getByText("X 30")).toBeTruthy()
    expect(screen.queryByRole("button", { name: "Revert Block 2" })).toBeNull()

    fireEvent.click(screen.getByRole("button", { name: "Edit Block 2" }))
    const editDialog = await screen.findByRole("dialog")
    fireEvent.change(within(editDialog).getByLabelText("X"), { target: { value: "99" } })
    fireEvent.click(within(editDialog).getByRole("button", { name: "Apply" }))
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull())
    expect(screen.getByText("X 99")).toBeTruthy()

    fireEvent.click(screen.getByRole("button", { name: "Revert Block 2" }))
    expect(screen.getByText("X 30")).toBeTruthy()
    expect(screen.getByText("Z 40")).toBeTruthy()

    const addButton = screen.getByRole("button", { name: "Add block" })
    fireEvent.click(addButton)
    const addDialog = await screen.findByRole("dialog")
    fireEvent.change(await within(addDialog).findByLabelText("World"), { target: { value: "nordtal" } })
    fireEvent.change(within(addDialog).getByLabelText("X"), { target: { value: "50" } })
    fireEvent.change(within(addDialog).getByLabelText("Y"), { target: { value: "64" } })
    fireEvent.change(within(addDialog).getByLabelText("Z"), { target: { value: "60" } })
    fireEvent.click(within(addDialog).getByRole("button", { name: "Apply" }))

    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull())
    await waitFor(() => expect(document.activeElement).toBe(screen.getByRole("button", { name: "Edit Block 3" })))
  })

  it("applies, closes, and saves the Settings topic on Ctrl+S inside a LocationEditorDialog", async () => {
    const puts = backend({
      held: {
        "smp/spawn": {
          "nordtal-spawn": { world: "nordtal", x: 10, y: 64, z: 20, yaw: 0, pitch: 0 },
        },
      },
    })
    drawTopic(<SpawnSettings title="Spawn" />)

    const edit = await waitFor(() => {
      const node = document.getElementById("smp/spawn:nordtal-spawn")
      if (node === null) throw new Error("waiting for spawn row")
      return node
    })
    fireEvent.click(edit)
    const dialog = await screen.findByRole("dialog")
    const x = within(dialog).getByLabelText("X")
    fireEvent.change(x, { target: { value: "123.5" } })
    fireEvent.keyDown(x, { key: "s", ctrlKey: true })

    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull())
    await waitFor(() => expect(puts).toHaveLength(1))
    expect(puts[0]?.body).toEqual({
      revision: "r1",
      changes: { "nordtal-spawn.x": 123.5 },
    })
  })
})
