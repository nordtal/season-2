import { CaretDownIcon, CaretUpIcon, PlusIcon, XIcon } from "@/components/ui/icons"
import { useId, type ReactNode } from "react"

import type { Npc, NpcAnswer, NpcMenu, NpcStep, NpcTextMeasurement } from "@/lib/api"
import {
  type Language,
  type Then,
  LANGUAGES,
  MOST_ANSWERS,
  MOST_PAGES,
  addAnswer,
  addPage,
  answerThenOf,
  labelOf,
  moveAnswer,
  movePage,
  ordered,
  removeAnswer,
  removePage,
  setAnswerText,
  setAnswerThen,
  setStepPageText,
  setThen,
  stepNumbers,
  stepOf,
  thenOf,
} from "@/lib/npc"
import { measureKey } from "@/lib/queries-npcs"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import type { Fill } from "@/components/steward/message-editor/examples"
import type { Tones } from "@/components/steward/message-editor/preview"
import { RichField } from "@/components/steward/message-editor/rich-field"
import { useKept } from "@/components/steward/npc/preview"
import type { SourcePort } from "@/components/steward/npc/step-node"
export { useKept }
export { InspectorEmpty, InspectorHeader, InspectorPreview } from "@/components/steward/npc/inspector-chrome"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { Label } from "@/components/ui/label"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"

const EMPTY_FILL: Fill = (name) => `{${name}}`
const EMPTY_TONES: Tones = {}
const EMPTY_KINDS: Record<string, string[]> = {}

/**
 * Puts the keyboard focus back on the moved item's own button after a move, as the list re-renders under it: the
 * button of the same direction, or the other one where the item reached the end of the list.
 */
function focusMoved(group: string, index: number, direction: "up" | "down", total: number) {
  const edge = direction === "up" ? index === 0 : index === total - 1
  const wanted = `${group}:${index}:${edge ? (direction === "up" ? "down" : "up") : direction}`
  requestAnimationFrame(() =>
    document.querySelector<HTMLButtonElement>(`[data-reorder="${CSS.escape(wanted)}"]`)?.focus(),
  )
}

function ReorderButtons({
  group,
  index,
  total,
  upLabel,
  downLabel,
  onMove,
}: {
  /** Names the list, such as `page:<step>`, so the focus finds the moved item's buttons. */
  group: string
  index: number
  total: number
  upLabel: string
  downLabel: string
  onMove: (from: number, to: number) => void
}) {
  const move = (direction: "up" | "down") => {
    const to = direction === "up" ? index - 1 : index + 1
    onMove(index, to)
    focusMoved(group, to, direction, total)
  }
  return (
    <>
      <Hint tip={upLabel}>
        <Button
          type="button"
          variant="ghost"
          size="icon-xs"
          className="tap-target shrink-0"
          disabled={index === 0}
          aria-label={upLabel}
          data-reorder={`${group}:${index}:up`}
          onClick={() => move("up")}
        >
          <CaretUpIcon aria-hidden />
        </Button>
      </Hint>
      <Hint tip={downLabel}>
        <Button
          type="button"
          variant="ghost"
          size="icon-xs"
          className="tap-target shrink-0"
          disabled={index === total - 1}
          aria-label={downLabel}
          data-reorder={`${group}:${index}:down`}
          onClick={() => move("down")}
        >
          <CaretDownIcon aria-hidden />
        </Button>
      </Hint>
    </>
  )
}

/** The inspector of the selected step: its bilingual pages, what follows, its numbered answers, and its collapsible preview. */

export type Edit = (change: (npc: Npc) => Npc, options?: { coalesce?: string }) => void

export type Measured = Map<string, NpcTextMeasurement> | undefined

/** The name of a menu as the picker lists it: its localized hint, or a label from its key. */
export function menuName(menus: NpcMenu[], key: string, language: Language = "en"): string {
  const hint = menus.find((menu) => menu.key === key)?.hint
  const label = key.split(":").at(-1)?.replaceAll(/[-_]/g, " ") ?? key
  return hint?.[language].trim() || hint?.en.trim() || label.charAt(0).toUpperCase() + label.slice(1)
}

/** A heading of a section, with the actions that belong to it. */
export function Heading({ children, actions }: { children: string; actions?: ReactNode }) {
  return (
    <div className="flex min-h-6 flex-wrap items-center justify-between gap-2">
      <h3 className="text-subhead text-foreground">{children}</h3>
      {actions ? <div className="flex flex-wrap items-center gap-1">{actions}</div> : null}
    </div>
  )
}

