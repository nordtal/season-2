import { ArrowDownIcon, ArrowSquareInIcon, ArrowUpIcon, InfoIcon, PlusIcon, TrashIcon } from "@/components/ui/icons"
import { use, useCallback, useEffect, useMemo, useRef, useState } from "react"

import { DraftDot } from "@/components/steward/draft-dot"
import { SavedOverrideDot } from "@/components/steward/field"
import { EnchantmentBadges, useItemDetails } from "@/components/steward/game-item"
import {
  InspectFocusScope,
  NamespaceBadge,
  ReferenceInspectTrigger,
  ReferenceMark,
} from "@/components/steward/game-reference"
import {
  CaptureSessionControls,
  captureBlockedBy,
  useCaptureReadiness,
} from "@/components/steward/game-groups/in-game-capture"
import { AddPicker } from "@/components/steward/game-groups/parts"
import { TakeInButton, useTakeIn } from "@/components/steward/game-groups/take-in"
import { SettingsVersion } from "@/components/steward/reference-picker"
import { envOverrideCopy, NumberBox, ReferenceSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { ListInspector } from "@/components/steward/settings-kit/list-inspector"
import { useSelectedRecordAtFocus } from "@/components/steward/settings-kit/record-focus"
import { SettingActions, settingStatus } from "@/components/steward/settings-kit/setting-cell"
import {
  type KeyState,
  type KitRow,
  type LoadoutRow,
  isKeyState,
  reconcileKeyState,
  swapItems,
} from "@/components/steward/settings-topics/duel-kit-keys"
import { Hint, Tip } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Button } from "@/components/ui/button"
import type { ConfigReference, GameData } from "@/lib/api"
import { setDraftMeta, useDraftMeta } from "@/lib/drafts"
import { useGameData } from "@/lib/queries"
import { resolveGameReference, resolveObservedItem } from "@/lib/references"
import { fieldId } from "@/lib/setting-groups"
import { mostEntries } from "@/lib/setting-rules"
import { t } from "@/lib/texts"
import type { SettingGroupState } from "@/lib/use-setting-group"
import { cn } from "@/lib/utils"

const BLANK_KIT: KitRow = { name: "", "name-de": "", icon: "", loadout: [] }

function isUntouchedKit(kit: KitRow | undefined, made: KitRow): boolean {
  return kit !== undefined && JSON.stringify(kit) === JSON.stringify(made)
}

function focusEnabled(node: HTMLElement | null | undefined): boolean {
  if (!node || !node.isConnected) return false
  if ("disabled" in node && node.disabled === true) return false
  node.focus()
  return true
}

function focusFirstEnabledInRow(rowKey: string): boolean {
  const row = document.querySelector<HTMLElement>(`[data-loadout-row="${CSS.escape(rowKey)}"]`)
  if (!row) return false
  const actions = row.querySelector<HTMLElement>("[data-loadout-actions]")
  const actionTarget = actions?.querySelector<HTMLElement>("button:not(:disabled)")
  if (focusEnabled(actionTarget)) return true
  const fallback = row.querySelector<HTMLElement>("button:not(:disabled), input:not(:disabled)")
  return focusEnabled(fallback)
}

