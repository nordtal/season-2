import { useId, useRef, useState } from "react"

import { Button } from "@/components/ui/button"
import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogDescription,
  ResponsiveDialogHeader,
  ResponsiveDialogTitle,
} from "@/components/ui/responsive-dialog"
import type { ConfigDocument } from "@/lib/api"
import { clearDraft, draftRevision, rebaseDraft } from "@/lib/drafts"
import {
  isGroupId,
  isJson,
  isSettingReset,
  nodeAt,
  settingEditValue,
  settingGroup,
  valueAt,
  valuesOf,
  type GroupId,
} from "@/lib/setting-groups"
import type { Json } from "@/lib/setting-rules"
import { topicOfField } from "@/lib/settings-registry"
import { t } from "@/lib/texts"

/** One drafted setting whose group was saved by someone else after the draft began. */
export type ConflictItem = { groupId: GroupId; revision: string; path: string; latest: Json | undefined; draft: Json }

/**
 * Returns every drafted setting of `groupIds` whose draft began on an older revision than the one `documentOf` holds.
 * A save of such a draft is refused, so each one needs a decision first.
 */
export function findConflicts(
  groupIds: Iterable<string>,
  drafts: ReadonlyMap<string, Record<string, unknown>>,
  documentOf: (id: GroupId) => ConfigDocument | undefined,
): ConflictItem[] {
  const items: ConflictItem[] = []
  for (const groupId of new Set(groupIds)) {
    if (!isGroupId(groupId)) continue
    const document = documentOf(groupId)
    const base = draftRevision(groupId)
    const held = drafts.get(groupId)
    if (document === undefined || base === undefined || held === undefined || base === document.revision) continue
    const latest = valuesOf(settingGroup(groupId), document)
    for (const [path, draft] of Object.entries(held)) {
      if (!isJson(draft)) continue
      items.push({ groupId, revision: document.revision, path, latest: valueAt(latest, path), draft })
    }
  }
  return items
}

function keyOf(item: ConflictItem): string {
  return `${item.groupId}#${item.path}`
}

/** Names one decision: a later save by someone else or a newer edit of the draft asks again. */
function decisionOf(item: ConflictItem): string {
  return `${item.revision}@${keyOf(item)}=${JSON.stringify(item.draft)}`
}

function shown(value: Json | undefined): string {
  if (value === undefined || value === null || value === "") return t("steward.settings-kit.conflict-empty")
  if (typeof value === "string") return value
  if (typeof value === "number" || typeof value === "boolean") return String(value)
  if (Array.isArray(value) && value.every((entry) => typeof entry !== "object" || entry === null)) {
    return value.length === 0 ? t("steward.settings-kit.conflict-empty") : value.map(String).join(", ")
  }
  return JSON.stringify(value)
}

/**
 * The dialog, or drawer on a phone, that compares each conflicting setting's latest saved value with the draft. Use
 * latest saved drops the draft of that setting. Apply my draft keeps it, and once every setting of a group is decided
 * the draft moves onto the latest revision, so the next Save stores it. Nothing is saved here.
 */
