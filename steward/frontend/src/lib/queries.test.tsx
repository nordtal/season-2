import type { ReactNode } from "react"
import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { act, cleanup, renderHook, waitFor } from "@testing-library/react"
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

import { ApiError, currentCsrf, rememberCsrf, type ConfigDocument } from "@/lib/api"
import { RECONCILE, announce } from "@/lib/live"
import { useCommandRun, useMe, useSaveConfig, useSendAnnouncement } from "@/lib/queries"
import { useSetAura } from "@/lib/queries-access"
import { useTranslationSearch } from "@/lib/queries-settings"
import { keys } from "@/lib/query-keys"
import { t } from "@/lib/texts"

/**
 * A poll must stop once its query errors. A save must drop the cached document on a 409 and only then.
 */

function answer(status: number, body: unknown): Response {
  return new Response(body === undefined ? "" : JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  })
}

function client(): QueryClient {
  return new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  })
}

function wrap(queryClient: QueryClient) {
  return ({ children }: { children: ReactNode }) => (
    <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>
  )
}

function pollOf(queryClient: QueryClient, key: readonly unknown[]) {
  const query = queryClient.getQueryCache().find({ queryKey: key })
  if (!query) throw new Error(`nothing in the cache under ${JSON.stringify(key)}`)
  /** `refetchInterval` exists at runtime but not in `QueryOptions`. */
  const options: object = query.options
  const interval = "refetchInterval" in options ? options.refetchInterval : undefined
  if (typeof interval !== "function") {
    throw new Error(`refetchInterval is ${String(interval)}, not a function of the query`)
  }
  return interval(query)
}

function asApiError(error: Error | null): ApiError {
  if (!(error instanceof ApiError)) throw new Error(`expected an ApiError, got ${String(error)}`)
  return error
}

/** Returns the query's state in the cache, which is what `refetchInterval` sees. */
function stateOf(queryClient: QueryClient, key: readonly unknown[]) {
  const state = queryClient.getQueryState(key)
  if (!state) throw new Error(`nothing in the cache under ${JSON.stringify(key)}`)
  return state
}

let fetched: ReturnType<typeof vi.fn<(url: string, init?: { method?: string; body?: string }) => Promise<Response>>>

beforeEach(() => {
  fetched = vi.fn<(url: string, init?: { method?: string; body?: string }) => Promise<Response>>()
  vi.stubGlobal("fetch", fetched)
})

afterEach(() => {
  vi.unstubAllGlobals()
  cleanup()
})

/** Answers the POST with request 9 and every read of it with `status`. */
function request(status: () => Record<string, unknown>) {
  fetched.mockImplementation(async (_url, init) =>
    init?.method === "POST"
      ? answer(202, { id: "smp:9", status: "PENDING" })
      : answer(200, { id: "smp:9", ...status() }),
  )
}

describe("a request a mutation asks for", () => {
  it("is followed through useCommandRun's query and ends once a change of the requests reads it final", async () => {
    const queryClient = client()
    let status = "PENDING"
    request(() => ({ status }))
    const { result } = renderHook(() => useSetAura(), { wrapper: wrap(queryClient) })

    const done = result.current.mutateAsync({ discordId: "1", aura: 5 })
    await waitFor(() => expect(queryClient.getQueryState(keys.commandRun("smp:9"))?.data).toMatchObject({ status }))
    status = "DONE"
    act(() => announce(queryClient, "REQUESTS"))

    await expect(done).resolves.toBeUndefined()
  })

  it("fails with the run's own result when the server refuses it", async () => {
    const queryClient = client()
    request(() => ({ status: "REFUSED", result: { key: "steward.said.words", args: { text: "No such player." } } }))
    const { result } = renderHook(() => useSetAura(), { wrapper: wrap(queryClient) })

    await expect(result.current.mutateAsync({ discordId: "1", aura: 5 })).rejects.toThrow("No such player.")
  })

  it("fails with the silent text when nobody picked it up", async () => {
    const queryClient = client()
    request(() => ({ status: "EXPIRED" }))
    const { result } = renderHook(() => useSetAura(), { wrapper: wrap(queryClient) })

    await expect(result.current.mutateAsync({ discordId: "1", aura: 5 })).rejects.toThrow(
      t("steward.failure.server-silent", { service: "smp" }),
    )
  })
})

