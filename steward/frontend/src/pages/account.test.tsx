import { cleanup, fireEvent, screen, waitFor } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { AccountPage } from "@/pages/account"
import { backend, draw } from "@/pages/access.fixtures"

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe("AccountPage", () => {
  it("shows identity and signs out through POST /auth/logout", async () => {
    const fetched = backend({})
    const calls: { url: string; method: string }[] = []
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => {
      calls.push({ url, method: init?.method ?? "GET" })
      if (url === "/auth/logout" && init?.method === "POST") {
        return new Response(null, { status: 204 })
      }
      return fetched(url, init)
    })

    draw(<AccountPage />)

    const button = await screen.findByRole("button", { name: "Sign out" })
    fireEvent.click(button)

    await waitFor(() => expect(calls).toContainEqual({ url: "/auth/logout", method: "POST" }))
  })

  it("does not show No subscribed devices when the device list fails to load", async () => {
    const fetched = backend({})
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => {
      if (url === "/api/web-push/devices") {
        return new Response("boom", { status: 500 })
      }
      return fetched(url, init)
    })

    draw(<AccountPage />)

    await screen.findByRole("button", { name: "Configure notifications" })
    expect(screen.queryByText("No subscribed devices")).toBeNull()
    const securityHeading = screen.getByRole("heading", { name: "Sign-in security" })
    expect(securityHeading.parentElement?.querySelector(".border-t")).toBeNull()
  })
})
