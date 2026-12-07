/**
 * Verifies rendered layout, control sizing, WCAG AA text contrast, integer per-role line-heights, container
 * nesting, integer Pixelarticons sizing, map split, desktop tables, and focus invariants across five viewports
 * against a running Steward preview.
 *
 * `RenderedInvariantsEndToEndTest` starts the preview and runs this with Node:
 * `node rendered-invariants.ts <base> <state> <chromium>`.
 */
import assert from "node:assert/strict"
import { chromium, type BrowserContext, type Page } from "playwright-core"

const [base, state, executablePath] = process.argv.slice(2)

type ViewportSpec = {
  name: string
  width: number
  height: number
  isDesktop: boolean
  isWideMap: boolean
}

const VIEWPORTS: readonly ViewportSpec[] = [
  { name: "1440x900", width: 1440, height: 900, isDesktop: true, isWideMap: true },
  { name: "1280x800", width: 1280, height: 800, isDesktop: true, isWideMap: true },
  { name: "1024x768", width: 1024, height: 768, isDesktop: true, isWideMap: false },
  { name: "768x1024", width: 768, height: 1024, isDesktop: false, isWideMap: false },
  { name: "390x844", width: 390, height: 844, isDesktop: false, isWideMap: false },
]

type RouteSpec = {
  id: string
  url: string
  readySelector: string
  hasTable?: boolean
  hasMapSplit?: boolean
  isNpcDetail?: boolean
}

const GUIDE_NPC_ID = "11111111-1111-4111-8111-111111111101"

const ROUTES: readonly RouteSpec[] = [
  { id: "overview", url: "/", readySelector: "main h1" },
  { id: "journal", url: "/journal", readySelector: "main h1" },
  { id: "network", url: "/network", readySelector: 'main [role="tab"]' },
  { id: "smp-console", url: "/services/smp", readySelector: 'section[aria-label="Console"]' },
  {
    id: "smp-border",
    url: "/services/smp?tab=settings&file=topic:border",
    readySelector: '[data-slot="plan-view"]',
    hasMapSplit: true,
  },
  {
    id: "smp-spawn",
    url: "/services/smp?tab=settings&file=topic:spawn",
    readySelector: '[data-slot="plan-view"]',
    hasMapSplit: true,
  },
  {
    id: "smp-plugin-file",
    url: "/services/smp?tab=settings&file=plugin:smp:Chunky/config.yml",
    readySelector: ".cm-editor",
  },
  { id: "smp-plugins", url: "/services/smp?tab=plugins", readySelector: '[role="tabpanel"][data-state="active"]' },
  { id: "npcs", url: "/npcs", readySelector: "main table", hasTable: true },
  {
    id: "npc-detail",
    url: `/npcs/${GUIDE_NPC_ID}`,
    readySelector: "main h1",
    isNpcDetail: true,
  },
  { id: "translations", url: "/translations", readySelector: "main h1" },
  { id: "announcements", url: "/announcements", readySelector: "main h1" },
  { id: "users", url: "/users", readySelector: "main table", hasTable: true },
  { id: "payments", url: "/payments", readySelector: "main table", hasTable: true },
  { id: "operations-updates", url: "/operations", readySelector: 'main [role="tab"]' },
  { id: "operations-backups", url: "/operations?tab=backups", readySelector: 'main [role="tab"]' },
  { id: "operations-runs", url: "/operations?tab=runs", readySelector: "main table", hasTable: true },
  { id: "system", url: "/system", readySelector: "main h1" },
  { id: "account", url: "/account", readySelector: "main h1" },
]

type PageAuditResult = {
  overflows: string[]
  clippedToolbars: string[]
  badControlHeights: string[]
  badContrasts: string[]
  badLineHeights: string[]
  nestedBorders: string[]
  badIcons: string[]
}

async function waitForSettled(page: Page, selector: string) {
  await page.locator(selector).first().waitFor({ state: "visible", timeout: 15_000 })
  await page.evaluate(() => document.fonts.ready)
  await page.waitForTimeout(150)
}