function resolveLoadoutPiece(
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

function LoadoutLine({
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

function KitRowLeading({
  icon,
  iconRef,
  game,
  expectedVersion,
}: {
  icon: string
  iconRef: ConfigReference
  game: GameData | undefined
  expectedVersion: string | undefined
}) {
  if (!icon.trim()) {
    return (
      <span aria-hidden className="flex size-5 shrink-0 items-center justify-center text-muted-foreground">
        <TERM_ICON.item className="size-3" />
      </span>
    )
  }
  const resolved = resolveGameReference({
    reference: iconRef,
    value: icon,
    game,
    service: "smp",
    expectedVersion,
    mode: "typed",
  })
  return (
    <span className="flex size-5 shrink-0 items-center justify-center">
      <ReferenceMark resolved={resolved} icons={game?.icons} size={20} />
    </span>
  )
}

function KitRowLabel({
  kit,
  index,
  itemRef,
  game,
  expectedVersion,
}: {
  kit: KitRow
  index: number
  itemRef: ConfigReference
  game: GameData | undefined
  expectedVersion: string | undefined
}) {
  const label = kit.name || t("steward.game.kit-numbered", { index: index + 1 })
  const content = <span className="block truncate">{label}</span>
  if (kit.loadout.length === 0) return content
  return (
    <Tip
      content={
        <ul className="flex flex-col gap-0.5 text-left text-caption">
          {kit.loadout.map((piece, idx) => (
            <LoadoutLine key={idx} piece={piece} itemRef={itemRef} game={game} expectedVersion={expectedVersion} />
          ))}
        </ul>
      }
      className="min-w-0"
    >
      {content}
    </Tip>
  )
}

function LoadoutRowView({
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

/** Duel kits list and inspector with flat hairline subgrid loadout and draft-persisted unread amounts. */
export function DuelKits({ duels }: { duels: SettingGroupState<"smp/duels"> }) {
  const game = useGameData()
  const expectedVersion = use(SettingsVersion)
  const readiness = useCaptureReadiness()
  const blocked = captureBlockedBy(readiness.data)
  const rows = duels.get("duel-kits")
  const [chosen, choose] = useState<number | null>(null)
  const [added, setAdded] = useState<{ index: number; values: KitRow } | null>(null)
  const [pendingRowFocus, setPendingRowFocus] = useState<{ key?: string; seq: number } | null>(null)
  const rawKeyMeta = useDraftMeta(duels.id, "duel-kits")
  const keys = useMemo(
    () => reconcileKeyState(isKeyState(rawKeyMeta) ? rawKeyMeta : undefined, rows),
    [rawKeyMeta, rows],
  )
  const setKeys = useCallback(
    (next: KeyState) => {
      setDraftMeta(duels.id, "duel-kits", next)
    },
    [duels.id],
  )
  const selected = chosen !== null && chosen < rows.length ? chosen : rows.length > 0 ? 0 : null
  const disabled = !duels.writable || duels.environmentOverridden("duel-kits")
  const at = (key: string): `${string}.${number}.${string}` => `duel-kits.${selected ?? 0}.${key}`
  const kit = selected === null ? undefined : rows[selected]
  const most = mostEntries(duels.node("duel-kits").rules) ?? 4
  const full = rows.length >= most
  const canRemove = rows.length > 1
  const kitIconRef = duels.node("duel-kits.icon").refers ?? { to: "ITEM", optional: false }
  const loadoutItemRef = duels.node("duel-kits.loadout.item").refers ?? { to: "ITEM", optional: false }

  const captureButtons = useRef<Map<string, HTMLButtonElement>>(new Map())
  const addItemButton = useRef<HTMLButtonElement | null>(null)

  const registerCaptureButton = useCallback((key: string, node: HTMLButtonElement | null) => {
    if (node === null) captureButtons.current.delete(key)
    else captureButtons.current.set(key, node)
  }, [])
  const focusAddItem = useCallback(() => {
    focusEnabled(addItemButton.current)
  }, [])

  const kitKeys = keys.kits
  const kitKey = selected === null ? "" : (kitKeys[selected] ?? `kit-${selected}`)
  const loadoutKeys = kit ? (keys.loadouts[kitKey] ?? []) : []

  const { unreadDraft, setUnreadDraft, pruneUnreadKeys } = duels
  const syncLoadoutUnreadPaths = useCallback(
    (kitIdx: number, targetKitKey: string, keysForKit: readonly string[]) => {
      keysForKit.forEach((rk, pieceIdx) => {
        const draftKey = `${targetKitKey}:${rk}:amount`
        const entry = unreadDraft(draftKey)
        const nextPath = `duel-kits.${kitIdx}.loadout.${pieceIdx}.amount`
        if (entry && entry.path !== nextPath) {
          setUnreadDraft(draftKey, { ...entry, path: nextPath })
        }
      })
    },
    [unreadDraft, setUnreadDraft],
  )

  useEffect(() => {
    const validKeys = new Set<string>()
    rows.forEach((_, kitIdx) => {
      const k = kitKeys[kitIdx]
      if (!k) return
      const rks = keys.loadouts[k] ?? []
      rks.forEach((rk) => validKeys.add(`${k}:${rk}:amount`))
      syncLoadoutUnreadPaths(kitIdx, k, rks)
    })
    pruneUnreadKeys("kit-", validKeys)
  }, [rows, keys, kitKeys, syncLoadoutUnreadPaths, pruneUnreadKeys])

  useEffect(() => {
    if (pendingRowFocus === null) return
    if (pendingRowFocus.key) {
      if (focusEnabled(captureButtons.current.get(pendingRowFocus.key))) return
      if (focusFirstEnabledInRow(pendingRowFocus.key)) return
    }
    focusEnabled(addItemButton.current)
  }, [pendingRowFocus])

  const selectKit = (next: number) => {
    if (added !== null && added.index !== next && isUntouchedKit(rows[added.index], added.values)) {
      const droppedKey = kitKeys[added.index]
      if (droppedKey) duels.clearUnreadPrefix(`${droppedKey}:`)
      const nextLoadouts = { ...keys.loadouts }
      if (droppedKey) delete nextLoadouts[droppedKey]
      setKeys({
        ...keys,
        kits: kitKeys.filter((_, idx) => idx !== added.index),
        loadouts: nextLoadouts,
      })
      duels.write(
        "duel-kits",
        rows.filter((_, idx) => idx !== added.index),
      )
      setAdded(null)
      choose(next > added.index ? next - 1 : next)
      return
    }
    if (added !== null && added.index !== next) setAdded(null)
    choose(next)
  }

  useSelectedRecordAtFocus(duels.id, "duel-kits", selectKit)

  const addKit = () => {
    if (full) return
    if (added !== null && isUntouchedKit(rows[added.index], added.values)) {
      choose(added.index)
      return
    }
    const made: KitRow = { ...BLANK_KIT, loadout: [] }
    const nextId = keys.next + 1
    const newKey = `kit-${nextId}`
    setKeys({
      next: nextId,
      kits: [...kitKeys, newKey],
      loadouts: { ...keys.loadouts, [newKey]: [] },
    })
    duels.write("duel-kits", [...rows, made])
    setAdded({ index: rows.length, values: made })
    choose(rows.length)
  }

  const removeKit = (index: number) => {
    const removedKey = kitKeys[index]
    if (removedKey) duels.clearUnreadPrefix(`${removedKey}:`)
    const nextKitKeys = kitKeys.filter((_, idx) => idx !== index)
    const nextLoadouts = { ...keys.loadouts }
    if (removedKey) delete nextLoadouts[removedKey]
    setKeys({ ...keys, kits: nextKitKeys, loadouts: nextLoadouts })
    setAdded(null)
    duels.write(
      "duel-kits",
      rows.filter((_, idx) => idx !== index),
    )
    nextKitKeys.forEach((k, kitIdx) => {
      const rks = nextLoadouts[k]
      if (rks) syncLoadoutUnreadPaths(kitIdx, k, rks)
    })
  }

  const appendLoadoutItem = (nextPiece: LoadoutRow) => {
    if (selected === null || !kit) return
    const nextId = keys.next + 1
    setKeys({
      ...keys,
      next: nextId,
      loadouts: { ...keys.loadouts, [kitKey]: [...loadoutKeys, `row-${nextId}`] },
    })
    duels.write(`duel-kits.${selected}.loadout`, [...kit.loadout, nextPiece])
  }

  const replaceLoadoutItem = (targetRowKey: string, nextPiece: LoadoutRow) => {
    if (selected === null || !kit) return
    const idx = loadoutKeys.indexOf(targetRowKey)
    if (idx < 0) return
    duels.write(
      `duel-kits.${selected}.loadout`,
      kit.loadout.map((held, atIdx) => (atIdx === idx ? nextPiece : held)),
    )
  }

  const moveLoadoutItem = (targetRowKey: string, delta: -1 | 1) => {
    if (selected === null || !kit) return
    const from = loadoutKeys.indexOf(targetRowKey)
    const to = from + delta
    if (from < 0 || to < 0 || to >= kit.loadout.length) return
    const nextKeys = swapItems(loadoutKeys, from, to)
    setKeys({
      ...keys,
      loadouts: { ...keys.loadouts, [kitKey]: nextKeys },
    })
    duels.write(`duel-kits.${selected}.loadout`, swapItems(kit.loadout, from, to))
    syncLoadoutUnreadPaths(selected, kitKey, nextKeys)
  }

  const removeLoadoutItem = (targetRowKey: string) => {
    if (selected === null || !kit) return
    const idx = loadoutKeys.indexOf(targetRowKey)
    if (idx < 0) return
    duels.clearUnreadPrefix(`${kitKey}:${targetRowKey}:`)
    const nextKeys = loadoutKeys.filter((_, atIdx) => atIdx !== idx)
    setKeys({
      ...keys,
      loadouts: { ...keys.loadouts, [kitKey]: nextKeys },
    })
    duels.write(
      `duel-kits.${selected}.loadout`,
      kit.loadout.filter((_, atIdx) => atIdx !== idx),
    )
    syncLoadoutUnreadPaths(selected, kitKey, nextKeys)
    const focusKey = nextKeys[idx] ?? nextKeys[idx - 1]
    setPendingRowFocus((prev) => ({ key: focusKey, seq: (prev?.seq ?? 0) + 1 }))
  }

  const kitsError = duels.errorAt("duel-kits")

  return (
    <div className="flex flex-col gap-2">
      {kitsError ? (
        <p role="alert" className="text-caption text-destructive-text">
          {kitsError}
        </p>
      ) : null}
      <ListInspector
        sticky
        id={fieldId(duels.id, "duel-kits")}
        label={duels.node("duel-kits").label}
        rows={rows}
        rowKey={(_, index) => kitKeys[index] ?? String(index)}
        renderLeading={(item) => (
          <KitRowLeading icon={item.icon} iconRef={kitIconRef} game={game.data} expectedVersion={expectedVersion} />
        )}
        renderLabel={(item, index) => (
          <KitRowLabel
            kit={item}
            index={index}
            itemRef={loadoutItemRef}
            game={game.data}
            expectedVersion={expectedVersion}
          />
        )}
        renderDetail={(item) => (
          <span className="tnum">{t("steward.settings-kit.duels-items-count", { count: item.loadout.length })}</span>
        )}
        selected={selected}
        onSelect={selectKit}
        empty={t("steward.game.no-kits")}
        actions={
          <div className="flex items-center gap-2">
            <span className="text-caption text-muted-foreground tnum">
              {t("steward.settings-kit.duel-kits-limit", { count: rows.length, most })}
            </span>
            <Hint tip={full ? t("steward.game.kits-full", { most }) : undefined}>
              <Button type="button" variant="outline" disabled={disabled || full} onClick={addKit}>
                <PlusIcon aria-hidden />
                {t("steward.game.kit")}
              </Button>
            </Hint>
          </div>
        }
        inspectorTitle={kit?.name || t("steward.game.kit")}
        inspectorActions={
          selected === null || !canRemove ? null : (
            <Hint tip={t("steward.form.remove-named", { name: kit?.name || String(selected + 1) })}>
              <Button
                type="button"
                variant="ghost"
                size="icon"
                disabled={disabled}
                aria-label={t("steward.form.remove-named", { name: kit?.name || String(selected + 1) })}
                onClick={() => removeKit(selected)}
              >
                <TrashIcon aria-hidden />
              </Button>
            </Hint>
          )
        }
      >
        <div className="grid grid-cols-1 gap-x-4 gap-y-3 @inspector-fields/inspector-fields:grid-cols-2">
          <TextSetting group={duels} path={at("name")} width="full" />
          <TextSetting
            group={duels}
            path={at("name-de")}
            placeholder={kit?.name || undefined}
            status={
              kit && kit["name-de"].trim() === "" ? t("steward.settings-kit.duel-kit-german-fallback") : undefined
            }
            width="full"
          />
          <ReferenceSetting
            group={duels}
            path={at("icon")}
            width="full"
            className="@inspector-fields/inspector-fields:col-span-2"
          />
        </div>
        {kit && selected !== null ? (
          <InspectFocusScope>
            <div className="flex flex-col gap-2 border-t border-border pt-3">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="flex min-w-0 flex-wrap items-center gap-x-3 gap-y-1">
                  <span className="text-body font-medium">{duels.node("duel-kits.loadout").label}</span>
                  {blocked !== null && !disabled ? (
                    <span role="status" className="text-caption text-muted-foreground">
                      {blocked}
                    </span>
                  ) : null}
                </div>
                <AddPicker
                  id={fieldId(duels.id, `duel-kits.${selected}.loadout`)}
                  label={t("steward.game.item")}
                  reference={loadoutItemRef}
                  service="smp"
                  disabled={disabled}
                  triggerRef={addItemButton}
                  action={
                    <TakeInButton
                      purpose="DUEL_KIT"
                      disabled={disabled}
                      onTaken={({ item, data }) => appendLoadoutItem({ item, amount: 1, data })}
                    />
                  }
                  onPick={(item) => appendLoadoutItem({ item, amount: 1, data: "" })}
                />
              </div>
              {kit.loadout.length === 0 ? (
                <p className="text-caption text-muted-foreground">{t("steward.game.no-loadout")}</p>
              ) : (
                <div className="grid grid-cols-1 divide-y divide-border @inspector-fields/inspector-fields:grid-cols-loadout @inspector-fields/inspector-fields:gap-x-2">
                  <div className="hidden @inspector-fields/inspector-fields:col-span-full @inspector-fields/inspector-fields:grid @inspector-fields/inspector-fields:grid-cols-subgrid @inspector-fields/inspector-fields:items-center @inspector-fields/inspector-fields:pb-1.5">
                    <span className="text-caption font-medium text-muted-foreground">
                      {duels.node("duel-kits.loadout.item").label}
                    </span>
                    <span className="text-caption font-medium text-muted-foreground">
                      {duels.node("duel-kits.loadout.amount").label}
                    </span>
                    <span aria-hidden />
                    <span className="sr-only">{t("steward.settings-kit.row-actions")}</span>
                  </div>
                  {kit.loadout.map((entry, idx) => {
                    const rowKey = loadoutKeys[idx] ?? `row-${idx}`
                    return (
                      <LoadoutRowView
                        key={`${kitKey}:${rowKey}`}
                        duels={duels}
                        kitKey={kitKey}
                        rowKey={rowKey}
                        kitIndex={selected}
                        pieceIndex={idx}
                        total={kit.loadout.length}
                        piece={entry}
                        itemRef={loadoutItemRef}
                        game={game.data}
                        expectedVersion={expectedVersion}
                        disabled={disabled}
                        registerCaptureButton={registerCaptureButton}
                        onFallbackFocus={focusAddItem}
                        onReplace={(next) => replaceLoadoutItem(rowKey, next)}
                        onMove={(delta) => moveLoadoutItem(rowKey, delta)}
                        onRemove={() => removeLoadoutItem(rowKey)}
                      />
                    )
                  })}
                </div>
              )}
            </div>
          </InspectFocusScope>
        ) : null}
      </ListInspector>
    </div>
  )
}
