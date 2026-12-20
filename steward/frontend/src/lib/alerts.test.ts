import { describe, expect, it } from "vitest"

import { navigation } from "@/app/navigation"
import {
  alertAccessibleSummary,
  alertParts,
  alertsForBackups,
  alertsForHostMetric,
  alertsForNavEntry,
  alertsForService,
  alertsForUpdates,
  currentAlerts,
  deduplicateAlerts,
  formatAlertMessage,
  navEntryIdForAlert,
  partitionServiceAlerts,
  worstAlertLevel,
} from "@/lib/alerts"
import type { Alert } from "@/lib/api"

function makeAlert(over: Partial<Alert> = {}): Alert {
  return {
    actor: { kind: "STEWARD" },
    type: "service",
    level: "down",
    subject: "discord-bot",
    title: { key: "alert.not-running", args: { service: { kind: "text", value: "discord-bot" } } },
    detail: [
      {
        key: "alert.docker-state",
        args: {
          service: { kind: "text", value: "discord-bot" },
          state: { kind: "text", value: "exited" },
        },
      },
    ],
    measured: [],
    path: "/services/discord-bot",
    target: { kind: "service", id: "discord-bot" },
    ...over,
  }
}

describe("currentAlerts", () => {
  it("returns undefined on error or unreadable reading and returns alerts when readable", () => {
    const item = makeAlert()
    expect(currentAlerts({ data: { level: "down", alerts: [item] } })).toEqual([item])
    expect(currentAlerts({ error: new Error("500"), data: { level: "down", alerts: [item] } })).toBeUndefined()
    expect(
      currentAlerts({ data: { level: "warn", unreadable: "docker socket refused", alerts: [item] } }),
    ).toBeUndefined()
  })
})

describe("deduplicateAlerts and worstAlertLevel", () => {
  it("drops ok items and keeps the first copy of each type, subject and title key", () => {
    const first = makeAlert()
    const duplicate = makeAlert()
    const ok = makeAlert({ level: "ok", subject: "smp" })
    const warn = makeAlert({ level: "warn", subject: "limbo" })
    expect(deduplicateAlerts([ok, first, duplicate, warn])).toEqual([first, warn])
    expect(worstAlertLevel([warn])).toBe("warn")
    expect(worstAlertLevel([warn, first])).toBe("down")
    expect(worstAlertLevel([ok])).toBeUndefined()
  })
})

describe("formatAlertMessage and alertParts", () => {
  it("replaces container IDs with display titles in service and services args", () => {
    expect(
      formatAlertMessage({
        key: "alert.not-running",
        args: { service: { kind: "text", value: "discord-bot" } },
      }),
    ).toBe("Discord bot is not running")
    expect(
      formatAlertMessage({
        key: "alert.older-on",
        args: {
          services: { kind: "text", value: "smp, limbo" },
          count: { kind: "number", value: 2 },
        },
      }),
    ).toContain("SMP, Limbo")
  })

  it("drops redundant alert.missing details on missing backup headlines and keeps real details", () => {
    const noOffsite = makeAlert({
      type: "backup",
      level: "warn",
      subject: "offsite copy",
      title: { key: "alert.no-offsite", args: {} },
      detail: [{ key: "alert.missing", args: { subject: { kind: "text", value: "offsite copy" } } }],
      path: "/operations?tab=backups",
    })
    expect(alertParts(noOffsite)).toEqual({ title: "No offsite copy yet" })

    const noDump = makeAlert({
      type: "backup",
      level: "down",
      subject: "database dump",
      title: { key: "alert.no-dump", args: {} },
      detail: [{ key: "alert.missing", args: { subject: { kind: "text", value: "database dump" } } }],
      path: "/operations?tab=backups",
    })
    expect(alertParts(noDump)).toEqual({ title: "There is no database dump" })

    const serviceDown = makeAlert()
    expect(alertParts(serviceDown)).toEqual({
      title: "Discord bot is not running",
      detail: "Discord bot: Docker reports the state exited.",
    })
  })
})

describe("alertAccessibleSummary", () => {
  it("joins multiple headlines without detail using a full stop", () => {
    const noDump = makeAlert({
      type: "backup",
      level: "down",
      subject: "database dump",
      title: { key: "alert.no-dump", args: {} },
      detail: [{ key: "alert.missing", args: { subject: { kind: "text", value: "database dump" } } }],
      path: "/operations?tab=backups",
    })
    const noOffsite = makeAlert({
      type: "backup",
      level: "warn",
      subject: "offsite copy",
      title: { key: "alert.no-offsite", args: {} },
      detail: [{ key: "alert.missing", args: { subject: { kind: "text", value: "offsite copy" } } }],
      path: "/operations?tab=backups",
    })
    expect(alertAccessibleSummary([noOffsite])).toBe("No offsite copy yet")
    expect(alertAccessibleSummary([noDump, noOffsite])).toBe("There is no database dump. No offsite copy yet")
  })

  it("does not double terminal punctuation when combining alerts with details", () => {
    const serviceDown = makeAlert()
    const noOffsite = makeAlert({
      type: "backup",
      level: "warn",
      subject: "offsite copy",
      title: { key: "alert.no-offsite", args: {} },
      detail: [],
      path: "/operations?tab=backups",
    })
    expect(alertAccessibleSummary([serviceDown, noOffsite])).toBe(
      "Discord bot is not running. Discord bot: Docker reports the state exited. No offsite copy yet",
    )
  })
})