/**
 * Shows how much room the text takes and warns if the panel cuts or refuses it.
 * A single-line field shows its used width. A multiline field shows one segment per available line above the count.
 */
export function Room({ measurement }: { measurement: NpcTextMeasurement | undefined }) {
  if (measurement === undefined) return <div className="h-1 rounded-full bg-control" />
  const tall = measurement.lines.length > measurement.lineLimit
  const tone = measurement.fits ? "bg-muted-foreground/45" : "bg-warning"
  const share = tall ? 1 : Math.min(1, measurement.room === 0 ? 0 : measurement.width / measurement.room)
  return (
    <>
      {measurement.lineLimit > 1 ? (
        <div className="flex flex-col gap-1">
          <div className="flex gap-0.5" aria-hidden>
            {Array.from({ length: measurement.lineLimit }, (_, line) => (
              <div
                key={line}
                className={cn("h-1 flex-1 rounded-full", line < measurement.lines.length ? tone : "bg-input")}
              />
            ))}
          </div>
          <span className={cn("text-caption tnum", tall ? "text-warning" : "text-muted-foreground")}>
            {t("steward.npcs.lines", { lines: measurement.lines.length, limit: measurement.lineLimit })}
          </span>
        </div>
      ) : (
        <div className="h-1 overflow-hidden rounded-full bg-control">
          <div className={cn("h-full rounded-full", tone)} style={{ width: `${share * 100}%` }} />
        </div>
      )}
      {tall ? (
        <p role="status" className="text-caption text-warning">
          {t("steward.npcs.too-tall", { limit: measurement.lineLimit })}
        </p>
      ) : measurement.fits ? null : (
        <p role="status" className="text-caption text-warning">
          {t("steward.npcs.cut-width")}
        </p>
      )}
    </>
  )
}

function StepPageText({
  step,
  pageIndex,
  language,
  measured,
  edit,
  onFocus,
  onQuickNext,
}: {
  step: NpcStep
  pageIndex: number
  language: Language
  measured: Measured
  edit: Edit
  onFocus: () => void
  onQuickNext?: () => void
}) {
  const id = useId()
  const text = step.pages[pageIndex]?.[language] ?? ""
  const answers = pageIndex === step.pages.length - 1 ? step.answers.length : 0
  const measurement = useKept(
    text === "" ? undefined : measured?.get(measureKey({ text, kind: "BODY", answers, language })),
    text === "" ? "" : `${step.id}:${pageIndex}:${language}:${answers}`,
  )
  const label = t("steward.npcs.language", { language })
  return (
    <div className="flex flex-col gap-1">
      <Label htmlFor={id} className="text-caption font-normal text-muted-foreground">
        {label}
      </Label>
      <RichField
        text={text}
        stored={text}
        onText={(value) =>
          edit((npc) => setStepPageText(npc, step.id, pageIndex, language, value), {
            coalesce: `step-text:${step.id}:${pageIndex}:${language}`,
          })
        }
        format="PLAIN"
        args={[]}
        fill={EMPTY_FILL}
        tones={EMPTY_TONES}
        kinds={EMPTY_KINDS}
        label={label}
        language={language}
        revision={`${step.id}:${pageIndex}:${language}`}
        warning={measurement !== undefined && !measurement.fits}
        compact
        focusField={`step-text:${step.id}:${pageIndex}:${language}`}
        onFocus={onFocus}
        onQuickNext={onQuickNext}
      />
      <Room measurement={measurement} />
    </div>
  )
}

/** A step's name in a picker: its reading-order number plus the start of its text, or "Step N" when empty. */
export function stepOptionLabel(step: NpcStep, number: number): string {
  const words = labelOf(step)
  return words === ""
    ? t("steward.npcs.step-number", { number })
    : t("steward.npcs.step-named", { number, text: words })
}

const END = "end"
const NEW = "new"

function valueOf(then: Then): string {
  return then.to === "end" ? END : then.to === "menu" ? `menu:${then.menu}` : `step:${then.step}`
}

/**
 * What follows a text or an answer, as one picker: the end, a menu where `menus` is given, every other step in reading
 * order, and a new step.
 */
