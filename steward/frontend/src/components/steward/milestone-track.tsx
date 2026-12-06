import { CheckIcon } from "@/components/ui/icons"
import { TERM_ICON } from "@/components/steward/term-icons"
import { useState } from "react"
import { cn } from "@/lib/utils"

import type { ConfigDocument, ConfigReference, SmpMilestone, SmpObjective, SmpTrack } from "@/lib/api"
import { date } from "@/lib/format"
import { useConfig, useResetTrack, useSmpTrack } from "@/lib/queries"
import { settingGroup, type SettingNode } from "@/lib/setting-groups"
import { QueryState, SkeletonText } from "@/components/steward/query-state"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { ActionDialog } from "@/components/steward/game-actions"
import type { Ask } from "@/components/steward/game-actions"
import { ReferenceMarks, SettingsService } from "@/components/steward/reference-picker"
import { Button } from "@/components/ui/button"
import { Card, CardAction, CardContent, CardHeader, CardTitle } from "@/components/ui/card"
import { Input } from "@/components/ui/input"
import { Label } from "@/components/ui/label"
import {
  Popover,
  PopoverContent,
  PopoverDescription,
  PopoverHeader,
  PopoverTitle,
  PopoverTrigger,
} from "@/components/ui/popover"
import { Progress } from "@/components/ui/progress"
import { t } from "@/lib/texts"

export const TRACK_FILE = "smp/milestones"

export type TrackDetail = {
  key: string
  label: string
  value?: string
  items?: string[]
  refers?: ConfigReference
}

export type TrackTask = SmpObjective & { details: TrackDetail[] }

export type TrackStep = Omit<SmpMilestone, "objectives"> & { details: TrackDetail[]; objectives: TrackTask[] }

type RawRecord = Record<string, unknown>

function isRawRecord(value: unknown): value is RawRecord {
  return typeof value === "object" && value !== null && !Array.isArray(value)
}

function rawList(value: unknown): RawRecord[] {
  return Array.isArray(value) ? value.filter(isRawRecord) : []
}

function summarizeRecord(
  record: RawRecord,
  schemaChildren: Record<string, SettingNode> | undefined,
  skip: ReadonlySet<string>,
): TrackDetail[] {
  const out: TrackDetail[] = []
  for (const [key, value] of Object.entries(record)) {
    if (skip.has(key) || value === null || value === undefined || value === "") continue
    const node = schemaChildren?.[key]
    const label = node?.label || key
    if (Array.isArray(value)) {
      if (value.length === 0) continue
      const primitives = value.filter((item) => typeof item !== "object").map(String)
      if (primitives.length > 0) out.push({ key, label, items: primitives, refers: node?.refers })
      continue
    }
    if (typeof value === "string" || typeof value === "number" || typeof value === "boolean") {
      out.push({ key, label, value: String(value), refers: node?.refers })
    }
  }
  return out
}

/**
 * Returns the database's progress in the file's order, each step with its settings beside it.
 */
export function trackSteps(progress: SmpTrack, definition?: ConfigDocument): TrackStep[] {
  const rows = new Map(progress.milestones.map((milestone) => [milestone.key, milestone]))
  const steps: TrackStep[] = []
  const declared = rawList(definition?.values?.milestones)
  const milestoneSchema = settingGroup("smp/milestones").schema.children?.milestones
  const milestoneFields = milestoneSchema?.children
  const objectiveFields = milestoneFields?.objectives?.children
  for (const section of declared) {
    const key = typeof section.key === "string" ? section.key : ""
    const row = rows.get(key)
    if (row === undefined) continue
    rows.delete(key)
    const skip = new Set(["objectives", ...Object.keys(row)])
    steps.push({
      ...row,
      details: summarizeRecord(section, milestoneFields, skip),
      objectives: tasks(row.objectives, rawList(section.objectives), objectiveFields),
    })
  }
  for (const row of rows.values())
    steps.push({ ...row, details: [], objectives: tasks(row.objectives, [], objectiveFields) })
  return steps
}

