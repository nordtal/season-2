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
import { auditRenderedPage } from "./rendered-invariants-audit.ts"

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
    id: "smp-awards",
    url: "/services/smp?tab=settings&file=topic:awards",
    readySelector: '[data-slot="settings-workspace"]',
  },
  {
    id: "smp-duels",
    url: "/services/smp?tab=settings&file=topic:duels",
    readySelector: '[data-slot="plan-view"]',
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

async function waitForSettled(page: Page, selector: string) {
  await page.locator(selector).first().waitFor({ state: "visible", timeout: 15_000 })
  await page.evaluate(() => document.fonts.ready)
  await page.waitForTimeout(150)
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
  const defaultsFocus = await page.evaluate(() => {
    const dialog = document.querySelector('[role="dialog"]')
    const workspace = dialog?.querySelector('[data-slot="settings-workspace"]')
    return {
      openTooltips: document.querySelectorAll('[data-slot="tooltip-content"]').length,
      activeSlot: document.activeElement?.getAttribute("data-slot") ?? null,
      activeTipTrigger: document.activeElement?.hasAttribute("data-tip-trigger") ?? false,
      workspaceBg: workspace ? getComputedStyle(workspace).backgroundColor : null,
      dialogBg: dialog ? getComputedStyle(dialog).backgroundColor : null,
    }
  })
  assert.equal(defaultsFocus.openTooltips, 0, "opening /npcs?tab=defaults must not pop a tooltip over the title")
  assert.notEqual(defaultsFocus.activeSlot, "dialog-close", "initial focus must not land on dialog close button")
  assert.equal(defaultsFocus.activeTipTrigger, false, "initial focus must not land on a tooltip trigger")
  assert.ok(
    defaultsFocus.workspaceBg === "rgba(0, 0, 0, 0)" || defaultsFocus.workspaceBg === defaultsFocus.dialogBg,
    `embedded dialogue defaults workspace must inherit dialog surface (${defaultsFocus.dialogBg}), got ${defaultsFocus.workspaceBg}`,
  )
}

async function checkSidebarFocusContrast(page: Page) {
  await page.goto(`${base}/`)
  await waitForSettled(page, "main h1")
  await page.locator('nav[aria-label="Pages"] a').first().waitFor({ state: "visible" })
  for (let i = 0; i < 12; i++) {
    await page.keyboard.press("Tab")
    if (await page.evaluate(() => document.activeElement?.closest('nav[aria-label="Pages"]') !== null)) break
  }
  const ring = await page.evaluate(() => {
    const active = document.activeElement
    if (!active?.closest('nav[aria-label="Pages"]')) return { found: false as const }
    const shadow = getComputedStyle(active).boxShadow
    const matches = [...shadow.matchAll(/(?:oklch|rgba?|color-mix)\([^)]+(?:\([^)]*\))?[^)]*\)/g)]
    if (matches.length === 0) return { found: true as const, shadow, ratio: 0 }
    const canvas = document.createElement("canvas")
    canvas.width = 1
    canvas.height = 1
    const ctx = canvas.getContext("2d", { willReadFrequently: true })!
    let bestRatio = 0
    for (const match of matches) {
      ctx.clearRect(0, 0, 1, 1)
      ctx.fillStyle = match[0]
      ctx.fillRect(0, 0, 1, 1)
      const [r, g, b, a] = ctx.getImageData(0, 0, 1, 1).data
      const alpha = a / 255
      if (alpha === 0) continue
      const channels = [r, g, b].map((c) => {
        const s = Math.round(c * alpha) / 255
        return s <= 0.04045 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4
      })
      const lum = 0.2126 * channels[0] + 0.7152 * channels[1] + 0.0722 * channels[2]
      bestRatio = Math.max(bestRatio, (lum + 0.05) / 0.05)
    }
    return { found: true as const, shadow, ratio: bestRatio }
  })
  assert.equal(ring.found, true, "Tab navigation must reach a sidebar nav link")
  assert.ok(
    ring.ratio >= 3.0,
    `sidebar focus ring contrast against #000 must be >= 3.0:1, got ${ring.ratio.toFixed(2)}:1 (${ring.shadow})`,
  )
}

async function checkTranslationsHeaderAlignment(page: Page) {
  await page.goto(`${base}/translations`)
  await waitForSettled(page, '[data-slot="translations-list-head"]')
  const bottoms = await page.evaluate(() =>
    [
      '[data-slot="translations-list-head"]',
      '[data-slot="translations-editor-head"]',
      '[data-slot="workspace-preview-head"]',
    ].map((sel) => ({ sel, bottom: document.querySelector(sel)?.getBoundingClientRect().bottom ?? null })),
  )
  const visible = bottoms.filter((entry) => entry.bottom !== null)
  assert.equal(visible.length, 3, `expected all 3 translations pane headers at 1440px, got ${JSON.stringify(bottoms)}`)
  const first = visible[0].bottom!
  for (const entry of visible.slice(1)) {
    assert.ok(
      Math.abs(entry.bottom! - first) <= 1.5,
      `translations pane headers must align: ${JSON.stringify(visible)}`,
    )
  }
}

