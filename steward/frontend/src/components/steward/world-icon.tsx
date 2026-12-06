import { ItemIcon } from "@/components/steward/game-item"
import { TERM_ICON } from "@/components/steward/term-icons"
import { roleIcon, useWorldRoles, type WorldRoles, worldIconFor } from "@/lib/world-roles"

/** The block that stands for `world`, by the role it plays among SMP's core worlds, or for a fixed core `role`. */
export function WorldIcon({ world, role, className }: { world?: string; role?: keyof WorldRoles; className?: string }) {
  const roles = useWorldRoles()
  const item = role !== undefined ? roleIcon(role) : worldIconFor(world ?? "", roles)
  return (
    <ItemIcon
      item={item}
      size={16}
      fallbackIcon={<TERM_ICON.item aria-hidden className="size-4 shrink-0 text-muted-foreground" />}
      className={className}
    />
  )
}