function tasks(
  progress: SmpObjective[],
  declared: RawRecord[],
  objectiveFields: Record<string, SettingNode> | undefined,
): TrackTask[] {
  const byKey = new Map<string, RawRecord>()
  const ordered: string[] = []
  for (const item of declared) {
    const key = typeof item.key === "string" ? item.key : ""
    if (!key) continue
    byKey.set(key, item)
    ordered.push(key)
  }
  const at = (key: string) => (ordered.includes(key) ? ordered.indexOf(key) : ordered.length)
  return progress
    .toSorted((a, b) => at(a.key) - at(b.key))
    .map((row) => {
      const section = byKey.get(row.key)
      const skip = new Set(["reward-item", ...Object.keys(row)])
      return { ...row, details: section ? summarizeRecord(section, objectiveFields, skip) : [] }
    })
}

function DetailsList({ details }: { details: TrackDetail[] }) {
  if (details.length === 0) return null
  const siblingOf = (dependsOn?: string) =>
    dependsOn ? details.find((candidate) => candidate.key === dependsOn)?.value : undefined
  return (
    <dl className="grid grid-cols-[auto_minmax(0,1fr)] gap-x-3 gap-y-1 text-xs">
      {details.map((item) => (
        <div key={item.key} className="contents">
          <dt className="text-muted-foreground">{item.label}</dt>
          <dd className="min-w-0 text-foreground">
            {item.items ? (
              item.refers ? (
                <ReferenceMarks
                  reference={item.refers}
                  values={item.items}
                  sibling={siblingOf(item.refers.dependsOn)}
                  service="smp"
                  named
                />
              ) : (
                <span className="flex flex-wrap gap-1">
                  {item.items.map((entry, idx) => (
                    <span key={`${entry}-${idx}`} className="rounded bg-secondary px-1.5 py-0.5 text-xs">
                      {entry}
                    </span>
                  ))}
                </span>
              )
            ) : item.refers && item.value ? (
              <ReferenceMarks
                reference={item.refers}
                values={[item.value]}
                sibling={siblingOf(item.refers.dependsOn)}
                service="smp"
                named
              />
            ) : (
              <span className="truncate">{item.value}</span>
            )}
          </dd>
        </div>
      ))}
    </dl>
  )
}

function share(task: TrackTask): number {
  if (task.completed) return 100
  return task.target > 0 ? Math.min(100, Math.floor((task.amount * 100) / task.target)) : 0
}

export function SmpActions({ hasDefinition = true }: { hasDefinition?: boolean } = {}) {
  const track = useSmpTrack()
  const definition = useConfig(TRACK_FILE, hasDefinition)
  const [ask, setAsk] = useState<Ask | null>(null)
  const steps = track.data ? trackSteps(track.data, definition.data) : undefined
  const done = steps?.filter((step) => step.state === "UNLOCKED").length

  return (
    <SettingsService value="smp">
      <Card>
        <CardHeader>
          <CardTitle className="flex items-center gap-2">
            <TERM_ICON.milestone className="size-4 text-muted-foreground" aria-hidden />
            {t("steward.game.track")}
          </CardTitle>
          {steps ? (
            <CardAction className="flex items-center gap-3 text-sm tabular-nums text-muted-foreground">
              {done} / {steps.length}
              <ResetTrack disabled={steps.length === 0} />
            </CardAction>
          ) : null}
        </CardHeader>
        <CardContent className="flex flex-col gap-3">
          {track.data?.resetPending ? (
            <p role="status" className="text-sm text-muted-foreground">
              {t("steward.game.reset-pending")}
            </p>
          ) : null}
          <QueryState
            query={track}
            isEmpty={(data: SmpTrack) => data.milestones.length === 0}
            empty={{ title: t("steward.game.no-track") }}
          >
            {(data) =>
              data && steps ? (
                <ol aria-label={t("steward.game.milestones")} className="flex flex-col lg:flex-row">
                  {steps.map((step, index) => (
                    <Step key={step.key} step={step} last={index === steps.length - 1} onAsk={setAsk} />
                  ))}
                </ol>
              ) : (
                <SkeletonText width="long" />
              )
            }
          </QueryState>
        </CardContent>
        <ActionDialog ask={ask} onClose={() => setAsk(null)} refresh="smp-track" />
      </Card>
    </SettingsService>
  )
}

