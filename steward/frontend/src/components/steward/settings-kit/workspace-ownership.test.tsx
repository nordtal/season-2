import { act, screen, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { ServiceTopicsContext, SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import { AlertsSettings } from "@/components/steward/settings-topics/alerts"
import { BackupPolicySettings } from "@/components/steward/settings-topics/backup-policy"
import { DiscordAccessSettings } from "@/components/steward/settings-topics/discord-access"
import { NametagsSettings } from "@/components/steward/settings-topics/nametags"
import { NpcDialogueSettings } from "@/components/steward/settings-topics/npc-dialogue"
import { PaymentSettings } from "@/components/steward/settings-topics/payments"
import { ProxyGateSettings } from "@/components/steward/settings-topics/proxy-gate"
import { SeasonSettings } from "@/components/steward/settings-topics/season"
import { StewardAgentSettings } from "@/components/steward/settings-topics/steward-agent"
import { StewardWebSettings } from "@/components/steward/settings-topics/steward-web"
import { backend, draw, resetTopics } from "@/components/steward/settings-topics/topic-fixtures"
import { setDraftValue } from "@/lib/drafts"
import { documentOf } from "@/lib/setting-fixtures"
import { settingGroup } from "@/lib/setting-groups"
import { topicsOf } from "@/lib/settings-registry"
import type { SavableGroup } from "@/lib/use-setting-group"

afterEach(resetTopics)

function stubGroup(id: "proxy/gate" | "proxy/pack" | "smp/nametags", writable: boolean): SavableGroup {
  return {
    id,
    group: settingGroup(id),
    document: { ...documentOf(id), writable },
    loading: false,
    failure: null,
    changes: 0,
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
  }
}

describe("settings ownership, scope, permission and restart metadata", { timeout: 15_000 }, () => {
  it("marks Steward web and agent topics as provisioning-owned while keeping controls editable", async () => {
    backend()
    draw(<StewardWebSettings title="Web and integrations" />)

    const sessionLength = await screen.findByLabelText("Session length")
    expect(sessionLength).toHaveProperty("disabled", false)
    const scopeBadge = screen.getByText("Applies to Steward")
    expect(scopeBadge.closest("[tabindex='0']")).toBeNull()
    const permissionBadge = screen.getByText("Security key required")
    const permissionTrigger = permissionBadge.closest("[tabindex='0']")
    expect(permissionTrigger).not.toBeNull()
    expect(permissionTrigger?.className).toContain("pointer-coarse:min-h-control")
    expect(screen.getByText("Applies after a restart")).toBeTruthy()
    const headerOwner = screen.getByText("Provisioning")
    expect(headerOwner.closest("[tabindex='0']")).toBeNull()
    expect(
      screen.getByText("Managed by host provisioning. Controls stay editable here until host provisioning takes over."),
    ).toBeTruthy()

    resetTopics()
    backend()
    draw(<StewardAgentSettings title="Agent and runtime" />)

    const timeout = await screen.findByLabelText("Download timeout")
    expect(timeout).toHaveProperty("disabled", false)
    expect(screen.getByText("Applies to Steward, Steward agent")).toBeTruthy()
    expect(screen.getByText("Security key required")).toBeTruthy()
    expect(screen.getAllByText("Provisioning")).toHaveLength(1)
  })

  it("marks Nametags as release-default-owned and live without repeating field badges in aria-describedby", async () => {
    backend()
    draw(<NametagsSettings title="Nametags" />)

    const updateInterval = await screen.findByLabelText("Update interval")
    expect(updateInterval).toHaveProperty("disabled", false)
    expect(updateInterval.getAttribute("aria-describedby") ?? "").not.toContain("-badge")
    expect(screen.getByText("Applies to SMP")).toBeTruthy()
    const adminTrigger = screen.getByText("Admin").closest("[tabindex='0']")
    expect(adminTrigger).not.toBeNull()
    expect(adminTrigger?.className).toContain("pointer-coarse:min-h-control")
    expect(screen.getByText("Applies immediately")).toBeTruthy()
    expect(screen.getAllByText("Release defaults")).toHaveLength(1)
    expect(screen.getByText("Release defaults").closest("[tabindex='0']")).toBeNull()
    expect(
      screen.getByText("Owned by repository release defaults. Controls stay editable here for overrides."),
    ).toBeTruthy()
  })

  it("marks internal timing fields on Proxy gate with focusable aria-describedby badges and distinguishes mixed step-up and live sections", async () => {
    backend()
    draw(<ProxyGateSettings title="Gate, queue and pack" />)

    const ttl = await screen.findByLabelText("Link code lifetime")
    const flush = screen.getByLabelText("Playtime flush interval")
    expect(ttl).toHaveProperty("disabled", false)
    expect(flush).toHaveProperty("disabled", false)
    expect(ttl.closest('[data-slot="field"]')?.textContent).not.toContain("Release defaults")
    expect(ttl.getAttribute("aria-describedby") ?? "").not.toContain("-badge")

    const flushBadgeId = flush
      .getAttribute("aria-describedby")
      ?.split(" ")
      .find((id) => id.endsWith("-badge"))
    expect(flushBadgeId).toBeTruthy()
    const flushBadgeWrapper = flushBadgeId ? document.getElementById(flushBadgeId) : null
    expect(flushBadgeWrapper?.textContent).toContain("Release defaults")
    const flushTrigger = flushBadgeWrapper?.querySelector("[tabindex='0']")
    expect(flushTrigger).not.toBeNull()
    expect(flushTrigger?.className).toContain("pointer-coarse:min-h-control")

    const header = document.querySelector<HTMLElement>('[data-slot="settings-workspace"] > header')!
    expect(within(header).getByText("Applies to Proxy")).toBeTruthy()
    expect(within(header).getByText("Security key for some")).toBeTruthy()
    expect(within(header).queryByText("Security key required")).toBeNull()

    const packSection = screen
      .getByRole("heading", { name: "Resource pack" })
      .closest<HTMLElement>('[data-slot="form-section"]')!
    expect(within(packSection).getByText("Security key required")).toBeTruthy()
    expect(within(packSection).getByText("Applies immediately")).toBeTruthy()

    const gateSection = screen
      .getByRole("heading", { name: "Gate" })
      .closest<HTMLElement>('[data-slot="form-section"]')!
    expect(within(gateSection).getByText("Applies after a restart")).toBeTruthy()
  })

  it("marks mixed step-up workspaces on Season and Discord access without over-reporting full step-up", async () => {
    backend()
    draw(<SeasonSettings title="Season and players" />)

    const playersHeading = await screen.findByRole("heading", { name: "Players" })
    const seasonHeader = document.querySelector<HTMLElement>('[data-slot="settings-workspace"] > header')!
    expect(within(seasonHeader).getByText("Security key for some")).toBeTruthy()
    const playersSection = playersHeading.closest<HTMLElement>('[data-slot="form-section"]')!
    expect(within(playersSection).getByText("Security key required")).toBeTruthy()

    resetTopics()
    backend()
    draw(<DiscordAccessSettings title="Access and bot" />)

    const stewardUrl = await screen.findByLabelText("Steward's address")
    const attempts = screen.getByLabelText("Link code attempts per hour")
    expect(stewardUrl).toHaveProperty("disabled", false)
    expect(stewardUrl.closest('[data-slot="field"]')?.textContent).toContain("Provisioning")
    expect(stewardUrl.closest('[data-slot="field"]')?.textContent).not.toContain("Security key required")
    expect(attempts.closest('[data-slot="field"]')?.textContent).not.toContain("Provisioning")
    expect(attempts.closest('[data-slot="field"]')?.textContent).toContain("Security key required")
    expect(attempts.getAttribute("aria-describedby") ?? "").toContain("-badge")
    const discordHeader = document.querySelector<HTMLElement>('[data-slot="settings-workspace"] > header')!
    expect(within(discordHeader).getByText("Security key for some")).toBeTruthy()
    const languagesSection = screen
      .getByRole("heading", { name: "Languages" })
      .closest<HTMLElement>('[data-slot="form-section"]')!
    expect(within(languagesSection).getByText("Security key required")).toBeTruthy()
    expect(within(languagesSection).getByText("Applies immediately")).toBeTruthy()
  })

  it("shows Steward scope, live effect and provisioning field badge on Backup policy", async () => {
    backend()
    draw(<BackupPolicySettings title="Backup schedule" />)

    const dbService = await screen.findByLabelText("Database service")
    const budget = screen.getByLabelText("Backup share of disk")
    expect(dbService).toHaveProperty("disabled", false)
    expect(dbService.closest('[data-slot="field"]')?.textContent).toContain("Provisioning")
    expect(budget.closest('[data-slot="field"]')?.textContent).not.toContain("Provisioning")
    expect(screen.getByText("Applies to Steward")).toBeTruthy()
    expect(screen.getByText("Applies immediately")).toBeTruthy()
  })

  it("keeps scope, permission and restart metadata visible on hideHeader operational pages", async () => {
    backend()
    draw(<PaymentSettings title="Prices and bunq" embedded hideHeader />)

    await screen.findByRole("heading", { name: "Access tiers" })
    expect(screen.getByText("Applies to Network, Steward")).toBeTruthy()
    expect(screen.getByText("Security key required")).toBeTruthy()
    expect(screen.getByText("Applies immediately")).toBeTruthy()

    resetTopics()
    backend()
    draw(<AlertsSettings title="Alert thresholds" embedded hideHeader />)

    await screen.findByLabelText("Disk usage alert threshold")
    expect(screen.getByText("Applies to Steward")).toBeTruthy()
    expect(screen.getByText("Admin")).toBeTruthy()
    expect(screen.getByText("Applies immediately")).toBeTruthy()

    resetTopics()
    backend()
    draw(<NpcDialogueSettings title="Dialogue settings" embedded />)

    await screen.findByLabelText("Typing speed")
    expect(screen.getByText("Applies to Network")).toBeTruthy()
    expect(screen.getByText("Admin")).toBeTruthy()
    expect(screen.getByText("Applies immediately")).toBeTruthy()
  })

  it("only replaces the workspace permission badge with Read-only when every group is read-only", () => {
    draw(
      <SettingsWorkspace
        title="Mixed writability"
        groups={[stubGroup("proxy/gate", true), stubGroup("proxy/pack", false)]}
      >
        <div>Controls</div>
      </SettingsWorkspace>,
    )

    expect(screen.getByText("Admin")).toBeTruthy()
    expect(screen.getByText("Read-only")).toBeTruthy()

    resetTopics()
    draw(
      <SettingsWorkspace
        title="All read-only"
        groups={[stubGroup("proxy/gate", false), stubGroup("proxy/pack", false)]}
      >
        <div>Controls</div>
      </SettingsWorkspace>,
    )

    expect(screen.getByText("Read-only")).toBeTruthy()
    expect(screen.queryByText("Admin")).toBeNull()
    expect(screen.queryByText("Security key required")).toBeNull()
  })

  it("escalates the permission badge to Security key required when a retained cross-topic draft needs step-up", () => {
    const discordTopics = topicsOf("discord-bot")
    const onboardingGroup: SavableGroup = {
      ...stubGroup("smp/nametags", true),
      id: "discord-bot/onboarding",
      group: settingGroup("discord-bot/onboarding"),
      document: { ...documentOf("discord-bot/onboarding"), writable: true },
    }
    const { rerender } = draw(
      <ServiceTopicsContext value={discordTopics}>
        <SettingsWorkspace title="Onboarding" groups={[onboardingGroup]}>
          <div>Controls</div>
        </SettingsWorkspace>
      </ServiceTopicsContext>,
    )

    expect(screen.getByText("Admin")).toBeTruthy()
    expect(screen.queryByText("Security key required")).toBeNull()

    act(() => {
      setDraftValue("discord-bot/access", "link-code-attempts-per-hour", 10)
    })
    rerender(
      <ServiceTopicsContext value={discordTopics}>
        <SettingsWorkspace title="Onboarding" groups={[onboardingGroup]}>
          <div>Controls</div>
        </SettingsWorkspace>
      </ServiceTopicsContext>,
    )

    expect(screen.getByText("Security key required")).toBeTruthy()
    expect(screen.queryByText("Admin")).toBeNull()
  })

  it("keeps Security key required and Applies immediately on DiscordAccessLanguages when selecting an unbound language", async () => {
    backend({
      held: {
        "network/language-and-time": { languages: ["en", "de"] },
        "discord-bot/access": { languages: [] },
      },
    })
    draw(<DiscordAccessSettings title="Access and bot" />)

    const languagesHeading = await screen.findByRole("heading", { name: "Languages" })
    const languagesSection = languagesHeading.closest<HTMLElement>('[data-slot="form-section"]')!
    expect(within(languagesSection).getByText("Security key required")).toBeTruthy()
    expect(within(languagesSection).getByText("Applies immediately")).toBeTruthy()
  })

  it("hoists Security key required on mixed workspaces when a cross-topic step-up draft is active", async () => {
    backend()
    const proxyTopics = topicsOf("proxy")
    setDraftValue("discord-bot/access", "link-code-attempts-per-hour", 10)
    const networkTopics = [...proxyTopics, ...topicsOf("discord-bot")]
    draw(
      <ServiceTopicsContext value={networkTopics}>
        <ProxyGateSettings title="Gate, queue and pack" />
      </ServiceTopicsContext>,
    )

    await screen.findByRole("heading", { name: "Resource pack" })
    expect(screen.getAllByText("Security key required")).toHaveLength(1)
  })
})
