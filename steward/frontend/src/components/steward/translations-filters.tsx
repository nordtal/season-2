import type { ReactNode } from "react"
import { CheckIcon, FunnelSimpleIcon } from "@/components/ui/icons"

import type { TextGroup } from "@/lib/text-places"
import { choice, t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import type { ListFilters, StatusFilter } from "@/components/steward/translations-list"
import { ServiceName } from "@/components/steward/service-name"
import { CountBadge } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover"
import { Switch } from "@/components/ui/switch"

function FilterChip({
  active,
  label,
  count,
  onClick,
}: {
  active: boolean
  label: ReactNode
  count: number
  onClick: () => void
}) {
  return (
    <button
      type="button"
      aria-pressed={active}
      onClick={onClick}
      className={cn(
        "inline-flex h-6 items-center gap-1 rounded-md border px-1.5 text-badge font-medium transition-colors pointer-coarse:min-h-control focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none",
        active
          ? "border-primary bg-control text-foreground"
          : "border-border bg-card text-muted-foreground hover:bg-control hover:text-foreground",
      )}
    >
      {active ? <CheckIcon aria-hidden className="size-3 shrink-0 text-primary-text" /> : null}
      <span className="truncate">{label}</span>
      <span className="tabular-nums opacity-80">{count}</span>
    </button>
  )
}

/** Compact Filters popover holding Steward scope, service, surface, kind and status facets. */
export function TranslationsFilterPopover({
  facetCount,
  stewardCount,
  filters,
  onFilters,
  service,
  onService,
  shownServices,
  serviceCounts,
  shownSurfaces,
  surfaceCounts,
  shownKinds,
  kindCounts,
  shownStatuses,
  statusCounts,
  filteredCount,
  hasActiveFilter,
  onClearAll,
}: {
  facetCount: number
  stewardCount: number
  filters: ListFilters
  onFilters: (next: ListFilters) => void
  service: string | undefined
  onService: (next: string | undefined) => void
  shownServices: string[]
  serviceCounts: Record<string, number>
  shownSurfaces: TextGroup[]
  surfaceCounts: Record<TextGroup, number>
  shownKinds: ("TEXT" | "DOCUMENT")[]
  kindCounts: Record<"TEXT" | "DOCUMENT" | "BLOCK", number>
  shownStatuses: StatusFilter[]
  statusCounts: Record<StatusFilter, number>
  filteredCount: number
  hasActiveFilter: boolean
  onClearAll: () => void
}) {
  const showServiceGroup = shownServices.length > 0
  const showSurfaceGroup = shownSurfaces.length > 1 || filters.surface !== undefined
  const showKindGroup = filters.scope !== "BLOCK" && (shownKinds.length > 1 || filters.textSubtype !== undefined)

  return (
    <Popover>
      <PopoverTrigger asChild>
        <Button
          type="button"
          variant={facetCount > 0 ? "secondary" : "outline"}
          size="xs"
          aria-label={t("steward.texts.filters")}
          className="shrink-0"
        >
          <FunnelSimpleIcon aria-hidden />
          <span className="@max-[15rem]:sr-only">{t("steward.texts.filters")}</span>
          {facetCount > 0 ? <CountBadge count={facetCount} /> : null}
        </Button>
      </PopoverTrigger>
      <PopoverContent
        align="end"
        collisionPadding={8}
        className="flex w-72 max-w-[calc(100vw-(--spacing(4)))] flex-col gap-3 p-3"
      >
        {stewardCount > 0 ? (
          <label className="flex cursor-pointer items-center justify-between gap-2 text-caption text-foreground select-none">
            <span className="flex items-center gap-1.5">
              <span>{t("steward.texts.steward-scope")}</span>
              <CountBadge count={stewardCount} muted />
            </span>
            <Switch
              size="sm"
              checked={filters.includeSteward}
              onCheckedChange={(checked) =>
                onFilters({
                  ...filters,
                  includeSteward: checked,
                  surface: !checked && filters.surface === "STEWARD" ? undefined : filters.surface,
                })
              }
              aria-label={t("steward.texts.steward-scope")}
            />
          </label>
        ) : null}

        {showServiceGroup ? (
          <div className="flex flex-col gap-1">
            <span className="text-badge font-medium text-muted-foreground">{t("steward.texts.service")}</span>
            <div className="flex flex-wrap items-center gap-1" role="group" aria-label={t("steward.texts.service")}>
              {shownServices.map((name) => (
                <FilterChip
                  key={name}
                  active={service === name}
                  label={<ServiceName service={name} />}
                  count={serviceCounts[name] ?? 0}
                  onClick={() => onService(service === name ? undefined : name)}
                />
              ))}
            </div>
          </div>
        ) : null}

        {showSurfaceGroup ? (
          <div className="flex flex-col gap-1">
            <span className="text-badge font-medium text-muted-foreground">{t("steward.texts.surface-label")}</span>
            <div
              className="flex flex-wrap items-center gap-1"
              role="group"
              aria-label={t("steward.texts.surface-label")}
            >
              {shownSurfaces.map((surface) => (
                <FilterChip
                  key={surface}
                  active={filters.surface === surface}
                  label={t("steward.texts.group", { group: choice(surface) })}
                  count={surfaceCounts[surface]}
                  onClick={() => onFilters({ ...filters, surface: filters.surface === surface ? undefined : surface })}
                />
              ))}
            </div>
          </div>
        ) : null}

        {showKindGroup ? (
          <div className="flex flex-col gap-1">
            <span className="text-badge font-medium text-muted-foreground">{t("steward.texts.kind-label")}</span>
            <div className="flex flex-wrap items-center gap-1" role="group" aria-label={t("steward.texts.kind-label")}>
              {shownKinds.map((kind) => (
                <FilterChip
                  key={kind}
                  active={filters.textSubtype === kind}
                  label={t("steward.texts.kind", { kind: choice(kind) })}
                  count={kindCounts[kind]}
                  onClick={() =>
                    onFilters({ ...filters, textSubtype: filters.textSubtype === kind ? undefined : kind })
                  }
                />
              ))}
            </div>
          </div>
        ) : null}

        {shownStatuses.length > 0 ? (
          <div className="flex flex-col gap-1">
            <span className="text-badge font-medium text-muted-foreground">{t("steward.texts.status-label")}</span>
            <div
              className="flex flex-wrap items-center gap-1"
              role="group"
              aria-label={t("steward.texts.status-label")}
            >
              {shownStatuses.map((status) => (
                <FilterChip
                  key={status}
                  active={filters.status === status}
                  label={t("steward.texts.status", { status: choice(status) })}
                  count={statusCounts[status]}
                  onClick={() => onFilters({ ...filters, status: filters.status === status ? undefined : status })}
                />
              ))}
            </div>
          </div>
        ) : null}

        {hasActiveFilter || filters.includeSteward ? (
          <div className="flex items-center justify-between border-t border-border pt-2">
            <span className="text-caption tabular-nums text-muted-foreground">
              {t("steward.texts.count", { count: filteredCount })}
            </span>
            <Button type="button" variant="ghost" size="xs" onClick={onClearAll}>
              {t("steward.texts.clear-filters")}
            </Button>
          </div>
        ) : null}
      </PopoverContent>
    </Popover>
  )
}
