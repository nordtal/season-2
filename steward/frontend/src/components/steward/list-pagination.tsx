import { Button } from "@/components/ui/button"
import type { ListState } from "@/lib/list-state"
import { t } from "@/lib/texts"

export function ListPagination({
  list,
  next,
  waiting,
}: {
  list: Pick<ListState<string>, "pageIndex" | "previousPage" | "nextPage">
  next?: string
  waiting: boolean
}) {
  if (list.pageIndex === 0 && next === undefined) return null
  return (
    <div className="flex items-center gap-2">
      <Button type="button" variant="outline" size="sm" disabled={list.pageIndex === 0} onClick={list.previousPage}>
        {t("steward.people.previous")}
      </Button>
      <Button
        type="button"
        variant="outline"
        size="sm"
        disabled={waiting || next === undefined}
        onClick={() => {
          if (next !== undefined) list.nextPage(next)
        }}
      >
        {t("steward.people.next")}
      </Button>
    </div>
  )
}

export function ListPosition({ recovered }: { recovered: boolean }) {
  return (
    <div role="status" className={recovered ? "text-caption text-muted-foreground" : "sr-only"}>
      {recovered ? t("steward.shell.first-list-page") : null}
    </div>
  )
}
