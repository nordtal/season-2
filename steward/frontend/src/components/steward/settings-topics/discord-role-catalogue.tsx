import { SkeletonText } from "@/components/steward/query-state"
import { dateTime } from "@/lib/format"
import { useGuildRoles } from "@/lib/queries"
import { message, t } from "@/lib/texts"

export function DiscordRoleCatalogue() {
  const { data: catalogue, isPending } = useGuildRoles()
  return (
    <div className="flex flex-wrap gap-x-4 gap-y-1 text-caption text-muted-foreground sm:col-span-2">
      {catalogue?.guildId ? (
        <span>{t("steward.settings-kit.discord-role-server", { id: catalogue.guildId })}</span>
      ) : null}
      {isPending ? (
        <SkeletonText width="short" />
      ) : catalogue?.published ? (
        <span>{t("steward.settings-kit.discord-role-observed", { time: dateTime(catalogue.published) })}</span>
      ) : (
        <span>{catalogue?.reason ? message(catalogue.reason) : t("steward.said.guild-roles-not-listed")}</span>
      )}
    </div>
  )
}
