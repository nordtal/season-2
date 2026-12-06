import { useSaveShortcut } from "@/lib/draft-scope"
import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import {
  RouterContextProvider,
  createMemoryHistory,
  createRootRoute,
  createRoute,
  createRouter,
} from "@tanstack/react-router"
import { cleanup, render } from "@testing-library/react"
import type { ReactNode } from "react"
import { vi } from "vitest"

import { TooltipProvider } from "@/components/ui/tooltip"
import type { ConfigEnvOverride, GameData, GlyphInfo, PackStatus } from "@/lib/api"
import { clearDraft } from "@/lib/drafts"
import { configSaved } from "@/lib/query-fixtures"
import { documentOf, locationOf } from "@/lib/setting-fixtures"
import { entryFile, GROUP_IDS, isGroupId, isJsonObject, unreadFile, type GroupId } from "@/lib/setting-groups"
import type { JsonObject } from "@/lib/setting-rules"

export function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } })
}

const GROUPS = "/api/setting-groups/"
export const OPEN = "Game draft open in"

export function backend({
  held = {},
  environment = {},
  environmentOverrides = {},
  draft,
  refuse,
  putResponse,
  game,
  gameResponse,
  services,
  exceptionDraft,
  takeIn,
  pack,
  glyphs,
  milestonesEditor,
  milestonesEditorResponse,
}: {
  held?: Partial<Record<GroupId, JsonObject>>
  environment?: Partial<Record<GroupId, string[]>>
  environmentOverrides?: Partial<Record<GroupId, Record<string, ConfigEnvOverride>>>
  /** The draft the admin's player has open in the game. */
  draft?: Record<string, unknown>
  refuse?: Record<string, unknown>
  putResponse?: (id: GroupId, body: unknown) => Response | undefined
  /** The game catalogue, which no server has reported when it is left out. */
  game?: GameData
  /** Custom responder for `/api/game-data` when a test needs errors or retry recovery. */
  gameResponse?: () => Response
  /** Per-service status payloads served at `/api/services/<name>`. */
  services?: Partial<Record<string, Record<string, unknown>>>
  /** The doors and trapdoors of a spawn exception capture the admin's player has open in the game. */
  exceptionDraft?: unknown[]
  /** The item the admin's player holds when an import from the game is asked for. */
  takeIn?: { item: string; data: string }
  /** The resource pack builds; a build asked for again is recorded as a put to its path. */
  pack?: PackStatus
  /** The released glyphs of the resource pack. */
  glyphs?: GlyphInfo[]
  /** Composite milestones editor payload served at `/api/smp/milestones-editor`. */
  milestonesEditor?: Record<string, unknown>
  /** Custom responder for `/api/smp/milestones-editor`. */
  milestonesEditorResponse?: () => Response
} = {}) {
  const puts: { group: string; body: unknown }[] = []
  const runs = new Map<string, Record<string, unknown>>()
  let nextId = 1
  const run = (answer: Record<string, unknown>) => {
    const id = `smp:${nextId++}`
    runs.set(id, { id, ...answer })
    return json({ id, status: "PENDING" })
  }
  vi.stubGlobal(
    "fetch",
    vi.fn<(url: string, init?: { method?: string; body?: string }) => Promise<Response>>(async (url, init) => {
      const method = init?.method ?? "GET"
      if (url === "/api/setting-groups" && method === "GET") {
        return json(
          GROUP_IDS.map((id) => locationOf(id, held[id] ?? {}, environment[id] ?? [], environmentOverrides[id] ?? {})),
        )
      }
      if (url === "/api/setting-groups" && method === "PUT") {
        const body: unknown = JSON.parse(init?.body ?? "null")
        puts.push({ group: "batch", body })
        const items =
          typeof body === "object" && body !== null && "groups" in body && Array.isArray(body.groups) ? body.groups : []
        const documents = items
          .map((item: unknown) => {
            if (typeof item !== "object" || item === null || !("service" in item) || !("name" in item)) return null
            const id = `${String(item.service)}/${String(item.name)}`
            return isGroupId(id) ? documentOf(id, held[id], "r2") : null
          })
          .filter((doc): doc is NonNullable<typeof doc> => doc !== null)
        return refuse
          ? json(refuse, 422)
          : json({ documents, reload: { status: "APPLIED", message: { key: "steward.said.message" } } })
      }
      if (url.startsWith(GROUPS)) {
        const id = url.slice(GROUPS.length)
        if (!isGroupId(id)) throw new Error(`no group ${id}`)
        if (method === "GET") {
          return json(
            documentOf(id, held[id], "r1", {
              environment: environment[id] ?? [],
              environmentOverrides: environmentOverrides[id] ?? {},
            }),
          )
        }
        const body: unknown = JSON.parse(init?.body ?? "null")
        puts.push({ group: id, body })
        const custom = putResponse?.(id, body)
        if (custom) return custom
        return refuse ? json(refuse, 422) : json(configSaved(documentOf(id, held[id], "r2")))
      }
      if (url === "/api/game-data") {
        if (gameResponse) return gameResponse()
        if (game) return json(game)
      }
      if (url.startsWith("/api/services/")) {
        const name = url.slice("/api/services/".length)
        const service = services?.[name]
        if (service) return json(service)
      }
      if (url === "/api/smp/capture") return json({ taker: "READY" })
      if (url === "/api/smp/world-map") {
        return json({
          worlds: [
            {
              world: "nordtal",
              state: "pending",
              generation: null,
              sourceAt: null,
              renderedAt: null,
              lastAttempt: null,
              nextExpectedAt: null,
              bounds: null,
              tileSize: 500,
              blocksPerPixel: 1,
            },
          ],
        })
      }
      if (url === "/api/smp/area-editor") {
        const raw: unknown = JSON.parse(init?.body ?? "{}")
        const req = isJsonObject(raw) ? raw : {}
        return run({
          status: "DONE",
          answer: {
            status: "ok",
            draftId: "draft-1",
            purpose: typeof req.purpose === "string" ? req.purpose : "border",
            mode: typeof req.mode === "string" ? req.mode : "edit",
            world: typeof req.world === "string" ? req.world : "nordtal",
            heights: false,
            revision: 1,
            shapes: Array.isArray(req.shapes) ? req.shapes : [],
          },
        })
      }
      if (url === "/api/smp/area-draft") {
        const step: unknown = JSON.parse(init?.body ?? "null")
        const reads = typeof step === "object" && step !== null && "step" in step && step.step === "READ"
        if (!reads) return run({ status: "DONE", answer: { status: "ok" } })
        return run(draft ? { status: "DONE", answer: draft } : { status: "REFUSED", reason: "NO_AREA_DRAFT" })
      }
      if (url === "/glyphs/manifest.json" && glyphs) return json(glyphs)
      if (url === "/api/pack" && pack) return json(pack)
      if (url === "/api/pack/build" && method === "POST") {
        puts.push({ group: url, body: null })
        return new Response(null, { status: 204 })
      }
      if (url === "/api/smp/take-in" && takeIn) return run({ status: "DONE", answer: takeIn })
      if (url === "/api/smp/spawn-exceptions-editor") {
        const raw: unknown = JSON.parse(init?.body ?? "{}")
        const entries = isJsonObject(raw) && Array.isArray(raw.entries) ? raw.entries : []
        return run({
          status: "DONE",
          answer: { status: "ok", draftId: "exc-1", revision: 1, entries },
        })
      }
      if (url === "/api/smp/spawn-exceptions-draft") {
        const step: unknown = JSON.parse(init?.body ?? "null")
        const reads = typeof step === "object" && step !== null && "step" in step && step.step === "READ"
        if (!reads) return run({ status: "DONE", answer: { status: "ok" } })
        return run(
          exceptionDraft
            ? { status: "DONE", answer: { status: "ok", draftId: "exc-1", revision: 1, entries: exceptionDraft } }
            : { status: "REFUSED", reason: "NO_SPAWN_EXCEPTION_DRAFT" },
        )
      }
      if (url === "/api/smp/milestones-editor") {
        if (milestonesEditorResponse) return milestonesEditorResponse()
        if (milestonesEditor) return json(milestonesEditor)
        return json({
          settings: documentOf("smp/milestones", held["smp/milestones"], "r1"),
          borderRevision: "r1",
          borderRegions: [],
          milestoneNames: {},
          objectiveNames: {},
          live: {
            available: true,
            resetPending: false,
            resetGeneration: 0,
            milestones: [],
            appliedMilestones: [],
          },
        })
      }
      if (url === "/api/smp/track/reset" && method === "POST") {
        const body: unknown = JSON.parse(init?.body ?? "{}")
        puts.push({ group: url, body })
        return json({ milestones: [], resetPending: true, resetGeneration: 0 })
      }
      if ((url === "/api/smp/milestone" || url === "/api/smp/objective") && method === "POST") {
        const body: unknown = JSON.parse(init?.body ?? "{}")
        puts.push({ group: url, body })
        return run({ status: "DONE" })
      }
      if (url.startsWith("/api/commands/")) return json(runs.get(url.slice("/api/commands/".length)))
      return json({ error: "not in this test" }, 404)
    }),
  )
  return puts
}

