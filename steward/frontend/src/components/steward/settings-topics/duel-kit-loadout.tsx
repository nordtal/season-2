import { ArrowDownIcon, ArrowSquareInIcon, ArrowUpIcon, InfoIcon, TrashIcon } from "@/components/ui/icons"
import { useCallback, useEffect, useRef, useState } from "react"

import { DraftDot } from "@/components/steward/draft-dot"
import { SavedOverrideDot } from "@/components/steward/field"
import { EnchantmentBadges, useItemDetails } from "@/components/steward/game-item"
import { NamespaceBadge, ReferenceInspectTrigger, ReferenceMark } from "@/components/steward/game-reference"
import { CaptureSessionControls } from "@/components/steward/game-groups/in-game-capture"
import { useTakeIn } from "@/components/steward/game-groups/take-in"
import { envOverrideCopy, NumberBox } from "@/components/steward/settings-kit/fields"
import { SettingActions, settingStatus } from "@/components/steward/settings-kit/setting-cell"
import type { LoadoutRow } from "@/components/steward/settings-topics/duel-kit-keys"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import type { ConfigReference, GameData } from "@/lib/api"
import { resolveGameReference, resolveObservedItem } from "@/lib/references"
import { fieldId } from "@/lib/setting-groups"
import { t } from "@/lib/texts"
import type { SettingGroupState } from "@/lib/use-setting-group"
import { cn } from "@/lib/utils"

/** Moves focus to `node` when it is mounted and enabled, returning whether focus moved. */
export function focusEnabled(node: HTMLElement | null | undefined): boolean {
  if (!node || !node.isConnected) return false
  if ("disabled" in node && node.disabled === true) return false
  node.focus()
  return true
}

/** Focuses the first enabled action button or input inside the loadout row keyed by `rowKey`. */
export function focusFirstEnabledInRow(rowKey: string): boolean {
  const row = document.querySelector<HTMLElement>(`[data-loadout-row="${CSS.escape(rowKey)}"]`)
  if (!row) return false
  const actions = row.querySelector<HTMLElement>("[data-loadout-actions]")
  const actionTarget = actions?.querySelector<HTMLElement>("button:not(:disabled)")
  if (focusEnabled(actionTarget)) return true
  const fallback = row.querySelector<HTMLElement>("button:not(:disabled), input:not(:disabled)")
  return focusEnabled(fallback)
}

/** Resolves a loadout piece against observed NBT item data or the typed item catalogue. */
export function resolveLoadoutPiece(
  piece: LoadoutRow,
  customName: string | undefined,
  itemRef: ConfigReference,
  game: GameData | undefined,
  expectedVersion: string | undefined,
) {
  if (piece.data.trim() !== "") {
    return resolveObservedItem(piece.item, game, { service: "smp", customName })
  }
  return resolveGameReference({
    reference: itemRef,
    value: piece.item,
    game,
    service: "smp",
    expectedVersion,
    mode: "typed",
    customName,
  })
}

/** Compact summary line for one loadout item inside a kit row tooltip. */
export function LoadoutLine({
  piece,
  itemRef,
  game,
  expectedVersion,
}: {
  piece: LoadoutRow
  itemRef: ConfigReference
  game: GameData | undefined
  expectedVersion: string | undefined
}) {
  const details = useItemDetails(piece.data, "smp")
  const resolved = resolveLoadoutPiece(piece, details.name, itemRef, game, expectedVersion)
  const name = resolved.label || t("steward.game.item")
  return <li>{t("steward.game.loadout-line", { amount: piece.amount, name })}</li>
}

