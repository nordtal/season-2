import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react"
import { toast } from "sonner"
import { afterEach, describe, expect, it, vi } from "vitest"

import { FormSection } from "@/components/steward/form-section"
import { NumberSetting, StringListSetting } from "@/components/steward/settings-kit/fields"
import {
  focusField,
  ServiceTopicsContext,
  SettingsWorkspace,
  TopicJumpContext,
} from "@/components/steward/settings-kit/workspace"
import type { ConfigDocument, GameData } from "@/lib/api"
import { clearDraft, draftValue, setDraftValue, adoptDraftRevision } from "@/lib/drafts"
import { requestFieldJump } from "@/lib/field-jump"
import { words } from "@/lib/query-fixtures"
import { keys } from "@/lib/query-keys"
import { fieldId, settingGroup } from "@/lib/setting-groups"
import { TOPICS } from "@/lib/settings-registry"
import { useSettingGroup, type SavableGroup } from "@/lib/use-setting-group"

const GAME: GameData = {
  version: "26.2",
  datapacks: [],
  registries: {
    item: [{ id: "minecraft:stone", text: "Stone" }],
    statistic: [{ id: "minecraft:mined", text: "Mined", subject: "block" }],
    block: [{ id: "minecraft:diamond_ore", text: "Diamond Ore" }],
  },
  tags: {},
  worlds: {},
}

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } })
}

function doc(service: string, name: string, over: Partial<ConfigDocument> = {}): ConfigDocument {
  return {
    service,
    name,
    path: `${service}/${name}`,
    label: name,
    live: true,
    readable: true,
    writable: true,
    revision: "rev-1",
    values: {},
    overriddenPaths: [],
    environment: [],
    environmentOverrides: {},
    ...over,
  }
}

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  clearDraft("smp/tunnel-miner")
  clearDraft("network/language-and-time")
  clearDraft("network/prestige")
  clearDraft("steward/steward")
})

/** A batch save payload of one change to `service/name`. */
const payload = (service: string, name: string) => () => ({
  request: { service, name, revision: "r1", changes: { key: 1 } },
  snapshot: { key: 1 },
})
function dirtyGroup(over: Partial<SavableGroup> = {}): SavableGroup {
  return {
    id: "smp/tunnel-miner",
    group: settingGroup("smp/tunnel-miner"),
    document: undefined,
    loading: false,
    failure: null,
    changes: 1,
    errors: [],
    saveError: null,
    saving: false,
    restartDue: false,
    save: vi.fn<() => void>(),
    discard: vi.fn<() => void>(),
    batchPayload: vi.fn<SavableGroup["batchPayload"]>(() => null),
    onBatchStarted: vi.fn<SavableGroup["onBatchStarted"]>(),
    onBatchSuccess: vi.fn<SavableGroup["onBatchSuccess"]>(),
    onBatchError: vi.fn<SavableGroup["onBatchError"]>(),
    ...over,
  }
}

function ListForm() {
  const group = useSettingGroup("network/language-and-time")
  return (
    <SettingsWorkspace title="Languages" groups={[group]}>
      <StringListSetting group={group} path="languages" />
    </SettingsWorkspace>
  )
}

function EnvForm() {
  const group = useSettingGroup("smp/tunnel-miner")
  return (
    <SettingsWorkspace title="Gameplay" groups={[group]}>
      <NumberSetting group={group} path="time-factor" />
    </SettingsWorkspace>
  )
}

function BatchForm() {
  const tunnel = useSettingGroup("smp/tunnel-miner")
  const lang = useSettingGroup("network/language-and-time")
  return (
    <SettingsWorkspace title="Batch" groups={[tunnel, lang]}>
      <NumberSetting group={tunnel} path="time-factor" />
    </SettingsWorkspace>
  )
}

function MixedSectionForm() {
  const gate = useSettingGroup("proxy/gate")
  const queue = useSettingGroup("proxy/queue")
  return (
    <SettingsWorkspace title="Proxy" groups={[gate, queue]}>
      <FormSection title="Gate" columns={2}>
        <NumberSetting group={gate} path="link-code-ttl-minutes" />
        <NumberSetting group={gate} path="fallback-cache-window-minutes" />
      </FormSection>
      <FormSection title="Queue" columns={2}>
        <NumberSetting group={queue} path="smp-interval-seconds" />
      </FormSection>
    </SettingsWorkspace>
  )
}

