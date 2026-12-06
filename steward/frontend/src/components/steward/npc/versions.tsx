import { CaretRightIcon } from "@/components/ui/icons"
import { useState } from "react"

import type { Dialogue, GameData, Npc, NpcMenu, NpcStep, NpcVersion, PlateColour, Slot } from "@/lib/api"
import { dateTime } from "@/lib/format"
import { useNpcMenus, useNpcVersions } from "@/lib/queries-npcs"
import { useGameData } from "@/lib/queries-settings"
import { resolveObservedItem } from "@/lib/references"
import { choice, t } from "@/lib/texts"
import { stepNumbers } from "@/lib/npc"
import { displayWords, useDialogueWords, type DialogueWords } from "@/components/steward/npc/dialogue-words"
import { PLATE_RGB } from "@/components/steward/npc/preview"
import { menuName } from "@/components/steward/npc/step-panel"
import { cn } from "@/lib/utils"
import { Actor } from "@/components/steward/entity"
import { QueryState } from "@/components/steward/query-state"
import { CountBadge } from "@/components/steward/status"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogHeader,
  ResponsiveDialogTitle,
} from "@/components/ui/responsive-dialog"

/** One structured change between two consecutive NPC versions, with the plate colour each side shows, if any. */
export type VersionDiffEntry = {
  field: string
  before?: string
  after?: string
  beforeColour?: PlateColour
  afterColour?: PlateColour
}

const rawWords: DialogueWords = (text) => text

function stepLabel(numbers: Map<string, number>, id: string): string {
  const number = numbers.get(id)
  return number === undefined ? t("steward.npcs.preview-missing-step") : t("steward.npcs.step-number", { number })
}

function summarizeStep(step: NpcStep, numbers: Map<string, number>, words: DialogueWords, menus: NpcMenu[]): string {
  const destination = ({ menu, next }: { menu?: string; next?: string }) =>
    menu ? menuName(menus, menu) : next ? stepLabel(numbers, next) : t("steward.npcs.end")
  const bilingual = (text: NpcStep["pages"][number]) => {
    const rendered = displayWords(text, words)
    return `${rendered.en} / ${rendered.de}`
  }
  const pages = step.pages.map(bilingual)
  const answers = step.answers.map((answer) => `${bilingual(answer.text)} → ${destination(answer)}`)
  return [...pages, ...(answers.length > 0 ? answers : [destination(step)])].join("\n")
}

function diffDialogue(
  prev: Dialogue,
  next: Dialogue,
  out: VersionDiffEntry[],
  words: DialogueWords,
  menus: NpcMenu[],
): void {
  const prevNumbers = stepNumbers(prev)
  const nextNumbers = stepNumbers(next)
  if (prev.start !== next.start) {
    out.push({
      field: "Dialogue start",
      before: stepLabel(prevNumbers, prev.start),
      after: stepLabel(nextNumbers, next.start),
    })
  }
  const prevMap = new Map(prev.steps.map((step) => [step.id, step]))
  const nextMap = new Map(next.steps.map((step) => [step.id, step]))
  for (const step of next.steps) {
    const before = prevMap.get(step.id)
    const beforeSummary = before && summarizeStep(before, prevNumbers, words, menus)
    const afterSummary = summarizeStep(step, nextNumbers, words, menus)
    if (beforeSummary !== afterSummary) {
      out.push({ field: stepLabel(nextNumbers, step.id), before: beforeSummary, after: afterSummary })
    }
  }
  for (const step of prev.steps) {
    if (!nextMap.has(step.id)) {
      out.push({ field: stepLabel(prevNumbers, step.id), before: summarizeStep(step, prevNumbers, words, menus) })
    }
  }
}

function placeSummary(npc: Npc): string {
  return `${npc.place.world} (${npc.place.x}, ${npc.place.y}, ${npc.place.z}, yaw ${npc.place.yaw})`
}

/** The plate as a person reads it, such as "Teal, Pin". */
function plateSummary(npc: Npc): string {
  const colour = t("steward.npcs.plate-colour-of", { colour: choice(npc.plate.colour) })
  return npc.plate.icon ? `${colour}, ${t("steward.npcs.plate-icon-of", { icon: choice(npc.plate.icon) })}` : colour
}

/** Computes structured field and dialogue step differences between `previous` and `current`. */
export function diffNpcVersions(
  current: NpcVersion,
  previous: NpcVersion | undefined,
  words: DialogueWords = rawWords,
  menus: NpcMenu[] = [],
  game?: GameData,
): VersionDiffEntry[] {
  if (current.removal || !previous || previous.removal) return []
  const out: VersionDiffEntry[] = []
  if (previous.npc && current.npc) diffFields(previous.npc, current.npc, out, words, game)
  const prevDialogue = previous.npc?.dialogue ?? previous.dialogue
  const nextDialogue = current.npc?.dialogue ?? current.dialogue
  if (prevDialogue && nextDialogue) {
    diffDialogue(prevDialogue, nextDialogue, out, words, menus)
  }
  return out
}

