import { ArrowCounterClockwiseIcon } from "@/components/ui/icons"
import { useMemo } from "react"
import type { ReactNode } from "react"
import { cn, type CSSVars } from "@/lib/utils"

import type { ConfigDocument, ConfigEntry } from "@/lib/api"
import { useConfig, useSaveConfig } from "@/lib/queries"
import { configLeafMatches, configTree, type ConfigLeafValue } from "@/lib/settings-tree"
import { Control, EnvironmentOverriddenBadge, type Draft, draftText } from "@/components/steward/configuration"
import { FixedPlace } from "@/components/steward/game-groups/places"
import { type DraftValue, type GroupSave, noticeOf, SaveDraft, useGroupDraft } from "@/components/steward/group-draft"
import { explanationOf } from "@/components/steward/config-controls"
import { BreachContext } from "@/components/steward/breach-context"
import { customEditor } from "@/components/steward/config-editors"
import type { PairedBlocks } from "@/components/steward/paired-blocks"
import { Failure, QueryState } from "@/components/steward/query-state"
import { Button } from "@/components/ui/button"
import { Label } from "@/components/ui/label"
import { FieldLabelIcon } from "@/components/steward/term-icons"
import {
  DraftDot,
  type FileItem,
  type Highlight,
  LIT,
  type Target,
  TreeView,
  useLanding,
} from "@/components/steward/settings-view"
import { t } from "@/lib/texts"

export function ConfigFile({ item, target }: { item: FileItem; target: Target | null }) {
  const document = useConfig(item.location.path)
  return (
    <QueryState query={document} rows={8}>
      {(read) => {
        const Editor = customEditor(item.editor, read) ?? ConfigForm
        return <Editor file={item.id} document={read} target={target} />
      }}
    </QueryState>
  )
}

function ConfigForm({ file, document, target }: { file: string; document: ConfigDocument; target: Target | null }) {
  return <DraftForm file={file} document={document} target={target} save={useSaveConfig(document.path)} />
}

/** A file's settings as a tree of fields. `save` writes them to wherever the file lives. */
export function DraftForm({
  file,
  document,
  target,
  save: mutation,
  notice = noticeOf(document),
}: {
  file: string
  document: ConfigDocument
  target: Target | null
  save: GroupSave
  /** The line above the fields; a group's own state by default. */
  notice?: string | null
}) {
  const { draft, changes, count, invalid, breachAt, set, submit, discard, save } = useGroupDraft(
    file,
    document,
    mutation,
  )
  const nodes = useMemo(() => configTree(document.entries), [document.entries])
  const draftIds = useMemo(() => new Set(Object.keys(changes)), [changes])
  const writable = document.writable

  const field = (entry: ConfigEntry, highlight: Highlight | null, layout: FieldLayout = "full") => (
    <SettingField
      key={entry.path}
      entry={entry}
      layout={layout}
      writable={writable}
      afterRestart={!document.live}
      draft={draft}
      dirty={draftIds.has(entry.path)}
      highlight={highlight && highlight.id === entry.path ? highlight : null}
      onChange={(value) => set(entry.path, value)}
      onUndo={() => set(entry.path, undefined)}
    />
  )

  return (
    <BreachContext value={breachAt}>
      <TreeView<ConfigLeafValue>
        file={file}
        nodes={nodes}
        draftIds={draftIds}
        matches={configLeafMatches}
        notice={notice}
        target={target}
        above={save.error ? <Failure error={save.error} write /> : null}
        renderLeaf={(leaf, highlight) =>
          leaf.value.kind === "entry" ? (
            field(leaf.value.entry, highlight)
          ) : leaf.value.kind === "place" ? (
            <PlaceField
              map={leaf.value.map}
              fields={leaf.value.fields}
              writable={writable}
              afterRestart={!document.live}
              draft={draft}
              dirty={leaf.ids.some((id) => draftIds.has(id))}
              highlight={highlight}
              onChange={(path, value) => set(path, value)}
              onUndo={() => leaf.ids.forEach((id) => set(id, undefined))}
            />
          ) : leaf.value.kind === "run" ? (
            // A column is wide enough for a whole `#rrggbb` in the mono face beside its swatch and eye button.
            <div className="grid grid-cols-[repeat(auto-fill,minmax(12rem,1fr))] gap-4">
              {leaf.value.entries.map((entry) => (
                <div key={entry.path}>{field(entry, highlight, "compact")}</div>
              ))}
            </div>
          ) : (
            <PairedRows
              pair={leaf.value.pair}
              field={(entry, block) => field({ ...entry, label: `${block} ${entry.label}` }, highlight, "cell")}
            />
          )
        }
        save={
          <SaveDraft
            count={count}
            invalid={invalid}
            writable={writable}
            pending={save.isPending}
            onSave={submit}
            onDiscard={discard}
          />
        }
      />
    </BreachContext>
  )
}

/**
 * `compact` sits beside other fields and drops the explanation. `cell` is half of a paired row.
 */
export type FieldLayout = "full" | "compact" | "cell"

