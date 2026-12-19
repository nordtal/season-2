import { readdirSync, readFileSync } from "node:fs"
import path from "node:path"
import { fileURLToPath } from "node:url"

import { ts } from "ts-morph"
import { assert, describe, expect, it } from "vitest"

const SOURCE = path.dirname(fileURLToPath(import.meta.url))
const sourceFileCache = new Map<string, ts.SourceFile>()

interface ImportedComponent {
  file: string
  exportedName: string
}

function listTsxFiles(directory: string): string[] {
  return readdirSync(directory, { recursive: true, encoding: "utf8" })
    .filter((file) => file.endsWith(".tsx") && !/\.(test|spec|fixtures)\./.test(file))
    .map((file) => path.join(directory, file))
}

/** Parses and caches a TSX source file relative to `src/`. */
function parseSourceFile(relativeFile: string): ts.SourceFile | null {
  const cached = sourceFileCache.get(relativeFile)
  if (cached) return cached
  const fullPath = path.join(SOURCE, relativeFile)
  let text: string
  try {
    text = readFileSync(fullPath, "utf8")
  } catch {
    return null
  }
  const sourceFile = ts.createSourceFile(fullPath, text, ts.ScriptTarget.Latest, true, ts.ScriptKind.TSX)
  sourceFileCache.set(relativeFile, sourceFile)
  return sourceFile
}

/** Parses a standalone TSX expression into a TypeScript AST node for unit checks. */
function parseExpression(code: string): ts.Expression {
  const sourceFile = ts.createSourceFile(
    "expression.tsx",
    `const __expr = (${code})`,
    ts.ScriptTarget.Latest,
    true,
    ts.ScriptKind.TSX,
  )
  const statement = sourceFile.statements[0]
  if (!statement || !ts.isVariableStatement(statement)) {
    throw new Error(`Expected variable statement when parsing expression: ${code}`)
  }
  const declaration = statement.declarationList.declarations[0]
  if (!declaration?.initializer) {
    throw new Error(`Expected initializer when parsing expression: ${code}`)
  }
  return declaration.initializer
}

/** Maps local component identifiers imported from `@/...` or relative paths to their `src/` file and exported name. */
function parseLocalImports(sourceFile: ts.SourceFile, relativeFile: string): Map<string, ImportedComponent> {
  const imports = new Map<string, ImportedComponent>()
  for (const statement of sourceFile.statements) {
    if (!ts.isImportDeclaration(statement) || !ts.isStringLiteral(statement.moduleSpecifier)) continue
    const specifier = statement.moduleSpecifier.text
    let target: string | null = null
    if (specifier.startsWith("@/")) {
      target = `${specifier.slice(2)}.tsx`
    } else if (specifier.startsWith("./") || specifier.startsWith("../")) {
      target = path.posix.normalize(path.posix.join(path.posix.dirname(relativeFile), `${specifier}.tsx`))
    }
    if (!target) continue
    const clause = statement.importClause
    if (!clause || clause.isTypeOnly || !clause.namedBindings || !ts.isNamedImports(clause.namedBindings)) continue
    for (const element of clause.namedBindings.elements) {
      if (element.isTypeOnly) continue
      const localName = element.name.text
      const exportedName = element.propertyName ? element.propertyName.text : localName
      imports.set(localName, { file: target, exportedName })
    }
  }
  return imports
}

function findDynamicImport(node: ts.Node): string | null {
  if (
    ts.isCallExpression(node) &&
    node.expression.kind === ts.SyntaxKind.ImportKeyword &&
    node.arguments[0] &&
    ts.isStringLiteral(node.arguments[0])
  ) {
    return node.arguments[0].text
  }
  let found: string | null = null
  ts.forEachChild(node, (child) => {
    if (found === null) found = findDynamicImport(child)
  })
  return found
}

function lazyImportTarget(call: ts.CallExpression): ImportedComponent | null {
  if (!ts.isIdentifier(call.expression) || call.expression.text !== "lazyRouteComponent") return null
  const [loader, exportName] = call.arguments
  if (!loader || !exportName || !ts.isStringLiteral(exportName)) return null
  const specifier = findDynamicImport(loader)
  if (specifier === null || !specifier.startsWith("@/")) return null
  return { file: `${specifier.slice(2)}.tsx`, exportedName: exportName.text }
}