/** Every change between the published NPC and a draft of it, as `diffNpcVersions` lists the changes of a version. */
export function diffNpcs(
  previous: Npc,
  current: Npc,
  words: DialogueWords = rawWords,
  menus: NpcMenu[] = [],
  game?: GameData,
): VersionDiffEntry[] {
  const out: VersionDiffEntry[] = []
  diffFields(previous, current, out, words, game)
  diffDialogue(previous.dialogue, current.dialogue, out, words, menus)
  return out
}

function diffFields(prevNpc: Npc, nextNpc: Npc, out: VersionDiffEntry[], words: DialogueWords, game?: GameData): void {
  if (prevNpc.name.en !== nextNpc.name.en) {
    out.push({ field: "English name", before: words(prevNpc.name.en, "en"), after: words(nextNpc.name.en, "en") })
  }
  if (prevNpc.name.de !== nextNpc.name.de) {
    out.push({ field: "German name", before: words(prevNpc.name.de, "de"), after: words(nextNpc.name.de, "de") })
  }
  if (placeSummary(prevNpc) !== placeSummary(nextNpc)) {
    out.push({ field: "Position", before: placeSummary(prevNpc), after: placeSummary(nextNpc) })
  }
  if (prevNpc.pose !== nextNpc.pose) {
    out.push({ field: "Pose", before: prevNpc.pose, after: nextNpc.pose })
  }
  if (prevNpc.pitch !== nextNpc.pitch) {
    out.push({ field: "Pitch", before: String(prevNpc.pitch), after: String(nextNpc.pitch) })
  }
  if (plateSummary(prevNpc) !== plateSummary(nextNpc)) {
    out.push({
      field: "Name plate",
      before: plateSummary(prevNpc),
      after: plateSummary(nextNpc),
      beforeColour: prevNpc.plate.colour,
      afterColour: nextNpc.plate.colour,
    })
  }
  if (prevNpc.skin !== nextNpc.skin || prevNpc.skinModel !== nextNpc.skinModel) {
    out.push({
      field: "Skin",
      before: prevNpc.skin ? prevNpc.skinModel : "Default",
      after: nextNpc.skin ? nextNpc.skinModel : "Default",
    })
  }
  if (prevNpc.artwork !== nextNpc.artwork) {
    out.push({
      field: "Portrait",
      before: prevNpc.artwork ? "Own picture" : "Skin face",
      after: nextNpc.artwork ? "Own picture" : "Skin face",
    })
  }
  const slots: readonly Slot[] = ["HEAD", "CHEST", "LEGS", "FEET", "HAND", "OFF_HAND"]
  for (const slot of slots) {
    const before = prevNpc.equipment[slot]
    const after = nextNpc.equipment[slot]
    const sameItem = before?.item === after?.item
    const sameData = (before?.data ?? "") === (after?.data ?? "")
    if (sameItem && sameData) continue
    const beforeLabel =
      before === undefined ? "Empty" : resolveObservedItem(before.item, game, { service: "smp" }).label
    const afterLabel = after === undefined ? "Empty" : resolveObservedItem(after.item, game, { service: "smp" }).label
    if (before && after && sameItem) {
      out.push({
        field: `Equipment (${slot})`,
        before: beforeLabel,
        after: t("steward.game.item-data-changed", { name: afterLabel }),
      })
    } else if (before && after && beforeLabel === afterLabel) {
      out.push({
        field: `Equipment (${slot})`,
        before: `${beforeLabel} (${before.item})`,
        after: `${afterLabel} (${after.item})`,
      })
    } else {
      out.push({
        field: `Equipment (${slot})`,
        before: beforeLabel,
        after: afterLabel,
      })
    }
  }
}

/**
 * Every publication of an NPC, the newest first, with an expandable structured diff against the previous version.
 * The first is live; any other is loaded into the draft, which the admin then publishes like any other change.
 */