/** A setting's name, the marks of its state and its undo, above its control. */
function FieldHead({
  entry,
  label,
  layout,
  overridden,
  afterRestart,
  dirty,
  onUndo,
}: {
  entry: ConfigEntry
  /** The element the name labels; none for a setting drawn as a tile, whose button carries the name. */
  label?: string
  layout: FieldLayout
  overridden: boolean
  afterRestart?: boolean
  dirty: boolean
  onUndo: () => void
}) {
  const name = (
    <>
      <FieldLabelIcon fieldKey={entry.key} className="size-4 shrink-0 text-muted-foreground" />
      {entry.label}
    </>
  )
  return (
    <div className={cn("flex flex-wrap items-center gap-x-2 gap-y-1", layout !== "cell" && "min-h-6")}>
      {label === undefined ? (
        <span className="flex min-w-0 items-center gap-1.5 text-sm">{name}</span>
      ) : (
        <Label htmlFor={label} className={layout === "cell" ? "sr-only" : "min-w-0 gap-1.5 text-sm font-normal"}>
          {name}
        </Label>
      )}
      {overridden ? <EnvironmentOverriddenBadge /> : null}
      {afterRestart && layout !== "cell" ? (
        <span className="text-caption text-muted-foreground">{t("steward.settings.applies-after-restart")}</span>
      ) : null}
      {dirty ? (
        <>
          <DraftDot />
          <Button
            type="button"
            variant="ghost"
            size="icon-xs"
            aria-label={t("steward.settings.undo-entry", { what: entry.label })}
            onClick={onUndo}
          >
            <ArrowCounterClockwiseIcon aria-hidden />
          </Button>
        </>
      ) : null}
    </div>
  )
}

/** A setting that names one place in a world, such as the arena: its name above its tile, and the tile's dialog. */
function PlaceField({
  map,
  fields,
  writable,
  afterRestart,
  draft,
  dirty,
  highlight,
  onChange,
  onUndo,
}: {
  map: ConfigEntry
  fields: ConfigEntry[]
  writable: boolean
  afterRestart?: boolean
  draft: Draft
  dirty: boolean
  highlight: Highlight | null
  onChange: (path: string, value: string) => void
  onUndo: () => void
}) {
  const ref = useLanding(highlight)
  const explanation = explanationOf(map)
  const values = Object.fromEntries(fields.map((field) => [field.key, draftText(draft, field)]))
  return (
    <div
      ref={ref}
      className={cn(
        "flex min-w-0 scroll-mt-4 flex-col gap-1.5 rounded-md transition-colors duration-300",
        highlight && LIT,
      )}
    >
      <FieldHead
        entry={map}
        layout="full"
        overridden={fields.some((field) => field.environmentOverridden)}
        afterRestart={afterRestart}
        dirty={dirty}
        onUndo={onUndo}
      />
      {explanation ? <p className="whitespace-pre-wrap text-xs text-muted-foreground">{explanation}</p> : null}
      <FixedPlace
        id={map.path}
        name={map.label}
        description={explanation ?? undefined}
        position={map.position}
        fields={fields}
        values={values}
        disabled={!writable || fields.some((field) => !field.editable)}
        onChange={(key, value) => {
          const field = fields.find((candidate) => candidate.key === key)
          if (field) onChange(field.path, value)
        }}
      />
    </div>
  )
}

export function SettingField({
  entry,
  layout,
  writable,
  afterRestart,
  draft,
  dirty,
  highlight,
  onChange,
  onUndo,
}: {
  entry: ConfigEntry
  layout: FieldLayout
  writable: boolean
  afterRestart?: boolean
  draft: Draft
  dirty: boolean
  highlight: Highlight | null
  onChange: (value: DraftValue) => void
  onUndo: () => void
}) {
  const ref = useLanding(highlight)
  const explanation = layout === "full" ? explanationOf(entry) : null

  return (
    <div
      ref={ref}
      className={cn(
        "flex min-w-0 scroll-mt-4 flex-col gap-1.5 rounded-md transition-colors duration-300",
        highlight && LIT,
      )}
    >
      <FieldHead
        entry={entry}
        label={entry.path}
        layout={layout}
        overridden={entry.environmentOverridden}
        afterRestart={afterRestart}
        dirty={dirty}
        onUndo={onUndo}
      />
      {explanation ? <p className="whitespace-pre-wrap text-xs text-muted-foreground">{explanation}</p> : null}
      <Control entry={entry} draft={draft} disabled={!writable || !entry.editable} onChange={onChange} />
    </div>
  )
}

/**
 * A number gets room for four digits and the other half gets the rest, through a custom property that the phone test reads.
 */
function span(entry: ConfigEntry): string {
  return entry.type === "INTEGER" || entry.type === "DECIMAL" ? "5rem" : "minmax(0,1fr)"
}

function PairedRows({ pair, field }: { pair: PairedBlocks; field: (entry: ConfigEntry, block: string) => ReactNode }) {
  const columns: CSSVars = {
    "--paired-columns": `auto ${span(pair.rows[0].left)} ${span(pair.rows[0].right)}`,
  }

  return (
    <ul className="flex max-w-xl flex-col">
      <li className="grid grid-cols-[var(--paired-columns)] items-end gap-x-3 pb-1 text-sm" style={columns}>
        <span />
        <span>{pair.left.label}</span>
        <span>{pair.right.label}</span>
      </li>
      {pair.rows.map((row) => (
        <li
          key={row.key}
          className="grid grid-cols-[var(--paired-columns)] items-center gap-x-3 py-1.5"
          style={columns}
        >
          <span className="text-sm text-muted-foreground">{row.left.label}</span>
          {field(row.left, pair.left.label)}
          {field(row.right, pair.right.label)}
        </li>
      ))}
    </ul>
  )
}