/** Evaluates DOM geometry and computed-style invariants inside the rendered page. */
async function auditRenderedPage(page: Page, coarse: boolean): Promise<PageAuditResult> {
  return page.evaluate((isCoarse) => {
    const overflows: string[] = []
    const clippedToolbars: string[] = []
    const badControlHeights: string[] = []
    const badContrasts: string[] = []
    const badLineHeights: string[] = []
    const nestedBorders: string[] = []
    const badIcons: string[] = []

    const h = {
      describe(el: Element): string {
        const tag = el.tagName.toLowerCase()
        const slot = el.getAttribute("data-slot")
        const role = el.getAttribute("role")
        const label = el.getAttribute("aria-label")
        const text = (el.textContent ?? "").trim().replace(/\s+/g, " ").slice(0, 32)
        return [
          tag,
          slot && `[data-slot=${slot}]`,
          role && `[role=${role}]`,
          label && `(${label})`,
          text && `"${text}"`,
        ]
          .filter(Boolean)
          .join(" ")
      },
      isVisible(el: Element): boolean {
        const style = getComputedStyle(el)
        if (style.display === "none" || style.visibility === "hidden" || Number(style.opacity) === 0) return false
        const rect = el.getBoundingClientRect()
        if (rect.width <= 0.5 || rect.height <= 0.5) return false
        if (el.classList.contains("sr-only")) return false
        return true
      },
      isInsidePreviewContent(el: Element): boolean {
        return (
          el.closest(
            '[data-slot="announcements-preview-pane"] [data-slot="discord-preview"], [data-slot="discord-preview"], .font-game, .cm-editor, .recharts-wrapper, .react-flow',
          ) !== null
        )
      },
      blend(fg: [number, number, number, number], bg: [number, number, number]): [number, number, number] {
        const a = fg[3]
        return [
          Math.round(fg[0] * a + bg[0] * (1 - a)),
          Math.round(fg[1] * a + bg[1] * (1 - a)),
          Math.round(fg[2] * a + bg[2] * (1 - a)),
        ]
      },
      lin(v: number): number {
        const s = v / 255
        return s <= 0.04045 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4
      },
      luminance([r, g, b]: [number, number, number]): number {
        return 0.2126 * h.lin(r) + 0.7152 * h.lin(g) + 0.0722 * h.lin(b)
      },
      contrastRatio(a: [number, number, number], b: [number, number, number]): number {
        const l1 = h.luminance(a)
        const l2 = h.luminance(b)
        return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05)
      },
      effectiveOpacity(el: Element): number {
        let opacity = 1
        for (let cur: Element | null = el; cur; cur = cur.parentElement) {
          const own = Number.parseFloat(getComputedStyle(cur).opacity)
          if (Number.isFinite(own)) opacity *= own
        }
        return opacity
      },
    }

    const docOverflow = document.documentElement.scrollWidth - window.innerWidth
    if (docOverflow > 1) {
      overflows.push(
        `document overflow by ${Math.round(docOverflow)}px (${document.documentElement.scrollWidth} > ${window.innerWidth})`,
      )
    }
    const main = document.querySelector("main")
    if (main && main.scrollWidth - main.clientWidth > 1) {
      overflows.push(`main overflow by ${Math.round(main.scrollWidth - main.clientWidth)}px`)
    }
    if (window.innerWidth >= 1280) {
      for (const tableWrap of document.querySelectorAll('[data-slot="table-container"]')) {
        if (!h.isVisible(tableWrap)) continue
        const diff = tableWrap.scrollWidth - tableWrap.clientWidth
        if (diff > 1) {
          overflows.push(`table overflow at ${window.innerWidth}px by ${Math.round(diff)}px: ${h.describe(tableWrap)}`)
        }
      }
    }

    const toolbarSelectors = ["[data-canvas-toolbar]", '[data-slot="console-controls"]', '[role="toolbar"]']
    for (const selector of toolbarSelectors) {
      for (const bar of document.querySelectorAll(selector)) {
        if (!h.isVisible(bar)) continue
        if (bar.scrollWidth - bar.clientWidth > 2) {
          clippedToolbars.push(
            `toolbar overflows by ${Math.round(bar.scrollWidth - bar.clientWidth)}px: ${h.describe(bar)}`,
          )
        }
        const barRect = bar.getBoundingClientRect()
        for (const child of bar.querySelectorAll("button, [role='combobox'], input")) {
          if (!h.isVisible(child)) continue
          const r = child.getBoundingClientRect()
          if (r.right > barRect.right + 2 || r.left < barRect.left - 2) {
            clippedToolbars.push(`toolbar child clipped: ${h.describe(child)} in ${h.describe(bar)}`)
          }
        }
      }
    }

    const controlSelector = 'button[data-slot="button"], input[data-slot="input"], [data-slot="select-trigger"]'
    for (const el of document.querySelectorAll(controlSelector)) {
      if (!h.isVisible(el)) continue
      if (el.closest(".recharts-wrapper, .react-flow")) continue
      const height = el.getBoundingClientRect().height
      if (isCoarse) {
        if (height < 39.5) {
          badControlHeights.push(`coarse height ${height.toFixed(1)}px (< 40px): ${h.describe(el)}`)
        }
      } else {
        const isSmall = Math.abs(height - 24) <= 1.2
        const isStandard = Math.abs(height - 32) <= 1.2
        if (!isSmall && !isStandard) {
          badControlHeights.push(`fine height ${height.toFixed(1)}px (not 24 or 32): ${h.describe(el)}`)
        }
      }
    }

    // Native 1x1 canvas decodes oklch and color-mix computed values into sRGB bytes.
    const canvas = document.createElement("canvas")
    canvas.width = 1
    canvas.height = 1
    const ctx = canvas.getContext("2d", { willReadFrequently: true })!

    const parseRgba = (cssColor: string): [number, number, number, number] => {
      if (!cssColor || cssColor === "transparent" || cssColor === "rgba(0, 0, 0, 0)") return [0, 0, 0, 0]
      ctx.clearRect(0, 0, 1, 1)
      ctx.fillStyle = cssColor
      ctx.fillRect(0, 0, 1, 1)
      const [r, g, b, a] = ctx.getImageData(0, 0, 1, 1).data
      return [r, g, b, a / 255]
    }

    const effectiveBg = (el: Element): [number, number, number] => {
      const chain: Element[] = []
      for (let cur: Element | null = el; cur; cur = cur.parentElement) chain.push(cur)
      chain.reverse()
      let rgb: [number, number, number] = [16, 16, 16]
      let runningOpacity = 1
      for (const node of chain) {
        const style = getComputedStyle(node)
        const ownOpacity = Number.parseFloat(style.opacity)
        if (Number.isFinite(ownOpacity)) runningOpacity *= ownOpacity
        const bg = parseRgba(style.backgroundColor)
        if (bg[3] > 0) rgb = h.blend([bg[0], bg[1], bg[2], bg[3] * runningOpacity], rgb)
      }
      return rgb
    }

    const ALLOWED_ROLE_LINE_HEIGHTS = new Map<number, number[]>([
      [24, [32]],
      [20, [28]],
      [16, [24]],
      [14, [20]],
      [12, [16]],
      [11, [16]],
    ])

    const seenElements = new Set<Element>()
    const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT)
    for (let node = walker.nextNode(); node; node = walker.nextNode()) {
      if (!node.textContent || node.textContent.trim().length === 0) continue
      const el = node.parentElement
      if (!el || seenElements.has(el)) continue
      seenElements.add(el)
      if (!h.isVisible(el)) continue
      if (h.isInsidePreviewContent(el)) continue
      if (el.closest('[disabled], [aria-disabled="true"], [data-disabled="true"]')) continue
      if (el.closest("svg")) continue

      const style = getComputedStyle(el)
      const opacity = h.effectiveOpacity(el)
      if (opacity === 0) continue

      const fgRgba = parseRgba(style.color)
      const bg = effectiveBg(el)
      const fg = h.blend([fgRgba[0], fgRgba[1], fgRgba[2], fgRgba[3] * opacity], bg)
      const ratio = h.contrastRatio(fg, bg)
      const fontSize = Number.parseFloat(style.fontSize)
      const fontWeight = Number.parseInt(style.fontWeight, 10) || 400
      const isLarge = fontSize >= 24 || (fontSize >= 18.66 && fontWeight >= 700)
      const minRatio = isLarge ? 3.0 : 4.5
      if (ratio < minRatio - 0.05) {
        badContrasts.push(
          `contrast ${ratio.toFixed(2)}:1 (< ${minRatio}:1) fg=rgb(${fg.join(",")}) bg=rgb(${bg.join(",")}): ${h.describe(el)}`,
        )
      }

      const fs = Number.parseFloat(style.fontSize)
      const lh = Number.parseFloat(style.lineHeight)
      if (!Number.isFinite(fs) || !Number.isFinite(lh)) {
        badLineHeights.push(`non-numeric line-height "${style.lineHeight}" for "${style.fontSize}": ${h.describe(el)}`)
      } else if (Math.abs(lh - Math.round(lh)) > 0.08) {
        badLineHeights.push(`fractional line-height ${lh.toFixed(2)}px for ${fs.toFixed(1)}px: ${h.describe(el)}`)
      } else {
        const roundedFs = Math.round(fs)
        const roundedLh = Math.round(lh)
        const isConsoleLogRow =
          roundedFs === 12 &&
          roundedLh === 20 &&
          el.closest("[data-seq]") !== null &&
          el.closest('section[aria-label="Console"]') !== null
        const allowed = ALLOWED_ROLE_LINE_HEIGHTS.get(roundedFs)
        if (!allowed) {
          badLineHeights.push(`unregistered font-size ${roundedFs}px (line-height ${roundedLh}px): ${h.describe(el)}`)
        } else if (!allowed.includes(roundedLh) && !isConsoleLogRow) {
          badLineHeights.push(
            `off-role line-height ${roundedLh}px for ${roundedFs}px (expected ${allowed.join("/")}): ${h.describe(el)}`,
          )
        }
      }
    }

    const isBorderedContainer = (el: Element): boolean => {
      if (!h.isVisible(el)) return false
      const tag = el.tagName.toLowerCase()
      if (!["div", "section", "article", "aside", "form", "main"].includes(tag)) return false
      if (
        el.matches(
          'button, input, textarea, select, [role="dialog"], [role="alertdialog"], [role="menu"], [role="listbox"], [role="tooltip"], [data-slot="badge"], [data-slot="table-container"], [data-slot="input-group"], [data-canvas-toolbar], .cm-editor, .react-flow__node',
        )
      ) {
        return false
      }
      if (el.closest(".cm-editor, .react-flow, .recharts-wrapper, [data-slot='discord-preview']")) return false
      const rect = el.getBoundingClientRect()
      if (rect.width < 120 || rect.height < 60) return false
      const style = getComputedStyle(el)
      const sides = [style.borderTopWidth, style.borderRightWidth, style.borderBottomWidth, style.borderLeftWidth].map(
        (v) => Number.parseFloat(v),
      )
      if (sides.some((w) => w < 0.5)) return false
      const borderColor = parseRgba(style.borderTopColor)
      return borderColor[3] > 0.05
    }

    const bordered = [
      ...document.querySelectorAll("main div, main section, main article, main aside, main form"),
    ].filter(isBorderedContainer)
    const borderedSet = new Set(bordered)
    for (const inner of bordered) {
      for (let parent = inner.parentElement; parent; parent = parent.parentElement) {
        if (borderedSet.has(parent)) {
          nestedBorders.push(`nested bordered container: ${h.describe(inner)} inside ${h.describe(parent)}`)
          break
        }
      }
    }

    for (const svg of document.querySelectorAll('svg[viewBox="0 0 24 24"]')) {
      if (!h.isVisible(svg)) continue
      if (svg.closest(".recharts-wrapper, .react-flow, [data-slot='plan-view'], [data-slot='discord-preview']"))
        continue
      const rect = svg.getBoundingClientRect()
      const okW = Math.abs(rect.width - 12) <= 0.6 || Math.abs(rect.width - 24) <= 0.6
      const okH = Math.abs(rect.height - 12) <= 0.6 || Math.abs(rect.height - 24) <= 0.6
      if (!okW || !okH) {
        badIcons.push(
          `non-integer Pixelarticons size ${rect.width.toFixed(1)}x${rect.height.toFixed(1)}px: ${h.describe(svg.parentElement ?? svg)}`,
        )
      }
    }

    return {
      overflows,
      clippedToolbars,
      badControlHeights,
      badContrasts,
      badLineHeights,
      nestedBorders,
      badIcons,
    }
  }, coarse)
}