export function NpcVersions({
  id,
  name,
  open,
  onOpenChange,
  onLoad,
}: {
  id: string
  name: string
  open: boolean
  onOpenChange: (open: boolean) => void
  onLoad: (version: NpcVersion) => void
}) {
  const versions = useNpcVersions(id, open)
  const words = useDialogueWords()
  const menus = useNpcMenus().data
  const game = useGameData(open).data
  const [expanded, setExpanded] = useState<number | null>(null)
  return (
    <ResponsiveDialog open={open} onOpenChange={onOpenChange}>
      <ResponsiveDialogContent className="sm:max-w-2xl" aria-describedby={undefined}>
        <ResponsiveDialogHeader>
          <ResponsiveDialogTitle>{t("steward.npcs.versions-of", { name })}</ResponsiveDialogTitle>
        </ResponsiveDialogHeader>
        <QueryState query={versions} rows={4}>
          {(list) => (
            <ol className="flex max-h-list flex-col divide-y overflow-y-auto">
              {list.map((version, index) => {
                const previous = list[index + 1]
                const diffs = diffNpcVersions(version, previous, words, menus, game)
                const isInitial = !version.removal && (!previous || previous.removal)
                const isOpen = expanded === version.number
                return (
                  <li key={version.number} className="flex flex-col gap-2 py-2.5">
                    <div className="flex min-h-8 min-w-0 items-center gap-3">
                      <div className="flex min-w-0 flex-1 flex-col gap-0.5">
                        <div className="flex items-center gap-2">
                          <span className="text-sm font-medium tabular-nums">
                            {t("steward.npcs.version", { number: version.number })}
                          </span>
                          {isInitial ? (
                            <span className="text-xs text-muted-foreground">{t("steward.npcs.version-initial")}</span>
                          ) : !version.removal ? (
                            <button
                              type="button"
                              aria-expanded={isOpen}
                              onClick={() => setExpanded(isOpen ? null : version.number)}
                              className="inline-flex items-center gap-1 rounded-sm px-1 py-0.5 text-xs text-muted-foreground outline-none hover:bg-control hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring"
                            >
                              <CaretRightIcon
                                aria-hidden
                                className={cn("size-3 transition-transform", isOpen && "rotate-90")}
                              />
                              <span>{t("steward.npcs.version-changes")}</span>
                              <CountBadge count={diffs.length} />
                            </button>
                          ) : null}
                        </div>
                        <span className="flex min-w-0 flex-wrap items-center gap-x-3 text-xs text-muted-foreground">
                          <span className="shrink-0 tabular-nums">{dateTime(version.saved)}</span>
                          <span className="min-w-0 truncate">
                            <Actor kind={version.actor.kind} id={version.actor.person ?? ""} name={version.actorName} />
                          </span>
                        </span>
                      </div>
                      {version.removal ? (
                        <Badge variant="outline" className="shrink-0">
                          {t("steward.npcs.removed")}
                        </Badge>
                      ) : index === 0 ? (
                        <Badge variant="secondary" className="shrink-0">
                          {t("steward.npcs.is-live")}
                        </Badge>
                      ) : (
                        <Button
                          type="button"
                          variant="outline"
                          size="sm"
                          className="shrink-0"
                          onClick={() => onLoad(version)}
                        >
                          {t("steward.npcs.load")}
                        </Button>
                      )}
                    </div>
                    {isOpen ? (
                      <div className="rounded-md border bg-card p-2.5 text-xs">
                        {diffs.length === 0 ? (
                          <p className="text-muted-foreground">{t("steward.npcs.version-no-changes")}</p>
                        ) : (
                          <ul className="flex flex-col divide-y">
                            {diffs.map((entry, entryIndex) => (
                              <li
                                key={`${entry.field}-${entryIndex}`}
                                className="flex flex-col gap-1 py-1.5 first:pt-0 last:pb-0"
                              >
                                <span className="font-medium text-foreground">{entry.field}</span>
                                <div className="grid grid-cols-1 gap-1.5 sm:grid-cols-2">
                                  {entry.before !== undefined ? (
                                    <span className="break-words whitespace-pre-wrap text-muted-foreground line-through">
                                      <Swatch colour={entry.beforeColour} />
                                      {entry.before}
                                    </span>
                                  ) : (
                                    <span className="text-muted-foreground">{t("steward.npcs.empty-slot")}</span>
                                  )}
                                  {entry.after !== undefined ? (
                                    <span className="break-words whitespace-pre-wrap text-foreground">
                                      <Swatch colour={entry.afterColour} />
                                      {entry.after}
                                    </span>
                                  ) : (
                                    <span className="text-destructive">{t("steward.npcs.removed")}</span>
                                  )}
                                </div>
                              </li>
                            ))}
                          </ul>
                        )}
                      </div>
                    ) : null}
                  </li>
                )
              })}
            </ol>
          )}
        </QueryState>
      </ResponsiveDialogContent>
    </ResponsiveDialog>
  )
}

/** The dot of a plate colour before its name. */
function Swatch({ colour }: { colour?: PlateColour }) {
  if (colour === undefined) return null
  return (
    <span
      aria-hidden
      className="mr-1.5 inline-block size-3 rounded-full align-middle"
      style={{ background: PLATE_RGB[colour] }}
    />
  )
}
