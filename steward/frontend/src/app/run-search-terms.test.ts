import { describe, expect, it } from "vitest"

import { RUN_KIND_SEARCH_TERMS } from "@/app/run-search-terms"

describe("RUN_KIND_SEARCH_TERMS", () => {
  it("carries the English backup search synonyms without German words", () => {
    for (const word of ["backup", "dump", "report", "archive"]) {
      expect(RUN_KIND_SEARCH_TERMS.BACKUP).toContain(word)
    }
    expect(RUN_KIND_SEARCH_TERMS.BACKUP).toHaveLength(4)
  })
})