/** Reads every route component (name and file) registered in `src/router.tsx`. */
function routeComponents(): { name: string; file: string }[] {
  const routerFile = parseSourceFile("router.tsx")
  if (!routerFile) return []
  const importMap = parseLocalImports(routerFile, "router.tsx")
  const seen = new Set<string>()
  const entries: { name: string; file: string }[] = []

  function add(file: string, name: string): void {
    if (file === "app/shell.tsx") return
    const key = `${file}:${name}`
    if (!seen.has(key)) {
      seen.add(key)
      entries.push({ name, file })
    }
  }

  function visit(node: ts.Node): void {
    if (ts.isPropertyAssignment(node) && ts.isIdentifier(node.name)) {
      const prop = node.name.text
      if (prop === "component" || prop === "notFoundComponent") {
        if (ts.isIdentifier(node.initializer)) {
          const imported = importMap.get(node.initializer.text)
          if (imported) add(imported.file, imported.exportedName)
        } else if (ts.isCallExpression(node.initializer)) {
          const lazy = lazyImportTarget(node.initializer)
          if (lazy) add(lazy.file, lazy.exportedName)
        }
      }
    }
    ts.forEachChild(node, visit)
  }

  visit(routerFile)
  return entries.toSorted((a, b) => `${a.file}:${a.name}`.localeCompare(`${b.file}:${b.name}`))
}

/** Finds the body of a top-level function or variable component declaration by name. */
function findComponentBody(sourceFile: ts.SourceFile, name: string): ts.ConciseBody | null {
  for (const statement of sourceFile.statements) {
    if (ts.isFunctionDeclaration(statement) && statement.name?.text === name && statement.body) {
      return statement.body
    }
    if (ts.isVariableStatement(statement)) {
      for (const declaration of statement.declarationList.declarations) {
        if (!ts.isIdentifier(declaration.name) || declaration.name.text !== name || !declaration.initializer) {
          continue
        }
        let init = declaration.initializer
        while (ts.isParenthesizedExpression(init)) init = init.expression
        if (ts.isArrowFunction(init) || ts.isFunctionExpression(init)) {
          return init.body
        }
      }
    }
  }
  return null
}

/** Collects every direct `return` expression inside `block`, skipping nested functions and classes. */
function collectDirectReturns(block: ts.Block): (ts.Expression | undefined)[] {
  const returns: (ts.Expression | undefined)[] = []

  function visit(node: ts.Node): void {
    if (ts.isReturnStatement(node)) {
      returns.push(node.expression)
      return
    }
    if (ts.isFunctionLike(node) || ts.isClassLike(node)) {
      return
    }
    ts.forEachChild(node, visit)
  }

  for (const statement of block.statements) {
    visit(statement)
  }
  return returns
}

function tagAlwaysRendersPageHead(
  tagName: ts.JsxTagNameExpression,
  relativeFile: string,
  ownerName: string,
  imports: Map<string, ImportedComponent>,
  visited: Set<string>,
): boolean {
  if (!ts.isIdentifier(tagName)) return false
  const name = tagName.text
  if (name === "PageHead" || name === "Navigate") return true
  if (!/^[A-Z]/.test(name)) return false
  if (name !== ownerName && componentAlwaysRendersPageHead(relativeFile, name, new Set(visited))) {
    return true
  }
  const imported = imports.get(name)
  if (imported && componentAlwaysRendersPageHead(imported.file, imported.exportedName, new Set(visited))) {
    return true
  }
  return false
}

function jsxChildAlwaysRendersPageHead(
  child: ts.JsxChild,
  relativeFile: string,
  ownerName: string,
  imports: Map<string, ImportedComponent>,
  visited: Set<string>,
): boolean {
  if (ts.isJsxElement(child) || ts.isJsxSelfClosingElement(child) || ts.isJsxFragment(child)) {
    return expressionAlwaysRendersPageHead(child, relativeFile, ownerName, imports, visited)
  }
  if (ts.isJsxExpression(child)) {
    return (
      child.expression !== undefined &&
      expressionAlwaysRendersPageHead(child.expression, relativeFile, ownerName, imports, visited)
    )
  }
  return false
}