function drawWithOffTopicDraft(queryClient: QueryClient) {
  return render(
    <QueryClientProvider client={queryClient}>
      <ServiceTopicsContext value={TOPICS.filter((topic) => topic.id === "gameplay" || topic.id === "languages")}>
        <SettingsWorkspace title="Gameplay" groups={[dirtyGroup({ changes: 0 })]}>
          <div>Controls</div>
        </SettingsWorkspace>
      </ServiceTopicsContext>
    </QueryClientProvider>,
  )
}

describe("SettingsWorkspace", () => {
  it("scrolls an ordinary form inside a desktop flex frame without overflow-clip and sticks SaveBar below xl", () => {
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    const { container } = render(
      <QueryClientProvider client={queryClient}>
        <SettingsWorkspace title="Gameplay" groups={[dirtyGroup()]}>
          <div>Controls</div>
        </SettingsWorkspace>
      </QueryClientProvider>,
    )
    const workspace = container.querySelector('[data-slot="settings-workspace"]')
    const scroller = container.querySelector('[data-slot="settings-scroll"]')
    const saveBar = container.querySelector('[data-slot="save-bar"]')
    expect(workspace?.className).toContain("xl:min-h-0")
    expect(workspace?.className).toContain("xl:flex-1")
    expect(workspace?.className).not.toContain("overflow-clip")
    expect(workspace?.className).not.toContain("lg:h-settings-workspace")
    expect(scroller?.className).toContain("xl:overflow-y-auto")
    expect(saveBar?.className).toContain("max-xl:sticky")
    expect(saveBar?.className).toContain("max-xl:bottom-0")
  })

  it("frames a filling workspace with flex min-h-0 instead of hardcoded height formulas", () => {
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    const { container } = render(
      <QueryClientProvider client={queryClient}>
        <SettingsWorkspace title="Gameplay" groups={[dirtyGroup()]} fill>
          <div>Controls</div>
        </SettingsWorkspace>
      </QueryClientProvider>,
    )
    const workspace = container.querySelector('[data-slot="settings-workspace"]')
    const saveBar = container.querySelector('[data-slot="save-bar"]')
    expect(workspace?.className).toContain("xl:min-h-0")
    expect(workspace?.className).toContain("xl:flex-1")
    expect(workspace?.className).not.toContain("overflow-clip")
    expect(workspace?.className).not.toContain("overflow-hidden")
    expect(saveBar?.className).toContain("max-xl:sticky")
    expect(saveBar?.className).toContain("max-xl:bottom-0")
  })

  it("renders in-flow without fixed height or inner scroll area when embedded and labels the region from its heading", () => {
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    const { container } = render(
      <QueryClientProvider client={queryClient}>
        <SettingsWorkspace title="Backup settings" groups={[dirtyGroup()]} embedded>
          <div>Controls</div>
        </SettingsWorkspace>
      </QueryClientProvider>,
    )

    const region = screen.getByRole("region", { name: "Backup settings" })
    const heading = screen.getByRole("heading", { name: "Backup settings" })
    const saveBar = container.querySelector('[data-slot="save-bar"]')
    expect(region.getAttribute("aria-labelledby")).toBe(heading.id)
    expect(region.getAttribute("aria-label")).toBeNull()
    expect(region.className).not.toContain("lg:h-settings-workspace")
    expect(container.querySelector('[data-slot="scroll-area-viewport"]')).toBeNull()
    expect(saveBar?.className).not.toContain("max-xl:sticky")
  })

  it("puts a batch save's refusal on the group the answer names", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(() =>
        Promise.resolve(
          json(
            {
              error: "Not saved.",
              code: "SETTINGS_REFUSED",
              refusal: { setting: "languages", entries: [], rule: "NOT_EMPTY", value: null },
              group: "network/language-and-time",
            },
            422,
          ),
        ),
      ),
    )

    const tunnel = dirtyGroup({ batchPayload: vi.fn<SavableGroup["batchPayload"]>(payload("smp", "tunnel-miner")) })
    const languages = dirtyGroup({
      id: "network/language-and-time",
      group: settingGroup("network/language-and-time"),
      batchPayload: vi.fn<SavableGroup["batchPayload"]>(payload("network", "language-and-time")),
    })
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
    render(
      <QueryClientProvider client={queryClient}>
        <SettingsWorkspace title="Gameplay" groups={[tunnel, languages]}>
          <div>Controls</div>
        </SettingsWorkspace>
      </QueryClientProvider>,
    )

    fireEvent.click(screen.getByRole("button", { name: "Save" }))

    await waitFor(() => expect(languages.onBatchError).toHaveBeenCalledWith(expect.any(Error)))
    expect(tunnel.onBatchError).toHaveBeenCalledWith(null)
  })

  it("saves an off-topic draft at its original revision and shows the failing topic and field", async () => {
    const id = "network/language-and-time"
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    queryClient.setQueryData(keys.config(id), doc("network", "language-and-time", { revision: "original" }))
    setDraftValue(id, "languages", [], "original")
    setDraftValue(id, "time-zone", "UTC", "original")
    const fetch = vi.fn<typeof globalThis.fetch>(() =>
      Promise.resolve(
        json(
          {
            error: "Not saved.",
            code: "SETTINGS_REFUSED",
            refusal: { setting: "languages", entries: [], rule: "REQUIRED", value: null },
            group: id,
          },
          422,
        ),
      ),
    )
    vi.stubGlobal("fetch", fetch)
    drawWithOffTopicDraft(queryClient)

    fireEvent.click(screen.getByRole("button", { name: "Save all" }))

    const alert = await screen.findByRole("alert")
    expect(alert.firstElementChild?.textContent).toBe("Languages and time")
    expect(alert.lastElementChild?.textContent).toMatch(/Languages/i)
    expect(fetch).toHaveBeenCalledWith(
      "/api/setting-groups",
      expect.objectContaining({ body: expect.stringContaining('"revision":"original"') }),
    )
    expect(draftValue(id, "time-zone")).toBe("UTC")
  })

  it("saves and discards only the fields of a shared group that the Settings tab's own topics own", async () => {
    const id = "steward/steward"
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
    queryClient.setQueryData(keys.config(id), doc("steward", "steward"))
    setDraftValue(id, "bunq.poll-interval-seconds", 60, "rev-1")
    setDraftValue(id, "update.at", "04:00", "rev-1")
    setDraftValue(id, "http-timeout-seconds", 9, "rev-1")
    const fetch = vi.fn<typeof globalThis.fetch>(() => Promise.resolve(json({ error: "Not saved." }, 409)))
    vi.stubGlobal("fetch", fetch)
    render(
      <QueryClientProvider client={queryClient}>
        <ServiceTopicsContext
          value={TOPICS.filter((topic) => topic.id === "steward-web" || topic.id === "steward-agent")}
        >
          <SettingsWorkspace
            title="Web"
            groups={[dirtyGroup({ id: "steward/web", group: settingGroup("steward/web"), changes: 0 })]}
          >
            <div>Controls</div>
          </SettingsWorkspace>
        </ServiceTopicsContext>
      </QueryClientProvider>,
    )

    fireEvent.click(screen.getByRole("button", { name: "Save all" }))
    await screen.findByRole("alert")
    const sent = fetch.mock.calls[0]?.[1]?.body
    const body = typeof sent === "string" ? sent : ""
    expect(body).toContain("http-timeout-seconds")
    expect(body).not.toContain("bunq")
    expect(body).not.toContain("update.at")

    fireEvent.click(screen.getByRole("button", { name: "Discard all" }))
    expect(draftValue(id, "http-timeout-seconds")).toBeUndefined()
    expect(draftValue(id, "bunq.poll-interval-seconds")).toBe(60)
    expect(draftValue(id, "update.at")).toBe("04:00")
  })

  it("shows a failed off-topic document fetch and keeps the draft for retry", async () => {
    const id = "network/language-and-time"
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    setDraftValue(id, "time-zone", "UTC", "original")
    const fetch = vi.fn<typeof globalThis.fetch>(() => Promise.resolve(json({ error: "Document unavailable" }, 503)))
    vi.stubGlobal("fetch", fetch)
    drawWithOffTopicDraft(queryClient)

    fireEvent.click(screen.getByRole("button", { name: "Save all" }))

    const alert = await screen.findByRole("alert")
    expect(alert.firstElementChild?.textContent).toBe("Languages and time")
    expect(alert.lastElementChild?.textContent).toBe("Document unavailable")
    expect(fetch).toHaveBeenCalledTimes(1)
    expect(draftValue(id, "time-zone")).toBe("UTC")
  })

  it("shows a Refused notice when a group's document carries a startup problem", () => {
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={queryClient}>
        <SettingsWorkspace
          title="Gameplay"
          groups={[
            dirtyGroup({
              changes: 0,
              document: doc("smp", "tunnel-miner", { problem: "radius must be positive" }),
            }),
          ]}
        >
          <div>Controls</div>
        </SettingsWorkspace>
      </QueryClientProvider>,
    )

    expect(screen.getByRole("alert").textContent).toContain("Refused: radius must be positive")
  })

  it("disables environment-overridden controls, shows the env-override note and hides Reset", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn((input: RequestInfo | URL) => {
        const url = typeof input === "string" ? input : input instanceof URL ? input.pathname : input.url
        if (url === "/api/setting-groups/smp/tunnel-miner") {
          return Promise.resolve(
            json(
              doc("smp", "tunnel-miner", {
                values: { "time-factor": 99 },
                overriddenPaths: ["time-factor"],
                environment: ["time-factor"],
              }),
            ),
          )
        }
        return Promise.resolve(json(GAME))
      }),
    )
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={queryClient}>
        <EnvForm />
      </QueryClientProvider>,
    )

    const lockedInput = await screen.findByDisplayValue("99")
    expect(lockedInput).toHaveProperty("disabled", true)
    expect(screen.getByText("Environment override")).toBeTruthy()
    expect(screen.queryByRole("button", { name: /Reset/i })).toBeNull()
  })

  it("shows a scalar list-entry breach on the list field and lets SaveBar jump to the control", async () => {
    const langDoc = doc("network", "language-and-time", {
      values: {
        languages: ["en", "de"],
        "time-zone": "Europe/Berlin",
      },
    })
    vi.stubGlobal(
      "fetch",
      vi.fn((input: RequestInfo | URL) => {
        const url = typeof input === "string" ? input : input instanceof URL ? input.pathname : input.url
        if (url === "/api/setting-groups/network/language-and-time") return Promise.resolve(json(langDoc))
        if (url === "/api/game-data") return Promise.resolve(json(GAME))
        return Promise.resolve(json({}))
      }),
    )
    setDraftValue("network/language-and-time", "languages", ["en", "en"])
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={queryClient}>
        <ListForm />
      </QueryClientProvider>,
    )

    const controlId = fieldId("network/language-and-time", "languages")
    await screen.findByLabelText("Languages")
    const jump = await screen.findByRole("button", { name: /Languages contains en more than once/i })
    const control = document.getElementById(controlId)
    expect(control).not.toBeNull()
    const scrollIntoView = vi.fn<() => void>()
    const focus = vi.fn<() => void>()
    if (control) {
      const field = control.closest<HTMLElement>('[data-slot="field"]')
      if (field) field.scrollIntoView = scrollIntoView
      control.focus = focus
    }
    fireEvent.click(jump)
    expect(scrollIntoView).toHaveBeenCalled()
    expect(focus).toHaveBeenCalled()
  })

  it("still clears drafts and announces the batch save when unmounted mid-save", async () => {
    const info = vi.spyOn(toast, "info")
    let finishBatch: ((response: Response) => void) | undefined
    const tunnelDoc = doc("smp", "tunnel-miner", { values: { "time-factor": 0.25 } })
    const langDoc = doc("network", "language-and-time", {
      values: { languages: ["en"], "time-zone": "Europe/Berlin" },
    })
    vi.stubGlobal(
      "fetch",
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = typeof input === "string" ? input : input instanceof URL ? input.pathname : input.url
        if (url === "/api/setting-groups" && init?.method === "PUT") {
          return new Promise<Response>((resolve) => {
            finishBatch = resolve
          })
        }
        if (url === "/api/setting-groups/smp/tunnel-miner") return Promise.resolve(json(tunnelDoc))
        if (url === "/api/setting-groups/network/language-and-time") return Promise.resolve(json(langDoc))
        return Promise.resolve(json(GAME))
      }),
    )
    setDraftValue("smp/tunnel-miner", "time-factor", 0.5)
    setDraftValue("network/language-and-time", "time-zone", "UTC")

    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
    const { unmount } = render(
      <QueryClientProvider client={queryClient}>
        <BatchForm />
      </QueryClientProvider>,
    )

    await screen.findByDisplayValue("0.5")
    const save = await screen.findByRole("button", { name: "Save" })
    fireEvent.click(save)
    await waitFor(() => expect(finishBatch).toBeDefined())

    unmount()
    finishBatch?.(
      json({
        groups: [
          {
            document: { ...tunnelDoc, revision: "rev-2", values: { "time-factor": 0.5 } },
            reload: { status: "APPLIED", message: words("Applied.") },
          },
          {
            document: { ...langDoc, revision: "rev-2", values: { languages: ["en"], "time-zone": "UTC" } },
            reload: { status: "RESTART_REQUIRED", message: words("Restart network.") },
          },
        ],
      }),
    )

    await waitFor(() => {
      expect(draftValue("smp/tunnel-miner", "time-factor")).toBeUndefined()
      expect(draftValue("network/language-and-time", "time-zone")).toBeUndefined()
    })
    expect(info).toHaveBeenCalledWith("2 settings saved.", { description: "Restart network." })
    info.mockRestore()
  })

  it("blocks Save all when an off-topic dirty group fails client-side validation and jumps on click", () => {
    const id = "network/language-and-time"
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    queryClient.setQueryData(keys.config(id), doc("network", "language-and-time", { values: { languages: ["en"] } }))
    setDraftValue(id, "languages", ["en", "en"], "rev-1")
    const onJump = vi.fn<(topicId: string, field?: string) => void>()

    render(
      <QueryClientProvider client={queryClient}>
        <ServiceTopicsContext value={TOPICS.filter((topic) => topic.id === "gameplay" || topic.id === "languages")}>
          <TopicJumpContext value={onJump}>
            <SettingsWorkspace title="Gameplay" groups={[dirtyGroup({ changes: 0 })]}>
              <div>Controls</div>
            </SettingsWorkspace>
          </TopicJumpContext>
        </ServiceTopicsContext>
      </QueryClientProvider>,
    )

    expect(screen.getByRole("button", { name: "Save all" })).toHaveProperty("disabled", true)
    fireEvent.click(screen.getByRole("button", { name: /Languages and time: Languages contains en more than once/i }))
    expect(onJump).toHaveBeenCalledWith("languages", fieldId(id, "languages"))
  })

  it("saves an off-topic Prestige draft against the server document after the cache is cleared", async () => {
    const id = "network/prestige"
    const prestige = doc("network", "prestige", { values: { hours: { "tier-03": 8 } } })
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    queryClient.setQueryData(keys.config(id), prestige)
    setDraftValue(id, "hours.tier-02", 6, prestige.revision)
    queryClient.removeQueries({ queryKey: keys.config(id) })
    const fetch = vi.fn<(url: string, init?: RequestInit) => Promise<Response>>((url) =>
      Promise.resolve(
        json(
          url === "/api/setting-groups"
            ? {
                groups: [
                  {
                    document: { ...prestige, revision: "rev-2" },
                    reload: { status: "APPLIED", message: words("Applied.") },
                  },
                ],
              }
            : prestige,
        ),
      ),
    )
    vi.stubGlobal("fetch", fetch)

    render(
      <QueryClientProvider client={queryClient}>
        <ServiceTopicsContext value={TOPICS.filter((topic) => topic.id === "languages" || topic.id === "prestige")}>
          <SettingsWorkspace title="Languages" groups={[dirtyGroup({ changes: 0 })]}>
            <div>Controls</div>
          </SettingsWorkspace>
        </ServiceTopicsContext>
      </QueryClientProvider>,
    )

    const save = screen.getByRole("button", { name: "Save all" })
    expect(save).toHaveProperty("disabled", false)
    fireEvent.click(save)
    await waitFor(() => expect(draftValue(id, "hours.tier-02")).toBeUndefined())
    expect(fetch).toHaveBeenCalledWith(
      "/api/setting-groups",
      expect.objectContaining({
        method: "PUT",
        body: JSON.stringify({
          groups: [{ service: "network", name: "prestige", revision: "rev-1", changes: { "hours.tier-02": 6 } }],
        }),
      }),
    )
  })

  it("makes saveErrorTopic a clickable jump button when TopicJumpContext is provided", async () => {
    const id = "network/language-and-time"
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    setDraftValue(id, "time-zone", "UTC", "original")
    vi.stubGlobal(
      "fetch",
      vi.fn(() => Promise.resolve(json({ error: "Document unavailable" }, 503))),
    )
    const onJump = vi.fn<(topicId: string, field?: string) => void>()

    render(
      <QueryClientProvider client={queryClient}>
        <ServiceTopicsContext value={TOPICS.filter((topic) => topic.id === "gameplay" || topic.id === "languages")}>
          <TopicJumpContext value={onJump}>
            <SettingsWorkspace title="Gameplay" groups={[dirtyGroup({ changes: 0 })]}>
              <div>Controls</div>
            </SettingsWorkspace>
          </TopicJumpContext>
        </ServiceTopicsContext>
      </QueryClientProvider>,
    )

    fireEvent.click(screen.getByRole("button", { name: "Save all" }))
    fireEvent.click(await screen.findByRole("button", { name: "Languages and time" }))
    expect(onJump).toHaveBeenCalledWith("languages")
  })

  it("hides '0 changed' in SaveBar when an unparsed invalid number is the only edit", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn((input: RequestInfo | URL) => {
        const url = typeof input === "string" ? input : input instanceof URL ? input.pathname : input.url
        if (url === "/api/setting-groups/smp/tunnel-miner") {
          return Promise.resolve(json(doc("smp", "tunnel-miner", { values: { "time-factor": 0.25 } })))
        }
        return Promise.resolve(json(GAME))
      }),
    )
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={queryClient}>
        <EnvForm />
      </QueryClientProvider>,
    )

    const input = await screen.findByDisplayValue("0.25")
    fireEvent.change(input, { target: { value: "not-a-number" } })
    expect(screen.queryByText("0 changed")).toBeNull()
    expect(screen.getByRole("button", { name: "Save" })).toHaveProperty("disabled", true)
  })

  it("highlights a disabled env-locked field container when focusField targets it", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn((input: RequestInfo | URL) => {
        const url = typeof input === "string" ? input : input instanceof URL ? input.pathname : input.url
        if (url === "/api/setting-groups/smp/tunnel-miner") {
          return Promise.resolve(
            json(
              doc("smp", "tunnel-miner", {
                values: { "time-factor": 99 },
                overriddenPaths: ["time-factor"],
                environment: ["time-factor"],
              }),
            ),
          )
        }
        return Promise.resolve(json(GAME))
      }),
    )
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={queryClient}>
        <EnvForm />
      </QueryClientProvider>,
    )

    const lockedInput = await screen.findByDisplayValue("99")
    focusField(lockedInput.id)
    const field = lockedInput.closest('[data-slot="field"]')
    expect(field?.getAttribute("data-field-highlight")).toBe("true")
  })

  it("highlights the focused control again on a second jump to the same control", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(() => Promise.resolve(json(doc("smp", "tunnel-miner", { values: { "time-factor": 3 } })))),
    )
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    const id = fieldId("smp/tunnel-miner", "time-factor")
    function Focused() {
      const group = useSettingGroup("smp/tunnel-miner")
      return (
        <SettingsWorkspace title="Gameplay" groups={[group]} focus={id}>
          <NumberSetting group={group} path="time-factor" />
        </SettingsWorkspace>
      )
    }
    render(
      <QueryClientProvider client={queryClient}>
        <Focused />
      </QueryClientProvider>,
    )
    const input = await screen.findByDisplayValue("3")
    const field = input.closest('[data-slot="field"]')
    await waitFor(() => expect(field?.getAttribute("data-field-highlight")).toBe("true"))
    field?.removeAttribute("data-field-highlight")

    act(() => requestFieldJump())
    await waitFor(() => expect(field?.getAttribute("data-field-highlight")).toBe("true"))
  })

  it.each([false, true])("centres a phone field and its note above the sticky SaveBar (locked: %s)", (locked) => {
    render(
      <div data-slot="scroll-area-viewport" data-testid="outer-viewport">
        <section data-slot="settings-workspace">
          <div data-slot="scroll-area-viewport" data-testid="topic-viewport">
            <div data-slot="field" data-testid="field">
              <input id="jump-field" disabled={locked} aria-describedby="field-note" />
              <p id="field-note">{locked ? "Set by the environment" : "Enter a whole number"}</p>
            </div>
          </div>
          <div data-slot="save-bar" data-testid="save-bar" style={{ position: "sticky" }} />
        </section>
      </div>,
    )
    const outer = screen.getByTestId("outer-viewport")
    const topic = screen.getByTestId("topic-viewport")
    Object.defineProperties(outer, { scrollHeight: { value: 1600 }, clientHeight: { value: 780 } })
    Object.defineProperties(topic, { scrollHeight: { value: 1200 }, clientHeight: { value: 1200 } })
    vi.spyOn(outer, "getBoundingClientRect").mockReturnValue(new DOMRect(0, 64, 390, 780))
    vi.spyOn(screen.getByTestId("field"), "getBoundingClientRect").mockReturnValue(new DOMRect(16, 1050, 358, 120))
    vi.spyOn(screen.getByTestId("save-bar"), "getBoundingClientRect").mockReturnValue(new DOMRect(0, 724, 390, 120))

    focusField("jump-field")

    expect(topic.scrollTop).toBe(0)
    expect(outer.scrollTop).toBe(716)
    expect(document.activeElement === screen.getByRole("textbox")).toBe(!locked)
  })

  it("automatically hoists 'Applies after a restart' onto FormSection for non-live groups", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn((input: RequestInfo | URL) => {
        const url = typeof input === "string" ? input : input instanceof URL ? input.pathname : input.url
        if (url === "/api/setting-groups/proxy/gate")
          return Promise.resolve(json(doc("proxy", "gate", { live: false })))
        if (url === "/api/setting-groups/proxy/queue")
          return Promise.resolve(json(doc("proxy", "queue", { live: true })))
        return Promise.resolve(json(GAME))
      }),
    )
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={queryClient}>
        <MixedSectionForm />
      </QueryClientProvider>,
    )

    await screen.findByLabelText("Link code lifetime")
    expect(screen.getAllByText("Applies after a restart")).toHaveLength(1)
  })

  it("enriches off-topic smp/milestones drafts with __clientId and __savedKey during Save all", async () => {
    setDraftValue("smp/milestones", "milestones", [
      { key: "foothold", name: "Foothold", objectives: [{ key: "logs", name: "Logs" }] },
      { key: "", name: "Brand New", objectives: [{ key: "", name: "New Obj" }] },
    ])
    adoptDraftRevision("smp/milestones", "rev-ms")

    let batchBody: { groups?: { service: string; name: string; changes: Record<string, unknown> }[] } | null = null
    vi.stubGlobal(
      "fetch",
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = typeof input === "string" ? input : input instanceof URL ? input.pathname : input.url
        if (url === "/api/setting-groups/smp/milestones") {
          return Promise.resolve(json(doc("smp", "milestones", { revision: "rev-ms" })))
        }
        if (url === "/api/setting-groups" && init?.method === "PUT") {
          const rawBody = typeof init.body === "string" ? init.body : ""
          batchBody = JSON.parse(rawBody)
          return Promise.resolve(
            json({
              groups: [
                {
                  document: doc("smp", "custom-border", { revision: "rev-b2" }),
                  reload: { status: "APPLIED", message: words("Saved.") },
                },
                {
                  document: doc("smp", "milestones", { revision: "rev-ms2" }),
                  reload: { status: "APPLIED", message: words("Saved.") },
                },
              ],
            }),
          )
        }
        return Promise.resolve(json(GAME))
      }),
    )

    const borderGroup = dirtyGroup({
      id: "smp/custom-border",
      group: settingGroup("smp/custom-border"),
      batchPayload: payload("smp", "custom-border"),
    })
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={queryClient}>
        <ServiceTopicsContext.Provider value={TOPICS.filter((topic) => topic.service === "smp")}>
          <SettingsWorkspace title="Border" groups={[borderGroup]}>
            <div />
          </SettingsWorkspace>
        </ServiceTopicsContext.Provider>
      </QueryClientProvider>,
    )

    fireEvent.click(screen.getByRole("button", { name: "Save all" }))
    await waitFor(() => expect(batchBody).not.toBeNull())
    const msReq = batchBody!.groups?.find((g) => g.service === "smp" && g.name === "milestones")
    expect(msReq).toBeDefined()
    const rawRows = msReq?.changes.milestones
    expect(Array.isArray(rawRows)).toBe(true)
    const rows = Array.isArray(rawRows)
      ? rawRows.filter((item): item is Record<string, unknown> => typeof item === "object" && item !== null)
      : []
    expect(rows[0]?.["__clientId"]).toBeTruthy()
    expect(rows[0]?.["__savedKey"]).toBe("foothold")
    expect(rows[1]?.["__clientId"]).toBeTruthy()
    expect(rows[1]?.["__savedKey"]).toBeUndefined()
    clearDraft("smp/milestones")
  })
})