export function ConflictReview({
  conflicts,
  open,
  onOpenChange,
  triggerRef,
  fallbackFocusIds,
}: {
  conflicts: ConflictItem[]
  open: boolean
  onOpenChange: (open: boolean) => void
  /** The SaveBar's Review conflict button, which gets focus back while it still shows. */
  triggerRef: React.RefObject<HTMLButtonElement | null>
  /** The elements that get focus, the first one able to take it, once the last conflict is resolved. */
  fallbackFocusIds: string[]
}) {
  const id = useId()
  const [applied, setApplied] = useState<ReadonlySet<string>>(new Set())
  const decided = (item: ConflictItem) => applied.has(decisionOf(item))
  const contentRef = useRef<HTMLDivElement>(null)

  const focusNext = (after: ConflictItem, left: ConflictItem[]) => {
    const next = left.find((item) => keyOf(item) !== keyOf(after) && !decided(item))
    if (next === undefined) {
      onOpenChange(false)
      return
    }
    window.requestAnimationFrame(() => {
      contentRef.current?.querySelector<HTMLElement>(`[data-conflict="${CSS.escape(keyOf(next))}"] button`)?.focus()
    })
  }

  /** Rebases the group once none of its drafted settings waits for a decision. */
  const settle = (groupId: GroupId, revision: string, items: ConflictItem[], nowApplied: ReadonlySet<string>) => {
    const waiting = items.filter((item) => item.groupId === groupId && !nowApplied.has(decisionOf(item)))
    if (waiting.length === 0) rebaseDraft(groupId, revision)
  }

  const keepLatest = (item: ConflictItem) => {
    const left = conflicts.filter((other) => keyOf(other) !== keyOf(item))
    clearDraft(item.groupId, new Set([item.path]))
    settle(item.groupId, item.revision, left, applied)
    focusNext(item, left)
  }

  const applyDraft = (item: ConflictItem) => {
    const nowApplied = new Set(applied).add(decisionOf(item))
    setApplied(nowApplied)
    settle(item.groupId, item.revision, conflicts, nowApplied)
    focusNext(item, conflicts)
  }

  return (
    <ResponsiveDialog open={open} onOpenChange={onOpenChange}>
      <ResponsiveDialogContent
        ref={contentRef}
        className="sm:max-w-2xl"
        onCloseAutoFocus={(event) => {
          event.preventDefault()
          const trigger = triggerRef.current
          if (trigger?.isConnected) trigger.focus()
          else
            for (const targetId of fallbackFocusIds) {
              const target = document.getElementById(targetId)
              target?.focus()
              if (target !== null && document.activeElement === target) break
            }
        }}
      >
        <ResponsiveDialogHeader>
          <ResponsiveDialogTitle>{t("steward.settings-kit.conflict-title")}</ResponsiveDialogTitle>
          <ResponsiveDialogDescription>{t("steward.settings-kit.conflict-note")}</ResponsiveDialogDescription>
        </ResponsiveDialogHeader>
        <div className="flex min-h-0 flex-col gap-3 overflow-y-auto">
          {conflicts.map((item) => {
            const group = settingGroup(item.groupId)
            const label = nodeAt(group.schema, item.path)?.label ?? item.path
            const topic = topicOfField(item.groupId, item.path)
            const labelId = `${id}-${keyOf(item)}`
            const done = decided(item)
            return (
              <section
                key={keyOf(item)}
                data-conflict={keyOf(item)}
                aria-labelledby={labelId}
                className="flex min-w-0 flex-col gap-2 rounded-md border border-border p-3"
              >
                <div className="flex min-w-0 flex-col">
                  {topic ? <span className="text-caption text-muted-foreground">{t(topic.title)}</span> : null}
                  <h3 id={labelId} className="text-label font-medium text-foreground">
                    {label}
                  </h3>
                </div>
                <dl className="grid grid-cols-1 gap-2 sm:grid-cols-2">
                  <div className="flex min-w-0 flex-col gap-0.5">
                    <dt className="text-caption text-muted-foreground">{t("steward.settings-kit.conflict-latest")}</dt>
                    <dd className="wrap-anywhere text-label">{shown(item.latest)}</dd>
                  </div>
                  <div className="flex min-w-0 flex-col gap-0.5">
                    <dt className="text-caption text-muted-foreground">{t("steward.settings-kit.conflict-draft")}</dt>
                    <dd className="wrap-anywhere text-label">
                      {isSettingReset(item.draft)
                        ? `${t("steward.settings-kit.default-on-save")}: ${shown(settingEditValue(item.draft))}`
                        : shown(item.draft)}
                    </dd>
                  </div>
                </dl>
                {done ? (
                  <p role="status" className="text-caption text-muted-foreground">
                    {t("steward.settings-kit.draft-applied")}
                  </p>
                ) : null}
                <div className="flex flex-wrap justify-end gap-2">
                  <Button type="button" variant="outline" size="sm" onClick={() => keepLatest(item)}>
                    {t("steward.settings-kit.use-latest")}
                  </Button>
                  {done ? null : (
                    <Button type="button" size="sm" onClick={() => applyDraft(item)}>
                      {t("steward.settings-kit.apply-draft")}
                    </Button>
                  )}
                </div>
              </section>
            )
          })}
        </div>
      </ResponsiveDialogContent>
    </ResponsiveDialog>
  )
}
