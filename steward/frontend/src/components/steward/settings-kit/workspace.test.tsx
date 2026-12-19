import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { FormSection } from "@/components/steward/form-section"
import { NumberSetting, StringListSetting } from "@/components/steward/settings-kit/fields"
import { focusField, SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import { dirtyGroup, doc, GAME, json } from "@/components/steward/settings-kit/workspace.fixtures"
import { clearDraft, setDraftValue } from "@/lib/drafts"
import { requestFieldJump } from "@/lib/field-jump"
import { fieldId } from "@/lib/setting-groups"
import { useSettingGroup } from "@/lib/use-setting-group"

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  clearDraft("smp/tunnel-miner")
  clearDraft("network/language-and-time")
})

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
})