/** Starts the track over: contributions, objectives' progress and unlocked milestones go, aura stays. */
function ResetTrack({ disabled = false }: { disabled?: boolean }) {
  const [open, setOpen] = useState(false)
  const [reason, setReason] = useState("")
  const reset = useResetTrack()

  return (
    <>
      <Button type="button" variant="outline" size="xs" disabled={disabled} onClick={() => setOpen(true)}>
        {t("steward.game.reset-track")}
      </Button>
      {/* Cleared with the dialog, or the next reset would carry a cancelled reason. */}
      <AskThenAct
        open={open}
        onOpenChange={(next) => {
          setOpen(next)
          if (!next) setReason("")
        }}
        title={t("steward.game.reset-ask")}
        description={t("steward.game.reset-note")}
        action={t("steward.game.reset-track")}
        acting={t("steward.form.waiting")}
        destructive
        act={() => reset.mutateAsync(reason)}
      >
        <div className="flex flex-col gap-2">
          <Label htmlFor="track-reset-reason">{t("steward.game.reason")}</Label>
          <Input
            id="track-reset-reason"
            value={reason}
            placeholder={t("steward.game.reason-placeholder")}
            onChange={(event) => setReason(event.target.value)}
          />
        </div>
      </AskThenAct>
    </>
  )
}

/** Unlocking it moves the track on and pays aura to everybody who qualified. */
function Step({ step, last, onAsk }: { step: TrackStep; last: boolean; onAsk: (ask: Ask) => void }) {
  const name = step.name
  const active = step.state === "ACTIVE"
  const unlock = () =>
    onAsk({
      path: "/api/smp/milestone",
      body: { key: step.key },
      title: t("steward.game.unlock-ask", { name }),
      description: t("steward.game.no-way-back"),
      confirm: t("steward.game.unlock"),
    })

  return (
    <li
      aria-label={name}
      aria-current={active ? "step" : undefined}
      className={cn("flex min-w-0 gap-3 lg:flex-1 lg:flex-col lg:gap-2", active && "lg:flex-[1.5]")}
    >
      <div className="flex flex-col items-center lg:flex-row" aria-hidden>
        <Node state={step.state} />
        {last ? null : (
          <span
            className={cn(
              "w-px flex-1 lg:mx-1 lg:h-px lg:w-auto",
              step.state === "UNLOCKED" ? "bg-primary" : "bg-border",
            )}
          />
        )}
      </div>
      <div className={cn("flex min-w-0 flex-1 flex-col gap-1.5 lg:pr-3", last ? "" : "pb-4 lg:pb-0")}>
        <div className="flex min-h-6 items-start justify-between gap-2">
          <StepPopover step={step} name={name} onUnlock={unlock} />
          {active ? (
            <Button type="button" variant="outline" size="xs" onClick={unlock}>
              {t("steward.game.unlock")}
            </Button>
          ) : null}
        </div>
        {step.objectives.length > 0 ? (
          <ul className={cn("grid grid-cols-2 gap-1 lg:grid-cols-1", step.state === "UNLOCKED" && "max-lg:hidden")}>
            {step.objectives.map((task) => (
              <li key={task.key} className="min-w-0">
                <TaskPopover task={task} active={active} onAsk={onAsk} />
              </li>
            ))}
          </ul>
        ) : null}
      </div>
    </li>
  )
}

function Node({ state }: { state: SmpMilestone["state"] }) {
  if (state === "UNLOCKED") {
    return (
      <span className="flex size-5 shrink-0 items-center justify-center rounded-full bg-primary text-primary-foreground">
        <CheckIcon className="size-3" />
      </span>
    )
  }
  if (state === "ACTIVE") {
    return (
      <span className="flex size-5 shrink-0 items-center justify-center rounded-full ring-2 ring-primary ring-inset">
        <span className="size-2 rounded-full bg-primary" />
      </span>
    )
  }
  return <span className="size-5 shrink-0 rounded-full border border-border bg-muted" />
}