export function ThenPicker({
  label,
  then,
  npc,
  menus,
  except,
  focusField,
  onThen,
  onNew,
  className,
}: {
  label: string
  then: Then
  npc: Npc
  /** The menus on offer; an answer leads to a step or the end and passes none. */
  menus?: NpcMenu[]
  /** The step that cannot be picked: a text does not go on to itself. */
  except?: string
  focusField?: string
  onThen: (then: Then) => void
  onNew: () => void
  className?: string
}) {
  const numbers = stepNumbers(npc.dialogue)
  const steps = ordered(npc.dialogue)
    .map((entry) => entry.step)
    .filter((step) => step.id !== except)
  const target = then.to === "step" ? stepOf(npc.dialogue, then.step) : undefined
  const targetNumber = target ? (numbers.get(target.id) ?? 1) : 1
  // A menu smp no longer registers stays in the list, so the picker shows what the step holds.
  const offered =
    then.to === "menu" && menus?.every((menu) => menu.key !== then.menu)
      ? [...menus, { key: then.menu, hint: { en: then.menu, de: then.menu } }]
      : (menus ?? [])
  return (
    <Select
      value={valueOf(then)}
      onValueChange={(value) => {
        if (value === NEW) onNew()
        else if (value === END) onThen({ to: "end" })
        else if (value.startsWith("menu:")) onThen({ to: "menu", menu: value.slice(5) })
        else onThen({ to: "step", step: value.slice(5) })
      }}
    >
      <SelectTrigger aria-label={label} data-focus-field={focusField} className={cn("w-full min-w-0", className)}>
        <SelectValue>
          <span className="truncate">
            {then.to === "end"
              ? t("steward.npcs.end")
              : then.to === "menu"
                ? menuName(offered, then.menu)
                : target
                  ? stepOptionLabel(target, targetNumber)
                  : t("steward.npcs.end")}
          </span>
        </SelectValue>
      </SelectTrigger>
      <SelectContent>
        <SelectItem value={END}>{t("steward.npcs.then-end")}</SelectItem>
        {offered.map((menu) => (
          <SelectItem key={menu.key} value={`menu:${menu.key}`}>
            {menuName(offered, menu.key)}
          </SelectItem>
        ))}
        {steps.map((step) => {
          const number = numbers.get(step.id) ?? 1
          return (
            <SelectItem key={step.id} value={`step:${step.id}`}>
              <span className="max-w-64 truncate">
                {t("steward.npcs.then-step", { step: stepOptionLabel(step, number) })}
              </span>
            </SelectItem>
          )
        })}
        <SelectItem value={NEW}>{t("steward.npcs.then-new")}</SelectItem>
      </SelectContent>
    </Select>
  )
}

function AnswerInput({
  step,
  answer,
  index,
  language,
  wide,
  edit,
  onQuickNext,
}: {
  step: NpcStep
  answer: NpcAnswer
  index: number
  language: Language
  wide: boolean
  edit: Edit
  onQuickNext?: () => void
}) {
  const id = useId()
  const warningId = `${id}-warning`
  const text = answer.text[language]
  return (
    <div className="flex min-w-0 flex-col gap-1">
      <Label htmlFor={id} className="text-caption font-normal text-muted-foreground">
        {t("steward.npcs.language", { language })}
      </Label>
      <div className="min-w-0">
        <RichField
          text={text}
          stored={text}
          onText={(value) =>
            edit((draft) => setAnswerText(draft, step.id, index, language, value.replace(/\s*\n\s*/g, " ")), {
              coalesce: `answer-text:${step.id}:${index}:${language}`,
            })
          }
          format="PLAIN"
          args={[]}
          fill={EMPTY_FILL}
          tones={EMPTY_TONES}
          kinds={EMPTY_KINDS}
          label={t("steward.npcs.answer-text", { index: index + 1, language })}
          language={language}
          revision={`${step.id}:answer:${index}:${language}`}
          warning={wide}
          compact
          singleLine
          focusField={`answer-text:${step.id}:${index}:${language}`}
          onQuickNext={onQuickNext}
        />
      </div>
      {wide ? (
        <p id={warningId} role="status" className="text-caption text-warning">
          {t("steward.npcs.cut-width")}
        </p>
      ) : null}
    </div>
  )
}

