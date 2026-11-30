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

/** Reads every route component (name and file) registered in `src/router.tsx`. */
function routeComponents(): { name: string; file: string }[] {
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
  const seen = new Set<string>()
  const entries: { name: string; file: string }[] = []
  for (const match of routerSource.matchAll(/\b(?:component|notFoundComponent)\s*:\s*([A-Z]\w*)/g)) {
    const name = match[1]
    const file = importMap.get(name)
    if (file && file !== "app/shell.tsx" && !seen.has(`${file}:${name}`)) {
      seen.add(`${file}:${name}`)
      entries.push({ name, file })
    }
  }
  return entries.toSorted((a, b) => `${a.file}:${a.name}`.localeCompare(`${b.file}:${b.name}`))
}

/** Strips JS/TS comments while preserving string literals so brace and paren scanning stays accurate. */
function stripComments(source: string): string {
  let out = ""
  let i = 0
  while (i < source.length) {
    const ch = source[i]
    const next = source[i + 1]
    if (ch === "'" || ch === '"' || ch === "`") {
      const quote = ch
      out += ch
      i++
      while (i < source.length) {
        if (source[i] === "\\" && i + 1 < source.length) {
          out += source[i] + source[i + 1]
          i += 2
          continue
        }
        out += source[i]
        if (source[i] === quote) {
          i++
          break
        }
        i++
      }
      continue
    }
    if (ch === "/" && next === "/") {
      while (i < source.length && source[i] !== "\n") i++
      continue
    }
    if (ch === "/" && next === "*") {
      i += 2
      while (i < source.length && !(source[i] === "*" && source[i + 1] === "/")) {
        if (source[i] === "\n") out += "\n"
        i++
      }
      i += 2
      continue
    }
    out += ch
    i++
  }
  return out
}

/** Extracts the body inside `{ ... }` of a named function declaration in comment-stripped source. */
function extractFunctionBody(cleaned: string, name: string): string | null {
  const pattern = new RegExp(`\\bfunction\\s+${name}\\s*\\(`)
  const match = pattern.exec(cleaned)
  if (!match) return null
  let i = match.index + match[0].length - 1
  let paren = 0
  let inString: string | null = null
  for (; i < cleaned.length; i++) {
    const ch = cleaned[i]
    if (inString) {
      if (ch === "\\") i++
      else if (ch === inString) inString = null
      continue
    }
    if (ch === "'" || ch === '"' || ch === "`") {
      inString = ch
      continue
    }
    if (ch === "(") paren++
    else if (ch === ")") {
      paren--
      if (paren === 0) {
        i++
        break
      }
    }
  }
  // Skip optional return type annotation up to the opening brace of the function body.
  let angle = 0
  let braceStart = -1
  for (; i < cleaned.length; i++) {
    const ch = cleaned[i]
    if (ch === "<") angle++
    else if (ch === ">") angle = Math.max(0, angle - 1)
    else if (ch === "{" && angle === 0) {
      braceStart = i
      break
    }
  }
  if (braceStart === -1) return null
  let depth = 0
  inString = null
  for (let j = braceStart; j < cleaned.length; j++) {
    const ch = cleaned[j]
    if (inString) {
      if (ch === "\\") j++
      else if (ch === inString) inString = null
      continue
    }
    if (ch === "'" || ch === '"' || ch === "`") {
      inString = ch
      continue
    }
    if (ch === "{") depth++
    else if (ch === "}") {
      depth--
      if (depth === 0) return cleaned.slice(braceStart + 1, j)
    }
  }
  return null
}

function isIdent(ch: string | undefined): boolean {
  return ch !== undefined && /[\w$]/.test(ch)
}

