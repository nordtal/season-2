import { describe, expect, it } from "vitest"

import type { Backup } from "@/lib/api"
import { groupBackupsByRun, latestBackup, volumeLabel } from "@/lib/backup-name"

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

describe("groupBackupsByRun", () => {
  it("groups catalogued archives by runId and uncatalogued archives by 20-minute window", () => {
    const groups = groupBackupsByRun([
      archive("nordtal-s2_mc-smp-20261130T044500Z.tar.zst", { runId: 12, bytes: 200 }),
      archive("nordtal-20261130T044400Z.dump", { runId: 12, bytes: 100 }),
      archive("nordtal-s2_mc-smp-20261129T044500Z.tar.zst", { modified: "2026-11-29T04:45:00Z", bytes: 50 }),
      archive("nordtal-20261129T044000Z.dump", { modified: "2026-11-29T04:40:00Z", bytes: 25 }),
      archive("nordtal-20261128T044000Z.dump", { modified: "2026-11-28T04:40:00Z", bytes: 10 }),
    ])

    expect(groups).toHaveLength(3)
    expect(groups[0]?.runId).toBe(12)
    expect(groups[0]?.totalBytes).toBe(300)
    expect(groups[0]?.archives).toHaveLength(2)
    expect(groups[1]?.runId).toBeUndefined()
    expect(groups[1]?.totalBytes).toBe(75)
    expect(groups[1]?.archives).toHaveLength(2)
    expect(groups[2]?.archives).toHaveLength(1)
  })
})

describe("volumeLabel", () => {
  it("turns Docker volume names into readable labels", () => {
    expect(volumeLabel("database")).toBe("database")
    expect(volumeLabel("nordtal-s2_mc-smp")).toBe("SMP")
    expect(volumeLabel("s2_mc-smp")).toBe("SMP")
    expect(volumeLabel("s2_mc-smp-plugins")).toBe("SMP plugins")
    expect(volumeLabel("nordtal-s2_mc-hunger-games-plugins")).toBe("Hunger Games plugins")
    expect(volumeLabel("s2_mc-limbo")).toBe("Limbo")
  })
})
