/** Shared fixtures and stubs for SettingsWorkspace tests. */
import { vi } from "vitest"

import type { ConfigDocument, GameData } from "@/lib/api"
import { settingGroup } from "@/lib/setting-groups"
import type { SavableGroup } from "@/lib/use-setting-group"

export const GAME: GameData = {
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

export function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } })
}

export function doc(service: string, name: string, over: Partial<ConfigDocument> = {}): ConfigDocument {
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

/** A batch save payload of one change to `service/name`. */
export const payload = (service: string, name: string) => () => ({
  request: { service, name, revision: "r1", changes: { key: 1 } },
  snapshot: { key: 1 },
})

export function dirtyGroup(over: Partial<SavableGroup> = {}): SavableGroup {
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
