import { describe, expect, it } from "vitest"

import { fileTitle, serviceTitle } from "@/lib/words"

describe("file names", () => {
  it("are sentence case and never say a segment twice", () => {
    expect(fileTitle("voicechat/voicechat-server.properties")).toBe("Voicechat server")
    expect(fileTitle("journeymap/journeymap-server.toml")).toBe("Journeymap server")
    expect(fileTitle("bStats/config.yml")).toBe("bStats config")
    expect(fileTitle("spark/config.json")).toBe("Spark config")
    expect(fileTitle("npc")).toBe("NPC")
    expect(fileTitle("deaths-and-graves")).toBe("Deaths and graves")
    expect(fileTitle("language-and-time")).toBe("Language and time")
    expect(fileTitle("spawn-exceptions")).toBe("Spawn exceptions")
  })
})

describe("service names", () => {
  it("are the name each service goes by", () => {
    expect(serviceTitle("smp")).toBe("SMP")
    expect(serviceTitle("discord-bot")).toBe("Discord bot")
    expect(serviceTitle("hunger-games")).toBe("Hunger Games")
    expect(serviceTitle("steward-agent")).toBe("Steward agent")
    expect(serviceTitle("proxy-standby")).toBe("Proxy standby")
    expect(serviceTitle("pack-host")).toBe("Pack host")
  })

  it("leave a service the bundle does not know as compose names it", () => {
    expect(serviceTitle("cache")).toBe("cache")
  })
})