/** One numbered answer card: English input, German input, labelled Leads to picker, reorder controls, and Remove. */
function AnswerCard({
  npc,
  step,
  menus,
  answer,
  index,
  total,
  measured,
  edit,
  onQuickNext,
  onAddLinked,
}: {
  npc: Npc
  step: NpcStep
  menus: NpcMenu[]
  answer: NpcAnswer
  index: number
  total: number
  measured: Measured
  edit: Edit
  onQuickNext?: () => void
  onAddLinked: (stepId: string, port: SourcePort) => void
}) {
  const fitsEn =
    answer.text.en === ""
      ? true
      : measured?.get(measureKey({ text: answer.text.en, kind: "ANSWER", answers: 0, language: "en" }))?.fits
  const fitsDe =
    answer.text.de === ""
      ? true
      : measured?.get(measureKey({ text: answer.text.de, kind: "ANSWER", answers: 0, language: "de" }))?.fits
  const wideEn = useKept(fitsEn, `${step.id}:${index}:en`) === false
  const wideDe = useKept(fitsDe, `${step.id}:${index}:de`) === false
  return (
    <div className="flex flex-col gap-1.5 border-t border-border pt-2.5 first:border-t-0 first:pt-0">
      <div className="flex items-center justify-between gap-2">
        <span className="text-caption font-medium text-muted-foreground tnum">
          {t("steward.npcs.answer-number", { index: index + 1 })}
        </span>
        <div className="flex items-center gap-0.5">
          {total > 1 ? (
            <ReorderButtons
              group={`answer:${step.id}`}
              index={index}
              total={total}
              upLabel={t("steward.npcs.move-answer-up", { index: index + 1 })}
              downLabel={t("steward.npcs.move-answer-down", { index: index + 1 })}
              onMove={(from, to) => edit((draft) => moveAnswer(draft, step.id, from, to))}
            />
          ) : null}
          <Hint tip={t("steward.npcs.remove-answer", { index: index + 1 })}>
            <Button
              type="button"
              variant="ghost"
              size="icon-xs"
              className="tap-target shrink-0"
              aria-label={t("steward.npcs.remove-answer", { index: index + 1 })}
              onClick={() => edit((draft) => removeAnswer(draft, step.id, index))}
            >
              <XIcon aria-hidden />
            </Button>
          </Hint>
        </div>
      </div>
      <div className="grid grid-cols-1 gap-x-4 gap-y-2 sm:grid-cols-2">
        <AnswerInput
          step={step}
          answer={answer}
          index={index}
          language="en"
          wide={wideEn}
          edit={edit}
          onQuickNext={onQuickNext}
        />
        <AnswerInput
          step={step}
          answer={answer}
          index={index}
          language="de"
          wide={wideDe}
          edit={edit}
          onQuickNext={onQuickNext}
        />
      </div>
      <div className="flex flex-col gap-1">
        <span className="text-caption text-muted-foreground">{t("steward.npcs.leads-to")}</span>
        <ThenPicker
          label={t("steward.npcs.answer-then", { index: index + 1 })}
          then={answerThenOf(answer)}
          npc={npc}
          menus={menus}
          focusField={`answer-then:${step.id}:${index}`}
          className="h-8"
          onThen={(then) => edit((draft) => setAnswerThen(draft, step.id, index, then))}
          onNew={() => onAddLinked(step.id, index)}
        />
      </div>
    </div>
  )
}

function Answers({
  npc,
  step,
  menus,
  measured,
  edit,
  onQuickNext,
  onAddLinked,
  onFocusField,
}: {
  npc: Npc
  step: NpcStep
  menus: NpcMenu[]
  measured: Measured
  edit: Edit
  onQuickNext?: () => void
  onAddLinked: (stepId: string, port: SourcePort) => void
  onFocusField?: (selectorKey: string) => void
}) {
  const full = step.answers.length >= MOST_ANSWERS
  return (
    <section className="flex flex-col gap-1.5">
      <Heading>{t("steward.npcs.answers")}</Heading>
      {step.answers.map((answer, index) => (
        <AnswerCard
          key={index}
          npc={npc}
          step={step}
          menus={menus}
          answer={answer}
          index={index}
          total={step.answers.length}
          measured={measured}
          edit={edit}
          onQuickNext={onQuickNext}
          onAddLinked={onAddLinked}
        />
      ))}
      <div className="flex items-center gap-3">
        <Button
          type="button"
          variant="ghost"
          disabled={full}
          onClick={() => {
            const newIndex = step.answers.length
            edit((draft) => addAnswer(draft, step.id))
            onFocusField?.(`answer-text:${step.id}:${newIndex}:en`)
          }}
        >
          <PlusIcon aria-hidden />
          {t("steward.npcs.add-answer")}
        </Button>
        <span className="text-caption text-muted-foreground tnum">
          {t("steward.npcs.answer-count", { count: step.answers.length, most: MOST_ANSWERS })}
        </span>
      </div>
    </section>
  )
}