async function checkCommandPaletteAndPersonPhone(page: Page, violations: string[]) {
  await page.goto(`${base}/`)
  await waitForSettled(page, "main h1")
  await page.keyboard.press("Control+k")
  await page.locator('[data-slot="command-input"]').waitFor({ state: "visible", timeout: 10_000 })
  await page.waitForTimeout(150)

  const drawerGeometry = await page.evaluate(() => {
    const drawer = document.querySelector('[data-slot="drawer-content"]')
    const list = document.querySelector('[data-slot="command-list"]')
    return drawer && list
      ? { drawerHeight: drawer.getBoundingClientRect().height, listHeight: list.getBoundingClientRect().height }
      : null
  })
  assert.ok(drawerGeometry !== null, "mobile command palette must render drawer-content and command-list")
  assert.ok(
    drawerGeometry.listHeight > 400,
    `mobile command-list must fill the drawer instead of capping at 352px, got ${drawerGeometry.listHeight.toFixed(1)}px in ${drawerGeometry.drawerHeight.toFixed(1)}px drawer`,
  )
  const paletteAudit = await auditRenderedPage(page, false)
  for (const item of paletteAudit.badContrasts.slice(0, 5))
    violations.push(`[390x844 commandPalette] badContrasts: ${item}`)
  await page.keyboard.press("Escape")

  await page.goto(`${base}/users`)
  await waitForSettled(page, "main table")
  const firstUserHref = await page.evaluate(
    () => document.querySelector<HTMLAnchorElement>('main table a[href^="/users/"]')?.getAttribute("href") ?? null,
  )
  assert.ok(firstUserHref !== null, "expected at least one person link on /users")
  await page.goto(`${base}${firstUserHref}`)
  await waitForSettled(page, "main h1")
  const editPlaytimeClip = await page.evaluate(() => {
    const button = document.querySelector<HTMLElement>('button[aria-label="Edit playtime"]')
    if (!button) return { found: false as const }
    const stat = button.closest<HTMLElement>('[data-slot="stat"]')
    if (!stat) return { found: true as const, hasStat: false as const }
    const rect = button.getBoundingClientRect()
    const statRect = stat.getBoundingClientRect()
    const main = document.querySelector("main")
    let clippedByAncestor: string | null = null
    for (let cur = button.parentElement; cur && cur !== main; cur = cur.parentElement) {
      const style = getComputedStyle(cur)
      const clipX = style.overflowX === "hidden" || style.overflowX === "clip"
      const clipY = style.overflowY === "hidden" || style.overflowY === "clip"
      if (!clipX && !clipY) continue
      const r = cur.getBoundingClientRect()
      if (
        (clipX && (rect.right > r.right + 0.5 || rect.left < r.left - 0.5)) ||
        (clipY && (rect.bottom > r.bottom + 0.5 || rect.top < r.top - 0.5))
      ) {
        clippedByAncestor = `${cur.tagName.toLowerCase()}.${cur.className} (btn ${rect.left.toFixed(1)}..${rect.right.toFixed(1)} vs ${r.left.toFixed(1)}..${r.right.toFixed(1)})`
        break
      }
    }
    const cx = rect.left + rect.width / 2
    const cy = rect.top + rect.height / 2
    const hit = document.elementFromPoint(cx, cy)
    const clickable = hit !== null && (hit === button || button.contains(hit))
    return {
      found: true as const,
      hasStat: true as const,
      outsideStat: rect.right > statRect.right + 0.5 || rect.left < statRect.left - 0.5,
      clippedByAncestor,
      clickable,
      hitTag: hit?.tagName.toLowerCase() ?? null,
    }
  })
  assert.equal(editPlaytimeClip.found, true, "expected Edit playtime button on person detail")
  assert.equal(editPlaytimeClip.hasStat, true, "expected Edit playtime button inside [data-slot=stat]")
  assert.equal(
    editPlaytimeClip.outsideStat,
    false,
    `Edit playtime button extends outside its Stat column: ${JSON.stringify(editPlaytimeClip)}`,
  )
  assert.equal(
    editPlaytimeClip.clippedByAncestor,
    null,
    `Edit playtime button is clipped by an overflow-hidden ancestor: ${editPlaytimeClip.clippedByAncestor}`,
  )
  assert.equal(
    editPlaytimeClip.clickable,
    true,
    `Edit playtime button centre must hit the button (got ${editPlaytimeClip.hitTag})`,
  )

  await page.goto(`${base}${firstUserHref}?tab=inventories`)
  await waitForSettled(page, '[role="tabpanel"][data-state="active"]')
  const invAudit = await auditRenderedPage(page, false)
  for (const [kind, list] of Object.entries(invAudit)) {
    for (const item of list.slice(0, 5)) violations.push(`[390x844 personInventories] ${kind}: ${item}`)
  }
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
      if (vp.width === 1440) {
        const widePage = await context.newPage()
        try {
          await checkTranslationsHeaderAlignment(widePage)
        } catch (error) {
          violations.push(
            `[1440x900 translationsHeaderAlignment]: ${error instanceof Error ? error.message : String(error)}`,
          )
        } finally {
          await widePage.close()
        }
      }
      if (vp.width === 1280) {
        const interactiveChecks: readonly [string, (page: Page) => Promise<void>][] = [
          ["tabFocus", checkTabMouseClickVsKeyboardFocus],
          ["missingService", checkMissingServiceAndSidebar],
          ["dialogueDefaultsFocus", checkDialogueDefaultsFocus],
          ["shortcutsSheetFocus", checkShortcutsSheetFocus],
          ["sidebarFocusContrast", checkSidebarFocusContrast],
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
      if (vp.width === 390) {
        const phonePage = await context.newPage()
        try {
          await checkCommandPaletteAndPersonPhone(phonePage, violations)
        } catch (error) {
          violations.push(`[390x844 phoneDeepChecks]: ${error instanceof Error ? error.message : String(error)}`)
        } finally {
          await phonePage.close()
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
