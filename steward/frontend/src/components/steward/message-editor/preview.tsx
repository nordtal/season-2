import { Hint } from "@/components/steward/status"
import { createContext, use, useEffect, useState } from "react"
import type { CSSProperties, ReactNode } from "react"
import { CaretDownIcon } from "@/components/ui/icons"
import { StewardMark } from "@/app/steward-mark"
import { TERM_ICON } from "@/components/steward/term-icons"
import { cn } from "@/lib/utils"

import type { GlyphInfo, MessageSurface } from "@/lib/api"
import { colourOf, gradientAt, plainText, shadowOf } from "@/lib/rich-text"
import type { Run, Style } from "@/lib/rich-text"
import { t } from "@/lib/texts"
import type { Fill } from "@/components/steward/message-editor/examples"

export type Tones = Record<string, string>

/** Minecraft draws its font eight pixels tall. At GUI scale 2 that is sixteen CSS pixels. */
const SCALE = 2

/**
 * Where the game wraps a line, in its own pixels: chat at its full width, floating text at its default width.
 */
const CHAT_WRAP = 320
const HOLOGRAM_WRAP = 200

/** A hover text wraps at half the screen and never narrower than this. */
const HOVER_WRAP = 200

/**
 * A screen wraps 50 pixels short of its width. Here the width is a 1920 pixel window at GUI scale 2, and a preview
 * narrower than that is the screen, so a wrapped line also wraps at its edge.
 */
export const SCREEN_WRAP = 960 - 50

export const MINECRAFT_FONT: CSSProperties = {
  fontSize: 8 * SCALE,
  lineHeight: `${9 * SCALE + 2}px`,
  letterSpacing: 0,
  fontVariantLigatures: "none",
}

type McProps = {
  runs: Run[]
  fill: Fill
  glyphs: GlyphInfo[]
  tones: Tones
  base?: string
  shadow?: boolean
  scale?: number
}

/**
 * Each line is a block of its own that keeps its spaces. A place that draws one line however long never wraps; one
 * that wraps does so at `wrap` or at its container's edge, whichever is nearer.
 */
export function MinecraftText({
  runs,
  fill,
  glyphs,
  tones,
  base = "#FFFFFF",
  shadow = true,
  scale = SCALE,
  wrap,
}: McProps & { wrap?: number }) {
  const gradients = gradientPositions(runs, fill)
  const lines: number[][] = [[]]
  runs.forEach((run, index) => (run.kind === "break" ? lines.push([]) : lines.at(-1)!.push(index)))
  return (
    <>
      {lines.map((line, number) => (
        <span
          key={number}
          data-slot="mc-line"
          className="font-game"
          style={{
            display: "block",
            whiteSpace: wrap === undefined ? "pre" : "pre-wrap",
            overflowWrap: wrap === undefined ? undefined : "anywhere",
            maxWidth: wrap === undefined ? undefined : wrap * scale,
          }}
        >
          {line.length === 0 ? "\u200b" : null}
          {line.map((index) => {
            const run = runs[index]
            const drawn = (
              <McRun
                key={index}
                run={run}
                fill={fill}
                glyphs={glyphs}
                tones={tones}
                base={base}
                shadow={shadow}
                scale={scale}
                gradient={gradients[index]}
              />
            )
            return run.style.hover ? (
              <HoverTip
                key={index}
                tip={
                  <MinecraftText
                    runs={run.style.hover}
                    fill={fill}
                    glyphs={glyphs}
                    tones={tones}
                    scale={scale}
                    wrap={HOVER_WRAP}
                  />
                }
              >
                {drawn}
              </HoverTip>
            ) : (
              drawn
            )
          })}
        </span>
      ))}
    </>
  )
}

function gradientPositions(runs: Run[], fill: Fill): ({ start: number; total: number } | undefined)[] {
  const out: ({ start: number; total: number } | undefined)[] = runs.map(() => undefined)
  let index = 0
  while (index < runs.length) {
    const colours = runs[index].style.gradient
    if (!colours) {
      index += 1
      continue
    }
    let end = index
    const key = JSON.stringify(colours)
    while (end < runs.length && JSON.stringify(runs[end].style.gradient) === key) end += 1
    const lengths = runs.slice(index, end).map((run) => visible(run, fill).length)
    const total = lengths.reduce((sum, length) => sum + length, 0)
    let start = 0
    for (let at = index; at < end; at += 1) {
      out[at] = { start, total }
      start += lengths[at - index]
    }
    index = end
  }
  return out
}

