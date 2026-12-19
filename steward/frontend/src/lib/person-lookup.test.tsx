import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { cleanup, render, screen, waitFor } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { usePersonIdentity } from "@/lib/person-lookup"
import { keys } from "@/lib/query-keys"

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  })
}

function Probe({ kind, id }: { kind: "discord" | "minecraft"; id: string }) {
  const result = usePersonIdentity(kind, id, true)
  if (result.isPending) return <span data-probe={id}>pending</span>
  return <span data-probe={id}>{result.data?.discordDisplayName ?? result.data?.mcName ?? "missing"}</span>
}

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe("person-lookup micro-batcher", () => {
  it("batches 15 concurrent identity lookups into one HTTP request and caches missing ids as null", async () => {
    const urls: string[] = []
    vi.stubGlobal(
      "fetch",
      vi.fn(async (url: string) => {
        urls.push(url)
        const parsed = new URL(url, "http://localhost")
        const ids = (parsed.searchParams.get("discord") ?? "").split(",").filter(Boolean)
        return json(200, {
          items: ids
            .filter((id) => !id.endsWith("99"))
            .map((id) => ({ discordId: id, discordDisplayName: `User-${id.slice(-2)}` })),
        })
      }),
    )

    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    const ids = Array.from({ length: 14 }, (_, index) => `1000000000000000${String(index).padStart(2, "0")}`)
    const unknownId = "100000000000000099"

    const view = render(
      <QueryClientProvider client={client}>
        {ids.map((id) => (
          <Probe key={id} kind="discord" id={id} />
        ))}
        <Probe kind="discord" id={unknownId} />
      </QueryClientProvider>,
    )

    expect(await screen.findByText("User-00")).toBeTruthy()
    expect(await screen.findByText("User-13")).toBeTruthy()
    expect(await screen.findByText("missing")).toBeTruthy()
    expect(urls).toHaveLength(1)
    expect(urls[0]).toMatch(/^\/api\/people\/lookup\?discord=/)
    expect(client.getQueryData(keys.personIdentity("discord", unknownId))).toBeNull()

    // Decoupled from Topic.PEOPLE so player joins and playtime flushes do not refetch.
    const cached = client.getQueryCache().find({ queryKey: keys.personIdentity("discord", ids[0]) })
    expect(cached?.options.meta).toBeUndefined()

    // A second consumer for the cached unknown id reads null without another HTTP call.
    view.rerender(
      <QueryClientProvider client={client}>
        <Probe kind="discord" id={unknownId} />
      </QueryClientProvider>,
    )
    await waitFor(() => expect(screen.getByText("missing")).toBeTruthy())
    expect(urls).toHaveLength(1)
  })

  it("splits more than 50 concurrent lookups into chunks of at most 50", async () => {
    const chunkSizes: number[] = []
    vi.stubGlobal(
      "fetch",
      vi.fn(async (url: string) => {
        const parsed = new URL(url, "http://localhost")
        const ids = (parsed.searchParams.get("discord") ?? "").split(",").filter(Boolean)
        chunkSizes.push(ids.length)
        return json(200, {
          items: ids.map((id) => ({ discordId: id, discordDisplayName: `P-${id.slice(-2)}` })),
        })
      }),
    )

    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    const ids = Array.from({ length: 55 }, (_, index) => `2000000000000000${String(index).padStart(2, "0")}`)

    render(
      <QueryClientProvider client={client}>
        {ids.map((id) => (
          <Probe key={id} kind="discord" id={id} />
        ))}
      </QueryClientProvider>,
    )

    expect(await screen.findByText("P-54")).toBeTruthy()
    expect(chunkSizes).toEqual([50, 5])
  })

  it("ignores malformed ids without sending them or poisoning valid siblings in the same batch", async () => {
    const urls: string[] = []
    vi.stubGlobal(
      "fetch",
      vi.fn(async (url: string) => {
        urls.push(url)
        const parsed = new URL(url, "http://localhost")
        const discord = (parsed.searchParams.get("discord") ?? "").split(",").filter(Boolean)
        const mc = (parsed.searchParams.get("mc") ?? "").split(",").filter(Boolean)
        expect(discord).toEqual(["100000000000000001"])
        expect(mc).toEqual(["11111111-2222-3333-4444-555555555555"])
        return json(200, {
          items: [
            { discordId: "100000000000000001", discordDisplayName: "ValidDiscord" },
            {
              discordId: "100000000000000002",
              minecraftUuid: "11111111-2222-3333-4444-555555555555",
              mcName: "ValidMc",
            },
          ],
        })
      }),
    )

    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={client}>
        <Probe kind="discord" id="not-a-snowflake" />
        <Probe kind="discord" id="100000000000000001" />
        <Probe kind="minecraft" id="11111111-222233334444555566667777" />
        <Probe kind="minecraft" id="11111111-2222-3333-4444-555555555555" />
      </QueryClientProvider>,
    )

    expect(await screen.findByText("ValidDiscord")).toBeTruthy()
    expect(await screen.findByText("ValidMc")).toBeTruthy()
    expect(screen.getAllByText("missing")).toHaveLength(2)
    expect(urls).toHaveLength(1)
  })
})
