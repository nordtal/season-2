import type { GlyphInfo, MessageArg, TranslationBlock } from "@/lib/api"
import type { Format, Run } from "@/lib/rich-text"
import { cn } from "@/lib/utils"
import { Hint } from "@/components/steward/status"
import { BlockChip } from "@/components/steward/message-editor/block-chip"
import { parseBlockRef } from "@/components/steward/message-editor/block-utils"
import type { Fill } from "@/components/steward/message-editor/examples"
import { PlaceholderChip, rawChip } from "@/components/steward/message-editor/parts"
import { BlockLink, Glyph } from "@/components/steward/message-editor/preview"
import { ValueFormatChip } from "@/components/steward/message-editor/value-format-chip"
import { marksOf, textStyle } from "@/components/steward/message-editor/visual-dom"

/** The key a building block reference names. */
const BLOCK_REFERENCE = /^\{@([^\s,}]+)/

/** Renders one run inside `VisualEditor` with selection state, styles and interactive chips. */
export function RunView({
  index,
  offset,
  selected,
  run,
  format,
  args,
  kinds,
  blocks,
  glyphs,
  fill,
  language,
  disabled,
  openChipOffset,
  onOpenChipConsumed,
  onSelect,
  onResume,
  onFormat,
  onUpdateBlock,
  onRemoveRun,
}: {
  index: number
  offset: number
  selected: boolean
  run: Run
  format: Format
  args: MessageArg[]
  kinds: Record<string, string[]>
  blocks: readonly TranslationBlock[]
  glyphs: GlyphInfo[]
  fill: Fill
  language: string
  disabled?: boolean
  openChipOffset: number | null
  onOpenChipConsumed: () => void
  onSelect: (at: number) => void
  onResume: (at: number) => void
  onFormat: (index: number, at: number, kind: string, value: string | undefined) => void
  onUpdateBlock: (runAt: number, nextSource: string) => void
  onRemoveRun: (runAt: number, offsetAt: number) => void
}) {
  const marks = marksOf(run.style, format)
  const styled = { ...textStyle(run.style, format), ...marks }
  switch (run.kind) {
    case "text": {
      return (
        <span data-run={index} style={styled}>
          {run.text}
        </span>
      )
    }
    case "placeholder": {
      const arg = args.find((candidate) => candidate.name === run.name)
      const kind = arg?.kind
      const styles = kind ? kinds[kind] : undefined
      if (kind && styles?.length && !disabled) {
        const after = offset + 1
        return (
          <span data-run={index} contentEditable={false} style={styled}>
            <ValueFormatChip
              name={run.name}
              kind={kind}
              value={run.s}
              styles={styles}
              fill={fill}
              selected={selected}
              onSelect={() => onSelect(offset)}
              onChange={(value) => onFormat(index, after, kind, value)}
              onResume={() => onResume(after)}
            />
          </span>
        )
      }
      return (
        <Hint tip={fill(run.name, run.s)}>
          <span
            data-run={index}
            contentEditable={false}
            style={styled}
            onClick={() => {
              if (!disabled && (document.getSelection()?.isCollapsed ?? true)) onSelect(offset)
            }}
          >
            <PlaceholderChip
              name={run.s ? `${run.name} ${run.s}` : run.name}
              global={arg?.global}
              selected={selected}
            />
          </span>
        </Hint>
      )
    }
    case "glyph":
      return (
        <span
          data-run={index}
          contentEditable={false}
          data-chip-selected={selected || undefined}
          className={cn(selected && "rounded-sm bg-primary/25 ring-2 ring-primary/50")}
          style={marks}
        >
          <Glyph name={run.name} glyphs={glyphs} />
        </span>
      )
    case "break":
      return (
        <span data-run={index} contentEditable={false}>
          <span aria-hidden className="text-inline opacity-40 select-none">
            {"↵"}
          </span>
          <br />
        </span>
      )
    case "raw": {
      if (parseBlockRef(run.source)) {
        return (
          <span data-run={index} contentEditable={false} style={styled}>
            <BlockChip
              source={run.source}
              blocks={blocks}
              args={args}
              language={language}
              disabled={disabled}
              selected={selected}
              openInitially={openChipOffset === offset}
              onOpenConsumed={onOpenChipConsumed}
              onSelect={() => onSelect(offset)}
              onUpdate={(nextSource) => onUpdateBlock(index, nextSource)}
              onRemove={() => onRemoveRun(index, offset)}
            />
          </span>
        )
      }
      const chip = rawChip(run.source, selected)
      return (
        <span
          data-run={index}
          contentEditable={false}
          data-chip-selected={selected || undefined}
          className={cn(
            chip ? undefined : "rounded-sm bg-muted px-1 font-mono text-inline text-muted-foreground",
            !chip && selected && "bg-primary/25 ring-2 ring-primary/50",
          )}
          style={chip ? styled : { textShadow: "none" }}
        >
          {chip ?? <BlockLink block={BLOCK_REFERENCE.exec(run.source)?.[1]}>{run.source}</BlockLink>}
        </span>
      )
    }
    default: {
      const exhaustive: never = run
      throw new Error(`unreachable run kind: ${JSON.stringify(exhaustive)}`)
    }
  }
}
