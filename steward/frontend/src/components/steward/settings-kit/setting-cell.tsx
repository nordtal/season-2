import type { ReactNode } from "react"

import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { ArrowCounterClockwiseIcon } from "@/components/ui/icons"
import type { GroupId } from "@/lib/setting-groups"
import { t } from "@/lib/texts"
import type { SettingGroupState } from "@/lib/use-setting-group"

export function ResetButton({
  label,
  onReset,
  compact = false,
}: {
  label: string
  onReset: () => void
  compact?: boolean
}) {
  const name = t("steward.settings-kit.reset", { setting: label })
  return (
    <Hint tip={name}>
      <Button
        type="button"
        variant="ghost"
        size={compact ? "icon-sm" : "icon"}
        className="shrink-0"
        aria-label={name}
        onClick={onReset}
      >
        <ArrowCounterClockwiseIcon aria-hidden />
      </Button>
    </Hint>
  )
}

/** Wraps an editable table cell with its reset action and validation error. */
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
  const canReset = group.writable && !group.environmentOverridden(path) && group.differs(path)
  return (
    <div
      data-slot="field"
      className="flex min-w-0 flex-col gap-1 rounded-md data-[field-highlight=true]:ring-2 data-[field-highlight=true]:ring-primary"
    >
      <div className="flex min-w-0 items-start gap-1">
        <div className="min-w-0 flex-1">{children}</div>
        {canReset ? <ResetButton compact label={group.node(path).label} onReset={() => group.reset(path)} /> : null}
      </div>
      {error ? (
        <p role="alert" className="text-caption text-destructive">
          {error}
        </p>
      ) : null}
    </div>
  )
}
