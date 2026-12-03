import { useState, type KeyboardEvent } from "react"

import type { Npc, NpcMenu } from "@/lib/api"
import { ordered, stepNumbers, stepOf, type Language } from "@/lib/npc"
import { t } from "@/lib/texts"
import { useDialogueWords } from "@/components/steward/npc/dialogue-words"
import { DialoguePreview } from "@/components/steward/npc/preview"
import { menuName, type Measured } from "@/components/steward/npc/step-panel"
import { Button } from "@/components/ui/button"
import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogHeader,
  ResponsiveDialogTitle,
} from "@/components/ui/responsive-dialog"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"

type Position = { step: string; page: number } | { menu?: string }

/**
 * Follows the current draft from any step without changing the canvas selection or publishing it. The step picker
 * names the step the playthrough is on. Space or Enter continues, and a number key picks that answer.
 */
export function DialoguePlaythrough({
  npc,
  selected,
  language,
  menus,
  measured,
  onClose,
}: {
  npc: Npc
  selected?: string
  language: Language
  menus: NpcMenu[]
  measured: Measured
  onClose: () => void
}) {
  const [start, setStart] = useState(selected ?? npc.dialogue.start)
  const [position, setPosition] = useState<Position>({ step: start, page: 0 })
  const steps = ordered(npc.dialogue)
  const numbers = stepNumbers(npc.dialogue)
  const step = "step" in position ? stepOf(npc.dialogue, position.step) : undefined
  const page = "page" in position ? position.page : 0
  const menu = "menu" in position ? position.menu : undefined
  const words = useDialogueWords()
  const enter = (id: string) => setPosition({ step: id, page: 0 })
  const advance = (destination: { next?: string; menu?: string }) => {
    if (destination.menu) setPosition({ menu: destination.menu })
    else if (destination.next) enter(destination.next)
    else setPosition({})
  }
  /** Continues past the page shown: to the next page, or where a step without answers leads. */
  const proceed = () => {
    if (!step) return
    if (page + 1 < step.pages.length) setPosition({ step: step.id, page: page + 1 })
    else if (step.answers.length === 0) advance(step)
  }
  const onKeyDown = (event: KeyboardEvent<HTMLDivElement>) => {
    if (event.defaultPrevented || event.altKey || event.ctrlKey || event.metaKey || !step) return
    const control = event.target instanceof HTMLElement && event.target.closest("button, [role=combobox], input")
    if ((event.key === " " || event.key === "Enter") && !control) {
      event.preventDefault()
      proceed()
      return
    }
    const number = /^[1-9]$/.test(event.key) ? Number(event.key) : 0
    const answer = page + 1 >= step.pages.length ? step.answers[number - 1] : undefined
    if (answer !== undefined) {
      event.preventDefault()
      advance(answer)
    }
  }

  return (
    <ResponsiveDialog
      open
      onOpenChange={(open) => {
        if (!open) onClose()
      }}
    >
      <ResponsiveDialogContent
        className="sm:max-w-lg"
        aria-describedby={undefined}
        onKeyDown={onKeyDown}
        onOpenAutoFocus={(event) => {
          // The step picker would take the first focus and swallow Space and Enter, which continue the dialogue.
          event.preventDefault()
          if (event.target instanceof HTMLElement) event.target.focus({ preventScroll: true })
        }}
      >
        <ResponsiveDialogHeader>
          <ResponsiveDialogTitle>{t("steward.npcs.browser-preview")}</ResponsiveDialogTitle>
        </ResponsiveDialogHeader>
        <div className="flex flex-col gap-3">
          <div className="flex flex-wrap items-center gap-2">
            <Select
              value={step?.id ?? start}
              onValueChange={(id) => {
                setStart(id)
                enter(id)
              }}
            >
              <SelectTrigger aria-label={t("steward.npcs.start-here")}>
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                {steps.map(({ step: option }) => (
                  <SelectItem key={option.id} value={option.id}>
                    {t("steward.npcs.step-number", { number: numbers.get(option.id) ?? 1 })}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
            <Button type="button" variant="outline" onClick={() => enter(start)}>
              {t("steward.npcs.preview-restart")}
            </Button>
          </div>
          <p className="text-caption text-muted-foreground">{t("steward.npcs.playthrough-keys")}</p>
          {step ? (
            <>
              <DialoguePreview npc={npc} step={step} pageIndex={page} language={language} measured={measured} />
              <div className="flex flex-col gap-2">
                {page + 1 < step.pages.length ? (
                  <Button type="button" onClick={() => setPosition({ step: step.id, page: page + 1 })}>
                    {t("steward.npcs.next-page")}
                  </Button>
                ) : step.answers.length > 0 ? (
                  step.answers.map((answer, index) => (
                    <Button key={index} type="button" variant="outline" onClick={() => advance(answer)}>
                      {words(answer.text[language], language) || t("steward.npcs.answer-number", { index: index + 1 })}
                    </Button>
                  ))
                ) : (
                  <Button type="button" onClick={() => advance(step)}>
                    {step.next
                      ? t("steward.npcs.preview-continue")
                      : step.menu
                        ? menuName(menus, step.menu, language)
                        : t("steward.npcs.end")}
                  </Button>
                )}
              </div>
            </>
          ) : (
            <p role="status" className="rounded-md border p-3 text-label">
              {menu ? menuName(menus, menu, language) : t("steward.npcs.end")}
            </p>
          )}
        </div>
      </ResponsiveDialogContent>
    </ResponsiveDialog>
  )
}