function visible(run: Run, fill: Fill): string {
  return run.kind === "text" ? run.text : run.kind === "placeholder" ? fill(run.name, run.s) : ""
}

/** Returns the action that opens a building block by its key, or undefined where the page holds no such block. */
export const OpenBlock = createContext<(key: string) => (() => void) | undefined>(() => undefined)

/** A building block's words, which open the block on a click where the page can open it. */
export function BlockLink({ block, children }: { block: string | undefined; children: ReactNode }) {
  const opener = use(OpenBlock)
  const open = block === undefined ? undefined : opener(block)
  if (!open) return children
  return (
    <Hint tip={t("steward.texts.open-block")}>
      <button type="button" onClick={open} className="cursor-pointer underline decoration-dotted underline-offset-2">
        {children}
      </button>
    </Hint>
  )
}

function McRun({
  run,
  fill,
  glyphs,
  tones,
  base,
  shadow,
  scale,
  gradient,
}: Omit<McProps, "runs"> & {
  run: Run
  base: string
  shadow: boolean
  scale: number
  gradient?: { start: number; total: number }
}) {
  const style = run.style
  if (run.kind === "break" || run.kind === "raw") return null
  if (run.kind === "glyph") return <Glyph name={run.name} glyphs={glyphs} scale={scale} />
  const text = visible(run, fill)
  const decoration = decorationStyle(style)
  const block = run.kind === "text" ? run.block : undefined
  if (style.gradient && gradient) {
    const colours = style.gradient
    return (
      <BlockLink block={block}>
        <span style={decoration}>
          {Array.from(text).map((char, at) => {
            const colour = gradientAt(colours, gradient.total <= 1 ? 0 : (gradient.start + at) / (gradient.total - 1))
            return (
              <span key={at} style={{ color: colour, textShadow: shadow ? shadowCss(colour, scale) : undefined }}>
                {style.obfuscated ? <Obfuscated text={char} /> : char}
              </span>
            )
          })}
        </span>
      </BlockLink>
    )
  }
  const colour = colourOf(style, tones, base)
  return (
    <BlockLink block={block}>
      <span style={{ ...decoration, color: colour, textShadow: shadow ? shadowCss(colour, scale) : undefined }}>
        {style.obfuscated ? <Obfuscated text={text} /> : text}
      </span>
    </BlockLink>
  )
}

function shadowCss(colour: string, scale: number): string {
  return `${scale / 2 + 0.5}px ${scale / 2 + 0.5}px 0 ${shadowOf(colour)}`
}

function decorationStyle(style: Style): CSSProperties {
  const lines = [style.underlined && "underline", style.strikethrough && "line-through"].filter(Boolean).join(" ")
  return {
    fontWeight: style.bold ? 700 : undefined,
    fontStyle: style.italic ? "italic" : undefined,
    textDecorationLine: lines || undefined,
    textDecorationThickness: lines ? 2 : undefined,
    textUnderlineOffset: lines ? 2 : undefined,
    fontSynthesis: "weight style",
  }
}

const NOISE = "ABCDEFGHJKLMNOPQRSTUVWXYZabdefghkmnopqrstuwxyz0123456789#$%&?"

function Obfuscated({ text }: { text: string }) {
  const [tick, setTick] = useState(0)
  useEffect(() => {
    const timer = window.setInterval(() => setTick((value) => value + 1), 90)
    return () => window.clearInterval(timer)
  }, [])
  return (
    <>
      {Array.from(text)
        .map((char, at) => (char === " " ? " " : NOISE[(at * 7 + tick * 13 + char.charCodeAt(0)) % NOISE.length]))
        .join("")}
    </>
  )
}

/**
 * The page's reset caps an image's width at its container's, which squeezed a wide glyph like the logo. This image has no cap.
 */
