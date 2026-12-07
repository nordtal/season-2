import { Hint } from "@/components/steward/status"
import { FingerprintIcon, PencilIcon, PlusIcon, TrashIcon } from "@/components/ui/icons"
import { TERM_ICON } from "@/components/steward/term-icons"
import { useState } from "react"

import type { Me, SecurityKey } from "@/lib/api"
import { useRegisterKey, useRemoveKey, useRenameKey } from "@/lib/queries"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { Skeleton, SkeletonText } from "@/components/steward/query-state"
import { Button } from "@/components/ui/button"
import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogDescription,
  ResponsiveDialogFooter,
  ResponsiveDialogHeader,
  ResponsiveDialogTitle,
} from "@/components/ui/responsive-dialog"
import { Input } from "@/components/ui/input"
import { Label } from "@/components/ui/label"
import { t } from "@/lib/texts"

/**
 * The state and the three dialogs of the key list. They are held above the popover, so an open dialog outlives the popover.
 */
export type SecurityKeyActions = ReturnType<typeof useSecurityKeyActions>

export function useSecurityKeyActions(me: Me | undefined) {
  const keys = me?.keys ?? []
  const add = useRegisterKey()
  const rename = useRenameKey()
  const remove = useRemoveKey()
  const [adding, setAdding] = useState(false)
  const [label, setLabel] = useState("")
  const [renaming, setRenaming] = useState<SecurityKey | null>(null)
  const [newLabel, setNewLabel] = useState("")
  const [removing, setRemoving] = useState<SecurityKey | null>(null)

  return {
    keys,
    waiting: me === undefined,
    add,
    rename,
    remove,
    adding,
    label,
    setLabel,
    renaming,
    newLabel,
    setNewLabel,
    removing,
    relyingPartyId: me?.relyingPartyId ?? "nordtal.eu",
    onlyFactor: keys.length === 1 && !me?.authenticator,
    startAdding() {
      add.reset()
      setLabel("")
      setAdding(true)
    },
    startRenaming(key: SecurityKey) {
      rename.reset()
      setNewLabel(key.label)
      setRenaming(key)
    },
    startRemoving(key: SecurityKey) {
      remove.reset()
      setRemoving(key)
    },
    closeAdding: () => setAdding(false),
    closeRenaming: () => setRenaming(null),
    closeRemoving: () => setRemoving(null),
    get asking() {
      return adding || renaming !== null || removing !== null
    },
  }
}

const WAITING_KEYS = [0, 1]

/** A missing backup answer is not a no, so only a definite no asks for a second key. */
export function SecurityKeyList({ state }: { state: SecurityKeyActions }) {
  const { keys } = state
  const onlyOneAndItIsPhysical = keys.length === 1 && keys[0].backedUp === false
  const failure = state.add.error ?? state.rename.error

  return (
    <div className="flex flex-col gap-1">
      <div className="flex items-center justify-between gap-2">
        <h3 className="text-subhead text-foreground">{t("steward.keys.heading")}</h3>
        <Button type="button" variant="ghost" onClick={() => state.startAdding()}>
          <PlusIcon aria-hidden />
          {t("steward.keys.add")}
        </Button>
      </div>

      {state.waiting ? (
        <ul className="flex flex-col">
          {WAITING_KEYS.map((index) => (
            <li key={index} className="flex items-center gap-2 py-1">
              <Skeleton className="size-4 shrink-0 rounded-sm" />
              <div className="flex min-w-0 flex-1 flex-col">
                <SkeletonText width="long" className="max-w-40 text-body" />
                <SkeletonText width="medium" className="max-w-32 text-caption" />
              </div>
            </li>
          ))}
        </ul>
      ) : keys.length === 0 ? (
        <p className="px-1 py-2 text-body text-muted-foreground">{t("steward.keys.no-key")}</p>
      ) : (
        <ul className="flex flex-col">
          {keys.map((key) => (
            <li key={key.id} className="flex items-center gap-2 py-1">
              <TERM_ICON.securityKey className="size-3 shrink-0 text-muted-foreground" aria-hidden />
              <div className="flex min-w-0 flex-1 flex-col">
                <span className="truncate text-body">{key.label}</span>
                <span className="truncate text-caption text-muted-foreground">
                  {key.lastUsedAt
                    ? t("steward.keys.last-used", { at: key.lastUsedAt })
                    : t("steward.keys.registered", { at: key.registeredAt })}
                </span>
              </div>
              <Hint tip={t("steward.keys.rename", { key: key.label })}>
                <Button
                  type="button"
                  variant="ghost"
                  size="icon"
                  aria-label={t("steward.keys.rename", { key: key.label })}
                  onClick={() => state.startRenaming(key)}
                >
                  <PencilIcon aria-hidden />
                </Button>
              </Hint>
              <Hint
                tip={state.onlyFactor ? t("steward.keys.only-factor") : t("steward.keys.remove", { key: key.label })}
              >
                <Button
                  type="button"
                  variant="ghost"
                  size="icon"
                  aria-label={t("steward.keys.remove", { key: key.label })}
                  disabled={state.onlyFactor}
                  onClick={() => state.startRemoving(key)}
                >
                  <TrashIcon aria-hidden />
                </Button>
              </Hint>
            </li>
          ))}
        </ul>
      )}

      {failure ? (
        <p role="alert" className="px-1 text-caption text-destructive-text">
          {failure.message}
        </p>
      ) : null}

      {onlyOneAndItIsPhysical ? (
        <p className="px-1 text-caption text-muted-foreground">{t("steward.keys.not-backed-up")}</p>
      ) : null}
    </div>
  )
}

