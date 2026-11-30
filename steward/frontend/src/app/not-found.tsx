import { Link } from "@tanstack/react-router"

import { PageHead } from "@/components/steward/page-head"
import { Button } from "@/components/ui/button"
import { t } from "@/lib/texts"

export function NotFoundPage() {
  return (
    <div className="flex flex-col items-start gap-6">
      <PageHead title={t("steward.keys.not-found")} className="w-full" />
      <Button asChild size="sm">
        <Link to="/">{t("steward.keys.back-to-overview")}</Link>
      </Button>
    </div>
  )
}