async function checkMapSplit(page: Page, label: string) {
  const layout = await page.evaluate(() => {
    const plan = document.querySelector('[data-slot="plan-view"]')
    const workspace = document.querySelector('[data-slot="settings-workspace"]')
    if (!plan || !workspace) return null
    const planRect = plan.getBoundingClientRect()
    let splitRoot: HTMLElement | null = plan.parentElement
    while (splitRoot && splitRoot !== workspace) {
      const style = getComputedStyle(splitRoot)
      if (style.display === "flex" && style.flexDirection === "row" && splitRoot.children.length >= 2) {
        const rects = [...splitRoot.children].map((child) => child.getBoundingClientRect())
        return { planRect, rects }
      }
      splitRoot = splitRoot.parentElement
    }
    return { planRect, rects: [] as DOMRect[] }
  })
  assert.ok(layout !== null, `${label}: expected plan-view and settings-workspace`)
  assert.ok(layout.rects.length >= 2, `${label}: expected side-by-side map split flex row`)
  const sorted = layout.rects.toSorted((a, b) => a.left - b.left)
  assert.ok(
    sorted[1].left >= sorted[0].right - 4 && Math.abs(sorted[1].top - sorted[0].top) < 80,
    `${label}: expected inspector and map side by side, got ${JSON.stringify(sorted)}`,
  )
}