/** Collects every `return ...` expression belonging directly to `body`, skipping nested function bodies. */
function directReturnExpressions(body: string): string[] {
  const returns: string[] = []
  let i = 0
  let paren = 0
  let nestedFnBraces: number[] = []
  let braceDepth = 0
  let inString: string | null = null

  while (i < body.length) {
    const ch = body[i]
    if (inString) {
      if (ch === "\\") i += 2
      else {
        if (ch === inString) inString = null
        i++
      }
      continue
    }
    if (ch === "'" || ch === '"' || ch === "`") {
      inString = ch
      i++
      continue
    }
    if (ch === "(") {
      paren++
      i++
      continue
    }
    if (ch === ")") {
      paren = Math.max(0, paren - 1)
      i++
      continue
    }
    if (ch === "{") {
      braceDepth++
      i++
      continue
    }
    if (ch === "}") {
      if (nestedFnBraces.length > 0 && nestedFnBraces[nestedFnBraces.length - 1] === braceDepth) {
        nestedFnBraces.pop()
      }
      braceDepth = Math.max(0, braceDepth - 1)
      i++
      continue
    }
    if (nestedFnBraces.length === 0) {
      if (body.startsWith("=>", i)) {
        let j = i + 2
        while (j < body.length && /\s/.test(body[j])) j++
        if (body[j] === "{") {
          braceDepth++
          nestedFnBraces.push(braceDepth)
          i = j + 1
          continue
        }
      }
      if (body.startsWith("function", i) && !isIdent(body[i - 1]) && !isIdent(body[i + 8])) {
        let j = i + 8
        while (j < body.length && body[j] !== "{") j++
        if (body[j] === "{") {
          braceDepth++
          nestedFnBraces.push(braceDepth)
          i = j + 1
          continue
        }
      }
      if (body.startsWith("return", i) && !isIdent(body[i - 1]) && !isIdent(body[i + 6]) && paren === 0) {
        const start = i + 6
        let j = start
        let exprParen = 0
        let exprBrace = 0
        let exprBracket = 0
        let exprString: string | null = null
        while (j < body.length) {
          const c = body[j]
          if (exprString) {
            if (c === "\\") j += 2
            else {
              if (c === exprString) exprString = null
              j++
            }
            continue
          }
          if (c === "'" || c === '"' || c === "`") {
            exprString = c
            j++
            continue
          }
          if (c === "(") exprParen++
          else if (c === ")") exprParen = Math.max(0, exprParen - 1)
          else if (c === "{") exprBrace++
          else if (c === "}") {
            if (exprBrace === 0 && exprParen === 0 && exprBracket === 0) break
            exprBrace--
          } else if (c === "[") exprBracket++
          else if (c === "]") exprBracket = Math.max(0, exprBracket - 1)
          else if (c === ";" && exprParen === 0 && exprBrace === 0 && exprBracket === 0) break
          else if (c === "\n" && exprParen === 0 && exprBrace === 0 && exprBracket === 0) {
            const trimmed = body.slice(start, j).trim()
            if (trimmed.length > 0 && !trimmed.endsWith("(") && !trimmed.endsWith("?") && !trimmed.endsWith(":")) {
              break
            }
          }
          j++
        }
        returns.push(body.slice(start, j).trim())
        i = j
        continue
      }
    }
    i++
  }
  return returns
}

/** Maps local component identifiers imported from `@/...` to their source file path relative to `src/`. */
function parseLocalImports(cleaned: string): Map<string, string> {
  const imports = new Map<string, string>()
  for (const match of cleaned.matchAll(/import\s*\{([^}]+)\}\s*from\s*["']@\/([^"']+)["']/g)) {
    const target = `${match[2]}.tsx`
    for (const item of match[1].split(",")) {
      const entry = item.trim().replace(/^type\s+/, "")
      const parts = entry.split(/\s+as\s+/)
      const local = (parts[1] ?? parts[0]).trim()
      if (local) imports.set(local, target)
    }
  }
  return imports
}

/** Checks that every direct return path of `name` renders `PageHead`, redirects, or delegates to a component that does. */
function componentAlwaysRendersPageHead(relativeFile: string, name: string, visited = new Set<string>()): boolean {
  const key = `${relativeFile}:${name}`
  if (visited.has(key)) return false
  visited.add(key)
  const fullPath = path.join(SOURCE, relativeFile)
  let cleaned: string
  try {
    cleaned = stripComments(readFileSync(fullPath, "utf8"))
  } catch {
    return false
  }
  const body = extractFunctionBody(cleaned, name)
  if (body === null) return false
  const returns = directReturnExpressions(body)
  if (returns.length === 0) return false
  const imports = parseLocalImports(cleaned)
  return returns.every((expr) => {
    if (/<PageHead\b/.test(expr) || /<Navigate\b/.test(expr)) return true
    for (const match of expr.matchAll(/<([A-Z]\w*)\b/g)) {
      const helper = match[1]
      if (helper !== name && componentAlwaysRendersPageHead(relativeFile, helper, new Set(visited))) {
        return true
      }
      const importedFile = imports.get(helper)
      if (importedFile && componentAlwaysRendersPageHead(importedFile, helper, new Set(visited))) {
        return true
      }
    }
    return false
  })
}

describe("one page head", () => {
  it("renders PageHead on every return path of every route component and page module", () => {
    const discovered = routeComponents()
    expect(discovered.length).toBeGreaterThan(5)
    const seen = new Set(discovered.map((entry) => `${entry.file}:${entry.name}`))
    const allRoutes = [...discovered]
    for (const file of readdirSync(path.join(SOURCE, "pages"), { encoding: "utf8" })) {
      if (!file.endsWith(".tsx") || /\.(test|spec|fixtures)\./.test(file)) continue
      const relative = `pages/${file}`
      const text = readFileSync(path.join(SOURCE, relative), "utf8")
      for (const match of text.matchAll(/export\s+function\s+([A-Z]\w*Page)\b/g)) {
        const key = `${relative}:${match[1]}`
        if (!seen.has(key)) {
          seen.add(key)
          allRoutes.push({ file: relative, name: match[1] })
        }
      }
    }
    const missing = allRoutes
      .filter(({ file, name }) => !componentAlwaysRendersPageHead(file, name))
      .map(({ file, name }) => `${file}:${name}`)
    assert.deepEqual(missing, [], "Every route component must render PageHead on every return path.")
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
