import { readdirSync, readFileSync } from "node:fs"
import path from "node:path"
import { fileURLToPath } from "node:url"

import { assert, describe, expect, it } from "vitest"

const SOURCE = path.dirname(fileURLToPath(import.meta.url))

const ROUTE_FILES = [
  "app/not-found.tsx",
  "pages/overview.tsx",
  "pages/service.tsx",
  "pages/updates.tsx",
  "pages/backups.tsx",
  "pages/operations.tsx",
  "pages/translations.tsx",
  "pages/access.tsx",
  "pages/person.tsx",
  "pages/payments.tsx",
  "pages/journal.tsx",
]

function listTsxFiles(directory: string): string[] {
  return readdirSync(directory, { recursive: true, encoding: "utf8" })
    .filter((file) => file.endsWith(".tsx") && !/\.(test|spec|fixtures)\./.test(file))
    .map((file) => path.join(directory, file))
}

describe("one page head", () => {
  it("renders PageHead on every route file", () => {
    const missing = ROUTE_FILES.filter((relative) => {
      const text = readFileSync(path.join(SOURCE, relative), "utf8")
      return !/<PageHead\b/.test(text)
    })
    assert.deepEqual(missing, [], "Every route must render PageHead as its page title.")
  })

  it("renders h1 only inside PageHead", () => {
    const offenders: string[] = []
    for (const file of listTsxFiles(SOURCE)) {
      const relative = path.relative(SOURCE, file).split(path.sep).join("/")
      if (relative === "components/steward/page-head.tsx") continue
      const text = readFileSync(file, "utf8")
      if (/<h1[\s>]/.test(text)) offenders.push(relative)
    }
    assert.deepEqual(offenders, [], "Only PageHead may render an h1 element.")
  })

  it("has removed PageHeader", () => {
    const stillUsed = listTsxFiles(SOURCE)
      .map((file) => path.relative(SOURCE, file).split(path.sep).join("/"))
      .filter((relative) => /\bPageHeader\b/.test(readFileSync(path.join(SOURCE, relative), "utf8")))
    expect(stillUsed).toEqual([])
  })
})