async function checkDesktopTable(page: Page, label: string) {
  const tableState = await page.evaluate(() => {
    const table = document.querySelector("main table")
    const thead = table?.querySelector("thead")
    const row = table?.querySelector("tbody tr")
    if (!table || !thead || !row) return null
    return {
      theadDisplay: getComputedStyle(thead).display,
      theadHeight: thead.getBoundingClientRect().height,
      rowDisplay: getComputedStyle(row).display,
    }
  })
  assert.ok(tableState !== null, `${label}: expected a rendered table with rows`)
  assert.equal(tableState.theadDisplay, "table-header-group", `${label}: thead must be visible as table-header-group`)
  assert.ok(tableState.theadHeight > 16, `${label}: thead height must be positive, got ${tableState.theadHeight}`)
  assert.equal(tableState.rowDisplay, "table-row", `${label}: tbody tr must render as table-row at 1024px`)
}

async function checkNpcCanvasAndInspector(page: Page, label: string, expectDesktopCanvas: boolean) {
  const result = await page.evaluate((needCanvas) => {
    const aside = document.querySelector("main aside")
    const trackNode = document.querySelector('[data-step="track"]')
    if (!aside) return { ok: false, reason: "missing desktop inspector aside" }
    if (needCanvas && !trackNode) return { ok: false, reason: "missing Step 2 (track) canvas node" }
    const asideRect = aside.getBoundingClientRect()
    const asideOverflow = aside.scrollWidth - aside.clientWidth
    const trackRect = trackNode?.getBoundingClientRect() ?? null
    return {
      ok: asideOverflow <= 2 && (!needCanvas || (trackRect !== null && trackRect.right <= asideRect.left + 2)),
      asideOverflow,
      trackRight: trackRect?.right ?? null,
      asideLeft: asideRect.left,
    }
  }, expectDesktopCanvas)
  assert.ok(result.ok, `${label}: NPC detail canvas/inspector violation: ${JSON.stringify(result)}`)
}