export function Glyph({
  name,
  glyphs,
  scale = SCALE,
  className,
}: {
  name: string
  glyphs: GlyphInfo[]
  scale?: number
  className?: string
}) {
  const glyph = glyphs.find((candidate) => candidate.name === name)
  if (!glyph) {
    return (
      <span
        className={cn("inline-block border border-dashed border-current px-0.5 align-middle text-[0.6em]", className)}
      >
        {name}
      </span>
    )
  }
  return (
    <img
      src={`/glyphs/${glyph.image}`}
      alt={name}
      className={cn("inline-block", className)}
      style={{
        height: glyph.height * scale,
        width: "auto",
        maxWidth: "none",
        flex: "none",
        verticalAlign: (glyph.ascent - glyph.height) * scale,
        imageRendering: "pixelated",
        marginInline: scale / 2,
      }}
    />
  )
}

export function GlyphTile({ glyph, className }: { glyph: GlyphInfo; className?: string }) {
  return (
    <img
      src={`/glyphs/${glyph.image}`}
      alt=""
      className={cn("size-10 object-contain", className)}
      style={{ imageRendering: "pixelated", maxWidth: "none" }}
    />
  )
}

export function McTooltip({ children, className }: { children: ReactNode; className?: string }) {
  return (
    <span
      className={cn("inline-block rounded-[2px] px-2 py-1 text-left font-game", className)}
      style={{
        background: "#100010F0",
        boxShadow: "inset 0 0 0 2px #100010F0, inset 0 0 0 4px #5000FF50, 0 0 0 2px #100010F0",
        ...MINECRAFT_FONT,
      }}
    >
      {children}
    </span>
  )
}

function HoverTip({ tip, children }: { tip: ReactNode; children: ReactNode }) {
  const [open, setOpen] = useState(false)
  return (
    <span
      className="relative cursor-help"
      onMouseEnter={() => setOpen(true)}
      onMouseLeave={() => setOpen(false)}
      onClick={() => setOpen((value) => !value)}
    >
      {children}
      {open ? (
        <span className="absolute bottom-full left-0 z-20 mb-1 w-max">
          <McTooltip>{tip}</McTooltip>
        </span>
      ) : null}
    </span>
  )
}

const SKY = "linear-gradient(180deg, #6b8cc4 0%, #9db8e3 55%, #5f8a3a 55.5%, #4b6e2c 70%, #3b2a1d 70.5%, #2e2117 100%)"

const ONE_LINE = new Set(["TITLE", "SUBTITLE", "ACTION_BAR", "BOSS_BAR"])

/** A title or a bar holds one line, so the game draws each line break there as a space. */
function oneLine(runs: Run[]): Run[] {
  return runs.map((run): Run => (run.kind === "break" ? { kind: "text", text: " ", style: run.style } : run))
}

type PreviewProps = {
  runs: Run[]
  shown: string | undefined
  surface: MessageSurface | undefined
  fill: Fill
  glyphs: GlyphInfo[]
  tones: Tones
  /** Whether the text is the server's answer, which Steward shows as a toast. */
  answer?: boolean
  /** A title's subtitle, drawn under it. */
  subtitle?: Run[]
  className?: string
}