export function SecurityKeyDialogs({ state }: { state: SecurityKeyActions }) {
  const { add, rename, remove } = state

  return (
    <>
      <ResponsiveDialog open={state.adding} onOpenChange={(open) => open || state.closeAdding()}>
        <ResponsiveDialogContent className="sm:max-w-md">
          <form
            className="flex flex-col gap-4"
            onSubmit={(event) => {
              event.preventDefault()
              add.mutate(state.label.trim() || t("steward.keys.second-key"), {
                onSuccess: () => {
                  state.closeAdding()
                  state.setLabel("")
                },
              })
            }}
          >
            <ResponsiveDialogHeader>
              <ResponsiveDialogTitle>{t("steward.keys.add-title")}</ResponsiveDialogTitle>
              <ResponsiveDialogDescription>
                {t("steward.keys.add-note", { domain: state.relyingPartyId })}
              </ResponsiveDialogDescription>
            </ResponsiveDialogHeader>

            <div className="flex flex-col gap-1.5">
              <Label htmlFor="new-key-label">{t("steward.keys.call-this-one")}</Label>
              <Input
                id="new-key-label"
                value={state.label}
                onChange={(event) => state.setLabel(event.target.value)}
                placeholder={t("steward.keys.second-key")}
                maxLength={64}
                autoComplete="off"
                autoFocus
              />
            </div>

            {add.error ? (
              <p role="alert" className="text-body text-destructive-text">
                {add.error.message}
              </p>
            ) : null}

            <ResponsiveDialogFooter>
              <Button type="button" variant="outline" onClick={state.closeAdding}>
                {t("steward.form.cancel")}
              </Button>
              <Button type="submit" disabled={add.isPending}>
                <FingerprintIcon aria-hidden />
                {add.isPending ? t("steward.keys.waiting") : t("steward.keys.register")}
              </Button>
            </ResponsiveDialogFooter>
          </form>
        </ResponsiveDialogContent>
      </ResponsiveDialog>

      <ResponsiveDialog open={state.renaming !== null} onOpenChange={(open) => open || state.closeRenaming()}>
        <ResponsiveDialogContent className="sm:max-w-md" aria-describedby={undefined}>
          <form
            className="flex flex-col gap-4"
            onSubmit={(event) => {
              event.preventDefault()
              const key = state.renaming
              if (!key) return
              rename.mutate({ id: key.id, label: state.newLabel.trim() }, { onSuccess: () => state.closeRenaming() })
            }}
          >
            <ResponsiveDialogHeader>
              <ResponsiveDialogTitle>{t("steward.keys.rename-title")}</ResponsiveDialogTitle>
            </ResponsiveDialogHeader>

            <Input
              aria-label={t("steward.keys.new-name", { key: state.renaming?.label ?? "" })}
              value={state.newLabel}
              onChange={(event) => state.setNewLabel(event.target.value)}
              maxLength={64}
              autoComplete="off"
              autoFocus
            />

            {rename.error ? (
              <p role="alert" className="text-body text-destructive-text">
                {rename.error.message}
              </p>
            ) : null}

            <ResponsiveDialogFooter>
              <Button type="button" variant="outline" onClick={state.closeRenaming}>
                {t("steward.form.cancel")}
              </Button>
              <Button type="submit" disabled={rename.isPending || !state.newLabel.trim()}>
                {t("steward.form.save")}
              </Button>
            </ResponsiveDialogFooter>
          </form>
        </ResponsiveDialogContent>
      </ResponsiveDialog>

      {/* The dialog asks first, because the wrong one of two keys looks like the right one until the admin reads the name. */}
      <AskThenAct
        open={state.removing !== null}
        onOpenChange={(open) => open || state.closeRemoving()}
        title={t("steward.keys.remove-title", { key: state.removing?.label ?? "" })}
        description={t("steward.keys.remove-note")}
        cancel={t("steward.keys.keep-it")}
        action={t("steward.keys.remove-it")}
        destructive
        act={() => (state.removing ? remove.mutateAsync(state.removing.id) : undefined)}
      />
    </>
  )
}