async function checkTabMouseClickVsKeyboardFocus(page: Page) {
  await page.goto(`${base}/operations`)
  const backupsTab = page.getByRole("tab", { name: "Backups" })
  const runsTab = page.getByRole("tab", { name: "Runs" })
  await backupsTab.waitFor({ state: "visible" })

  await backupsTab.click()
  await page.waitForTimeout(100)
  const afterClick = await backupsTab.evaluate((el) => {
    const style = getComputedStyle(el)
    return {
      selected: el.getAttribute("aria-selected"),
      boxShadow: style.boxShadow,
      outlineStyle: style.outlineStyle,
    }
  })
  assert.equal(afterClick.selected, "true", "Backups tab should become selected on click")
  assert.equal(afterClick.boxShadow, "none", "mouse click on tab must not render a focus ring shadow")
  assert.equal(afterClick.outlineStyle, "none", "mouse click on tab must not render a focus outline")

  await page.keyboard.press("ArrowRight")
  await page.waitForTimeout(100)
  const afterKey = await runsTab.evaluate((el) => {
    const style = getComputedStyle(el)
    return {
      isActive: document.activeElement === el,
      focusVisible: el.matches(":focus-visible"),
      hasRing: style.boxShadow !== "none" || style.outlineStyle !== "none",
    }
  })
  assert.equal(afterKey.isActive, true, "ArrowRight must rove focus to the next tab")
  assert.equal(afterKey.focusVisible, true, "keyboard roving focus must match :focus-visible")
  assert.equal(afterKey.hasRing, true, "keyboard roving focus must render a visible focus ring")
}