export function StepPanel({
  npc,
  step,
  menus,
  measured,
  edit,
  onSelectPage,
  onQuickNext,
  onAddLinked,
  onFocusField,
}: {
  npc: Npc
  step: NpcStep
  menus: NpcMenu[]
  measured: Measured
  edit: Edit
  onSelectPage: (pageIndex: number) => void
  onQuickNext?: () => void
  /** Adds a step after `port` of the step and opens it. */
  onAddLinked: (stepId: string, port: SourcePort) => void
  onFocusField?: (selectorKey: string) => void
}) {
  const multiPage = step.pages.length > 1
  return (
    <div className="flex flex-col gap-3">
      <section className="flex flex-col gap-2">
        {step.pages.map((_, pageIndex) => (
          <div
            key={pageIndex}
            className={cn("flex flex-col gap-2.5", multiPage && pageIndex > 0 && "border-t border-border pt-2.5")}
          >
            {multiPage ? (
              <div className="flex items-center justify-between gap-2">
                <span className="text-caption font-medium text-muted-foreground">
                  {t("steward.npcs.page", { number: pageIndex + 1 })}
                </span>
                <div className="flex items-center gap-0.5">
                  <ReorderButtons
                    group={`page:${step.id}`}
                    index={pageIndex}
                    total={step.pages.length}
                    upLabel={t("steward.npcs.move-page-up", { index: pageIndex + 1 })}
                    downLabel={t("steward.npcs.move-page-down", { index: pageIndex + 1 })}
                    onMove={(from, to) => {
                      edit((draft) => movePage(draft, step.id, from, to))
                      onSelectPage(to)
                    }}
                  />
                  <Hint tip={t("steward.npcs.remove-page", { index: pageIndex + 1 })}>
                    <Button
                      type="button"
                      variant="ghost"
                      size="icon-xs"
                      className="tap-target shrink-0"
                      aria-label={t("steward.npcs.remove-page", { index: pageIndex + 1 })}
                      onClick={() => edit((draft) => removePage(draft, step.id, pageIndex))}
                    >
                      <XIcon aria-hidden />
                    </Button>
                  </Hint>
                </div>
              </div>
            ) : null}
            <div className="grid grid-cols-1 gap-x-4 gap-y-2 sm:grid-cols-2">
              {LANGUAGES.map((language) => (
                <StepPageText
                  key={language}
                  step={step}
                  pageIndex={pageIndex}
                  language={language}
                  measured={measured}
                  edit={edit}
                  onFocus={() => onSelectPage(pageIndex)}
                  onQuickNext={onQuickNext}
                />
              ))}
            </div>
          </div>
        ))}
        <div className="flex items-center gap-3">
          <Button
            type="button"
            variant="ghost"
            disabled={step.pages.length >= MOST_PAGES}
            onClick={() => {
              edit((draft) => addPage(draft, step.id))
              onSelectPage(step.pages.length)
            }}
          >
            <PlusIcon aria-hidden />
            {t("steward.npcs.add-page")}
          </Button>
          {multiPage ? (
            <span className="text-caption text-muted-foreground tnum">
              {t("steward.npcs.page-count", { count: step.pages.length })}
            </span>
          ) : null}
        </div>
        {step.answers.length > 0 ? null : (
          <div className="flex flex-col gap-1.5">
            <span className="text-caption text-muted-foreground">{t("steward.npcs.then")}</span>
            <ThenPicker
              label={t("steward.npcs.then")}
              then={thenOf(step)}
              npc={npc}
              menus={menus}
              except={step.id}
              focusField={`step-then:${step.id}`}
              onThen={(then) => edit((draft) => setThen(draft, step.id, then))}
              onNew={() => onAddLinked(step.id, "then")}
            />
          </div>
        )}
      </section>
      <Answers
        npc={npc}
        step={step}
        menus={menus}
        measured={measured}
        edit={edit}
        onQuickNext={onQuickNext}
        onAddLinked={onAddLinked}
        onFocusField={onFocusField}
      />
    </div>
  )
}
