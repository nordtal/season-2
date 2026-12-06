import { useMemo, useState } from "react"

import { FilterBar, SearchField } from "@/components/steward/filter-bar"
import { AddPicker, Pill } from "@/components/steward/game-groups/parts"
import {
  InspectFocusScope,
  NamespaceBadge,
  ReferenceInspectTrigger,
  ReferenceMark,
} from "@/components/steward/game-reference"
import { useChoices } from "@/components/steward/reference-picker"
import { NumberBox } from "@/components/steward/settings-kit/fields"
import { ListEditor } from "@/components/steward/settings-kit/list-editor"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { TERM_ICON } from "@/components/steward/term-icons"
import { ScrollArea } from "@/components/ui/scroll-area"
import type { ConfigReference, GameIcons } from "@/lib/api"
import { type ResolvedGameReference, matching, resolveGameReference } from "@/lib/references"
import { fieldId } from "@/lib/setting-groups"
import { t } from "@/lib/texts"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"
import { cn } from "@/lib/utils"

const LIST = "advancement-awards"

const NO_REFERENCE: ConfigReference = { to: "ADVANCEMENT", optional: false }

/** What each advancement pays in aura and spins, as one table that edits in place. */
export function AwardsSettings({ title, focus }: TopicViewProps) {
  const group = useSettingGroup("smp/advancement-awards")
  return (
    <SettingsWorkspace title={title} groups={[group]} focus={focus} fill>
      <Awards group={group} />
    </SettingsWorkspace>
  )
}

function Awards({ group }: { group: SettingGroupState<"smp/advancement-awards"> }) {
  const awards = group.get(LIST)
  const [query, setQuery] = useState("")
  const list = group.node(LIST)
  const reference = useMemo(
    () => group.group.schema.children?.[LIST]?.children?.advancement?.refers ?? NO_REFERENCE,
    [group.group],
  )
  const { choices, icons, game, service, expectedVersion, pending } = useChoices(
    reference,
    undefined,
    group.group.service,
  )
  const listed = choices.choices.length > 0
  const unavailable = !pending && choices.unavailable !== undefined && !listed
  const unawarded: ConfigReference = useMemo(
    () => ({ ...reference, except: [...(reference.except ?? []), ...awards.map((award) => award.advancement)] }),
    [reference, awards],
  )
  const rows = useMemo(
    () =>
      awards.map((award, index) => {
        const resolved = resolveGameReference({
          reference,
          value: award.advancement,
          game,
          service,
          expectedVersion,
          mode: "typed",
        })
        return { award, index, resolved, name: resolved.label }
      }),
    [awards, reference, game, service, expectedVersion],
  )
  const shown = useMemo(() => {
    if (query.trim() === "") return rows
    const hits = new Set(
      matching(
        rows.map((row) => ({ id: row.award.advancement, name: row.name })),
        query,
      ).map((hit) => hit.id),
    )
    return rows.filter((row) => hits.has(row.award.advancement))
  }, [rows, query])
  const total = (key: "aura" | "spins") => awards.reduce((sum, award) => sum + award[key], 0)

  const amount = (key: "aura" | "spins") => ({
    key,
    header: group.node(`${LIST}.${key}`).label,
    // A fifth of a phone's width at most, so the advancement keeps room for its name.
    track: "min(var(--spacing-field-xs), 22%)",
    render: (row: Row) => <Amount group={group} row={row} amount={key} />,
  })

  return (
    <>
      <FilterBar className="shrink-0 border-b border-border px-4 py-2">
        <Pill tip={t("steward.game.awarded", { count: awards.length })}>
          <TERM_ICON.advancement
            aria-label={t("steward.game.awarded", { count: awards.length })}
            className="size-3.5 shrink-0"
          />
          {awards.length.toLocaleString("en")}
        </Pill>
        <Pill tip={t("steward.game.aura-awarded", { total: total("aura") })}>
          <TERM_ICON.aura
            aria-label={t("steward.game.aura-awarded", { total: total("aura") })}
            className="size-3.5 shrink-0"
          />
          {total("aura").toLocaleString("en")}
        </Pill>
        <Pill tip={t("steward.game.spins-awarded", { total: total("spins") })}>
          <TERM_ICON.spins
            aria-label={t("steward.game.spins-awarded", { total: total("spins") })}
            className="size-3.5 shrink-0"
          />
          {total("spins").toLocaleString("en")}
        </Pill>
        <SearchField
          value={query}
          onValueChange={setQuery}
          label={t("steward.settings.search-in", { what: list.label })}
        />
        <AddPicker
          id={`${fieldId(group.id, LIST)}-add`}
          label={t("steward.game.advancement")}
          reference={unawarded}
          service={group.group.service}
          disabled={!group.writable}
          onPick={(advancement) => {
            setQuery("")
            if (awards.some((award) => award.advancement === advancement)) return
            group.write(LIST, [...awards, { ...list.defaults, advancement }])
          }}
        />
      </FilterBar>
      <ScrollArea className="min-h-0 flex-1">
        <InspectFocusScope>
          <div className="flex flex-col gap-3 px-4 py-3">
            {unavailable ? (
              <p role="status" className="text-caption text-muted-foreground">
                {choices.unavailable}
              </p>
            ) : null}
            <ListEditor
              id={fieldId(group.id, LIST)}
              label={list.label}
              rows={shown}
              rowKey={(row) => `${row.award.advancement}-${row.index}`}
              rowName={(row) => row.name}
              disabled={!group.writable}
              stickyHeader
              empty={awards.length === 0 ? t("steward.game.no-awards") : t("steward.settings.no-match")}
              columns={[
                {
                  key: "advancement",
                  header: group.node(`${LIST}.advancement`).label,
                  track: "minmax(0,1fr)",
                  mobileFull: true,
                  render: (row) => <Advancement row={row} icons={icons} />,
                },
                amount("aura"),
                amount("spins"),
              ]}
              onRemove={(shownIndex) => {
                const removed = shown[shownIndex]?.index
                group.write(
                  LIST,
                  awards.filter((_, index) => index !== removed),
                )
              }}
            />
          </div>
        </InspectFocusScope>
      </ScrollArea>
    </>
  )
}

