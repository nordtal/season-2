import { useQueryClient } from "@tanstack/react-query"
import { useCallback, useEffect, useMemo, useState } from "react"

import {
  errorMessage,
  type ConfigChoiceLabels,
  type ConfigDocument,
  type ConfigEnvOverride,
  type ConfigGroupSaveRequest,
  type ConfigSaved,
} from "@/lib/api"
import { announceSave } from "@/lib/announce-save"
import {
  adoptDraftRevision,
  clearDraft,
  clearSavedDraft,
  draftRevision,
  pruneDraftMatches,
  setDraftValue,
  useDraft,
} from "@/lib/drafts"
import { useConfig, useSaveConfig } from "@/lib/queries"
import { keys } from "@/lib/query-keys"
import {
  entryFile,
  fieldId,
  holdsGroup,
  isHeld,
  isJson,
  isSettingReset,
  leafOf,
  nodeAt,
  pruneChanges,
  put,
  sameJson,
  settingEditValue,
  settingGroup,
  unreadFile,
  valueAt,
  valuesOf,
  type GroupId,
  type SettingGroup,
  type SettingNode,
  type SettingPath,
  type SettingValue,
} from "@/lib/setting-groups"
import type { SettingValues } from "@/lib/settings.gen"
import {
  breaches,
  breachesById,
  controlOf,
  refusalIssuesOf,
  refusalOf,
  worded,
  type Json,
  type JsonObject,
} from "@/lib/setting-rules"
import { t } from "@/lib/texts"

function isJsonRecord(value: unknown): value is Record<string, Json> {
  return typeof value === "object" && value !== null
}

function typed<G extends GroupId>(id: G, values: JsonObject): SettingValues[G] {
  if (!holdsGroup(id, values)) throw new Error(`${id} lacks a value of its spec`)
  return values
}

/** A field that holds a value its control cannot read, such as a number field left empty. */
type Unread = Record<string, string>

/** Persisted unfinished text for a stable row and field, kept across selection switches and inspector remounts. */
export type UnreadDraftEntry = {
  text: string
  problem: string
  path: string
}

function isUnreadDraftEntry(value: unknown): value is UnreadDraftEntry {
  return (
    typeof value === "object" &&
    value !== null &&
    "text" in value &&
    typeof value.text === "string" &&
    "problem" in value &&
    typeof value.problem === "string" &&
    "path" in value &&
    typeof value.path === "string"
  )
}

function isUnreadDraftRecord(value: unknown): value is Record<string, UnreadDraftEntry> {
  return typeof value === "object" && value !== null && Object.values(value).every(isUnreadDraftEntry)
}

/** What a view's one SaveBar needs of each group it edits, whatever the group's values are. */
export type SavableGroup = {
  id: GroupId
  group: SettingGroup
  /** Undefined until the group is read, or when its service has not published it. */
  document: ConfigDocument | undefined
  loading: boolean
  failure: Error | null
  /** The number of values a save writes. */
  changes: number
  /** Each control's id with its error, in the order of the schema. */
  errors: { id: string; message: string }[]
  /** A failed save that names no field, such as a conflict. */
  saveError: string | null
  saving: boolean
  /** Whether a saved change still waits for the service to restart. */
  restartDue: boolean
  save: () => void
  discard: () => void
  /** Prepares this group's payload for an atomic batch save, or null when clean or unloaded. */
  batchPayload: () => { request: ConfigGroupSaveRequest; snapshot: Record<string, Json> } | null
  /** Marks a batch save attempt as completed or failed for this group. */
  onBatchStarted: (snapshot: Record<string, Json>) => void
  onBatchSuccess: (saved: ConfigSaved, snapshot: Record<string, Json>, revision: string) => void
  onBatchError: (error: Error | null) => void
}