describe("useCommandRun - when the reconciliation stops", () => {
  it("keeps reading once a minute while the row is unsettled", async () => {
    const queryClient = client()
    for (const status of ["PENDING", "RUNNING"] as const) {
      fetched.mockResolvedValue(answer(200, { id: "7", status }))
      renderHook(() => useCommandRun("7"), { wrapper: wrap(queryClient) })
      await waitFor(() => expect(stateOf(queryClient, keys.commandRun("7")).data).toBeDefined())

      expect(pollOf(queryClient, keys.commandRun("7"))).toBe(RECONCILE)
      queryClient.clear()
    }
  })

  it("keeps asking while nothing has come back yet, so a spinner is never left sitting", async () => {
    /** A slow first answer must not end the polling. */
    const queryClient = client()
    fetched.mockImplementation(() => new Promise<Response>(() => {}))
    renderHook(() => useCommandRun("7"), { wrapper: wrap(queryClient) })
    await waitFor(() => expect(fetched).toHaveBeenCalled())

    expect(pollOf(queryClient, keys.commandRun("7"))).toBe(RECONCILE)
  })

  it("stops for each of the three settled states", async () => {
    const queryClient = client()
    for (const status of ["DONE", "FAILED", "EXPIRED"] as const) {
      fetched.mockResolvedValue(answer(200, { id: "7", status }))
      renderHook(() => useCommandRun("7"), { wrapper: wrap(queryClient) })
      await waitFor(() => expect(stateOf(queryClient, keys.commandRun("7")).data).toBeDefined())

      expect(pollOf(queryClient, keys.commandRun("7"))).toBe(false)
      queryClient.clear()
    }
  })

  it("stops on a failed poll even though the answer it still holds says RUNNING", async () => {
    /** Without the guard the poll would go on. */
    const queryClient = client()
    fetched.mockResolvedValueOnce(answer(200, { id: "7", status: "RUNNING" }))
    const { result } = renderHook(() => useCommandRun("7"), { wrapper: wrap(queryClient) })
    await waitFor(() => expect(stateOf(queryClient, keys.commandRun("7")).data).toBeDefined())

    fetched.mockImplementation(async () => answer(502, { error: "Docker is not responding.", where: "docker" }))
    await result.current.refetch()
    await waitFor(() => expect(stateOf(queryClient, keys.commandRun("7")).error).toBeInstanceOf(ApiError))

    expect(stateOf(queryClient, keys.commandRun("7")).data).toMatchObject({ status: "RUNNING" })
    expect(pollOf(queryClient, keys.commandRun("7"))).toBe(false)
  })

  it("stops when the very first poll fails and there is no answer at all", async () => {
    const queryClient = client()
    fetched.mockRejectedValue(new TypeError("Failed to fetch"))
    renderHook(() => useCommandRun("7"), { wrapper: wrap(queryClient) })
    await waitFor(() => expect(stateOf(queryClient, keys.commandRun("7")).error).toBeInstanceOf(ApiError))

    expect(pollOf(queryClient, keys.commandRun("7"))).toBe(false)
  })

  it("starts asking again once a retry gets through", async () => {
    const queryClient = client()
    fetched.mockRejectedValueOnce(new TypeError("Failed to fetch"))
    const { result } = renderHook(() => useCommandRun("7"), { wrapper: wrap(queryClient) })
    await waitFor(() => expect(stateOf(queryClient, keys.commandRun("7")).error).toBeInstanceOf(ApiError))

    fetched.mockImplementation(async () => answer(200, { id: "7", status: "RUNNING" }))
    await result.current.refetch()
    await waitFor(() => expect(stateOf(queryClient, keys.commandRun("7")).error).toBeNull())

    expect(pollOf(queryClient, keys.commandRun("7"))).toBe(RECONCILE)
  })
})

describe("useSaveConfig - the revision travels with the change", () => {
  const FILE = "steward/web"
  const SAVED: ConfigDocument = {
    service: "steward",
    name: "web",
    path: FILE,
    label: "",
    live: true,
    readable: true,
    writable: true,
    revision: "rev-2",
    values: {},
    overriddenPaths: [],
    environment: [],
    environmentOverrides: {},
  }
  const ANSWER = { document: SAVED, reload: { status: "APPLIED", message: { key: "steward.said.message" } } }

  async function save(queryClient: QueryClient, response: Response | Error) {
    if (response instanceof Error) fetched.mockRejectedValue(response)
    else fetched.mockResolvedValue(response)
    const { result } = renderHook(() => useSaveConfig(FILE), { wrapper: wrap(queryClient) })
    result.current.mutate({ revision: "rev-1", changes: { "alerts.disk-percent": "70" } })
    await waitFor(() => expect(result.current.isPending).toBe(false))
    return result
  }

  it("puts the revision and the changes in the body, at the path the listing gave", async () => {
    await save(client(), answer(200, ANSWER))

    const [url, init] = fetched.mock.calls[0]
    expect(url).toBe("/api/setting-groups/steward/web")
    expect(init?.method).toBe("PUT")
    expect(JSON.parse(init?.body ?? "")).toEqual({
      revision: "rev-1",
      changes: { "alerts.disk-percent": "70" },
    })
  })

  it("redraws the form from the answer, so the next save carries the new revision", async () => {
    const queryClient = client()
    await save(queryClient, answer(200, ANSWER))

    expect(queryClient.getQueryData(keys.config(FILE))).toEqual(SAVED)
  })

  it("drops the cached document on 409, because its revision is provably stale", async () => {
    /** Somebody else saved first, so the stale copy is dropped. */
    const queryClient = client()
    queryClient.setQueryData(keys.config(FILE), { ...SAVED, revision: "rev-1" })
    const invalidated = vi.spyOn(queryClient, "invalidateQueries")

    const result = await save(queryClient, answer(409, { error: "The file has changed in the meantime." }))

    expect(asApiError(result.current.error).status).toBe(409)
    expect(invalidated).toHaveBeenCalledExactlyOnceWith({ queryKey: keys.config(FILE) })
  })

  it("keeps the cached document on every other failure", async () => {
    /** Any other failure keeps the cached copy, so the form keeps what was typed. */
    for (const failure of [
      answer(500, { error: "Broken." }),
      answer(422, { error: "alerts.disk-percent is not a number." }),
      answer(403, { error: "No." }),
    ]) {
      const queryClient = client()
      const invalidated = vi.spyOn(queryClient, "invalidateQueries")

      const result = await save(queryClient, failure)

      expect(result.current.error).toBeInstanceOf(ApiError)
      expect(invalidated).not.toHaveBeenCalled()
    }
  })

  it("keeps it when the request never arrived anywhere either", async () => {
    const queryClient = client()
    const invalidated = vi.spyOn(queryClient, "invalidateQueries")

    const result = await save(queryClient, new TypeError("Failed to fetch"))

    expect(asApiError(result.current.error).status).toBe(0)
    expect(invalidated).not.toHaveBeenCalled()
  })
})

