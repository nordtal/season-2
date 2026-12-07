import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react"
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

import type { CommandNode } from "@/lib/api"
import { announce } from "@/lib/live"
import { keys } from "@/lib/query-keys"
import { ServiceConsole, offeredSteps } from "./console"

type Listener = (event: Event) => void

class FakeEventSource {
  static opened: FakeEventSource[] = []
  onerror: Listener | null = null
  private readonly listeners = new Map<string, Listener[]>()
  readonly url: string
  constructor(url: string) {
    this.url = url
    FakeEventSource.opened.push(this)
  }
  addEventListener(type: string, listener: Listener) {
    this.listeners.set(type, [...(this.listeners.get(type) ?? []), listener])
  }
  close() {}
  emit(type: string, data?: string) {
    const event = data === undefined ? new Event(type) : new MessageEvent(type, { data })
    for (const listener of this.listeners.get(type) ?? []) listener(event)
  }
}

const live = () => FakeEventSource.opened.at(-1)!

function mount() {
  render(
    <QueryClientProvider client={new QueryClient()}>
      <ServiceConsole name="smp" hasConsole={false} capacity={10000} />
    </QueryClientProvider>,
  )
  act(() => live().emit("open"))
}

function mountLine(nodes: CommandNode[]) {
  const client = new QueryClient()
  client.setQueryData(keys.commandTree("smp"), { nodes })
  render(
    <QueryClientProvider client={client}>
      <ServiceConsole name="smp" hasConsole capacity={10000} />
    </QueryClientProvider>,
  )
  act(() => live().emit("open"))
  return screen.getByRole<HTMLInputElement>("combobox", { name: "Send a command to the server console" })
}

const TREE: CommandNode[] = [
  { name: "", children: [1, 2, 3, 4] },
  { name: "execute", children: [5] },
  { name: "give", children: [6] },
  { name: "say", children: [7] },
  { name: "stop", executes: true },
  { name: "run", redirect: 0 },
  { name: "targets", argument: true, children: [8] },
  { name: "message", argument: true, executes: true },
  { name: "item", argument: true, executes: true },
]

const shown = () => screen.queryAllByRole("option").map((option) => option.textContent)

function feed(...events: Array<[string, string]>) {
  act(() => {
    for (const [type, data] of events) live().emit(type, data)
  })
  act(() => {
    vi.advanceTimersByTime(200)
  })
}

beforeEach(() => {
  vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout", "requestAnimationFrame", "cancelAnimationFrame"] })
  FakeEventSource.opened = []
  vi.stubGlobal("EventSource", FakeEventSource)
})