async function checkMissingServiceAndSidebar(page: Page) {
  await page.goto(`${base}/services/nonexistent-service`)
  await page.getByText(/is not configured in this stack/).waitFor({ state: "visible", timeout: 10_000 })
  const checks = await page.evaluate(() => {
    const nav = document.querySelector('nav[aria-label="Pages"]')
    const navNotReadDots = nav ? nav.querySelectorAll('[aria-label="Status not read yet."]').length : -1
    return {
      skeletons: document.querySelectorAll('[data-testid="action-skeleton"]').length,
      waitingLog: (document.body.textContent ?? "").includes("Waiting for the log"),
      navNotReadDots,
    }
  })
  assert.equal(checks.skeletons, 0, "missing service must render zero action skeletons")
  assert.equal(checks.waitingLog, false, "missing service must not hang on Waiting for the log")
  assert.equal(checks.navNotReadDots, 0, "sidebar must show zero pulsing not-read dots once /api/services resolves")
}

async function checkDialogueDefaultsFocus(page: Page) {
  await page.goto(`${base}/npcs?tab=defaults`)
  await page.getByRole("dialog", { name: "Dialogue defaults" }).waitFor({ state: "visible", timeout: 10_000 })
  await page.waitForTimeout(150)
  const defaultsFocus = await page.evaluate(() => ({
    openTooltips: document.querySelectorAll('[data-slot="tooltip-content"]').length,
    activeSlot: document.activeElement?.getAttribute("data-slot") ?? null,
    activeTipTrigger: document.activeElement?.hasAttribute("data-tip-trigger") ?? false,
  }))
  assert.equal(defaultsFocus.openTooltips, 0, "opening /npcs?tab=defaults must not pop a tooltip over the title")
  assert.notEqual(defaultsFocus.activeSlot, "dialog-close", "initial focus must not land on dialog close button")
  assert.equal(defaultsFocus.activeTipTrigger, false, "initial focus must not land on a tooltip trigger")
}

async function checkShortcutsSheetFocus(page: Page) {
  await page.goto(`${base}/`)
  await waitForSettled(page, "main h1")
  await page.keyboard.press("?")
  const shortcutsDialog = page.getByRole("dialog", { name: "Keyboard shortcuts" })
  await shortcutsDialog.waitFor({ state: "visible", timeout: 10_000 })
  await shortcutsDialog.getByText("Toggle sidebar").waitFor({ state: "visible" })
  const shortcutsFocus = await page.evaluate(() => document.activeElement?.getAttribute("data-slot") ?? null)
  assert.notEqual(shortcutsFocus, "dialog-close", "ShortcutsSheet must not trap initial focus on close button")
  await page.keyboard.press("Escape")
}

