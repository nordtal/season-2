import { SpinnerIcon } from "@/components/ui/icons"
import type { FormEvent } from "react"

import {
  captureModeKey,
  purposeMessageKey,
  topicForPurpose,
  validateAreaShape,
  type AreaEditorPurpose,
  type AreaShape,
  type AreaShapeProblem,
  type LiveDraft,
  type ProtocolAnswer,
} from "@/components/steward/game-groups/border-editor-model"
import type { PlanMarker } from "@/components/steward/settings-kit/plan-view"
import { TERM_ICON } from "@/components/steward/term-icons"
import { WorldIcon } from "@/components/steward/world-icon"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import {
  ResponsiveAlertDialog,
  ResponsiveAlertDialogCancel,
  ResponsiveAlertDialogContent,
  ResponsiveAlertDialogDescription,
  ResponsiveAlertDialogFooter,
  ResponsiveAlertDialogHeader,
  ResponsiveAlertDialogTitle,
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogFooter,
  ResponsiveDialogHeader,
  ResponsiveDialogTitle,
} from "@/components/ui/responsive-dialog"
import { t } from "@/lib/texts"
import { useTier } from "@/lib/viewport"

/** Modal dialogs owned by AreaEditorPanel: new-area name entry and foreign-draft close confirmation. */
export function AreaEditorDialogs({
  purpose,
  nameDialogOpen,
  onNameDialogOpenChange,
  newName,
  onNewNameChange,
  dialogError,
  busy,
  onSubmitName,
  confirmForeignClose,
  onConfirmForeignCloseChange,
  foreignWorld,
  onConfirmDiscard,
}: {
  purpose: AreaEditorPurpose
  nameDialogOpen: boolean
  onNameDialogOpenChange: (open: boolean) => void
  newName: string
  onNewNameChange: (next: string) => void
  dialogError: string | null
  busy: boolean
  onSubmitName: (event: FormEvent) => void
  confirmForeignClose: boolean
  onConfirmForeignCloseChange: (open: boolean) => void
  foreignWorld: string
  onConfirmDiscard: () => void
}) {
  const isPhone = useTier() === "phone"
  return (
    <>
      <ResponsiveDialog open={nameDialogOpen} onOpenChange={onNameDialogOpenChange}>
        <ResponsiveDialogContent className="sm:max-w-sm">
          <ResponsiveDialogHeader>
            <ResponsiveDialogTitle>{t("steward.game.new-area-in-game")}</ResponsiveDialogTitle>
          </ResponsiveDialogHeader>
          <form className="flex flex-col gap-4" onSubmit={onSubmitName}>
            <div className="flex flex-col gap-1.5">
              <label htmlFor={`new-area-name-${purpose}`} className="text-body font-medium">
                {t("steward.game.polygon-name")}
              </label>
              <Input
                id={`new-area-name-${purpose}`}
                autoFocus={!isPhone}
                value={newName}
                disabled={busy}
                onChange={(event) => onNewNameChange(event.target.value)}
              />
              {dialogError ? (
                <p role="alert" className="text-caption text-destructive-text">
                  {dialogError}
                </p>
              ) : null}
            </div>
            <ResponsiveDialogFooter>
              <Button type="button" variant="outline" disabled={busy} onClick={() => onNameDialogOpenChange(false)}>
                {t("steward.form.cancel")}
              </Button>
              <Button type="submit" disabled={busy || newName.trim() === ""}>
                {busy ? <SpinnerIcon className="animate-spin" aria-hidden /> : null}
                {t("steward.game.create-area-action")}
              </Button>
            </ResponsiveDialogFooter>
          </form>
        </ResponsiveDialogContent>
      </ResponsiveDialog>

      <ResponsiveAlertDialog open={confirmForeignClose} onOpenChange={onConfirmForeignCloseChange}>
        <ResponsiveAlertDialogContent>
          <ResponsiveAlertDialogHeader>
            <ResponsiveAlertDialogTitle>{t("steward.game.game-draft-close-confirm-title")}</ResponsiveAlertDialogTitle>
            <ResponsiveAlertDialogDescription>
              {t("steward.game.game-draft-close-confirm-body", { world: foreignWorld })}
            </ResponsiveAlertDialogDescription>
          </ResponsiveAlertDialogHeader>
          <ResponsiveAlertDialogFooter>
            <ResponsiveAlertDialogCancel disabled={busy}>{t("steward.form.cancel")}</ResponsiveAlertDialogCancel>
            <Button type="button" variant="destructive" disabled={busy} onClick={onConfirmDiscard}>
              {t("steward.game.close-game-draft")}
            </Button>
          </ResponsiveAlertDialogFooter>
        </ResponsiveAlertDialogContent>
      </ResponsiveAlertDialog>
    </>
  )
}