function StepPopover({ step, name, onUnlock }: { step: TrackStep; name: string; onUnlock: () => void }) {
  const [open, setOpen] = useState(false)
  const line = step.state === "UNLOCKED" ? date(step.unlocked) : undefined
  const finished = step.objectives.filter((task) => task.completed).length

  return (
    <Popover open={open} onOpenChange={setOpen}>
      <PopoverTrigger asChild>
        <button
          type="button"
          className="flex min-w-0 flex-col items-start justify-center rounded-sm text-left outline-none pointer-coarse:min-h-control pointer-coarse:min-w-control focus-visible:ring-2 focus-visible:ring-ring/50"
        >
          <span
            className={cn(
              "max-w-full truncate text-sm font-medium",
              step.state === "LOCKED" && "text-muted-foreground",
            )}
          >
            {name}
          </span>
          {line ? <span className="text-xs tabular-nums text-muted-foreground">{line}</span> : null}
        </button>
      </PopoverTrigger>
      <PopoverContent align="start" collisionPadding={16} className="w-72">
        <PopoverHeader>
          <PopoverTitle>{name}</PopoverTitle>
          <PopoverDescription>
            {step.state === "UNLOCKED"
              ? t("steward.game.unlocked", { at: date(step.unlocked) })
              : step.state === "ACTIVE"
                ? t("steward.game.active")
                : t("steward.game.locked")}
          </PopoverDescription>
        </PopoverHeader>
        <DetailsList details={step.details} />
        <p className="text-xs tabular-nums text-muted-foreground">
          {t("steward.game.tasks", { finished, total: step.objectives.length })}
        </p>
        {step.state === "ACTIVE" ? (
          <Button
            type="button"
            variant="outline"
            size="sm"
            onClick={() => {
              setOpen(false)
              onUnlock()
            }}
          >
            {t("steward.game.unlock")}
          </Button>
        ) : null}
      </PopoverContent>
    </Popover>
  )
}

function TaskPopover({ task, active, onAsk }: { task: TrackTask; active: boolean; onAsk: (ask: Ask) => void }) {
  const [open, setOpen] = useState(false)
  const name = task.name
  const value = share(task)
  const working = active && !task.completed
  return (
    <Popover open={open} onOpenChange={setOpen}>
      <PopoverTrigger asChild>
        <button
          type="button"
          aria-label={name}
          className={cn(
            "flex w-full min-w-0 flex-col justify-center gap-1 rounded-md border border-border bg-card px-2 py-1.5 text-left text-xs outline-none pointer-coarse:min-h-control hover:bg-control focus-visible:ring-2 focus-visible:ring-ring/50",
            !active && !task.completed && "text-muted-foreground",
          )}
        >
          <span className="flex min-w-0 items-center justify-between gap-1">
            <span className="truncate">{name}</span>
            {task.completed ? (
              <CheckIcon className="size-3 shrink-0 text-primary" aria-hidden />
            ) : working ? (
              <span className="shrink-0 tabular-nums text-muted-foreground">{value} %</span>
            ) : null}
          </span>
          {working ? <Progress value={value} className="h-0.5" aria-hidden /> : null}
        </button>
      </PopoverTrigger>
      <PopoverContent align="start" collisionPadding={16} className="w-72">
        <PopoverHeader>
          <PopoverTitle>{name}</PopoverTitle>
          <PopoverDescription className="font-mono text-xs">{task.type}</PopoverDescription>
        </PopoverHeader>
        <div className="flex flex-col gap-1">
          <Progress value={value} aria-label={t("steward.game.progress", { name })} />
          <div className="flex justify-between text-xs tabular-nums text-muted-foreground">
            <span>
              {task.amount.toLocaleString("en")} / {task.target.toLocaleString("en")}
            </span>
            <span>{task.completed ? t("steward.game.done-at", { at: date(task.completedAt) }) : `${value} %`}</span>
          </div>
        </div>
        <DetailsList details={task.details} />
        {working ? (
          <Button
            type="button"
            variant="outline"
            size="sm"
            onClick={() => {
              setOpen(false)
              /**
               * Completing closes the task at its amount and pays out that share of its aura and spins.
               */
              onAsk({
                path: "/api/smp/objective",
                body: { key: task.key },
                title: t("steward.game.complete-ask", { name }),
                description: t("steward.game.complete-note", { amount: task.amount, target: task.target }),
                confirm: t("steward.game.complete"),
              })
            }}
          >
            {t("steward.game.complete")}
          </Button>
        ) : null}
      </PopoverContent>
    </Popover>
  )
}