describe("useMe - the token every write in the interface needs", () => {
  beforeEach(() => rememberCsrf(null))

  it("puts the token where api() can read it synchronously", async () => {
    /** The CSRF token arrives only with /api/me. */
    const queryClient = client()
    fetched.mockResolvedValue(answer(200, { signedIn: true, id: "1", name: "ally", csrf: "t0ken" }))
    renderHook(() => useMe(), { wrapper: wrap(queryClient) })
    await waitFor(() => expect(stateOf(queryClient, keys.me).data).toBeDefined())

    expect(currentCsrf()).toBe("t0ken")
  })

  it("leaves it empty when the answer was a refusal, rather than keeping the last one", async () => {
    const queryClient = client()
    fetched.mockResolvedValue(answer(200, { signedIn: false }))
    renderHook(() => useMe(), { wrapper: wrap(queryClient) })
    await waitFor(() => expect(stateOf(queryClient, keys.me).data).toBeDefined())

    expect(currentCsrf()).toBeNull()
  })
})

describe("useTranslationSearch - the server is asked once the typing pauses", () => {
  it("asks once for the whole word, not once per letter", async () => {
    fetched.mockImplementation(async () => answer(200, []))
    const { rerender } = renderHook(({ query }) => useTranslationSearch(query), {
      wrapper: wrap(client()),
      initialProps: { query: "" },
    })
    for (const query of ["r", "re", "res", "restart"]) rerender({ query })

    await waitFor(() => expect(fetched).toHaveBeenCalled())
    expect(fetched.mock.calls.map(([url]) => url)).toEqual(["/api/translation-search?query=restart"])
  })
})

describe("useSendAnnouncement - sending a draft drops its building-block usages", () => {
  it("invalidates translationBlocks when the send mutation settles", async () => {
    const queryClient = client()
    const invalidated = vi.spyOn(queryClient, "invalidateQueries")
    fetched.mockImplementation(async (url) => {
      if (url === "/api/announcements/4/send") return answer(202, { ids: { en: "announce:4:en" } })
      return answer(200, { id: "announce:4:en", status: "DONE" })
    })
    const { result } = renderHook(() => useSendAnnouncement(), { wrapper: wrap(queryClient) })

    await result.current.mutateAsync({ id: 4, revision: "2026-12-01T00:00:00Z" })

    expect(invalidated).toHaveBeenCalledWith({ queryKey: keys.announcements })
    expect(invalidated).toHaveBeenCalledWith({ queryKey: keys.translationBlocks })
    expect(invalidated).toHaveBeenCalledWith({ queryKey: ["journal"] })
  })

  it("resolves immediately on 202 without waiting for doneRun when the bot is offline", async () => {
    const queryClient = client()
    const invalidated = vi.spyOn(queryClient, "invalidateQueries")
    const commandReads = vi.fn<() => Promise<Response>>()
    fetched.mockImplementation(async (url) => {
      if (url === "/api/announcements/4/send") return answer(202, { ids: { en: "announce:4:en" } })
      return commandReads()
    })
    commandReads.mockImplementation(() => new Promise(() => {}))
    const { result } = renderHook(() => useSendAnnouncement(), { wrapper: wrap(queryClient) })

    await result.current.mutateAsync({ id: 4, revision: "2026-12-01T00:00:00Z" })

    expect(commandReads).not.toHaveBeenCalled()
    expect(invalidated).toHaveBeenCalledWith({ queryKey: keys.announcements })
  })
})
