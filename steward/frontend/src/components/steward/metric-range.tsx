import { span, t } from "@/lib/texts"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"

export const RANGES = [2, 10, 60, 360, 720] as const
export type Range = (typeof RANGES)[number]

export type MetricReading = { at: number; value: number }

/** Selector for a metric chart's time window, kept separate from recharts so headers render synchronously. */
export function RangeSelect({ minutes, onChange }: { minutes: Range; onChange: (minutes: Range) => void }) {
  return (
    <Select
      value={String(minutes)}
      onValueChange={(next) => {
        const range = RANGES.find((option) => String(option) === next)
        if (range !== undefined) onChange(range)
      }}
    >
      <SelectTrigger
        aria-label={t("steward.service-page.range")}
        className="-ml-1.5 h-6 border-transparent bg-transparent px-1.5 text-caption text-muted-foreground tnum hover:text-foreground dark:bg-transparent dark:hover:bg-transparent"
      >
        <SelectValue />
      </SelectTrigger>
      <SelectContent position="popper" align="start" className="min-w-20">
        {RANGES.map((option) => (
          <SelectItem key={option} value={String(option)} className="tnum">
            {span(option * 60)}
          </SelectItem>
        ))}
      </SelectContent>
    </Select>
  )
}
