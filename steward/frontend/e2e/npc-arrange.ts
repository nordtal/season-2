/**
 * Checks the NPC line meter and capped Arrange in a signed-in Steward preview.
 * Run with `node npc-arrange.ts <base> <state> <chromium>`.
 */
import assert from "node:assert/strict"
import { randomUUID } from "node:crypto"
import { chromium, type Page } from "playwright-core"

const [base, state, executablePath] = process.argv.slice(2)
const npcId = randomUUID()
const start = "step-1"
const last = "step-6"
const step = (page: Page, id: string) => page.locator(`[data-step="${id}"]`)
const arrange = (page: Page) => page.locator("[data-canvas-toolbar]").getByRole("button", { name: "Arrange steps" })

async function seed(page: Page) {
  await page.goto(base)
  const steps = Array.from({ length: 6 }, (_, i) => ({
    id: `step-${i + 1}`,
    x: 24 + (i % 3) * 264,
    y: 24 + Math.floor(i / 3) * 200,
    pages: [{ en: "Welcome!", de: "Willkommen!" }],
    answers:
      i === 0
        ? [
            { text: { en: "Continue", de: "Weiter" }, next: "step-2" },
            { text: { en: "Goodbye", de: "Auf Wiedersehen" } },
          ]
        : [],
    next: i > 0 && i < 5 ? `step-${i + 2}` : undefined,
  }))
  const npc = {
    id: npcId,
    name: { en: "Arrange test", de: "Arrange test" },
    place: { world: "world", x: 120, y: 64, z: -48, yaw: 90 },
    pose: "STAND",
    pitch: 1,
    equipment: {},
    dialogue: { start, steps },
    skinModel: "CLASSIC",
  }
  const error = await page.evaluate(async (fixture) => {
    const url = `/api/npcs/${fixture.id}`
    const { csrf } = await (await fetch("/api/me")).json()
    const saved = await fetch(url, {
      method: "PUT",
      headers: { "Content-Type": "application/json", "X-Steward-CSRF": csrf },
      body: JSON.stringify({ npc: fixture, version: 0 }),
    })
    return saved.ok ? null : await saved.text()
  }, npc)
  assert.equal(error, null)
}

async function open(page: Page) {
  await page.goto(`${base}/npcs/${npcId}`)
  await page.getByRole("heading", { name: "Arrange test" }).waitFor()
  await page.getByText("1 in-game line (max 4)", { exact: true }).first().waitFor()
}

async function checkMeter(page: Page) {
  const count = page.locator("aside").getByText("1 in-game line (max 4)", { exact: true }).first()
  const widths = await count
    .locator("..")
    .locator('[aria-hidden="true"] > div')
    .evaluateAll((bars) => bars.map((bar) => bar.getBoundingClientRect().width))
  assert.equal(widths.length, 4)
  assert.ok(
    widths.every((width) => width >= 32),
    `expected four readable bars, found ${widths.join(", ")} px`,
  )
  console.log(`${page.viewportSize()?.width ?? 0}px meter widths: ${widths.join(", ")} px`)
}

async function checkArrange(page: Page) {
  await step(page, last).click()
  const selectedText = page.locator(`[data-focus-field="step-text:${last}:0:en"]`)
  await selectedText.waitFor()
  const selected = step(page, last)
  const before = await selected.boundingBox()
  assert.ok(before)
  await arrange(page).click()
  await page.waitForFunction(
    ({ id, beforeLeft, beforeTop }) => {
      const canvas = document.querySelector(".npc-flow")
      const viewport = canvas?.querySelector(".react-flow__viewport")
      const card = canvas?.querySelector(`[data-step="${id}"]`)
      if (!viewport || !card) return false
      const zoom = new DOMMatrix(getComputedStyle(viewport).transform).a
      const rect = card.getBoundingClientRect()
      return zoom === 0.7 && (Math.abs(rect.left - beforeLeft) > 1 || Math.abs(rect.top - beforeTop) > 1)
    },
    { id: last, beforeLeft: before.x, beforeTop: before.y },
  )
  await selectedText.waitFor()
  const card = await selected.boundingBox()
  const canvas = await page.locator(".npc-flow").boundingBox()
  const toolbar = await page.locator("[data-canvas-toolbar]").boundingBox()
  assert.ok(card && canvas && toolbar)
  assert.ok(
    card.x >= canvas.x &&
      card.x + card.width <= canvas.x + canvas.width &&
      card.y >= toolbar.y + toolbar.height &&
      card.y + card.height <= canvas.y + canvas.height,
    `selected step ${JSON.stringify(card)} is outside the canvas ${JSON.stringify(canvas)}`,
  )
  const preceding = await step(page, "step-5").boundingBox()
  assert.ok(preceding && preceding.x >= canvas.x && preceding.x + preceding.width <= card.x)
  console.log("1280px capped Arrange keeps the selected sixth step inside the canvas at 70%")
}

const browser = await chromium.launch({ executablePath })
try {
  const desktop = await browser.newPage({ storageState: state, viewport: { width: 1440, height: 900 } })
  await seed(desktop)
  await open(desktop)
  const narrow = await browser.newPage({
    storageState: state,
    viewport: { width: 1280, height: 900 },
    reducedMotion: "reduce",
  })
  await open(narrow)
  const meters = await Promise.allSettled([checkMeter(desktop), checkMeter(narrow)])
  const results = [...meters, ...(await Promise.allSettled([checkArrange(narrow)]))]
  const failures = results.flatMap((result) => (result.status === "rejected" ? [String(result.reason)] : []))
  assert.deepEqual(failures, [])
} finally {
  await browser.close()
}
