import { describe, expect, it } from "vitest"

import type { Backup } from "@/lib/api"
import { latestBackup } from "@/lib/backup-name"

function archive(name: string, over: Partial<Backup> = {}): Backup {
  return {
    name,
    bytes: 1_000,
    human: "1.0 KiB",
    modified: "2026-11-30T10:00:00Z",
    partial: false,
    offsite: true,
    inBackup: true,
    ...over,
  }
}

describe("latestBackup", () => {
  it("breaks equal timestamp and size ties by UTF-16 code-unit order like the agent", () => {
    const upper = archive("nordtal-s2_mc-Alpha-20261130T100000Z.tar.zst")
    const lower = archive("nordtal-s2_mc-alpha-20261130T100000Z.tar.zst")

    expect(latestBackup([lower, upper])?.name).toBe(upper.name)
    expect(latestBackup([upper, lower])?.name).toBe(upper.name)
  })
})