afterEach(() => {
  cleanup()
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

const dimmed = (element: Element) => element.getAttribute("class")?.split(/\s+/).includes("text-muted-foreground")

describe("ServiceConsole", () => {
  it("draws lines chronologically with oldest and end marker on top and newest at the bottom", () => {
    mount()
    feed(
      ["end", ""],
      ["run", "Earlier run, 22 Sep 19:44"],
      ["line", "[19:44:30] [Server thread/INFO]: [smp] first"],
      ["line", "[19:44:31] [Server thread/INFO]: [smp] second"],
    )
    const texts = [...document.querySelectorAll("section[aria-label=Console] .grid > div")].map(
      (row) => row.textContent,
    )
    expect(texts).toEqual(["Nothing older.", "Earlier run, 22 Sep 19:44", "19:44:30smpfirst", "19:44:31smpsecond"])
  })

  it("colours the text by level and lets a stack trace keep its error's colour", () => {
    mount()
    feed(
      ["line", "[10:00:00] [Server thread/ERROR]: [smp] it broke"],
      ["line", "\tat eu.nordtal.season.smp.Smp.onEnable(Smp.java:42)"],
      ["line", "[10:00:01] [Server thread/WARN]: Can't keep up!"],
      ["line", "There are 0 of a max of 40 players online:"],
    )
    expect(screen.getByText("it broke").className).toContain("text-destructive-text")
    expect(screen.getByText(/Smp\.onEnable/).className).toContain("text-destructive-text")
    expect(screen.getByText("Can't keep up!").className).toContain("text-warning")
    expect(screen.getByText(/players online/).className).toContain("text-foreground")
    expect(screen.queryByText(/Server thread/)).toBeNull()
  })

  it("takes every colour from the theme and draws its controls at the interface's icon size", () => {
    const input = mountLine(TREE)
    feed(["run", "Earlier run, 22 Sep 19:44"], ["line", "[10:00:00] [Server thread/INFO]: [smp] up"])
    fireEvent.change(input, { target: { value: "s" } })
    const panel = screen.getByRole("region", { name: "Console" })
    const classes = [panel, ...panel.querySelectorAll("*")].map((element) => element.getAttribute("class") ?? "")
    expect(classes.filter((value) => /\[#|-(white|black)\b/.test(value))).toEqual([])
    const buttons = [...panel.querySelectorAll("[data-slot=button]")]
    expect(buttons.map((button) => button.getAttribute("data-size"))).toEqual(buttons.map(() => "icon"))
    expect(buttons.length).toBeGreaterThanOrEqual(2)
  })

  it("draws the prompt and Send from the icon pack, Send as a plain icon button like Download", () => {
    const input = mountLine(TREE)
    const line = input.closest("form")
    if (!line) throw new Error("the command line is drawn without its form")
    expect(line.textContent).not.toContain("›")
    expect(line.querySelector(":scope > svg")?.getAttribute("class")).toContain("size-3")
    const send = screen.getByRole("button", { name: "Send" })
    expect(send.className).toBe(screen.getByRole("button", { name: "Download" }).className)
  })

  it("draws its controls in the text colour, not dimmed, and the command at the prompt's size", () => {
    const input = mountLine(TREE)
    const buttons = ["Download", "Send"].map((name) => screen.getByRole("button", { name }))
    expect(buttons.filter((button) => dimmed(button) || [...button.querySelectorAll("svg")].some(dimmed))).toEqual([])
    // The shared component dims the select's own caret, and the trigger lifts it with `[&_svg]:text-foreground`.
    expect(screen.getByRole("combobox", { name: "Lines" }).className).toContain("[&_svg]:text-foreground")
    expect(input.className.split(/\s+/)).toContain("text-body")
    expect(input.className.split(/\s+/)).toContain("max-md:text-base")
  })

  it("keeps the search field, the line count and Download in the top bar and docks the command line at the bottom", () => {
    const input = mountLine(TREE)
    const find = screen.getByRole("searchbox", { name: "Find in the console" })
    const row = find.closest("[data-slot=console-controls]")
    const docked = input.closest("[data-slot=console-input]")
    if (!row) throw new Error("the console's controls are drawn without their row")
    if (!docked) throw new Error("the command line is not docked below the console")
    expect(row.contains(screen.getByRole("combobox", { name: "Lines" }))).toBe(true)
    expect(row.contains(screen.getByRole("button", { name: "Download" }))).toBe(true)
    expect(row.compareDocumentPosition(docked) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
  })

  it("puts a continuation line under the message column, also when its head fell out of the window", () => {
    mount()
    feed(
      ["line", " - DisplayTags (2.2.0), smp (0.9.5)"],
      ["line", "[21:40:36] [ServerMain/INFO]: [PluginInitializerManager] Bukkit plugins (3):"],
      ["line", " - Chunky (1.5.3), voicechat (2.6.24)"],
    )
    const orphan = screen.getByText(/DisplayTags/)
    const carried = screen.getByText(/Chunky/)
    expect(orphan.className).toContain("sm:col-start-3")
    expect(carried.className).toContain("sm:col-start-3")
    expect(orphan.className).not.toContain("col-span-full")
    feed(["line", "There are 0 of a max of 40 players online:"])
    expect(screen.getByText(/players online/).className).toContain("col-span-full")
  })

  it("filters from its always visible field, counts the matches, and Clear or Escape gives everything back", () => {
    mount()
    feed(["line", "[10:00:00] [Server thread/INFO]: alpha"], ["line", "[10:00:01] [Server thread/INFO]: beta"])
    const field = screen.getByRole("searchbox", { name: "Find in the console" })
    fireEvent.change(field, { target: { value: "BET" } })
    expect(screen.queryByText("alpha")).toBeNull()
    expect(screen.getByText("beta")).toBeTruthy()
    expect(screen.getByText("1 match")).toBeTruthy()
    fireEvent.keyDown(field, { key: "Escape" })
    expect(screen.getByText("alpha")).toBeTruthy()
    fireEvent.change(field, { target: { value: "alp" } })
    fireEvent.click(screen.getByRole("button", { name: "Clear the search" }))
    expect(screen.getByText("beta")).toBeTruthy()
    expect(document.activeElement).toBe(field)
  })

  it("fades in a new line while following, and keeps history, a filter and a burst still", () => {
    const animate = vi.fn<Element["animate"]>()
    Element.prototype.animate = animate
    mount()
    feed(["line", "[10:00:00] [Server thread/INFO]: history"])
    expect(animate).not.toHaveBeenCalled()

    feed(["line", "[10:00:01] [Server thread/INFO]: new"])
    expect(animate).toHaveBeenCalledTimes(1)

    feed(
      ["line", "[10:00:02] [Server thread/INFO]: b1"],
      ["line", "[10:00:02] [Server thread/INFO]: b2"],
      ["line", "[10:00:02] [Server thread/INFO]: b3"],
      ["line", "[10:00:02] [Server thread/INFO]: b4"],
    )
    expect(animate).toHaveBeenCalledTimes(1)

    act(() => {
      vi.advanceTimersByTime(1500)
    })
    fireEvent.change(screen.getByRole("searchbox", { name: "Find in the console" }), { target: { value: "INFO" } })
    feed(["line", "[10:00:04] [Server thread/INFO]: filtered"])
    expect(animate).toHaveBeenCalledTimes(1)
    Reflect.deleteProperty(Element.prototype, "animate")
  })

  it("does not re-animate previously seen live lines after a filter hides them and is cleared", () => {
    const animate = vi.fn<Element["animate"]>()
    Element.prototype.animate = animate
    mount()
    feed(["line", "[10:00:00] [Server thread/INFO]: history"])
    expect(animate).not.toHaveBeenCalled()

    feed(["line", "[10:00:01] [Server thread/INFO]: first-live"])
    expect(animate).toHaveBeenCalledTimes(1)

    const find = screen.getByRole("searchbox", { name: "Find in the console" })
    fireEvent.change(find, { target: { value: "history" } })
    fireEvent.change(find, { target: { value: "" } })
    expect(animate).toHaveBeenCalledTimes(1)
    Reflect.deleteProperty(Element.prototype, "animate")
  })

  it("draws the failure where the lines would be, not above the window", () => {
    mount()
    feed(["line", "[10:00:00] [Server thread/INFO]: alpha"])
    for (let attempt = 1; attempt <= 5; attempt++) {
      act(() => live().emit("gone", "no running container for smp"))
      act(() => {
        vi.advanceTimersByTime(30_000)
      })
    }
    expect(screen.getByRole("alert").textContent).toContain("Could not load the service log.")
    expect(screen.getByRole("alert").textContent).toContain("no running container for smp")
    expect(screen.queryByText("alpha")).toBeNull()
  })

  it("suggests from the server's own tree as a word is typed, and a tap or Tab takes it", () => {
    const line = mountLine(TREE)
    expect(screen.queryByRole("listbox")).toBeNull()

    fireEvent.change(line, { target: { value: "gi" } })
    expect(shown()).toEqual(["give"])
    fireEvent.click(screen.getByRole("option", { name: "give" }))
    expect(line.value).toBe("give ")
    expect(shown()).toEqual(["<targets>"])
    expect(screen.getByRole("option", { name: "<targets>" }).getAttribute("aria-disabled")).toBe("true")

    fireEvent.change(line, { target: { value: "execute r" } })
    fireEvent.keyDown(line, { key: "Tab" })
    expect(line.value).toBe("execute run ")
    fireEvent.change(line, { target: { value: "execute run st" } })
    fireEvent.keyDown(line, { key: "Tab" })
    expect(line.value).toBe("execute run stop")
  })

  it("suggests from the tree its server published since, while the words are open", async () => {
    // The refetch finishes through the real event loop, which `waitFor` polls.
    vi.useRealTimers()
    const client = new QueryClient()
    client.setQueryData(keys.commandTree("smp"), { nodes: TREE })
    render(
      <QueryClientProvider client={client}>
        <ServiceConsole name="smp" hasConsole capacity={10000} />
      </QueryClientProvider>,
    )
    act(() => live().emit("open"))
    const line = screen.getByRole<HTMLInputElement>("combobox", { name: "Send a command to the server console" })
    fireEvent.change(line, { target: { value: "s" } })
    expect(shown()).toEqual(["say", "stop"])

    const republished: CommandNode[] = [...TREE, { name: "smp", executes: true }]
    republished[0] = { name: "", children: [1, 2, 3, 4, 9] }
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => new Response(JSON.stringify({ nodes: republished }), { status: 200 })),
    )
    act(() => announce(client, "COMMANDS"))

    await waitFor(() => expect(shown()).toEqual(["say", "stop", "smp"]))
  })

  it("moves through the words with the arrows while they show, and leaves the history to them once Escape closed them", () => {
    const line = mountLine(TREE)
    fireEvent.change(line, { target: { value: "s" } })
    expect(shown()).toEqual(["say", "stop"])
    fireEvent.keyDown(line, { key: "ArrowDown" })
    expect(screen.getByRole("option", { name: "stop" }).getAttribute("aria-selected")).toBe("true")
    fireEvent.keyDown(line, { key: "ArrowDown" })
    expect(screen.getByRole("option", { name: "say" }).getAttribute("aria-selected")).toBe("true")
    fireEvent.keyDown(line, { key: "ArrowUp" })
    fireEvent.keyDown(line, { key: "Tab" })
    expect(line.value).toBe("stop")

    fireEvent.change(line, { target: { value: "s" } })
    fireEvent.keyDown(line, { key: "Escape" })
    expect(screen.queryByRole("listbox")).toBeNull()
    expect(line.value).toBe("s")
  })

  it("offers nothing for a server that published no tree", () => {
    const line = mountLine([])
    fireEvent.change(line, { target: { value: "st" } })
    expect(screen.queryByRole("listbox")).toBeNull()
  })

  it("offers only the steps steward can fill, and always the lowest", () => {
    expect(offeredSteps(undefined)).toEqual([1000])
    expect(offeredSteps(640)).toEqual([1000])
    expect(offeredSteps(7000)).toEqual([1000, 5000])
    expect(offeredSteps(10000)).toEqual([1000, 5000, 10000])
  })

  it("disables the command input and submit button when the service is offline", () => {
    const fetched = vi.fn<(input: RequestInfo | URL, init?: RequestInit) => Promise<Response>>(
      async () => new Response(JSON.stringify({ nodes: [] }), { status: 200 }),
    )
    vi.stubGlobal("fetch", fetched)
    render(
      <QueryClientProvider client={new QueryClient()}>
        <ServiceConsole name="hunger-games" hasConsole offline="gone" capacity={1000} />
      </QueryClientProvider>,
    )
    const input = screen.getByRole<HTMLInputElement>("combobox", { name: "Send a command to the server console" })
    const send = screen.getByRole<HTMLButtonElement>("button", { name: "Send" })
    expect(input.disabled).toBe(true)
    expect(input.placeholder).toBe("Offline")
    expect(send.disabled).toBe(true)
    fireEvent.submit(input.closest("form")!)
    expect(fetched.mock.calls.filter(([, init]) => init?.method === "POST")).toEqual([])
  })

  it("filters against visible fields while preserving error continuation colour and hiding empty archive headings", () => {
    mount()
    feed(
      ["run", "Earlier run, 22 Sep 19:44"],
      ["line", "2026-09-22T19:44:30Z [19:44:30] [Server thread/INFO]: [smp] unrelated"],
      ["run", "Earlier run, 22 Sep 20:00"],
      ["line", "2026-09-22T20:00:00Z [20:00:00] [Server thread/ERROR]: [smp] crash happened"],
      ["line", "2026-09-22T20:00:00Z \tat eu.nordtal.season.smp.Boom(Boom.java:9)"],
    )
    const find = screen.getByRole("searchbox", { name: "Find in the console" })
    fireEvent.change(find, { target: { value: "Boom" } })

    expect(screen.queryByText("Earlier run, 22 Sep 19:44")).toBeNull()
    expect(screen.getByText("Earlier run, 22 Sep 20:00")).toBeTruthy()
    expect(screen.getByText(/Boom\.java:9/).className).toContain("text-destructive-text")

    // Hidden thread name ("Server thread") is not a visible field and must not match.
    fireEvent.change(find, { target: { value: "Server thread" } })
    expect(screen.queryByText(/crash happened/)).toBeNull()
  })

  it("shows anchor eviction cue and keeps follow OFF when paused anchor is trimmed by window limit", () => {
    mount()
    const initial: Array<[string, string]> = Array.from({ length: 1000 }, (_, i) => [
      "line",
      `[10:00:00] [Server thread/INFO]: [smp] line-${i}`,
    ])
    feed(...initial)

    const logRegion = screen.getByRole("region", { name: "Log" })
    Object.defineProperty(logRegion, "scrollHeight", { configurable: true, value: 10_000 })
    Object.defineProperty(logRegion, "clientHeight", { configurable: true, value: 400 })
    Object.defineProperty(logRegion, "scrollTop", { configurable: true, writable: true, value: 0 })
    fireEvent.scroll(logRegion)

    // Now paused at seq 0; emit 50 more lines so seq 0 is evicted past the 1000-line limit.
    const more: Array<[string, string]> = Array.from({ length: 50 }, (_, i) => [
      "line",
      `[10:01:00] [Server thread/INFO]: [smp] newer-${i}`,
    ])
    feed(...more)

    expect(screen.getByText("Older lines left the log window. Showing the oldest kept line.")).toBeTruthy()
    expect(screen.getByRole("button", { name: "Jump to latest" })).toBeTruthy()
  })

  it("blocks duplicate submissions while a console send is pending and keeps draft on failure", async () => {
    vi.useRealTimers()
    let resolveFirst: ((response: Response) => void) | undefined
    const posts: Array<{ command: string; commandId?: string }> = []
    vi.stubGlobal(
      "fetch",
      vi.fn(async (_url: RequestInfo | URL, init?: RequestInit) => {
        if (init?.method === "POST") {
          posts.push(JSON.parse(typeof init.body === "string" ? init.body : "{}"))
          return await new Promise<Response>((resolve) => {
            resolveFirst = resolve
          })
        }
        return new Response(JSON.stringify({ nodes: TREE }), { status: 200 })
      }),
    )

    const input = mountLine(TREE)
    fireEvent.change(input, { target: { value: "save-all" } })
    const form = input.closest("form")!
    fireEvent.submit(form)
    fireEvent.submit(form)

    await waitFor(() => expect(posts).toHaveLength(1))
    expect(posts[0].command).toBe("save-all")
    expect(typeof posts[0].commandId).toBe("string")
    expect(posts[0].commandId?.length).toBeGreaterThan(0)

    // Failing reply keeps draft intact instead of clearing it.
    await act(async () => {
      resolveFirst?.(new Response(JSON.stringify({ error: "timed out" }), { status: 502 }))
    })
    await waitFor(() => expect(input.value).toBe("save-all"))
    expect(posts).toHaveLength(1)
  })

  it("disables command submission and triggers shell session revalidation on session-ended", async () => {
    vi.useRealTimers()
    const fetched = vi.fn<(input: RequestInfo | URL, init?: RequestInit) => Promise<Response>>(async (url) => {
      if (url === "/api/me") return new Response(JSON.stringify({ signedIn: false, verified: false }), { status: 200 })
      return new Response(JSON.stringify({ nodes: TREE }), { status: 200 })
    })
    vi.stubGlobal("fetch", fetched)
    const client = new QueryClient()
    client.setQueryData(keys.me, { signedIn: true, verified: true, id: "admin" })
    client.setQueryData(keys.commandTree("smp"), { nodes: TREE })
    render(
      <QueryClientProvider client={client}>
        <ServiceConsole name="smp" hasConsole capacity={1000} />
      </QueryClientProvider>,
    )
    act(() => live().emit("open"))
    const input = screen.getByRole<HTMLInputElement>("combobox", { name: "Send a command to the server console" })
    expect(input.disabled).toBe(false)

    act(() => live().emit("session-ended", "Session ended. Sign in again."))
    expect(input.disabled).toBe(true)
    expect(input.placeholder).toBe("Session ended. Sign in again.")
    await waitFor(() => expect(fetched).toHaveBeenCalledWith("/api/me", expect.anything()))
    expect(client.getQueryData(keys.me)).toEqual({ signedIn: false, verified: false })
  })

  it("shows no-match state while filtering without firing false anchor eviction on filter refinement", () => {
    mount()
    feed(
      ["line", "[10:00:00] [Server thread/INFO]: [smp] alpha"],
      ["line", "[10:00:01] [Server thread/INFO]: [smp] beta"],
      ["line", "[10:00:02] [Server thread/INFO]: [smp] gamma"],
    )
    const logRegion = screen.getByRole("region", { name: "Log" })
    Object.defineProperty(logRegion, "scrollHeight", { configurable: true, value: 1000 })
    Object.defineProperty(logRegion, "clientHeight", { configurable: true, value: 200 })
    Object.defineProperty(logRegion, "scrollTop", { configurable: true, writable: true, value: 0 })
    fireEvent.scroll(logRegion)

    const find = screen.getByRole("searchbox", { name: "Find in the console" })
    fireEvent.change(find, { target: { value: "alp" } })
    expect(screen.getByText("alpha")).toBeTruthy()
    expect(document.querySelector('[data-slot="console-anchor-evicted"]')).toBeNull()

    // Refining filter so previous filtered anchor ("alpha") no longer matches must NOT claim lines left the window.
    fireEvent.change(find, { target: { value: "gam" } })
    expect(screen.getByText("gamma")).toBeTruthy()
    expect(document.querySelector('[data-slot="console-anchor-evicted"]')).toBeNull()

    // Zero matches shows explicit no-match state, not "Waiting for the log …".
    fireEvent.change(find, { target: { value: "no-such-line" } })
    expect(screen.getByText("No matching lines.")).toBeTruthy()
    expect(screen.queryByText(/Waiting for the log/)).toBeNull()

    // Clearing filter restores the unfiltered lines without false eviction.
    fireEvent.change(find, { target: { value: "" } })
    expect(screen.getByText("alpha")).toBeTruthy()
    expect(document.querySelector('[data-slot="console-anchor-evicted"]')).toBeNull()
  })

  it("keeps console-gap visible on phones and animates the first live line after an empty initial log", () => {
    const animate = vi.fn<Element["animate"]>()
    Element.prototype.animate = animate
    mount()
    act(() => {
      live().emit("meta", JSON.stringify({ generation: "smp:c2:t1", mode: "refill", gap: true, reason: "rotated" }))
      live().emit("boundary", JSON.stringify({ kind: "history_complete", verified: true, gap: true, empty: true }))
    })
    const gap = document.querySelector<HTMLElement>('[data-slot="console-gap"]')
    expect(gap).not.toBeNull()
    expect(gap?.className).not.toContain("max-sm:hidden")

    act(() => {
      live().emit("line", "[10:00:05] [Server thread/INFO]: [smp] first-live")
    })
    act(() => {
      vi.advanceTimersByTime(20)
    })
    expect(animate).toHaveBeenCalledTimes(1)
    Reflect.deleteProperty(Element.prototype, "animate")
  })
})
