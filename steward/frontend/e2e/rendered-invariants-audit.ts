/** DOM geometry, contrast, line-height, container nesting, and icon sizing audit evaluated inside a Playwright page. */
import type { Page } from "playwright-core"

export type PageAuditResult = {
  overflows: string[]
  clippedToolbars: string[]
  badControlHeights: string[]
  badContrasts: string[]
  badLineHeights: string[]
  nestedBorders: string[]
  badIcons: string[]
}

/** Evaluates DOM geometry and computed-style invariants inside the rendered page. */
export async function auditRenderedPage(page: Page, coarse: boolean): Promise<PageAuditResult> {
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
    for (const tableWrap of document.querySelectorAll('[data-slot="table-container"]')) {
      if (!h.isVisible(tableWrap)) continue
      const diff = tableWrap.scrollWidth - tableWrap.clientWidth
      if (diff > 1) {
        overflows.push(`table overflow at ${window.innerWidth}px by ${Math.round(diff)}px: ${h.describe(tableWrap)}`)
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

    const controlSelector =
      'button[data-slot="button"], input[data-slot="input"], [data-slot="select-trigger"], [data-slot="input-group"]:not(:has(textarea, [contenteditable="true"], [data-align="block-end"], [data-align="block-start"]))'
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