/** One setting group as a dedicated UI edits it: typed values over a browser draft, with the server's errors by field. */
export type SettingGroupState<G extends GroupId> = SavableGroup & {
  id: G
  writable: boolean
  /** The stored values with the draft over them. */
  values: SettingValues[G]
  defaults: SettingValues[G]
  node: (path: string) => SettingNode
  get: <P extends SettingPath<G>>(path: P) => SettingValue<G, P>
  set: <P extends SettingPath<G>>(path: P, value: SettingValue<G, P>) => void
  /** The value at a control's path, for a control that checks its type itself. */
  read: (path: string) => Json | undefined
  /** Writes the value at a control's path: a leaf, or one field of a record of a list. */
  write: (path: string, value: Json) => void
  /** Writes several control paths at once, batching mutations that share a list leaf into one draft update. */
  writeMany: (updates: Record<string, Json>) => void
  /** Stages a reset to the default shown by the form. */
  reset: (path: string) => void
  fieldState: (path: string) => { changed: boolean; overridden: boolean; resetting: boolean; canReset: boolean }
  discardField: (path: string) => void
  /** Whether the value at a control's path differs from its default. */
  differs: (path: string) => boolean
  /** Whether the host environment overrides the leaf at `path`. */
  environmentOverridden: (path: string) => boolean
  /** Exact environment variable name and active non-secret runtime value for `path`, if overridden. */
  envOverride: (path: string) => ConfigEnvOverride | undefined
  /** The saved database value (or default) at `path`, unaffected by environment overrides. */
  savedValue: (path: string) => Json | undefined
  /** Plugin-provided labels and icons for the choices at `path`, if any. */
  choiceLabels: (path: string) => ConfigChoiceLabels | undefined
  /** The broken rule the control at `path` shows, in words. */
  errorAt: (path: string) => string | undefined
  /** Marks a control whose typed text is no value, or clears the mark with `null`. */
  unread: (path: string, problem: string | null) => void
  /** Reads persisted unfinished text for a stable row and field key. */
  unreadDraft: (key: string) => UnreadDraftEntry | undefined
  /** Writes or clears persisted unfinished text for a stable row and field key. */
  setUnreadDraft: (key: string, entry: UnreadDraftEntry | null) => void
  /** Clears persisted unfinished entries whose stable key begins with `prefix`. */
  clearUnreadPrefix: (prefix: string) => void
  /** Drops persisted unfinished entries under `prefix` whose keys are not in `keep`. */
  pruneUnreadKeys: (prefix: string, keep: ReadonlySet<string>) => void
}