describe("navigation and entity filters", () => {
  const groups = navigation()

  it("routes alerts to direct sidebar entries, infra services to system, non-sidebar game services to overview without flagging network", () => {
    const services = [
      { service: "postgres", group: "infrastructure" as const },
      { service: "discord-bot", group: "game" as const },
    ]
    expect(
      navEntryIdForAlert(makeAlert({ path: "/operations?tab=backups", target: { kind: "backups" } }), groups, services),
    ).toBe("operations")
    expect(navEntryIdForAlert(makeAlert({ path: "/", target: { kind: "overview" } }), groups, services)).toBe(
      "overview",
    )
    expect(
      navEntryIdForAlert(
        makeAlert({ path: "/services/postgres", target: { kind: "service", id: "postgres" } }),
        groups,
        services,
      ),
    ).toBe("system")
    expect(
      navEntryIdForAlert(
        makeAlert({ path: "/services/discord-bot", target: { kind: "service", id: "discord-bot" } }),
        groups,
        services,
      ),
    ).toBe("overview")
    expect(
      navEntryIdForAlert(makeAlert({ path: "/system", target: { kind: "system", id: "disk" } }), groups, services),
    ).toBe("system")
    expect(alertsForNavEntry("overview", [makeAlert()], groups, services)).toHaveLength(1)
    expect(alertsForNavEntry("network", [makeAlert()], groups, services)).toHaveLength(0)
  })

  it("matches service, pack and targeted map alerts without a dead bot branch", () => {
    const limbo = makeAlert({ subject: "limbo", path: "/services/limbo", target: { kind: "service", id: "limbo" } })
    const pack = makeAlert({ type: "pack", subject: "resource pack", path: "/network" })
    const measured = makeAlert({ subject: "stack", measured: [{ gauge: "CONTAINER_STATE", subject: "smp" }] })
    const mapFailed = makeAlert({
      type: "service",
      level: "warn",
      subject: "steward-agent",
      title: { key: "alert.map-render-failed", args: {} },
      detail: [{ key: "alert.map-render-failed-detail", args: { reason: { kind: "text", value: "timeout" } } }],
      measured: [],
      path: "/services/steward-agent",
      target: { kind: "service", id: "steward-agent" },
    })
    expect(alertsForService("limbo", [limbo, pack, measured, mapFailed])).toEqual([limbo])
    expect(alertsForService("proxy", [limbo, pack, measured, mapFailed])).toEqual([pack])
    expect(alertsForService("smp", [limbo, pack, measured, mapFailed])).toEqual([pack, measured])
    expect(alertsForService("steward-agent", [limbo, pack, measured, mapFailed])).toEqual([mapFailed])
    expect(alertsForService("discord-bot", [limbo, pack, mapFailed])).toEqual([])
    expect(alertsForNavEntry("smp", [pack], groups)).toEqual([pack])
  })

  it("filters backup alerts by local, offsite and all scopes", () => {
    const local = makeAlert({
      type: "backup",
      subject: "database dump",
      title: { key: "alert.no-dump", args: {} },
      detail: [],
      path: "/operations?tab=backups",
    })
    const offsite = makeAlert({
      type: "backup",
      level: "warn",
      subject: "offsite copy",
      title: { key: "alert.no-offsite", args: {} },
      detail: [],
      path: "/operations?tab=backups",
    })
    const disk = makeAlert({ type: "disk", level: "warn", subject: "disk", path: "/" })
    expect(alertsForBackups([local, offsite, disk], "all")).toEqual([local, offsite])
    expect(alertsForBackups([local, offsite, disk], "local")).toEqual([local])
    expect(alertsForBackups([local, offsite, disk], "offsite")).toEqual([offsite])
    expect(alertsForHostMetric([local, offsite, disk], "disk")).toEqual([disk])
    const drift = makeAlert({
      type: "drift",
      level: "warn",
      subject: "smp",
      path: "/operations",
      target: { kind: "updates" },
    })
    const failedRun = makeAlert({
      type: "run",
      level: "down",
      subject: "9",
      path: "/runs/9",
      target: { kind: "updates" },
    })
    expect(alertsForUpdates([local, drift, failedRun, disk])).toEqual([drift])
  })

  it("partitions service alerts into state badge alerts only when the service is down", () => {
    const svc = makeAlert({ actor: { kind: "STEWARD" }, type: "service", subject: "proxy" })
    const pack = makeAlert({ type: "pack", subject: "resource pack", path: "/network" })

    expect(partitionServiceAlerts({ alert: "down" }, [svc, pack])).toEqual({
      stateAlerts: [svc],
      extraAlerts: [pack],
    })
    expect(partitionServiceAlerts({ alert: "warn" }, [svc, pack])).toEqual({
      stateAlerts: [],
      extraAlerts: [svc, pack],
    })
    expect(partitionServiceAlerts(undefined, [svc, pack])).toEqual({
      stateAlerts: [],
      extraAlerts: [svc, pack],
    })
  })
})
