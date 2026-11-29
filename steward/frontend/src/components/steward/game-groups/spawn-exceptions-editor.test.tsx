import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react"
import { toast } from "sonner"
import { afterEach, describe, expect, it, vi } from "vitest"

vi.mock("sonner", () => ({
  toast: {
    error: vi.fn<(...args: unknown[]) => void>(),
    success: vi.fn<(...args: unknown[]) => void>(),
    warning: vi.fn<(...args: unknown[]) => void>(),
  },
}))

import type { ConfigDocument, ConfigEntry, SpawnExceptionBlock } from "@/lib/api"
import { customEditor } from "@/components/steward/config-editors"
import {
  SpawnExceptionsEditor,
  blocksFromSections,
  iconSideLabels,
  mergeCaptured,
  readsSpawnExceptions,
} from "@/components/steward/game-groups/spawn-exceptions-editor"

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

function field(key: string, more: Partial<ConfigEntry> = {}): ConfigEntry {
  return {
    path: `entries.${key}`,
    key,
    label: key,
    explanation: "",
    noExplanationNeeded: true,
    filled: true,
    kind: "SCALAR",
    type: "STRING",
    editable: true,
    secret: false,
    environmentOverridden: false,
    value: "",
    rules: [],
    ...more,
  }
}

const DOC: ConfigDocument = {
  service: "smp",
  name: "spawn-exceptions",
  label: "Spawn exceptions",
  path: "smp/spawn-exceptions",
  live: true,
  readable: true,
  writable: true,
  revision: "r1",
  entries: [
    field("entries", {
      path: "entries",
      label: "Doors and trapdoors",
      kind: "SECTIONS",
      sections: [],
      template: [
        field("world"),
        field("x"),
        field("y"),
        field("z"),
        field("label"),
        field("kind"),
        field("facing"),
        field("default-state"),
        field("reset-mode"),
        field("reset-minutes"),
        field("reset-seconds"),
        field("icon-side"),
      ],
    }),
  ],
}

