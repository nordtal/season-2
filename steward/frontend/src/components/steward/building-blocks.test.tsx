import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { cleanup, render, screen } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import type { Evaluation, Impact, TranslationBlock } from "@/lib/api"
import { AdminBlockPreview, blockedSave } from "@/components/steward/building-blocks"

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

function impact(issues: string[]): Impact {
  return {
    consumer: "TEXT",
    id: "smp/welcome",
    label: "Welcome",
    path: "variants/0",
    language: "de",
    before: "Hallo {name}",
    after: "Hallo {who}",
    issues,
    frozen: false,
  }
}

const read = (data: Evaluation | undefined, fetching = false) => ({
  data,
  isFetching: fetching,
  isPlaceholderData: false,
})

describe("blockedSave", () => {
  it("lets an unchanged or harmless edit save", () => {
    expect(blockedSave(false, read(undefined))).toBeNull()
    expect(blockedSave(true, read({ impacts: [impact([])], issues: [] }))).toBeNull()
  })

  it("waits while the content that uses the block is read", () => {
    expect(blockedSave(true, read(undefined))).toBe("Checking the content that uses this block.")
    expect(blockedSave(true, read({ impacts: [], issues: [] }, true))).toBe(
      "Checking the content that uses this block.",
    )
  })

  it("names the user, language and broken placeholder an edit would break", () => {
    expect(
      blockedSave(
        true,
        read({ impacts: [impact([]), impact(["{name} is not a placeholder of this text."])], issues: [] }),
      ),
    ).toBe("Cannot save: Welcome (DE) breaks: {name} is not a placeholder of this text.")
    expect(blockedSave(true, read({ impacts: [], issues: ["snippets.greet includes itself in en."] }))).toBe(
      "Cannot save: snippets.greet includes itself in en.",
    )
  })
})

describe("AdminBlockPreview", () => {
  const block: TranslationBlock = {
    key: "snippets.greet",
    bundle: "snippets",
    name: "Greeting",
    custom: true,
    parameters: [],
    texts: { en: "Hello there", de: "" },
    examples: { en: "Hello there", de: "" },
    uses: { texts: [], documents: [], blocks: [], announcements: [], announcementTemplates: [], npcs: [], places: [] },
  }

  function drawPreview(language: string) {
    vi.stubGlobal("fetch", () => Promise.resolve(Response.json({ languages: ["en", "de"], blocks: [block] })))
    render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <AdminBlockPreview block={block} language={language} />
      </QueryClientProvider>,
    )
  }

  it("shows the English fallback and says so for a language the block lacks", () => {
    drawPreview("de")
    expect(screen.getByRole("status").textContent).toBe("Missing in Deutsch. Players see English.")
    expect(screen.getByText("Hello there")).toBeTruthy()
  })

  it("shows no notice in English", () => {
    drawPreview("en")
    expect(screen.queryByRole("status")).toBeNull()
  })
})
