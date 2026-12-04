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
    expect(screen.getByText("it broke").className).toContain("text-destructive")
    expect(screen.getByText(/Smp\.onEnable/).className).toContain("text-destructive")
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
    expect(line.querySelector(":scope > svg")?.getAttribute("class")).toContain("size-4")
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
})
