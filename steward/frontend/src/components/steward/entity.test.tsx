import type { ReactNode } from "react"
import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from "@tanstack/react-router"
import { cleanup, render, screen } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { Actor, Entity, entityKind } from "@/components/steward/entity"
import { IDENTIFIER_PATTERN } from "@/components/steward/identity"
import { NETWORK_MAP } from "@/lib/query-fixtures"

const DISCORD_ID = "214906139328839681"
const MC_UUID = "11111111-2222-3333-4444-555555555555"

const PEOPLE = [
  {
    discordId: DISCORD_ID,
    discordDisplayName: "Ally",
    minecraftUuid: MC_UUID,
    mcName: "AliceMC",
  },
]

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  })
}

function draw(node: ReactNode, queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })) {
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string) => {
      if (url.startsWith("/api/people/lookup")) {
        const parsed = new URL(url, "http://localhost")
        const discordIds = new Set((parsed.searchParams.get("discord") ?? "").split(",").filter(Boolean))
        const mcUuids = new Set(
          (parsed.searchParams.get("mc") ?? "")
            .split(",")
            .filter(Boolean)
            .map((value) => value.replace(/-/g, "").toLowerCase()),
        )
        const items = PEOPLE.filter(
          (person) =>
            discordIds.has(person.discordId) ||
            (person.minecraftUuid !== undefined && mcUuids.has(person.minecraftUuid.replace(/-/g, "").toLowerCase())),
        )
        return json(200, { items })
      }
      if (url === "/api/me") return json(200, { signedIn: true, minecraftHeadBaseUrl: "" })
      if (url === "/api/topology") return json(200, NETWORK_MAP)
      throw new Error(`the entity asked for ${url}, which this test did not expect`)
    }),
  )
  const root = createRootRoute({ component: () => <>{node}</> })
  const service = createRoute({ getParentRoute: () => root, path: "/services/$name" })
  const router = createRouter({
    routeTree: root.addChildren([service]),
    history: createMemoryHistory({ initialEntries: ["/"] }),
  })
  return render(
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
}

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe("entityKind - what an identifier is, from its shape", () => {
  it("tells the four kinds apart", () => {
    const services = NETWORK_MAP.services.map((box) => box.name)
    expect(entityKind(DISCORD_ID, services)).toBe("discord")
    expect(entityKind(MC_UUID, services)).toBe("minecraft")
    expect(entityKind(MC_UUID.replace(/-/g, ""), services)).toBe("minecraft")
    expect(entityKind("smp", services)).toBe("service")
    expect(entityKind("steward", services)).toBe("service")
    expect(entityKind("host", services)).toBe("unknown")
    expect(entityKind("", services)).toBe("unknown")
    expect(entityKind("smp", [])).toBe("unknown")
  })
})

describe("Entity", () => {
  it("draws a Discord id as the person, never as the number", async () => {
    draw(<Entity id={DISCORD_ID} />)

    expect(await screen.findByText("Ally")).toBeTruthy()
    expect(IDENTIFIER_PATTERN.test(document.body.textContent ?? "")).toBe(false)
  })

  it("draws a Minecraft UUID as the Minecraft name", async () => {
    draw(<Entity id={MC_UUID} />)

    expect(await screen.findByText("AliceMC")).toBeTruthy()
    expect(IDENTIFIER_PATTERN.test(document.body.textContent ?? "")).toBe(false)
  })

  it("finds the person behind an undashed UUID as well", async () => {
    draw(<Entity id={MC_UUID.replace(/-/g, "")} />)

    expect(await screen.findByText("AliceMC")).toBeTruthy()
  })

  it("keeps an unknown Discord id readable without printing it", async () => {
    draw(<Entity id="300000000000000002" />)

    expect(await screen.findByText("Discord name unknown")).toBeTruthy()
    expect(document.body.textContent).not.toContain("300000000000000002")
  })

  it("draws a service as a link to its page", async () => {
    draw(<Entity id="smp" />)

    const link = await screen.findByRole("link", { name: "SMP" })
    expect(link.getAttribute("href")).toBe("/services/smp")
  })

  it("marks what it cannot place with a question mark", async () => {
    draw(<Entity id="token-rotation-check" />)

    const text = await screen.findByText("token-rotation-check")
    expect(text.closest("[data-entity='unknown']")).toBeTruthy()
  })

  it("lets the caller name the kind when the shape is ambiguous", async () => {
    draw(<Entity id="smp" kind="discord" />)

    expect(await screen.findByText("Discord name unknown")).toBeTruthy()
  })

  it("keeps an explicit null person instead of falling back to a stale cached lookup", async () => {
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    const initial = draw(<Entity id={MC_UUID} />, queryClient)
    expect(await screen.findByText("AliceMC")).toBeTruthy()
    initial.unmount()

    await queryClient.invalidateQueries({ queryKey: ["person-identity"] })
    draw(<Entity id={MC_UUID} person={null} />, queryClient)

    expect(await screen.findByText("no name yet")).toBeTruthy()
    expect(screen.queryByText("AliceMC")).toBeNull()
  })
})

describe("Actor - who asked for a run", () => {
  it("is Steward on its own, the person for an id, and the host for the installer", async () => {
    draw(
      <>
        <Actor kind="STEWARD" id="" />
        <Actor kind="PERSON" id={DISCORD_ID} />
        <Actor kind="HOST" id="" />
      </>,
    )

    expect(await screen.findByText("Ally")).toBeTruthy()
    expect(screen.getByText("Steward")).toBeTruthy()
    // Someone at the host's terminal is a word, not an unknown identifier with a question mark.
    expect(screen.getByText("Host").closest("[data-entity='unknown']")).toBeNull()
  })
})

describe("Actor - the bot noting something on its own", () => {
  it("is the bot's service, linked to its page", async () => {
    draw(<Actor kind="BOT" id="" />)

    const bot = await screen.findByText("Discord bot")
    expect(bot.closest("a")?.getAttribute("href")).toBe("/services/discord-bot")
  })
})