async function runViewport(context: BrowserContext, vp: ViewportSpec, violations: string[]) {
  const page = await context.newPage()
  try {
    for (const route of ROUTES) {
      const label = `${vp.name} ${route.id}`
      await page.goto(`${base}${route.url}`)
      await waitForSettled(page, route.readySelector)

      const audit = await auditRenderedPage(page, false)
      for (const [kind, list] of Object.entries(audit)) {
        for (const item of list.slice(0, 5)) {
          violations.push(`[${label}] ${kind}: ${item}`)
        }
      }

      if (route.hasMapSplit && vp.isWideMap) {
        try {
          await checkMapSplit(page, label)
        } catch (error) {
          violations.push(`[${label}] mapSplit: ${error instanceof Error ? error.message : String(error)}`)
        }
      }

      if (route.hasTable && vp.width === 1024) {
        try {
          await checkDesktopTable(page, label)
        } catch (error) {
          violations.push(`[${label}] desktopTable: ${error instanceof Error ? error.message : String(error)}`)
        }
      }

      if (route.isNpcDetail && (vp.width === 1280 || vp.width === 1024)) {
        try {
          await checkNpcCanvasAndInspector(page, label, vp.width === 1280)
        } catch (error) {
          violations.push(`[${label}] npcDetail: ${error instanceof Error ? error.message : String(error)}`)
        }
      }
    }
  } finally {
    await page.close()
  }
}

async function runCoarsePointerCheck(browser: Awaited<ReturnType<typeof chromium.launch>>, violations: string[]) {
  const context = await browser.newContext({
    storageState: state,
    viewport: { width: 390, height: 844 },
    hasTouch: true,
    isMobile: true,
  })
  const page = await context.newPage()
  try {
    for (const url of ["/", "/operations", "/users", "/services/smp"]) {
      await page.goto(`${base}${url}`)
      await waitForSettled(page, "main")
      const isCoarse = await page.evaluate(() => window.matchMedia("(pointer: coarse)").matches)
      assert.equal(isCoarse, true, `expected (pointer: coarse) media query to match on mobile touch context for ${url}`)
      const audit = await auditRenderedPage(page, true)
      for (const item of audit.badControlHeights.slice(0, 5)) {
        violations.push(`[390x844-coarse ${url}] badControlHeights: ${item}`)
      }
    }
  } finally {
    await context.close()
  }
}

const browser = await chromium.launch({ executablePath })
const violations: string[] = []
try {
  for (const vp of VIEWPORTS) {
    const context = await browser.newContext({
      storageState: state,
      viewport: { width: vp.width, height: vp.height },
    })
    try {
      await runViewport(context, vp, violations)
      if (vp.width === 1280) {
        const interactiveChecks: readonly [string, (page: Page) => Promise<void>][] = [
          ["tabFocus", checkTabMouseClickVsKeyboardFocus],
          ["missingService", checkMissingServiceAndSidebar],
          ["dialogueDefaultsFocus", checkDialogueDefaultsFocus],
          ["shortcutsSheetFocus", checkShortcutsSheetFocus],
        ]
        for (const [name, check] of interactiveChecks) {
          const interactivePage = await context.newPage()
          try {
            await check(interactivePage)
          } catch (error) {
            violations.push(`[1280x800 ${name}]: ${error instanceof Error ? error.message : String(error)}`)
          } finally {
            await interactivePage.close()
          }
        }
      }
    } finally {
      await context.close()
    }
  }

  await runCoarsePointerCheck(browser, violations)

  if (violations.length > 0) {
    throw new Error(`Rendered invariant violations (${violations.length}):\n${violations.join("\n")}`)
  }
} finally {
  await browser.close()
}
