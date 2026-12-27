import { existsSync, readFileSync } from "node:fs"
import path from "node:path"
import { fileURLToPath } from "node:url"
import { render, screen } from "@testing-library/react"
import { describe, expect, it } from "vitest"
import { AccessGate } from "./access-gate"

const frontendRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../..")

describe("AccessGate", () => {
  it("renders only the logo and denial line without links or buttons in denied mode", () => {
    const { container } = render(<AccessGate mode="denied" canSignIn={true} />)

    expect(screen.getByText("Du hast keinen Zugriff auf diese Ressource.")).toBeTruthy()
    expect(container.querySelectorAll("a").length).toBe(0)
    expect(container.querySelectorAll("button").length).toBe(0)
    const logo = container.querySelector("img")
    expect(logo?.getAttribute("src")).toBe("/nordtal-logo.png")
    expect(logo?.getAttribute("width")).toBe("64")
    expect(logo?.getAttribute("height")).toBe("64")
    const text = (document.body.textContent ?? "").toLowerCase()
    expect(text).not.toContain("karte")
    expect(text).not.toContain("siedlung")
    expect(text).not.toContain("steward")
  })

  it("renders only the logo and Discord sign-in link in signin mode", () => {
    const { container } = render(<AccessGate mode="signin" canSignIn={true} />)

    const link = screen.getByRole("link", { name: "Mit Discord anmelden" })
    expect(link.getAttribute("href")).toBe("/auth/login")
    expect(container.querySelectorAll("button").length).toBe(0)
    const text = (document.body.textContent ?? "").toLowerCase()
    expect(text).not.toContain("karte")
    expect(text).not.toContain("siedlung")
  })

  it("never exposes map terms in eager gate sources or the built gate entry bundle", () => {
    const eagerFiles = [
      "index.html",
      "src/main.tsx",
      "src/App.tsx",
      "src/components/access-gate.tsx",
      "src/lib/types.ts",
    ]
    const forbiddenTerms = ["karte", "blöcke", "siedlung", "obsidian"]
    for (const rel of eagerFiles) {
      const content = readFileSync(path.join(frontendRoot, rel), "utf8").toLowerCase()
      for (const term of forbiddenTerms) {
        expect(content, `${rel} must not contain ${term}`).not.toContain(term)
      }
    }

    const builtIndex = path.resolve(frontendRoot, "../build/frontend-dist/index.html")
    expect(existsSync(builtIndex), "built frontend-dist/index.html must exist before running gate bundle check").toBe(
      true,
    )
    const html = readFileSync(builtIndex, "utf8").toLowerCase()
    for (const term of forbiddenTerms) {
      expect(html, `index.html must not contain ${term}`).not.toContain(term)
    }
    const rawHtml = readFileSync(builtIndex, "utf8")
    const scriptMatch = rawHtml.match(/src="(\/assets\/[^"]+\.js)"/)
    expect(scriptMatch).not.toBeNull()
    const entryJs = path.resolve(frontendRoot, "../build/frontend-dist", scriptMatch![1].replace(/^\//, ""))
    const bundle = readFileSync(entryJs, "utf8").toLowerCase()
    for (const term of forbiddenTerms) {
      expect(bundle, `entry bundle must not contain ${term}`).not.toContain(term)
    }
  })
})
