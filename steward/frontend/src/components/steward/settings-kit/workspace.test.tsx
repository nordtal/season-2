import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { cleanup, render } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import { settingGroup } from "@/lib/setting-groups"
import type { SavableGroup } from "@/lib/use-setting-group"

afterEach(cleanup)

function dirtyGroup(): SavableGroup {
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
  }
}

describe("SettingsWorkspace", () => {
  it("clips its frame without creating a scroll container that traps the sticky SaveBar below 1024 px", () => {
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    const { container } = render(
      <QueryClientProvider client={queryClient}>
        <SettingsWorkspace title="Gameplay" groups={[dirtyGroup()]}>
          <div>Controls</div>
        </SettingsWorkspace>
      </QueryClientProvider>,
    )

    const workspace = container.querySelector('[data-slot="settings-workspace"]')
    const saveBar = container.querySelector('[data-slot="save-bar"]')

    expect(workspace).not.toBeNull()
    expect(workspace?.className).toContain("overflow-clip")
    expect(workspace?.className).not.toContain("overflow-hidden")
    expect(saveBar).not.toBeNull()
    expect(saveBar?.className).toContain("max-lg:sticky")
    expect(saveBar?.className).toContain("max-lg:bottom-0")
  })
})