export function Preview({
  runs,
  shown,
  surface,
  fill,
  glyphs,
  tones,
  answer = false,
  subtitle,
  className,
}: PreviewProps) {
  if (shown === undefined || (surface !== "GAME" && surface !== "DISCORD")) {
    return (
      <PagePreview
        runs={runs}
        fill={fill}
        frame={shown === "PUSH" ? "push" : answer ? "toast" : "page"}
        className={className}
      />
    )
  }
  if (surface === "DISCORD") {
    return <DiscordPreview runs={runs} shown={shown} fill={fill} className={className} />
  }
  const drawn = ONE_LINE.has(shown) ? oneLine(runs) : runs
  const text = ({
    base = "#FFFFFF",
    scale = SCALE,
    wrap,
    of = drawn,
  }: { base?: string; scale?: number; wrap?: number; of?: Run[] } = {}) => (
    <MinecraftText runs={of} fill={fill} glyphs={glyphs} tones={tones} base={base} scale={scale} wrap={wrap} />
  )
  // A line that the game draws however long runs past the preview's edge, so the scene scrolls and does not cut it.
  const scene = (children: ReactNode, background = SKY) => (
    <div
      className={cn("relative flex min-h-36 w-full overflow-x-auto overflow-y-hidden rounded-md font-game", className)}
      style={{ background, ...MINECRAFT_FONT }}
    >
      {children}
    </div>
  )
  switch (shown) {
    case "TITLE":
    case "SUBTITLE": {
      const title = shown === "TITLE"
      return scene(
        <div
          className="flex w-max min-w-full shrink-0 flex-col items-center justify-center gap-2 px-3 text-center"
          style={{ background: "rgba(0,0,0,0.15)" }}
        >
          <div style={{ fontSize: 8 * (title ? 4 : 2), lineHeight: `${9 * (title ? 4 : 2) + 2}px` }}>
            {text({ scale: title ? 4 : 2 })}
          </div>
          {subtitle ? (
            <div style={{ fontSize: 16, lineHeight: "20px" }}>{text({ scale: 2, of: oneLine(subtitle) })}</div>
          ) : null}
        </div>,
      )
    }
    case "ACTION_BAR":
      return scene(
        <div className="mt-auto flex w-max min-w-full shrink-0 flex-col items-center gap-2 px-3 pb-3 text-center">
          <div>{text()}</div>
          <Hotbar />
        </div>,
      )
    case "BOSS_BAR":
      return scene(
        <div className="flex w-max min-w-full shrink-0 flex-col items-center gap-1 px-3 pt-3 text-center">
          <div>{text()}</div>
          <div
            className="h-2.5 w-full max-w-[364px] rounded-[1px]"
            style={{ background: "#4a2a64", boxShadow: "inset 0 0 0 1px #1d0f28" }}
          >
            <div className="h-full w-2/3" style={{ background: "#c05bf0" }} />
          </div>
        </div>,
      )
    case "TAB_LIST":
      return scene(
        <div className="flex w-full justify-center-safe px-3 pt-3">
          <div
            className="flex w-full flex-col items-center-safe gap-1 px-2 py-1 text-center"
            style={{ background: "rgba(0,0,0,0.5)" }}
          >
            <div className="max-w-full">{text({ wrap: SCREEN_WRAP })}</div>
          </div>
        </div>,
      )
    case "GUI":
      return scene(
        <div className="flex w-full items-center justify-center-safe p-3" style={{ background: "rgba(16,16,16,0.75)" }}>
          <McTooltip className="max-w-full">{text({ wrap: SCREEN_WRAP })}</McTooltip>
        </div>,
      )
    case "HOLOGRAM":
      return scene(
        <div className="flex w-full items-center justify-center-safe p-3 text-center">
          <span className="px-1" style={{ background: "rgba(0,0,0,0.25)" }}>
            {text({ wrap: HOLOGRAM_WRAP })}
          </span>
        </div>,
      )
    case "KICK_SCREEN":
      return scene(
        <div className="flex w-full items-center justify-center-safe p-3 text-center">
          <div className="max-w-full">{text({ wrap: SCREEN_WRAP })}</div>
        </div>,
        "#1f1a14",
      )
    case "SERVER_LIST":
      return scene(
        <div className="flex w-full items-center justify-center-safe p-3">
          <div className="flex w-full max-w-[610px] gap-2 p-1" style={{ boxShadow: "inset 0 0 0 2px #808080" }}>
            <div className="size-16 shrink-0 rounded-[2px]" style={{ background: "var(--brand)" }} />
            <div className="min-w-0 flex-1 overflow-x-auto">{text({ base: "#AAAAAA" })}</div>
          </div>
        </div>,
        "#1f1a14",
      )
    default:
      return scene(
        <div className="mt-auto w-full p-2 pb-6">
          <div className="w-fit max-w-full px-1 py-0.5" style={{ background: "rgba(0,0,0,0.5)" }}>
            {text({ wrap: CHAT_WRAP })}
          </div>
        </div>,
      )
  }
}