describe("SpawnExceptionsEditor", () => {
  it("recognises the spawn-exceptions schema and registers in customEditor", () => {
    expect(readsSpawnExceptions(DOC)).toBe(true)
    expect(customEditor("spawn-exceptions", DOC)).toBe(SpawnExceptionsEditor)
    expect(customEditor("spawn-exceptions", { ...DOC, entries: [] })).toBeUndefined()
  })

  it("labels icon sides by direction in the block's default state", () => {
    expect(iconSideLabels("DOOR", "NORTH", "CLOSED")).toEqual({ front: "North", back: "South" })
    expect(iconSideLabels("DOOR", "NORTH", "OPEN")).toEqual({ front: "East", back: "West" })
    expect(iconSideLabels("DOOR", "EAST", "CLOSED")).toEqual({ front: "East", back: "West" })
    expect(iconSideLabels("DOOR", "EAST", "OPEN")).toEqual({ front: "North", back: "South" })

    expect(iconSideLabels("TRAPDOOR", "NORTH", "CLOSED")).toEqual({ front: "Top", back: "Bottom" })
    expect(iconSideLabels("TRAPDOOR", "NORTH", "OPEN")).toEqual({ front: "North", back: "South" })
    expect(iconSideLabels("TRAPDOOR", "EAST", "OPEN")).toEqual({ front: "East", back: "West" })
  })

  it("merges captured blocks while preserving existing labels, timers and icon sides", () => {
    const existing = [
      {
        world: "nordtal",
        x: "10",
        y: "64",
        z: "20",
        label: "Town hall",
        kind: "DOOR",
        facing: "NORTH",
        "default-state": "CLOSED",
        "reset-mode": "AUTO_RESET",
        "reset-minutes": "1",
        "reset-seconds": "30",
        "icon-side": "FRONT",
      },
    ]
    const captured: SpawnExceptionBlock[] = [
      { world: "nordtal", x: 10, y: 64, z: 20, kind: "DOOR", facing: "NORTH", defaultOpen: false },
      { world: "nordtal", x: 12, y: 65, z: 20, kind: "TRAPDOOR", facing: "EAST", defaultOpen: true },
    ]
    const merged = mergeCaptured(existing, captured)
    expect(merged).toHaveLength(2)
    expect(merged[0]?.label).toBe("Town hall")
    expect(merged[0]?.["reset-mode"]).toBe("AUTO_RESET")
    expect(merged[0]?.["icon-side"]).toBe("FRONT")
    expect(merged[1]?.["default-state"]).toBe("OPEN")
    expect(merged[1]?.["reset-mode"]).toBe("STAY")
    expect(merged[1]?.["icon-side"]).toBe("BOTH")

    expect(blocksFromSections(merged)).toEqual(captured)
  })

  it("renders the capture button and empty state", () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(() => Promise.resolve(new Response(JSON.stringify({ taker: "READY" }), { status: 200 }))),
    )
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={client}>
        <SpawnExceptionsEditor file="smp/spawn-exceptions" document={DOC} target={null} />
      </QueryClientProvider>,
    )
    expect(screen.getByRole("button", { name: "Select in the game" })).toBeTruthy()
    expect(screen.getByText("No door or trapdoor exceptions configured.")).toBeTruthy()
  })

  it("shows a waiting indicator while capture starts and distinguishes expired and failed runs", async () => {
    vi.mocked(toast.error).mockClear()
    let resolveAsk!: (value: Response) => void
    const pendingAsk = new Promise<Response>((resolve) => {
      resolveAsk = resolve
    })
    let startCount = 0
    vi.stubGlobal(
      "fetch",
      vi.fn((input: RequestInfo | URL) => {
        const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url
        if (url.endsWith("/api/smp/capture")) {
          return Promise.resolve(new Response(JSON.stringify({ taker: "READY" }), { status: 200 }))
        }
        if (url.endsWith("/api/smp/spawn-exceptions-editor")) {
          startCount += 1
          if (startCount === 1) return pendingAsk
          return Promise.resolve(new Response(JSON.stringify({ id: "smp:run-2" }), { status: 200 }))
        }
        if (url.endsWith("/api/smp/spawn-exceptions-draft")) {
          return Promise.resolve(new Response(JSON.stringify({ id: "smp:probe-1" }), { status: 200 }))
        }
        if (url.includes("/api/commands/smp:probe-1")) {
          return Promise.resolve(
            new Response(JSON.stringify({ id: "smp:probe-1", status: "REFUSED", reason: "NO_SPAWN_EXCEPTION_DRAFT" }), {
              status: 200,
            }),
          )
        }
        if (url.includes("/api/commands/smp:run-1")) {
          return Promise.resolve(new Response(JSON.stringify({ id: "smp:run-1", status: "EXPIRED" }), { status: 200 }))
        }
        if (url.includes("/api/commands/smp:run-2")) {
          return Promise.resolve(new Response(JSON.stringify({ id: "smp:run-2", status: "FAILED" }), { status: 200 }))
        }
        return Promise.resolve(new Response(JSON.stringify({}), { status: 200 }))
      }),
    )

    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={client}>
        <SpawnExceptionsEditor file="smp/spawn-exceptions" document={DOC} target={null} />
      </QueryClientProvider>,
    )

    const start = screen.getByRole("button", { name: "Select in the game" })
    fireEvent.click(start)

    const waiting = await screen.findByRole("button", { name: "Starting capture…" })
    expect(waiting.getAttribute("aria-busy")).toBe("true")
    expect(waiting.hasAttribute("disabled")).toBe(true)

    resolveAsk(new Response(JSON.stringify({ id: "smp:run-1" }), { status: 200 }))

    await waitFor(() => {
      expect(toast.error).toHaveBeenCalledWith("In-game capture failed", {
        description:
          "SMP did not respond within two minutes. Check that SMP is running, then choose Select in the game to retry.",
      })
    })

    fireEvent.click(screen.getByRole("button", { name: "Select in the game" }))

    await waitFor(() => {
      expect(toast.error).toHaveBeenCalledWith("In-game capture failed", {
        description: "smp could not complete the action.",
      })
    })
  })
})
