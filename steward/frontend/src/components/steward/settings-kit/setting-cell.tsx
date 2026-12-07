import { useRef, type ReactNode } from "react"

import { DraftDot } from "@/components/steward/draft-dot"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuTrigger } from "@/components/ui/dropdown-menu"
import { ArrowCounterClockwiseIcon, DotsThreeIcon, XIcon } from "@/components/ui/icons"
import { fieldId, type GroupId } from "@/lib/setting-groups"
import { t } from "@/lib/texts"
import type { SettingGroupState } from "@/lib/use-setting-group"

export function settingStatus<G extends GroupId>(group: SettingGroupState<G>, path: string) {
  const { changed, resetting } = group.fieldState(path)
  if (resetting && changed) return t("steward.settings-kit.default-on-save")
  if (!changed) return undefined
  const saved = group.savedValue(path)
  if (saved === undefined || typeof saved === "object") return undefined
  return t("steward.settings-kit.saved-value", { value: saved === "" ? '""' : String(saved) })
}

/** Gives a field separate actions for discarding its edit and restoring the default. */
export function SettingActions<G extends GroupId>({
  group,
  path,
  label,
  compact = false,
}: {
  group: SettingGroupState<G>
  path: string
  label: string
  compact?: boolean
}) {
  const { changed, canReset } = group.fieldState(path)
  const focusAfterMenu = useRef(false)
  const size = compact ? "icon-xs" : "icon"
  const restore = t("steward.settings-kit.reset", { setting: label })
  const discard = t("steward.settings-kit.discard-edit", { setting: label })
  const actions = t("steward.settings-kit.field-actions", { setting: label })
  const focusControl = () => document.getElementById(fieldId(group.id, path))?.focus({ preventScroll: true })
  if (!canReset && !changed) return null

  return (
    <div className="flex shrink-0 flex-wrap gap-0.5">
      {changed ? (
        <Hint tip={discard}>
          <Button
            type="button"
            variant="ghost"
            size={size}
            aria-label={discard}
            onClick={() => {
              focusControl()
              group.discardField(path)
            }}
          >
            <XIcon aria-hidden />
          </Button>
        </Hint>
      ) : null}
      {canReset &&
        (changed ? (
          <DropdownMenu>
            <DropdownMenuTrigger asChild>
              <Button type="button" variant="ghost" size={size} aria-label={actions}>
                <DotsThreeIcon aria-hidden />
              </Button>
            </DropdownMenuTrigger>
            <DropdownMenuContent
              className="w-auto"
              onCloseAutoFocus={(event) => {
                if (!focusAfterMenu.current) return
                focusAfterMenu.current = false
                event.preventDefault()
                focusControl()
              }}
            >
              <DropdownMenuItem
                onSelect={() => {
                  focusAfterMenu.current = true
                  group.reset(path)
                }}
              >
                {restore}
              </DropdownMenuItem>
            </DropdownMenuContent>
          </DropdownMenu>
        ) : (
          <Hint tip={restore}>
            <Button
              type="button"
              variant="ghost"
              size={size}
              aria-label={restore}
              onClick={() => {
                focusControl()
                group.reset(path)
              }}
            >
              <ArrowCounterClockwiseIcon aria-hidden />
            </Button>
          </Hint>
        ))}
    </div>
  )
}

/** Wraps an editable table cell with its draft status, actions and validation error. */
export function SettingCell<G extends GroupId>({
  group,
  path,
  children,
}: {
  group: SettingGroupState<G>
  path: string
  children: ReactNode
}) {
  const error = group.errorAt(path)
  const { changed, overridden } = group.fieldState(path)
  const status = settingStatus(group, path)
  return (
    <div
      data-slot="field"
      className="flex min-w-0 flex-col gap-1 rounded-md data-[field-highlight=true]:ring-2 data-[field-highlight=true]:ring-primary"
    >
      <div className="flex min-w-0 items-center gap-1">
        <div className="w-full min-w-0 flex-1">{children}</div>
        <div className="flex shrink-0 items-center gap-1">
          {changed ? (
            <DraftDot label={t("steward.settings-kit.unsaved-change")} />
          ) : overridden ? (
            <Hint tip={t("steward.settings-kit.saved-override")}>
              <span
                role="img"
                aria-label={t("steward.settings-kit.saved-override")}
                className="inline-block size-1.5 shrink-0 rounded-full bg-muted-foreground"
              />
            </Hint>
          ) : null}
          <SettingActions group={group} path={path} label={group.node(path).label} compact />
        </div>
      </div>
      {status ? <p className="wrap-anywhere text-caption text-muted-foreground">{status}</p> : null}
      {error ? (
        <p role="alert" className="text-caption text-destructive-text">
          {error}
        </p>
      ) : null}
    </div>
  )
}