/** Editable subgrid row for one item in a duel kit loadout. */
export function LoadoutRowView({
  duels,
  kitKey,
  rowKey,
  kitIndex,
  pieceIndex,
  total,
  piece,
  itemRef,
  game,
  expectedVersion,
  disabled,
  registerCaptureButton,
  onFallbackFocus,
  onReplace,
  onMove,
  onRemove,
}: {
  duels: SettingGroupState<"smp/duels">
  kitKey: string
  rowKey: string
  kitIndex: number
  pieceIndex: number
  total: number
  piece: LoadoutRow
  itemRef: ConfigReference
  game: GameData | undefined
  expectedVersion: string | undefined
  disabled: boolean
  registerCaptureButton: (key: string, node: HTMLButtonElement | null) => void
  onFallbackFocus: () => void
  onReplace: (next: LoadoutRow) => void
  onMove: (delta: -1 | 1) => void
  onRemove: () => void
}) {
  const details = useItemDetails(piece.data, "smp")
  const resolved = resolveLoadoutPiece(piece, details.name, itemRef, game, expectedVersion)
  const name = resolved.label || t("steward.game.item")
  const unknown = resolved.status === "unknown"
  const itemPath = `duel-kits.${kitIndex}.loadout.${pieceIndex}.item`
  const amountPath = `duel-kits.${kitIndex}.loadout.${pieceIndex}.amount`
  const dataPath = `duel-kits.${kitIndex}.loadout.${pieceIndex}.data`
  const itemId = fieldId(duels.id, itemPath)
  const amountId = fieldId(duels.id, amountPath)
  const dataId = fieldId(duels.id, dataPath)
  const draftKey = `${kitKey}:${rowKey}:amount`
  const amountNode = duels.node(amountPath)
  const amountLabel = amountNode.label
  const amountLocked = duels.environmentOverridden(amountPath)
  const amountDisabled = disabled || amountLocked
  const { note: amountEnvNote, hint: amountEnvHint } = amountLocked ? envOverrideCopy(duels, amountPath) : {}
  const amountError = duels.errorAt(amountPath)
  const itemError = duels.errorAt(itemPath)
  const dataError = duels.errorAt(dataPath)
  const amountStatus = settingStatus(duels, amountPath)
  const { changed: amountChanged, overridden: amountOverridden } = duels.fieldState(amountPath)
  const unreadEntry = duels.unreadDraft(draftKey)

  const amountStatusId = amountStatus ? `${amountId}-status` : undefined
  const amountNoteId = amountEnvNote ? `${amountId}-note` : undefined
  const amountErrorId = amountError ? `${amountId}-error` : undefined
  const itemErrorId = itemError ? `${itemId}-error` : undefined
  const dataErrorId = dataError ? `${dataId}-error` : undefined
  const amountDescribedBy = [amountStatusId, amountNoteId, amountErrorId].filter(Boolean).join(" ") || undefined

  const localCaptureButton = useRef<HTMLButtonElement | null>(null)
  const [recoverFocusSeq, setRecoverFocusSeq] = useState(0)
  const setCaptureButton = useCallback(
    (node: HTMLButtonElement | null) => {
      localCaptureButton.current = node
      registerCaptureButton(rowKey, node)
    },
    [registerCaptureButton, rowKey],
  )
  const capture = useTakeIn({
    purpose: "DUEL_KIT",
    onTaken: ({ item, data }) => onReplace({ ...piece, item, data }),
    onEnded: () => setRecoverFocusSeq((count) => count + 1),
  })

  useEffect(() => {
    if (recoverFocusSeq === 0) return
    if (focusEnabled(localCaptureButton.current)) return
    if (focusFirstEnabledInRow(rowKey)) return
    onFallbackFocus()
  }, [recoverFocusSeq, rowKey, onFallbackFocus])

  return (
    <div
      id={dataId}
      tabIndex={-1}
      aria-describedby={dataErrorId}
      data-slot="field"
      data-loadout-row={rowKey}
      className="grid grid-cols-1 gap-y-2 py-2.5 outline-none transition-shadow @inspector-fields/inspector-fields:col-span-full @inspector-fields/inspector-fields:grid-cols-subgrid @inspector-fields/inspector-fields:items-center data-[field-highlight=true]:ring-2 data-[field-highlight=true]:ring-primary data-[field-highlight=true]:ring-offset-2 data-[field-highlight=true]:ring-offset-background"
    >
      <div
        id={itemId}
        tabIndex={-1}
        aria-describedby={itemErrorId}
        className="flex min-w-0 items-center gap-2 outline-none"
      >
        <ReferenceMark resolved={resolved} icons={game?.icons} size={24} />
        <div className="flex min-w-0 flex-1 flex-col gap-0.5">
          <div className="flex min-w-0 items-center gap-1.5">
            <span className={cn("truncate text-body font-medium", unknown && "font-mono text-caption text-warning")}>
              {name}
            </span>
            <NamespaceBadge namespace={resolved.namespace} />
            {unknown && resolved.warning ? <span className="sr-only">{resolved.warning}</span> : null}
          </div>
          <EnchantmentBadges enchantments={details.enchantments} most={2} className="justify-start" />
        </div>
        <ReferenceInspectTrigger resolved={resolved} icons={game?.icons} itemDetails={details} />
      </div>

      <div className="flex flex-wrap items-center gap-2 @inspector-fields/inspector-fields:contents">
        <div className="flex items-center gap-2 @inspector-fields/inspector-fields:block">
          <label
            htmlFor={amountId}
            className="text-caption font-medium text-muted-foreground @inspector-fields/inspector-fields:sr-only"
          >
            {amountLabel}
          </label>
          <div className="w-field-xs @inspector-fields/inspector-fields:w-full">
            <NumberBox
              id={amountId}
              value={piece.amount}
              whole
              disabled={amountDisabled}
              aria-label={amountLabel}
              aria-invalid={amountError !== undefined}
              aria-describedby={amountDescribedBy}
              draftText={unreadEntry?.text}
              onDraftText={(text, problem) => {
                if (text !== null && problem !== null) {
                  duels.setUnreadDraft(draftKey, { text, problem, path: amountPath })
                } else {
                  duels.setUnreadDraft(draftKey, null)
                }
              }}
              onChange={(next) => duels.write(amountPath, next)}
            />
          </div>
        </div>

        <div
          data-slot="loadout-reset-slot"
          className="flex min-h-control min-w-control shrink-0 items-center justify-center gap-1"
        >
          {amountChanged ? (
            <DraftDot label={t("steward.settings-kit.unsaved-change")} />
          ) : amountOverridden ? (
            <SavedOverrideDot />
          ) : null}
          {amountLocked && amountEnvHint ? (
            <Hint tip={amountEnvHint}>
              <span
                tabIndex={0}
                className="inline-flex shrink-0 items-center rounded-sm text-muted-foreground hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
              >
                <InfoIcon className="size-3" aria-hidden />
              </span>
            </Hint>
          ) : null}
          {amountDisabled ? null : <SettingActions group={duels} path={amountPath} label={amountLabel} compact />}
        </div>

        <div
          data-loadout-actions=""
          className="ml-auto flex shrink-0 items-center gap-0.5 @inspector-fields/inspector-fields:ml-0"
        >
          <Hint tip={t("steward.game.move-up", { name })}>
            <Button
              type="button"
              variant="ghost"
              size="icon"
              disabled={disabled || pieceIndex === 0}
              aria-label={t("steward.game.move-up", { name })}
              onClick={() => onMove(-1)}
            >
              <ArrowUpIcon aria-hidden />
            </Button>
          </Hint>
          <Hint tip={t("steward.game.move-down", { name })}>
            <Button
              type="button"
              variant="ghost"
              size="icon"
              disabled={disabled || pieceIndex === total - 1}
              aria-label={t("steward.game.move-down", { name })}
              onClick={() => onMove(1)}
            >
              <ArrowDownIcon aria-hidden />
            </Button>
          </Hint>
          <Hint tip={t("steward.game.take-in")}>
            <Button
              ref={setCaptureButton}
              type="button"
              variant="ghost"
              size="icon"
              disabled={disabled || capture.asking || capture.waiting !== null || capture.blocked !== null}
              aria-label={t("steward.game.take-in")}
              onClick={() => void capture.start()}
            >
              <ArrowSquareInIcon aria-hidden />
            </Button>
          </Hint>
          <Hint tip={t("steward.form.remove-named", { name })}>
            <Button
              type="button"
              variant="ghost"
              size="icon"
              disabled={disabled}
              aria-label={t("steward.form.remove-named", { name })}
              onClick={onRemove}
            >
              <TrashIcon aria-hidden />
            </Button>
          </Hint>
        </div>
      </div>

      {capture.waiting !== null ? (
        <div className="col-span-full">
          <CaptureSessionControls cancelLabel={t("steward.game.cancel-take-in")} onCancel={capture.cancel} />
        </div>
      ) : null}

      {amountStatus ? (
        <p id={amountStatusId} className="col-span-full wrap-anywhere text-caption text-muted-foreground">
          {amountStatus}
        </p>
      ) : null}
      {amountEnvNote ? (
        <p id={amountNoteId} className="col-span-full wrap-anywhere text-caption text-muted-foreground">
          {amountEnvNote}
        </p>
      ) : null}
      {itemError ? (
        <p id={itemErrorId} role="alert" className="col-span-full wrap-anywhere text-caption text-destructive-text">
          {itemError}
        </p>
      ) : null}
      {amountError ? (
        <p id={amountErrorId} role="alert" className="col-span-full wrap-anywhere text-caption text-destructive-text">
          {amountError}
        </p>
      ) : null}
      {dataError ? (
        <p id={dataErrorId} role="alert" className="col-span-full wrap-anywhere text-caption text-destructive-text">
          {dataError}
        </p>
      ) : null}
    </div>
  )
}