export function draw(node: ReactNode) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
  const root = createRootRoute()
  const service = createRoute({ getParentRoute: () => root, path: "/services/$name" })
  const router = createRouter({
    routeTree: root.addChildren([service]),
    history: createMemoryHistory({ initialEntries: ["/"] }),
  })
  return render(node, {
    wrapper: ({ children }) => (
      <QueryClientProvider client={client}>
        <RouterContextProvider router={router}>
          <TooltipProvider>
            <SaveShortcut />
            {children}
          </TooltipProvider>
        </RouterContextProvider>
      </QueryClientProvider>
    ),
  })
}

/** The shell's Ctrl+S, which saves the topic's SaveBar. */
function SaveShortcut() {
  useSaveShortcut()
  return null
}

export function savebar(): HTMLElement {
  const bar = document.querySelector<HTMLElement>('[data-slot="save-bar"]')
  if (bar === null) throw new Error("no SaveBar is drawn")
  return bar
}

/** Returns the changes a save sent for `group`, alone or in a batch. */
export function changesOf(puts: { group: string; body: unknown }[], group: string): unknown {
  for (const put of puts) {
    const sent: { id: string; body: unknown }[] =
      put.group === "batch" && isJsonObject(put.body) && Array.isArray(put.body.groups)
        ? put.body.groups.filter(isJsonObject).map((item) => ({
            id: `${typeof item.service === "string" ? item.service : ""}/${typeof item.name === "string" ? item.name : ""}`,
            body: item,
          }))
        : [{ id: put.group, body: put.body }]
    const found = sent.find((one) => one.id === group)
    if (found && isJsonObject(found.body)) return found.body.changes
  }
  return undefined
}

/** Unmounts the topic, drops every draft it left and restores `fetch`. */
export function resetTopics() {
  cleanup()
  window.sessionStorage.clear()
  for (const id of GROUP_IDS) {
    clearDraft(id)
    clearDraft(entryFile(id))
    clearDraft(unreadFile(id))
  }
  vi.unstubAllGlobals()
}
