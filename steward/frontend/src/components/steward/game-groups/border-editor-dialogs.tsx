import { SpinnerIcon } from "@/components/ui/icons"
import type { FormEvent } from "react"

import {
  purposeMessageKey,
  topicForPurpose,
  type AreaEditorPurpose,
} from "@/components/steward/game-groups/border-editor-model"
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
              <label htmlFor={`new-area-name-${purpose}`} className="text-label font-medium">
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
                <p role="alert" className="text-caption text-destructive">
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
    <div className="flex flex-col gap-2 rounded-md border border-border bg-card p-3">
      <p className="text-label text-muted-foreground">{messageText}</p>
      <div className="flex flex-wrap items-center gap-2">
        {kind === "foreign-purpose" && purpose && jumpToTopic ? (
          <Button type="button" variant="outline" size="sm" onClick={() => jumpToTopic(topicForPurpose(purpose))}>
            {t("steward.game.game-draft-open-topic", {
              topic: t("steward.game.area-purpose", { purpose: purposeMessageKey(purpose) }),
            })}
          </Button>
        ) : null}
        <Button type="button" variant="secondary" size="sm" disabled={disabled} onClick={onRequestClose}>
          {t("steward.game.close-game-draft")}
        </Button>
      </div>
    </div>
  )
}
