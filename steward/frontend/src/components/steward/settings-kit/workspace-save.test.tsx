import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react"
import { toast } from "sonner"
import { afterEach, describe, expect, it, vi } from "vitest"

import { NumberSetting } from "@/components/steward/settings-kit/fields"
import { ServiceTopicsContext, SettingsWorkspace, TopicJumpContext } from "@/components/steward/settings-kit/workspace"
import { dirtyGroup, doc, GAME, json, payload } from "@/components/steward/settings-kit/workspace.fixtures"
import { adoptDraftRevision, clearDraft, draftValue, setDraftValue } from "@/lib/drafts"
import { words } from "@/lib/query-fixtures"
import { keys } from "@/lib/query-keys"
import { fieldId, settingGroup } from "@/lib/setting-groups"
import { TOPICS } from "@/lib/settings-registry"
import { useSettingGroup, type SavableGroup } from "@/lib/use-setting-group"

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  clearDraft("smp/tunnel-miner")
  clearDraft("network/language-and-time")
  clearDraft("network/prestige")
  clearDraft("steward/steward")
  clearDraft("smp/milestones")
})

function BatchForm() {
  const tunnel = useSettingGroup("smp/tunnel-miner")
  const lang = useSettingGroup("network/language-and-time")
  return (
    <SettingsWorkspace title="Batch" groups={[tunnel, lang]}>
      <NumberSetting group={tunnel} path="time-factor" />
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

describe("SettingsWorkspace save and batch flows", () => {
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
  })
})