function Hotbar() {
  return (
    <div className="grid grid-cols-9 gap-0" style={{ boxShadow: "0 0 0 2px #000" }}>
      {Array.from({ length: 9 }, (_, slot) => (
        <span key={slot} className="size-8" style={{ background: "#8b8b8b80", boxShadow: "inset 0 0 0 2px #373737" }} />
      ))}
    </div>
  )
}

export function DiscordRuns({ runs, fill }: { runs: Run[]; fill: Fill }) {
  return (
    <>
      {runs.map((run, index) => {
        if (run.kind === "break") return <br key={index} />
        if (run.kind === "raw" || run.kind === "glyph") return null
        const style = run.style
        const value = run.kind === "text" ? run.text : fill(run.name, run.s)
        const mention = run.kind === "placeholder" && value.startsWith("@")
        let node: ReactNode = (
          <span
            key={index}
            className={cn(
              style.bold && "font-semibold",
              style.italic && "italic",
              style.underlined && "underline",
              style.strikethrough && "line-through",
              mention && "rounded-[3px] px-0.5 font-medium",
              // An address is one word to the line breaker, so a narrow column breaks it, framing each piece.
              style.code && "box-decoration-clone rounded-[4px] px-1 py-0.5 font-mono text-[0.85em] wrap-anywhere",
            )}
            style={{
              ...(mention ? { background: "rgba(88,101,242,0.3)", color: "#c9cdfb" } : {}),
              ...(style.code ? { background: "#2b2d31", border: "1px solid #1e1f22" } : {}),
            }}
          >
            {value}
          </span>
        )
        if (run.kind === "text" && run.block) {
          node = (
            <BlockLink key={index} block={run.block}>
              {node}
            </BlockLink>
          )
        }
        if (style.click?.action === "open_url") {
          node = (
            <span key={index} style={{ color: "#00a8fc" }} className="hover:underline">
              {node}
            </span>
          )
        }
        return node
      })}
    </>
  )
}

function author(children: ReactNode) {
  return (
    <div className="flex gap-3">
      <StewardMark round className="size-10 shrink-0" />
      <div className="min-w-0 flex-1">
        <span className="font-medium text-white">Nordtal</span>
        {children}
      </div>
    </div>
  )
}

/** A button as Discord draws it: blurple for the bot's own, grey for a link. */
export function DiscordButton({ children, link = false }: { children: ReactNode; link?: boolean }) {
  return (
    <span
      className="inline-flex min-h-8 items-center gap-1.5 rounded-[8px] px-4 py-1 text-sm font-medium text-white"
      style={{ background: link ? "#4e5058" : "#5865f2" }}
    >
      {children}
    </span>
  )
}

/** A closed select as Discord draws it, showing its placeholder. */
export function DiscordSelect({ children, className }: { children: ReactNode; className?: string }) {
  return (
    <div
      className={cn("flex h-10 max-w-[400px] items-center justify-between rounded-[4px] px-3 text-sm", className)}
      style={{ background: "#1e1f22", color: "#949ba4" }}
    >
      <span className="truncate">{children}</span>
      <CaretDownIcon aria-hidden className="size-3 shrink-0" />
    </div>
  )
}

function DiscordSurface({ children, className }: { children: ReactNode; className?: string }) {
  return (
    <div
      data-slot="discord-preview"
      className={cn("flex w-full flex-col gap-2 rounded-md p-4 text-[15px] leading-[1.375]", className)}
      style={{ background: "#313338", color: "#dbdee1" }}
    >
      {children}
    </div>
  )
}

/** A message of the bot as Discord draws it in a channel, under the bot's mark and name. */
export function DiscordMessage({ children, className }: { children: ReactNode; className?: string }) {
  return <DiscordSurface className={className}>{author(children)}</DiscordSurface>
}

/** A modal as Discord draws it over the channel. */
export function DiscordModal({ children, className }: { children: ReactNode; className?: string }) {
  return (
    <DiscordSurface className={className}>
      <div
        className="mx-auto flex w-full max-w-[440px] flex-col gap-4 rounded-md p-4"
        style={{ background: "#2b2d31" }}
      >
        {children}
      </div>
    </DiscordSurface>
  )
}

