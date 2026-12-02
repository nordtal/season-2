import { PageHead } from "@/components/steward/page-head"
import { Skeleton } from "@/components/steward/query-state"
import { CaretDownIcon, CaretLeftIcon, CaretRightIcon, CaretUpIcon, TrashIcon, XIcon } from "@/components/ui/icons"

import type { Npc, NpcStep } from "@/lib/api"
import { type Language, missingCount, ordered, setStart } from "@/lib/npc"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import { DialoguePreview } from "@/components/steward/npc/preview"
import type { Edit, Measured } from "@/components/steward/npc/step-panel"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { Tabs, TabsList, TabsTrigger } from "@/components/ui/tabs"

/** Header bar at the top of the inspector naming the selected step and its step-level actions. */
export function InspectorHeader({
  npc,
  step,
  number,
  edit,
  onDeleteStep,
  onClose,
}: {
  npc: Npc
  step: NpcStep
  number: number
  edit: Edit
  onDeleteStep: (id: string) => void
  /** Closes the dialog the inspector sits in, beside the step-level actions. */
  onClose?: () => void
}) {
  return (
    <div className="flex shrink-0 items-center justify-between gap-2 border-b px-3 py-2">
      <h2 className="truncate text-heading font-semibold font-heading text-foreground tnum">
        {t("steward.npcs.step-number", { number })}
      </h2>
      <div className="flex shrink-0 items-center gap-1">
        {npc.dialogue.start === step.id ? null : (
          <Button type="button" variant="ghost" size="sm" onClick={() => edit((draft) => setStart(draft, step.id))}>
            {t("steward.npcs.start-here")}
          </Button>
        )}
        {npc.dialogue.steps.length <= 1 ? null : (
          <Button type="button" variant="ghost" size="sm" onClick={() => onDeleteStep(step.id)}>
            <TrashIcon aria-hidden />
            {t("steward.npcs.delete-step")}
          </Button>
        )}
        {onClose ? (
          <Hint tip={t("steward.form.close")}>
            <Button type="button" variant="ghost" size="sm" aria-label={t("steward.form.close")} onClick={onClose}>
              <XIcon aria-hidden />
              {t("steward.form.close")}
            </Button>
          </Hint>
        ) : null}
      </div>
    </div>
  )
}

/** Shown in the inspector when no step is selected: dialogue counts only. */
export function InspectorEmpty({ npc }: { npc: Npc }) {
  const entries = ordered(npc.dialogue)
  const missing = entries.reduce((sum, { step }) => sum + missingCount(step), 0)
  const unlinked = entries.filter((entry) => !entry.linked).length
  return (
    <div className="flex flex-col">
      <div className="flex shrink-0 items-center border-b px-3 py-2.5">
        <h2 className="text-heading font-semibold font-heading text-foreground">{t("steward.npcs.graph")}</h2>
      </div>
      <dl className="grid grid-cols-3 gap-3 p-3">
        <div className="flex flex-col gap-1 rounded-md bg-secondary/50 p-3">
          <dt className="text-xs font-heading text-muted-foreground">{t("steward.npcs.steps")}</dt>
          <dd className="text-title font-semibold tnum">{entries.length}</dd>
        </div>
        <div className="flex flex-col gap-1 rounded-md bg-secondary/50 p-3">
          <dt className="text-xs font-heading text-muted-foreground">{t("steward.npcs.summary-missing")}</dt>
          <dd className={cn("text-title font-semibold tnum", missing > 0 && "text-destructive")}>{missing}</dd>
        </div>
        <div className="flex flex-col gap-1 rounded-md bg-secondary/50 p-3">
          <dt className="text-xs font-heading text-muted-foreground">{t("steward.npcs.summary-unlinked")}</dt>
          <dd className={cn("text-title font-semibold tnum", unlinked > 0 && "text-warning")}>{unlinked}</dd>
        </div>
      </dl>
    </div>
  )
}

/** Sticky collapsible preview docked at the bottom of the inspector, following canvas language and focused page. */
export function InspectorPreview({
  npc,
  step,
  pageIndex,
  language,
  measured,
  open,
  onToggle,
  onSelectPage,
}: {
  npc: Npc
  step: NpcStep
  pageIndex: number
  language: Language
  measured: Measured
  open: boolean
  onToggle: () => void
  onSelectPage: (pageIndex: number) => void
}) {
  const Caret = open ? CaretDownIcon : CaretUpIcon
  const clampedPage = Math.min(pageIndex, step.pages.length - 1)
  return (
    <section className="shrink-0 border-t bg-popover px-3 py-1">
      <div className="flex items-center justify-between gap-2">
        <Button
          type="button"
          variant="ghost"
          size="xs"
          className="-ml-1.5 text-muted-foreground"
          aria-expanded={open}
          onClick={onToggle}
        >
          <Caret aria-hidden />
          {t("steward.npcs.preview")}
        </Button>
        {open && step.pages.length > 1 ? (
          step.pages.length > 8 ? (
            <div className="flex items-center gap-1">
              <Hint tip={t("steward.npcs.previous-page")}>
                <Button
                  type="button"
                  variant="ghost"
                  size="icon-xs"
                  disabled={clampedPage <= 0}
                  aria-label={t("steward.npcs.previous-page")}
                  onClick={() => onSelectPage(Math.max(0, clampedPage - 1))}
                >
                  <CaretLeftIcon aria-hidden />
                </Button>
              </Hint>
              <span className="min-w-10 text-center text-xs text-muted-foreground tnum">
                {t("steward.npcs.page-of", { current: clampedPage + 1, total: step.pages.length })}
              </span>
              <Hint tip={t("steward.npcs.next-page")}>
                <Button
                  type="button"
                  variant="ghost"
                  size="icon-xs"
                  disabled={clampedPage >= step.pages.length - 1}
                  aria-label={t("steward.npcs.next-page")}
                  onClick={() => onSelectPage(Math.min(step.pages.length - 1, clampedPage + 1))}
                >
                  <CaretRightIcon aria-hidden />
                </Button>
              </Hint>
            </div>
          ) : (
            <Tabs value={String(clampedPage)} onValueChange={(value) => onSelectPage(Number(value))}>
              <TabsList>
                {step.pages.map((_, index) => (
                  <TabsTrigger key={index} value={String(index)} className="px-2 text-xs tnum">
                    {index + 1}
                  </TabsTrigger>
                ))}
              </TabsList>
            </Tabs>
          )
        ) : null}
      </div>
      {open ? (
        <div className="mt-1">
          <DialoguePreview npc={npc} step={step} pageIndex={pageIndex} language={language} measured={measured} />
        </div>
      ) : null}
    </section>
  )
}

/** The editor before its NPC is read: page head, tabs, then canvas placeholder. */
export function NpcEditorWaiting() {
  return (
    <div className="flex flex-col gap-3" role="status" aria-busy="true">
      <PageHead title={t("steward.npcs.title")} />
      <span className="sr-only">{t("steward.failure.loading")}</span>
      <Skeleton className="h-8 w-40" />
      <Skeleton className="h-npc-canvas w-full" />
    </div>
  )
}
