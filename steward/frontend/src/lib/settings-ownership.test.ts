import { readFileSync } from "node:fs"
import { dirname, resolve } from "node:path"
import { fileURLToPath } from "node:url"
import { describe, expect, it } from "vitest"

import { fieldOwner, requiresStepUp, STEP_UP_GROUPS, TOPICS, topicOfGroups, topicOwner } from "@/lib/settings-registry"

const HERE = dirname(fileURLToPath(import.meta.url))
const ROUTES_JAVA = resolve(HERE, "../../../src/main/java/eu/nordtal/season/steward/stack/Routes.java")

describe("settings ownership and permission metadata", () => {
  it("marks provisioning-owned topics and fields", () => {
    expect(topicOwner(TOPICS.find((topic) => topic.id === "steward-web")!)).toBe("provisioning")
    expect(topicOwner(TOPICS.find((topic) => topic.id === "steward-agent")!)).toBe("provisioning")
    expect(fieldOwner("steward/web", "public-url")).toBe("provisioning")
    expect(fieldOwner("steward/web", "session-days")).toBe("provisioning")
    expect(fieldOwner("steward/steward", "http-timeout-seconds")).toBe("provisioning")
    expect(fieldOwner("steward-agent/runs", "bootstrap")).toBe("provisioning")
    expect(fieldOwner("steward-agent/runs", "download-timeout-seconds")).toBe("provisioning")
    expect(fieldOwner("discord-bot/bot", "steward-url")).toBe("provisioning")
    expect(fieldOwner("network/backup", "database-service")).toBe("provisioning")
  })

  it("marks repository release-default topics and internal proxy timing fields", () => {
    expect(topicOwner(TOPICS.find((topic) => topic.id === "nametags")!)).toBe("repository")
    expect(fieldOwner("smp/nametags", "show-to-self")).toBe("repository")
    expect(fieldOwner("smp/nametags", "offset.y")).toBe("repository")
    expect(fieldOwner("proxy/gate", "playtime-flush-interval-seconds")).toBe("repository")
    expect(fieldOwner("proxy/gate", "limbo-sweep-interval-seconds")).toBe("repository")
    expect(fieldOwner("proxy/gate", "limbo-ready-grace-seconds")).toBe("repository")
  })

  it("keeps routine and incident controls owned by Steward", () => {
    expect(fieldOwner("network/players", "max-players")).toBe("steward")
    expect(fieldOwner("proxy/pack", "enabled")).toBe("steward")
    expect(fieldOwner("proxy/gate", "link-code-ttl-minutes")).toBe("steward")
    expect(fieldOwner("proxy/queue", "smp-interval-seconds")).toBe("steward")
    expect(fieldOwner("network/backup", "budget-percent")).toBe("steward")
    expect(fieldOwner("discord-bot/access", "link-code-attempts-per-hour")).toBe("steward")
    expect(fieldOwner("steward/steward", "bunq.poll-interval-seconds")).toBe("steward")
    expect(fieldOwner("steward/steward", "update.at")).toBe("steward")
  })

  it("matches Routes.java FRESH_KEY_GROUPS so step-up permission badges never drift", () => {
    const source = readFileSync(ROUTES_JAVA, "utf8")
    const block = /FRESH_KEY_GROUPS\s*=\s*Set\.of\(([\s\S]*?)\);/.exec(source)?.[1]
    expect(block).toBeTruthy()
    const javaGroups = [...(block ?? "").matchAll(/"([^"]+)"/g)].map((match) => match[1]).toSorted()
    expect([...STEP_UP_GROUPS].toSorted()).toEqual(javaGroups)
    expect(requiresStepUp("steward/web")).toBe(true)
    expect(requiresStepUp("proxy/pack")).toBe(true)
    expect(requiresStepUp("smp/nametags")).toBe(false)
  })

  it("derives topic ownership from TOPICS by the workspace group set", () => {
    expect(topicOwner(topicOfGroups(["smp/nametags"])!)).toBe("repository")
    expect(topicOwner(topicOfGroups(["steward/web"])!)).toBe("provisioning")
    expect(topicOwner(topicOfGroups(["steward/steward", "steward-agent/runs"])!)).toBe("provisioning")
    expect(topicOwner(topicOfGroups(["steward/steward"])!)).toBe("steward")
    expect(topicOwner(topicOfGroups(["network/prices", "steward/steward"])!)).toBe("steward")
  })

  it("preserves the canonical TOPICS order across domain registry modules", () => {
    expect(TOPICS.map((topic) => topic.id)).toEqual([
      "season",
      "languages",
      "appearance",
      "prestige",
      "proxy-gate",
      "worlds",
      "border",
      "spawn",
      "gameplay",
      "duels",
      "milestones",
      "awards",
      "wheel",
      "nametags",
      "hunger-games",
      "limbo",
      "discord-access",
      "discord-onboarding",
      "steward-web",
      "steward-agent",
      "payments",
      "backup-policy",
      "updates",
      "alerts",
      "npc-dialogue",
    ])
  })
})