function DiscordPreview({
  runs,
  shown,
  fill,
  className,
}: {
  runs: Run[]
  shown: string
  fill: Fill
  className?: string
}) {
  const body = <DiscordRuns runs={runs} fill={fill} />
  const surface = (children: ReactNode) => <DiscordSurface className={className}>{children}</DiscordSurface>
  switch (shown) {
    case "DISCORD_EMBED":
    case "DISCORD_EMBED_HEADING": {
      const title = shown === "DISCORD_EMBED_HEADING"
      return surface(
        author(
          <div
            className="mt-1 max-w-[432px] rounded-[4px] border-l-4 py-2 pr-4 pl-3"
            style={{ background: "#2b2d31", borderColor: "var(--brand)" }}
          >
            {title ? (
              <div className="font-semibold text-white">{body}</div>
            ) : (
              <div className="text-sm whitespace-pre-wrap">{body}</div>
            )}
          </div>,
        ),
      )
    }
    case "DISCORD_BUTTON":
      return surface(
        author(
          <div className="mt-2 flex flex-wrap gap-2">
            <DiscordButton>{body}</DiscordButton>
          </div>,
        ),
      )
    case "DISCORD_MODAL":
      return (
        <DiscordModal className={className}>
          <div className="text-xl font-semibold text-white">{body}</div>
          <div className="h-10 rounded-[3px]" style={{ background: "#1e1f22" }} />
        </DiscordModal>
      )
    case "DISCORD_SELECT":
      return surface(author(<DiscordSelect className="mt-2">{body}</DiscordSelect>))
    case "DISCORD_CHANNEL":
      return surface(
        <div className="w-full max-w-60 rounded-[4px] p-2" style={{ background: "#2b2d31" }}>
          <div
            className="flex items-center gap-1.5 rounded-[4px] px-2 py-1.5"
            style={{ background: "#404249", color: "#ffffff" }}
          >
            <TERM_ICON.textChannel aria-hidden className="size-3 shrink-0" style={{ color: "#80848e" }} />
            <span className="truncate">{plainText(runs, fill).toLowerCase().replace(/\s+/g, "-")}</span>
          </div>
        </div>,
      )
    case "DISCORD_COMMAND":
      return surface(
        <div className="rounded-[4px] p-2" style={{ background: "#2b2d31" }}>
          <span className="text-white">/nordtal</span> <span style={{ color: "#949ba4" }}>{body}</span>
        </div>,
      )
    default:
      return surface(author(<div className="whitespace-pre-wrap">{body}</div>))
  }
}

function PagePreview({
  runs,
  fill,
  frame,
  className,
}: {
  runs: Run[]
  fill: Fill
  frame: "page" | "toast" | "push"
  className?: string
}) {
  const text = (
    <span className="break-words whitespace-pre-wrap">
      {runs.map((run, index) =>
        run.kind === "text" && run.block ? (
          <BlockLink key={index} block={run.block}>
            {run.text}
          </BlockLink>
        ) : (
          plainText([run], fill)
        ),
      )}
    </span>
  )
  if (frame === "page") {
    return (
      <div
        data-frame="page"
        className={cn("w-full rounded-md border bg-card p-3 text-sm text-card-foreground", className)}
      >
        {text}
      </div>
    )
  }
  if (frame === "toast") {
    // As the Toaster draws one, on the page's muted ground.
    return (
      <div data-frame="toast" className={cn("flex w-full justify-end rounded-md bg-muted p-3", className)}>
        <div className="w-full max-w-sm rounded-(--radius) border bg-popover p-4 text-sm text-popover-foreground shadow-lg">
          {text}
        </div>
      </div>
    )
  }
  return (
    <div data-frame="push" className={cn("flex w-full justify-center rounded-md bg-muted p-3", className)}>
      <div className="flex w-full max-w-sm gap-3 rounded-lg border bg-popover p-3 text-sm text-popover-foreground shadow-sm">
        <span
          className="flex size-8 shrink-0 items-center justify-center rounded-md text-white"
          style={{ background: "var(--brand)" }}
        >
          <TERM_ICON.alert aria-hidden className="size-3" />
        </span>
        <div className="min-w-0 flex-1">
          <div className="text-xs text-muted-foreground">Nordtal Steward</div>
          {text}
        </div>
      </div>
    </div>
  )
}
