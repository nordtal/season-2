import { toast } from "sonner"
import { afterEach, describe, expect, it, vi } from "vitest"

import { notify } from "@/lib/notify"

vi.mock("sonner", () => ({
  toast: { success: vi.fn<(...args: unknown[]) => void>(), error: vi.fn<(...args: unknown[]) => void>() },
}))

describe("notify", () => {
  afterEach(() => vi.clearAllMocks())

  it("puts a failed action's name above the error", () => {
    notify.failed(new Error("disk full"), "Not saved")
    expect(toast.error).toHaveBeenCalledWith("Not saved", { description: "disk full" })
  })

  it("shows the error alone when the action has no name", () => {
    notify.failed(new Error("disk full"))
    expect(toast.error).toHaveBeenCalledWith("disk full")
  })

  it("adds a note to a save only when there is one", () => {
    notify.saved("Saved")
    notify.saved("Saved", "Applies after a restart")
    expect(toast.success).toHaveBeenNthCalledWith(1, "Saved")
    expect(toast.success).toHaveBeenNthCalledWith(2, "Saved", { description: "Applies after a restart" })
  })
})
