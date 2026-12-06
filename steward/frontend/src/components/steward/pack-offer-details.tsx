import type { PackOfferView } from "@/lib/api"
import { t } from "@/lib/texts"

/** Shared summary of exact sent resource pack and map pack SHAs and recipient outcomes for Run detail and Journal. */
export function PackOfferDetails({ offer }: { offer: PackOfferView }) {
  const mainSha = offer.mainSha1 ?? offer.targetSha1
  const hasCounts = offer.sentCount > 0 || offer.loadedCount > 0 || offer.failedCount > 0 || offer.unresolvedCount > 0

  return (
    <div className="flex flex-col gap-1 text-caption text-muted-foreground">
      <div className="flex flex-wrap items-baseline gap-x-4 gap-y-1">
        {mainSha ? (
          <span className="inline-flex items-baseline gap-1.5">
            <span>{t("steward.game.pack")}</span>
            <code className="font-mono text-foreground">{mainSha.slice(0, 8)}</code>
          </span>
        ) : null}
        {offer.mapSha1 ? (
          <span className="inline-flex items-baseline gap-1.5">
            <span>{t("steward.game.pack-map")}</span>
            <code className="font-mono text-foreground">{offer.mapSha1.slice(0, 8)}</code>
          </span>
        ) : null}
      </div>
      {offer.zeroOfferProved ? (
        <p>{t("steward.game.pack-offer-zero-proved")}</p>
      ) : hasCounts ? (
        <p className="tnum">
          {t("steward.game.pack-offer-counts", {
            loaded: offer.loadedCount,
            sent: offer.sentCount,
            failed: offer.failedCount,
            unresolved: offer.unresolvedCount,
          })}
        </p>
      ) : null}
      {offer.audienceUnknown ? (
        <p className="text-warning">{t("steward.game.pack-offer-audience-unknown")}</p>
      ) : offer.affectedPlayers.length > 0 && offer.state === "UNCERTAIN" ? (
        <p className="text-warning">
          {t("steward.game.pack-offer-paused-players", { count: offer.affectedPlayers.length })}
        </p>
      ) : null}
    </div>
  )
}
