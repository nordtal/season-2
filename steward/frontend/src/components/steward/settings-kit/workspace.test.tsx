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
  }
}

describe("SettingsWorkspace", () => {
  it("clips its frame without creating a scroll container that traps the sticky SaveBar below 1024 px", () => {
    const { container } = render(
      <SettingsWorkspace title="Gameplay" groups={[dirtyGroup()]}>
        <div>Controls</div>
      </SettingsWorkspace>,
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