/** Reads and edits the group `service/name`, optionally scoped to a subset of its setting paths. */
export function useSettingGroup<G extends GroupId>(
  id: G,
  options?: {
    paths?: readonly SettingPath<G>[]
    /** Rewrites outgoing changes (e.g. attaching client row IDs) and optionally supplies a coupled counterpart revision. */
    prepareChanges?: (changes: Record<string, Json>) => { changes: Record<string, Json>; counterpartRevision?: string }
    /** Called after a single or batch save commits for this group. */
    onSaved?: (saved: ConfigSaved) => void
    /** Called when a single or batch save fails for this group. */
    onRefused?: (error: Error) => void
    /** Extra client-side field validation evaluated against the current merged values. */
    validateValues?: (values: SettingValues[G]) => readonly { path: string; message: string }[]
    /** Schema paths whose client-side declared rules are skipped (e.g. server-allocated keys). */
    skipClientRulesFor?: ReadonlySet<string>
  },
): SettingGroupState<G> {
  const group = settingGroup(id)
  const queryClient = useQueryClient()
  const query = useConfig(id)
  const mutation = useSaveConfig(id)
  const rawDraft = useDraft<Json>(id, isJsonRecord)
  const persistedUnread = useDraft<UnreadDraftEntry>(unreadFile(id), isUnreadDraftRecord)
  const scopeKey = options?.paths === undefined ? null : options.paths.join("\0")
  const scope = useMemo(
    () => (scopeKey === null ? null : new Set(scopeKey === "" ? [] : scopeKey.split("\0"))),
    [scopeKey],
  )
  const document = query.data
  const skipped = useMemo(() => new Set(document?.environment ?? []), [document])
  const pinnedInDraft = useMemo(() => {
    if (skipped.size === 0) return []
    return Object.keys(rawDraft).filter(
      (path) => (scope === null || scope.has(path)) && skipped.has(leafOf(group.schema, path)),
    )
  }, [rawDraft, scope, skipped, group.schema])
  const pinnedUnreadKeys = useMemo(() => {
    if (skipped.size === 0) return []
    return Object.entries(persistedUnread)
      .filter(([, entry]) => {
        const leaf = leafOf(group.schema, entry.path)
        return (scope === null || scope.has(leaf)) && skipped.has(leaf)
      })
      .map(([key]) => key)
  }, [persistedUnread, scope, skipped, group.schema])
  useEffect(() => {
    if (pinnedInDraft.length > 0) {
      const keysToDrop = new Set(pinnedInDraft)
      clearDraft(id, keysToDrop)
      clearDraft(entryFile(id), keysToDrop)
    }
    if (pinnedUnreadKeys.length > 0) {
      clearDraft(unreadFile(id), new Set(pinnedUnreadKeys))
    }
  }, [id, pinnedInDraft, pinnedUnreadKeys])
  const activePersistedUnread = useMemo(() => {
    if (skipped.size === 0) return persistedUnread
    const filtered: Record<string, UnreadDraftEntry> = {}
    for (const [key, entry] of Object.entries(persistedUnread)) {
      if (skipped.has(leafOf(group.schema, entry.path))) continue
      filtered[key] = entry
    }
    return filtered
  }, [persistedUnread, skipped, group.schema])
  const draft = useMemo(() => {
    const filtered: Record<string, Json> = {}
    for (const [path, value] of Object.entries(rawDraft)) {
      if (scope !== null && !scope.has(path)) continue
      if (skipped.has(leafOf(group.schema, path))) continue
      filtered[path] = value
    }
    return filtered
  }, [rawDraft, scope, skipped, group.schema])
  const [unreadTexts, setUnread] = useState<Unread>({})
  const [sent, setSent] = useState<string | null>(null)
  const [batchError, setBatchError] = useState<Error | null>(null)
  const [batchSaving, setBatchSaving] = useState(false)
  const [restartDue, setRestartDue] = useState(false)

  const stored = useMemo(
    () => (document ? valuesOf(group, document) : structuredClone(group.defaults)),
    [group, document],
  )
  const values = useMemo(() => {
    const merged: JsonObject = structuredClone(stored)
    for (const [path, edit] of Object.entries(draft)) put(merged, path, settingEditValue(edit))
    const envOverrides = document?.environmentOverrides
    if (envOverrides) {
      for (const [path, override] of Object.entries(envOverrides)) {
        if (skipped.has(path) && override.value !== null && isJson(override.value)) {
          put(merged, path, override.value)
        }
      }
    }
    return merged
  }, [stored, draft, skipped, document?.environmentOverrides])
  const hasDraft = Object.keys(rawDraft).length > 0
  useEffect(() => {
    if (hasDraft && document !== undefined) adoptDraftRevision(id, document.revision)
  }, [id, hasDraft, document])
  const savingNow = mutation.isPending || batchSaving
  const activeError = mutation.error ?? batchError
  const currentDraft = JSON.stringify(draft)
  const refusal = sent === currentDraft ? refusalOf(activeError) : null
  const refusalVisible =
    refusal !== null && (scope === null || scope.has(leafOf(group.schema, controlOf(group.schema, refusal))))
  const validateValues = options?.validateValues
  const skipClientRulesFor = options?.skipClientRulesFor
  const errorsById = (() => {
    const found = breaches(group.schema, values, skipped).filter((item) => !skipClientRulesFor?.has(item.setting))
    const serverIssues = refusalVisible ? refusalIssuesOf(activeError) : []
    const byId = breachesById(group.schema, [...found, ...serverIssues])
    for (const [path, problem] of Object.entries(unreadTexts)) {
      if (!skipped.has(leafOf(group.schema, path))) byId.set(path, problem)
    }
    for (const entry of Object.values(activePersistedUnread)) byId.set(entry.path, entry.problem)
    if (validateValues) {
      for (const extra of validateValues(typed(id, values))) {
        if (!byId.has(extra.path) && !skipped.has(leafOf(group.schema, extra.path))) {
          byId.set(extra.path, extra.message)
        }
      }
    }
    if (scope !== null) {
      for (const path of byId.keys()) {
        if (!scope.has(leafOf(group.schema, path))) byId.delete(path)
      }
    }
    return byId
  })()

  const set = useCallback(
    (path: string, value: Json) => {
      setDraftValue(
        id,
        path,
        !savingNow && sameJson(valueAt(stored, path), value) ? undefined : value,
        document?.revision,
      )
    },
    [id, stored, savingNow, document?.revision],
  )
  const unread = useCallback((path: string, problem: string | null) => {
    setUnread((before) => {
      if ((before[path] ?? null) === problem) return before
      const next = { ...before }
      if (problem === null) delete next[path]
      else next[path] = problem
      return next
    })
  }, [])

  const setUnreadDraft = useCallback(
    (key: string, entry: UnreadDraftEntry | null) => {
      setDraftValue(unreadFile(id), key, entry === null ? undefined : entry)
    },
    [id],
  )
  const clearUnreadForPath = useCallback(
    (path: string) => {
      const matching = Object.entries(persistedUnread)
        .filter(([, entry]) => entry.path === path || entry.path.startsWith(`${path}.`))
        .map(([key]) => key)
      if (matching.length > 0) clearDraft(unreadFile(id), new Set(matching))
    },
    [id, persistedUnread],
  )
  const clearUnreadPrefix = useCallback(
    (prefix: string) => {
      const matching = Object.keys(persistedUnread).filter((key) => key.startsWith(prefix))
      if (matching.length > 0) clearDraft(unreadFile(id), new Set(matching))
    },
    [id, persistedUnread],
  )
  const pruneUnreadKeys = useCallback(
    (prefix: string, keep: ReadonlySet<string>) => {
      const stale = Object.keys(persistedUnread).filter((key) => key.startsWith(prefix) && !keep.has(key))
      if (stale.length > 0) clearDraft(unreadFile(id), new Set(stale))
    },
    [id, persistedUnread],
  )

  const overrides = new Set(document?.overriddenPaths ?? [])
  const changes = Object.keys(draft).length
  const saveError =
    activeError === null || sent !== currentDraft
      ? null
      : refusal === null
        ? errorMessage(activeError)
        : refusalVisible
          ? null
          : worded(group.schema, refusal)

  const write = (path: string, value: Json) => {
    const leaf = leafOf(group.schema, path)
    if (leaf === path) {
      set(path, value)
      return
    }
    const next = structuredClone(valueAt(values, leaf) ?? null)
    putAt(next, path.slice(leaf.length + 1).split("."), value)
    set(leaf, next)
  }

  const writeMany = (updates: Record<string, Json>) => {
    const byLeaf = new Map<string, [string, Json][]>()
    for (const [path, value] of Object.entries(updates)) {
      const leaf = leafOf(group.schema, path)
      const list = byLeaf.get(leaf)
      if (list) list.push([path, value])
      else byLeaf.set(leaf, [[path, value]])
    }
    for (const [leaf, entries] of byLeaf) {
      if (entries.length === 1 && entries[0][0] === leaf) {
        set(leaf, entries[0][1])
        continue
      }
      const next = structuredClone(valueAt(values, leaf) ?? null)
      for (const [path, value] of entries) {
        if (path === leaf) {
          set(leaf, value)
          continue
        }
        putAt(next, path.slice(leaf.length + 1).split("."), value)
      }
      set(leaf, next)
    }
  }

  const latestStored = () => {
    const cached = queryClient.getQueryData<ConfigDocument>(keys.config(id))
    return cached ? valuesOf(group, cached) : stored
  }

  return {
    id,
    group,
    document,
    loading: query.isPending,
    failure: query.error,
    writable: document?.writable ?? false,
    values: typed(id, values),
    defaults: typed(id, group.defaults),
    node: (path) => {
      const node = nodeAt(group.schema, path)
      if (node === undefined) throw new Error(`${id} has no setting ${path}`)
      return node
    },
    get: (path) => {
      const value = valueAt(values, path)
      if (!isHeld<G, typeof path>(value)) throw new Error(`${id} holds no ${path}`)
      return value
    },
    set: (path, value) => {
      if (isJson(value)) set(path, value)
    },
    read: (path) => valueAt(values, path),
    write,
    writeMany,
    reset: (path) => {
      const fallback = valueAt(group.defaults, path)
      if (fallback === undefined) return
      unread(path, null)
      clearUnreadForPath(path)
      if (leafOf(group.schema, path) === path) {
        if (overrides.has(path)) setDraftValue(id, path, { reset: fallback }, document?.revision)
        else set(path, fallback)
      } else {
        write(path, fallback)
      }
    },
    fieldState: (path) => {
      const editable = document?.writable === true && !skipped.has(leafOf(group.schema, path))
      const overridden = editable && [...overrides].some((row) => path === row || path.startsWith(`${row}.`))
      const edit = draft[path]
      const resetting = edit !== undefined && isSettingReset(edit)
      // A field of a record added in this draft has no saved value to return to, so only the record counts as changed.
      const added = leafOf(group.schema, path) !== path && valueAt(stored, path) === undefined
      const hasPersistedUnread = Object.values(activePersistedUnread).some((entry) => entry.path === path)
      const changed =
        editable &&
        (Object.hasOwn(unreadTexts, path) ||
          hasPersistedUnread ||
          (!added && (edit !== undefined || !sameJson(valueAt(values, path), valueAt(stored, path)))))
      const fallback = valueAt(group.defaults, path)
      const canReset =
        editable &&
        !resetting &&
        fallback !== undefined &&
        (overridden || (changed && !sameJson(valueAt(values, path), fallback)))
      return { changed, overridden, resetting, canReset }
    },
    discardField: (path) => {
      unread(path, null)
      clearUnreadForPath(path)
      clearDraft(entryFile(id), new Set([path]))
      if (leafOf(group.schema, path) === path) {
        clearDraft(id, new Set([path]))
      } else {
        const saved = valueAt(stored, path)
        if (saved !== undefined) write(path, saved)
      }
    },
    differs: (path) => {
      const fallback = valueAt(group.defaults, path)
      return fallback !== undefined && !sameJson(valueAt(values, path), fallback)
    },
    environmentOverridden: (path) => skipped.has(leafOf(group.schema, path)),
    envOverride: (path) => document?.environmentOverrides?.[leafOf(group.schema, path)],
    savedValue: (path) => valueAt(stored, path),
    choiceLabels: (path) => {
      const schemaPath = path
        .split(".")
        .filter((segment) => !/^\d+$/.test(segment))
        .join(".")
      return document?.choiceLabels?.[schemaPath]
    },
    errorAt: (path) => errorsById.get(path),
    unread,
    unreadDraft: (key) => activePersistedUnread[key],
    setUnreadDraft,
    clearUnreadPrefix,
    pruneUnreadKeys,
    changes,
    errors: [...errorsById].map(([path, message]) => ({ id: fieldId(id, path), message })),
    saveError,
    saving: savingNow,
    restartDue,
    save: () => {
      if (document === undefined || changes === 0) return
      const label = t("steward.settings.settings-saved", { count: changes })
      const saving = structuredClone(draft)
      const cleaned = pruneChanges(group.schema, structuredClone(saving))
      const prepared = options?.prepareChanges ? options.prepareChanges(cleaned) : { changes: cleaned }
      const revision = draftRevision(id) ?? document.revision
      setBatchError(null)
      setSent(JSON.stringify(saving))
      void mutation
        .mutateAsync({
          revision,
          changes: prepared.changes,
          counterpartRevision: prepared.counterpartRevision,
        })
        .then(
          (saved) => {
            clearSavedDraft(id, saving, { base: revision, saved: saved.document.revision })
            setRestartDue(saved.reload.status === "RESTART_REQUIRED")
            options?.onSaved?.(saved)
            announceSave(label, saved.reload)
          },
          (error) => {
            if (error instanceof Error) options?.onRefused?.(error)
            const currentStored = latestStored()
            pruneDraftMatches(id, (path) => valueAt(currentStored, path), scope ?? undefined)
          },
        )
    },
    discard: () => {
      clearDraft(id, scope ?? undefined)
      clearDraft(entryFile(id), scope ?? undefined)
      if (scope === null) {
        clearDraft(unreadFile(id))
      } else {
        const drop = Object.entries(persistedUnread)
          .filter(([, entry]) => scope.has(leafOf(group.schema, entry.path)))
          .map(([key]) => key)
        if (drop.length > 0) clearDraft(unreadFile(id), new Set(drop))
      }
      setUnread({})
      setSent(null)
      setBatchError(null)
    },
    batchPayload: () => {
      if (document === undefined || changes === 0) return null
      const snapshot = structuredClone(draft)
      const cleaned = pruneChanges(group.schema, structuredClone(snapshot))
      const prepared = options?.prepareChanges ? options.prepareChanges(cleaned) : { changes: cleaned }
      return {
        snapshot,
        request: {
          service: document.service,
          name: document.name,
          revision: draftRevision(id) ?? document.revision,
          changes: prepared.changes,
          ...(prepared.counterpartRevision ? { counterpartRevision: prepared.counterpartRevision } : {}),
        },
      }
    },
    onBatchStarted: (snapshot) => {
      mutation.reset()
      setBatchError(null)
      setBatchSaving(true)
      setSent(JSON.stringify(snapshot))
    },
    onBatchSuccess: (saved, snapshot, revision) => {
      setBatchSaving(false)
      clearSavedDraft(id, snapshot, { base: revision, saved: saved.document.revision })
      setRestartDue(saved.reload.status === "RESTART_REQUIRED")
      options?.onSaved?.(saved)
    },
    onBatchError: (error) => {
      setBatchSaving(false)
      setBatchError(error)
      if (error !== null) options?.onRefused?.(error)
      const currentStored = latestStored()
      pruneDraftMatches(id, (path) => valueAt(currentStored, path), scope ?? undefined)
    },
  }
}

/** Sets `value` inside a list or record, where a number indexes a list. */
function putAt(inside: Json, segments: string[], value: Json) {
  let at = inside
  for (const [index, segment] of segments.entries()) {
    const last = index === segments.length - 1
    if (Array.isArray(at)) {
      if (last) at[Number(segment)] = value
      else at = at[Number(segment)] ?? null
    } else if (typeof at === "object" && at !== null) {
      if (last) at[segment] = value
      else at = at[segment] ?? null
    }
  }
}

/** Several groups of one view behind one SaveBar: the sum of their changes, their first error and one save. */
export function combined(states: SavableGroup[]) {
  const errors = states.flatMap((state) => state.errors)
  return {
    changes: states.reduce((total, state) => total + state.changes, 0),
    saving: states.some((state) => state.saving),
    error: errors[0]?.message ?? null,
    errorField: errors[0]?.id,
    saveError: states.find((state) => state.saveError !== null)?.saveError ?? null,
    save: () => states.forEach((state) => state.save()),
    discard: () => states.forEach((state) => state.discard()),
  }
}