type Row = {
  award: { advancement: string; aura: number; spins: number }
  index: number
  resolved: ResolvedGameReference
  name: string
}

function Advancement({ row, icons }: { row: Row; icons: GameIcons | undefined }) {
  const { resolved } = row
  const unknown = resolved.status === "unknown"
  return (
    <span className="flex min-w-0 items-center gap-2">
      <span className="flex size-6 shrink-0 items-center justify-center">
        <ReferenceMark resolved={resolved} icons={icons} size={24} />
      </span>
      <span className="flex min-w-0 flex-1 items-center gap-1.5">
        <span className={cn("line-clamp-2 min-w-0 sm:line-clamp-1", unknown && "font-mono text-caption text-warning")}>
          {resolved.label}
        </span>
        <NamespaceBadge namespace={resolved.namespace} />
        {unknown && resolved.warning ? <span className="sr-only">{resolved.warning}</span> : null}
      </span>
      <ReferenceInspectTrigger resolved={resolved} icons={icons} />
    </span>
  )
}

/** One award's aura or spins, with the rule it breaks below it. */
function Amount({
  group,
  row,
  amount,
}: {
  group: SettingGroupState<"smp/advancement-awards">
  row: Row
  amount: "aura" | "spins"
}) {
  const path = `${LIST}.${row.index}.${amount}`
  const error = group.errorAt(path)
  return (
    <div className="flex flex-col gap-1">
      <NumberBox
        id={fieldId(group.id, path)}
        aria-label={t(amount === "aura" ? "steward.game.aura-of" : "steward.game.spins-of", { name: row.name })}
        aria-invalid={error !== undefined}
        value={row.award[amount]}
        whole
        disabled={!group.writable}
        onChange={(value) => group.write(path, value)}
        onProblem={(problem) => group.unread(path, problem)}
      />
      {error ? (
        <p role="alert" className="text-caption text-destructive">
          {error}
        </p>
      ) : null}
    </div>
  )
}
