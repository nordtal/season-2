import { afterEach, describe, expect, it, vi } from "vitest"
import { toast } from "sonner"

import { announceSave } from "@/lib/announce-save"

afterEach(() => {
  vi.restoreAllMocks()
})

describe("announceSave", () => {
  it("formats raw service ids in the reload description using the service display name", () => {
    const info = vi.spyOn(toast, "info").mockReturnValue("1")

    announceSave(
      "Saved Chunky config.yml",
      {
        status: "RESTART_REQUIRED",
        message: {
          key: "steward.said.setting",
          args: {
            network: { kind: "choice", value: "false" },
            service: { kind: "text", value: "smp" },
            live: { kind: "choice", value: "false" },
          },
        },
      },
      "smp",
    )

    expect(info).toHaveBeenCalledWith("Saved Chunky config.yml", {
      description: "SMP applies it at its next start.",
    })
  })
})
