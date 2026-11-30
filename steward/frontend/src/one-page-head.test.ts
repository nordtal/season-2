import { readdirSync, readFileSync } from "node:fs"
import path from "node:path"
import { fileURLToPath } from "node:url"

import { assert, describe, expect, it } from "vitest"

const SOURCE = path.dirname(fileURLToPath(import.meta.url))

function listTsxFiles(directory: string): string[] {
  return readdirSync(directory, { recursive: true, encoding: "utf8" })
    .filter((file) => file.endsWith(".tsx") && !/\.(test|spec|fixtures)\./.test(file))
    .map((file) => path.join(directory, file))
}

/** Reads every route component file registered in `src/router.tsx`. */
function routeComponentFiles(): string[] {
  const routerSource = readFileSync(path.join(SOURCE, "router.tsx"), "utf8")
  const importMap = new Map<string, string>()
  for (const match of routerSource.matchAll(/import\s*\{([^}]+)\}\s*from\s*["']@\/([^"']+)["']/g)) {
    const target = `${match[2]}.tsx`
    for (const item of match[1].split(",")) {
      const cleaned = item.trim().replace(/^type\s+/, "")
      const parts = cleaned.split(/\s+as\s+/)
      const local = (parts[1] ?? parts[0]).trim()
      if (local) importMap.set(local, target)
    }
  }
  const files = new Set<string>()
  for (const match of routerSource.matchAll(/\b(?:component|notFoundComponent)\s*:\s*([A-Z]\w*)/g)) {
    const target = importMap.get(match[1])
    if (target && target !== "app/shell.tsx") files.add(target)
  }
  return [...files].toSorted()
}

describe("one page head", () => {
  it("renders PageHead on every route file discovered from router.tsx and every page module", () => {
    const discovered = routeComponentFiles()
    expect(discovered.length).toBeGreaterThan(5)
    const pageModules = readdirSync(path.join(SOURCE, "pages"), { encoding: "utf8" })
      .filter((file) => file.endsWith(".tsx") && !/\.(test|spec|fixtures)\./.test(file))
      .map((file) => `pages/${file}`)
      .filter((relative) =>
        /export\s+function\s+[A-Z]\w*Page\b/.test(readFileSync(path.join(SOURCE, relative), "utf8")),
      )
    const allRoutes = [...new Set([...discovered, ...pageModules])].toSorted()
    const missing = allRoutes.filter((relative) => {
      const text = readFileSync(path.join(SOURCE, relative), "utf8")
      return !/<PageHead\b/.test(text)
    })
    assert.deepEqual(missing, [], "Every route must render PageHead as its page title.")
  })

  it("renders h1 and title-sized headings only inside PageHead", () => {
    const offenders: string[] = []
    for (const file of listTsxFiles(SOURCE)) {
      const relative = path.relative(SOURCE, file).split(path.sep).join("/")
      if (relative === "components/steward/page-head.tsx") continue
      const text = readFileSync(file, "utf8")
      if (/<h1[\s>]/.test(text)) offenders.push(`${relative} (<h1)`)
      if (/<h[2-6][^>]*\btext-title\b/.test(text)) offenders.push(`${relative} (<h2..h6 text-title)`)
    }
    assert.deepEqual(offenders, [], "Only PageHead may render an h1 or a title-sized heading.")
  })

  it("has removed PageHeader", () => {
    const stillUsed = listTsxFiles(SOURCE)
      .map((file) => path.relative(SOURCE, file).split(path.sep).join("/"))
      .filter((relative) => /\bPageHeader\b/.test(readFileSync(path.join(SOURCE, relative), "utf8")))
    expect(stillUsed).toEqual([])
  })
})