/** Checks that a return or JSX child AST expression renders `PageHead` or `Navigate` across every branch. */
function expressionAlwaysRendersPageHead(
  node: ts.Expression,
  relativeFile: string,
  ownerName: string,
  imports: Map<string, ImportedComponent>,
  visited: Set<string>,
): boolean {
  if (
    ts.isParenthesizedExpression(node) ||
    ts.isAsExpression(node) ||
    ts.isSatisfiesExpression(node) ||
    ts.isNonNullExpression(node)
  ) {
    return expressionAlwaysRendersPageHead(node.expression, relativeFile, ownerName, imports, visited)
  }

  if (ts.isJsxSelfClosingElement(node)) {
    return tagAlwaysRendersPageHead(node.tagName, relativeFile, ownerName, imports, visited)
  }

  if (ts.isJsxElement(node)) {
    if (tagAlwaysRendersPageHead(node.openingElement.tagName, relativeFile, ownerName, imports, visited)) {
      return true
    }
    return node.children.some((child) =>
      jsxChildAlwaysRendersPageHead(child, relativeFile, ownerName, imports, visited),
    )
  }

  if (ts.isJsxFragment(node)) {
    return node.children.some((child) =>
      jsxChildAlwaysRendersPageHead(child, relativeFile, ownerName, imports, visited),
    )
  }

  if (ts.isConditionalExpression(node)) {
    return (
      expressionAlwaysRendersPageHead(node.whenTrue, relativeFile, ownerName, imports, visited) &&
      expressionAlwaysRendersPageHead(node.whenFalse, relativeFile, ownerName, imports, visited)
    )
  }

  if (ts.isBinaryExpression(node)) {
    const op = node.operatorToken.kind
    if (op === ts.SyntaxKind.AmpersandAmpersandToken) return false
    if (op === ts.SyntaxKind.BarBarToken || op === ts.SyntaxKind.QuestionQuestionToken) {
      return (
        expressionAlwaysRendersPageHead(node.left, relativeFile, ownerName, imports, visited) &&
        expressionAlwaysRendersPageHead(node.right, relativeFile, ownerName, imports, visited)
      )
    }
    return false
  }

  if (ts.isArrowFunction(node) || ts.isFunctionExpression(node)) {
    if (ts.isBlock(node.body)) {
      const returns = collectDirectReturns(node.body)
      return (
        returns.length > 0 &&
        returns.every(
          (ret) => ret !== undefined && expressionAlwaysRendersPageHead(ret, relativeFile, ownerName, imports, visited),
        )
      )
    }
    return expressionAlwaysRendersPageHead(node.body, relativeFile, ownerName, imports, visited)
  }

  return false
}

/** Checks that every direct return path of `name` renders `PageHead`, redirects, or delegates to a component that does. */
function componentAlwaysRendersPageHead(relativeFile: string, name: string, visited = new Set<string>()): boolean {
  const key = `${relativeFile}:${name}`
  if (visited.has(key)) return false
  visited.add(key)
  const sourceFile = parseSourceFile(relativeFile)
  if (!sourceFile) return false
  const body = findComponentBody(sourceFile, name)
  if (!body) return false
  const imports = parseLocalImports(sourceFile, relativeFile)
  if (!ts.isBlock(body)) {
    return expressionAlwaysRendersPageHead(body, relativeFile, name, imports, visited)
  }
  const returns = collectDirectReturns(body)
  if (returns.length === 0) return false
  return returns.every(
    (expr) => expr !== undefined && expressionAlwaysRendersPageHead(expr, relativeFile, name, imports, visited),
  )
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
      const sourceFile = parseSourceFile(relative)
      if (!sourceFile) continue
      for (const statement of sourceFile.statements) {
        if (
          ts.isFunctionDeclaration(statement) &&
          statement.name &&
          /^[A-Z]\w*Page$/.test(statement.name.text) &&
          statement.modifiers?.some((mod) => mod.kind === ts.SyntaxKind.ExportKeyword)
        ) {
          const key = `${relative}:${statement.name.text}`
          if (!seen.has(key)) {
            seen.add(key)
            allRoutes.push({ file: relative, name: statement.name.text })
          }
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

  it("rejects conditional and ternary expressions that omit PageHead on any branch", () => {
    const emptyImports = new Map<string, ImportedComponent>()
    const check = (expr: string) =>
      expressionAlwaysRendersPageHead(
        parseExpression(expr),
        "pages/service.tsx",
        "NetworkPage",
        emptyImports,
        new Set(),
      )

    expect(check('search.tab === "plugins" ? <div>no head</div> : <ServiceView />')).toBe(false)
    expect(check('search.tab === "plugins" ? <div>Plugins without a header</div> : <ServiceView />')).toBe(false)
    expect(check('search.tab === "plugins" ? <PageHead title="Plugins" /> : <ServiceView />')).toBe(true)
    expect(
      check('ready ? <div><header><PageHead title="A" /></header>Status: <PageHead title="B" /></div> : null'),
    ).toBe(false)
    expect(check("ready ? <PageHead title='A' /> : other ? <div>No head</div> : <PageHead title='B' />")).toBe(false)
    expect(check("ready && <PageHead title='Ready' />")).toBe(false)
    expect(check("(<PageHead title='A' /> || <p>Fallback</p>)")).toBe(false)
    expect(check("(<PageHead title='A' /> ?? <PageHead title='B' />)")).toBe(true)
    expect(check("<div>{ready ? <PageHead title='A' /> : <p>No head</p>}</div>")).toBe(false)
    expect(check("<div><PageHead title='A' />{ready ? <p>Yes</p> : <p>No</p>}</div>")).toBe(true)
    expect(check("<><PageHead title='A' /><p>Body</p></>")).toBe(true)
  })

  it("has removed PageHeader", () => {
    const stillUsed = listTsxFiles(SOURCE)
      .map((file) => path.relative(SOURCE, file).split(path.sep).join("/"))
      .filter((relative) => /\bPageHeader\b/.test(readFileSync(path.join(SOURCE, relative), "utf8")))
    expect(stillUsed).toEqual([])
  })
})
