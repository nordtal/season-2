import { Tip } from "@/components/steward/status"
import { Badge } from "@/components/ui/badge"
import { ownerLabel, ownerTip, type SettingOwner } from "@/lib/settings-registry"

/** Quiet metadata badge for settings owned by host provisioning or repository release defaults. */
export function OwnerBadge({ owner, tip = true }: { owner: SettingOwner; tip?: boolean }) {
  const label = ownerLabel(owner)
  if (!label) return null
  const badge = (
    <Badge variant="outline" className="shrink-0 font-normal text-muted-foreground">
      {label}
    </Badge>
  )
  return tip ? (
    <Tip
      content={ownerTip(owner)}
      className="items-center pointer-coarse:min-h-control pointer-coarse:min-w-control pointer-coarse:justify-center"
    >
      {badge}
    </Tip>
  ) : (
    badge
  )
}