/** Banner shown when an in-game area draft belongs to another topic, another browser tab, or lacks browser metadata. */
export function ForeignDraftBanner({
  kind,
  world,
  purpose,
  disabled,
  jumpToTopic,
  onRequestClose,
}: {
  kind: "foreign-purpose" | "other-tab" | "unidentified"
  world: string
  purpose?: AreaEditorPurpose
  disabled: boolean
  jumpToTopic?: (topic: ReturnType<typeof topicForPurpose>) => void
  onRequestClose: () => void
}) {
  const messageText =
    kind === "foreign-purpose" && purpose
      ? t("steward.game.game-draft-other-purpose", {
          purpose: t("steward.game.area-purpose", { purpose: purposeMessageKey(purpose) }),
          world,
        })
      : kind === "unidentified"
        ? t("steward.game.game-draft-unidentified", { world })
        : t("steward.game.game-draft-other-tab", { world })
  return (
    <div className="flex flex-col gap-2 border-t border-border pt-3">
      <p className="text-body text-muted-foreground">{messageText}</p>
      <div className="flex flex-wrap items-center gap-2">
        {kind === "foreign-purpose" && purpose && jumpToTopic ? (
          <Button type="button" variant="outline" onClick={() => jumpToTopic(topicForPurpose(purpose))}>
            {t("steward.game.game-draft-open-topic", {
              topic: t("steward.game.area-purpose", { purpose: purposeMessageKey(purpose) }),
            })}
          </Button>
        ) : null}
        <Button type="button" variant="secondary" disabled={disabled} onClick={onRequestClose}>
          {t("steward.game.close-game-draft")}
        </Button>
      </div>
    </div>
  )
}

/** Translates a non-ok area draft protocol response into a localized admin error string. */
export function describeProtocolError(
  answer: ProtocolAnswer | undefined,
  fallbackWorld: string,
  fallback?: string,
): string {
  if (answer?.status === "hotbar-full") return t("steward.game.game-draft-hotbar-full")
  if (answer?.status === "unloaded-world") {
    return t("steward.game.game-draft-unloaded-world", { world: answer.world ?? fallbackWorld })
  }
  if (answer?.status === "capture-active") {
    return t("steward.game.game-draft-busy", {
      mode: t("steward.game.capture-mode", { mode: captureModeKey(answer.activeMode) }),
    })
  }
  if (answer?.status === "wrong-world") {
    return t("steward.game.game-draft-wrong-world-existing", {
      playerWorld: answer.playerWorld ?? "",
      world: answer.world ?? fallbackWorld,
    })
  }
  return fallback ?? t("steward.game.area-draft-failed")
}

/** Formats a geometry validation problem into a localized admin message. */
export function formatAreaProblem(problem: AreaShapeProblem): string {
  if (problem.kind === "too-few-corners") return t("steward.settings-kit.corners-minimum")
  if (problem.kind === "self-intersects") return t("steward.game.area-self-intersects")
  if (problem.kind === "outside-map") return t("steward.game.area-outside-map", { x: problem.x, z: problem.z })
  return t("steward.game.area-inverted-height", { bottom: problem.bottom, top: problem.top })
}

/** Returns a PlanMarker for the live player position when it matches `activeWorld`. */
export function livePlayerMarker(draft: LiveDraft | null, activeWorld: string): PlanMarker | null {
  const player = draft?.player
  if (!player) return null
  if (player.world && player.world !== activeWorld) return null
  return {
    id: "live-player",
    label: t("steward.game.game-draft-player"),
    at: { x: player.x, z: player.z },
  }
}

/** Banner shown while a previous CLOSE request failed after shapes were copied into Steward's draft. */
export function PendingCloseBanner({
  world,
  disabled,
  onRetryClose,
}: {
  world: string
  disabled: boolean
  onRetryClose: () => void
}) {
  return (
    <div className="flex flex-col gap-2 rounded-md border border-border bg-card p-3">
      <div className="flex flex-wrap items-center gap-1.5 text-body">
        <span>{t("steward.game.editing-areas")}</span>
        <WorldIcon world={world} />
        <span className="font-mono">{world}</span>
      </div>
      <div className="flex flex-wrap items-center gap-2">
        <Button type="button" variant="secondary" disabled={disabled} onClick={onRetryClose}>
          {t("steward.game.close-game-draft")}
        </Button>
      </div>
    </div>
  )
}

/** Compact live shape list inside AreaEditorPanel showing names, corner counts, heights, errors and edge warnings. */
export function LiveDraftShapeList({
  shapes,
  heights,
  overworld,
}: {
  shapes: readonly AreaShape[]
  heights: boolean
  overworld: boolean
}) {
  if (shapes.length === 0) return null
  return (
    <ul data-slot="live-draft-shapes" className="flex flex-col gap-1.5 border-t border-border pt-2">
      {shapes.map((shape, index) => {
        const label = shape.name || t("steward.game.area-numbered", { index: index + 1 })
        const problems = validateAreaShape(shape, { heights, overworld })
        return (
          <li key={`${label}-${index}`} className="flex flex-col gap-0.5 text-caption">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <span
                className={problems.length > 0 ? "font-medium text-destructive-text" : "font-medium text-foreground"}
              >
                {label}
              </span>
              <span className="flex items-center gap-2 text-muted-foreground tnum">
                <span>{t("steward.settings-kit.border-corners", { count: shape.corners.length })}</span>
                {heights ? (
                  <span>{t("steward.game.game-draft-height", { bottom: shape.bottom, top: shape.top })}</span>
                ) : null}
              </span>
            </div>
            {problems.map((problem) => (
              <p key={problem.kind} role="alert" className="flex items-center gap-1 text-destructive-text">
                <TERM_ICON.warning aria-hidden className="size-3 shrink-0" />
                <span>{formatAreaProblem(problem)}</span>
              </p>
            ))}
          </li>
        )
      })}
    </ul>
  )
}
