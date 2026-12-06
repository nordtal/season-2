import { useQueryClient } from "@tanstack/react-query"
import { use, useMemo, useState } from "react"

import { FormSection } from "@/components/steward/form-section"
import { type CatalogueState, type ChipOption } from "@/components/steward/settings-kit/chip-combobox"
import { DistancesSection } from "@/components/steward/settings-kit/distances-section"
import { ChipComboboxSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace, TopicJumpContext } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { Hint } from "@/components/steward/status"
import { WorldIcon } from "@/components/steward/world-icon"
import { Button } from "@/components/ui/button"
import { InfoIcon } from "@/components/ui/icons"
import {
  ResponsiveAlertDialog,
  ResponsiveAlertDialogCancel,
  ResponsiveAlertDialogContent,
  ResponsiveAlertDialogDescription,
  ResponsiveAlertDialogFooter,
  ResponsiveAlertDialogHeader,
  ResponsiveAlertDialogTitle,
} from "@/components/ui/responsive-dialog"
import type { ConfigDocument, SmpExport } from "@/lib/api"
import { dateTime, parseInstant } from "@/lib/format"
import { useService } from "@/lib/queries"
import { useConfigs, useGameData } from "@/lib/queries-settings"
import { keys } from "@/lib/query-keys"
import { GROUP_IDS, fieldId, isGroupId, isJson, put, settingGroup, valuesOf, type GroupId } from "@/lib/setting-groups"
import type { JsonObject } from "@/lib/setting-rules"
import { t } from "@/lib/texts"
import { useSettingGroup } from "@/lib/use-setting-group"
import { type WorldRoles } from "@/lib/world-roles"
import { findWorldUsages } from "@/lib/world-usage"

/** The names SMP accepts for a world, as its world check does. */
const WORLD_NAME = /^[a-z0-9_.-]{1,64}$/

/** Control characters or whitespace other than the plain space, matching WorldsCheck. */
const ODD_SPACE = /(?! )[\p{Cc}\p{Z}]/u

const CORE_WORLDS = [
  { path: "world-nordtal", role: "nordtal" },
  { path: "world-nether", role: "nether" },
  { path: "world-end", role: "end" },
] as const

/** Why `name` cannot be an extra world, or null when it can. */
export function extraWorldProblem(name: string, roles: WorldRoles): string | null {
  if (!WORLD_NAME.test(name) || name === "." || name === "..") return t("steward.worlds.world-name")
  if (name === roles.nordtal || name === roles.nether || name === roles.end)
    return t("steward.worlds.core-world", { name })
  return null
}

/** Why `name` cannot be a required datapack entry, or null when it can. */
export function packProblem(name: string): string | null {
  if (ODD_SPACE.test(name)) return t("steward.worlds.pack-space")
  return null
}

/** The names a required pack can match: each enabled pack from a file, without `file/` and `.zip`, folded unique. */
export function exportedPacks(smp: SmpExport | null | undefined): string[] {
  return exportedPackOptions(smp).map((option) => option.value)
}

/** Datapack combobox options keeping the raw `file/...zip` name searchable. */
export function exportedPackOptions(smp: SmpExport | null | undefined): ChipOption[] {
  const seen = new Set<string>()
  const out: ChipOption[] = []
  for (const pack of smp?.datapacks ?? []) {
    if (!pack.startsWith("file/")) continue
    const name = pack.slice("file/".length).replace(/\.zip$/i, "")
    const folded = name.toLowerCase()
    if (name === "" || seen.has(folded)) continue
    seen.add(folded)
    out.push({ value: name, search: pack })
  }
  return out
}

/** Whether SMP finds `want` among the enabled packs, as its start check does: as a case-insensitive part of a name. */
export function packEnabled(want: string, enabled: readonly string[]): boolean {
  const needle = want.trim().toLowerCase()
  return enabled.some((pack) => pack.toLowerCase().includes(needle))
}

/** Whether `exportedAt` is older than SMP's current container start time. */
export function isExportStale(exportedAt: string | null | undefined, startedAt: string | null | undefined): boolean {
  const exported = parseInstant(exportedAt)
  const started = parseInstant(startedAt)
  return exported !== null && started !== null && exported.getTime() < started.getTime()
}

const lower = (text: string) => text.toLowerCase()
const stripPlainSpaces = (text: string) => text.replace(/^ +| +$/g, "")

function stringList(value: unknown): string[] {
  return Array.isArray(value) ? value.filter((item): item is string => typeof item === "string") : []
}

/** Which worlds SMP loads and how far around each player chunks tick and render. */
export function WorldsSettings({ title, focus }: TopicViewProps) {
  const worlds = useSettingGroup("smp/worlds")
  const distances = useSettingGroup("smp/distances")
  const queryClient = useQueryClient()
  const jumpToTopic = use(TopicJumpContext)
  const configs = useConfigs()
  const smpService = useService("smp")
  const gameQuery = useGameData()
  const game = gameQuery.data
  const smp = game?.smp
  const [confirmSave, setConfirmSave] = useState<{ packs: string[]; proceed: () => void } | null>(null)

  const nordtal = worlds.values["world-nordtal"]
  const nether = worlds.values["world-nether"]
  const end = worlds.values["world-end"]
  const roles = useMemo<WorldRoles>(() => ({ nordtal, nether, end }), [nordtal, nether, end])
  const enabledPacks = useMemo(() => smp?.datapacks ?? [], [smp])
  const packOptions = useMemo(() => exportedPackOptions(smp), [smp])
  const worldOptions = useMemo<ChipOption[]>(() => {
    const core = new Set([roles.nordtal, roles.nether, roles.end])
    return (game?.worlds.smp ?? []).filter((world) => !core.has(world)).map((value) => ({ value }))
  }, [game, roles])

  const stale = smp != null && isExportStale(smp.exportedAt, smpService.data?.startedAt)
  const loadingCatalogue = gameQuery.isPending || (gameQuery.isError && gameQuery.isFetching)
  const worldState: CatalogueState = loadingCatalogue
    ? "loading"
    : gameQuery.isError
      ? "unavailable"
      : smp != null && worldOptions.length === 0
        ? "empty"
        : "ready"
  const packState: CatalogueState = loadingCatalogue
    ? "loading"
    : gameQuery.isError
      ? "unavailable"
      : smp != null && smp.datapacks.length === 0
        ? "empty"
        : "ready"

  const worldCaption = stale ? t("steward.worlds.worlds-from", { date: dateTime(smp.exportedAt) }) : undefined

  const currentExtra = stringList(worlds.read("extra-worlds"))
  const savedExtra = stringList(worlds.savedValue("extra-worlds"))
  const removedExtra = useMemo(() => {
    const kept = new Set(currentExtra)
    return savedExtra.filter((world) => !kept.has(world))
  }, [currentExtra, savedExtra])

  const savedByGroup = useMemo(() => {
    const map: Partial<Record<GroupId, JsonObject>> = {}
    for (const loc of configs.data ?? []) {
      if (!loc.path.startsWith("smp/") || !isGroupId(loc.path)) continue
      const meta = settingGroup(loc.path)
      const merged = structuredClone(meta.defaults)
      for (const [path, value] of Object.entries(loc.overrides)) {
        if (isJson(value)) put(merged, path, structuredClone(value))
      }
      map[loc.path] = merged
    }
    for (const id of GROUP_IDS) {
      if (!id.startsWith("smp/")) continue
      const cached = queryClient.getQueryData<ConfigDocument>(keys.config(id))
      if (cached !== undefined) map[id] = valuesOf(settingGroup(id), cached)
    }
    return map
  }, [configs.data, queryClient])

  const removedUsages = useMemo(
    () => removedExtra.flatMap((world) => findWorldUsages(world, savedByGroup).map((usage) => ({ world, ...usage }))),
    [removedExtra, savedByGroup],
  )

  const required = stringList(worlds.read("required-datapacks"))
  const savedRequired = useMemo(() => new Set(stringList(worlds.savedValue("required-datapacks")).map(lower)), [worlds])
  const missing = smp == null ? [] : required.filter((pack) => !packEnabled(pack, enabledPacks))
  const newlyMissing = smp == null ? [] : missing.filter((pack) => !savedRequired.has(lower(pack)))

  const packCaption = (() => {
    if (gameQuery.isError) return undefined
    if (smp == null) return t("steward.worlds.packs-unknown")
    const lines: string[] = []
    if (missing.length > 0) lines.push(t("steward.worlds.packs-missing", { packs: missing.join(", ") }))
    if (stale) lines.push(t("steward.worlds.packs-from", { date: dateTime(smp.exportedAt) }))
    else if (missing.length === 0 && smp.datapacks.length === 0) lines.push(t("steward.worlds.packs-none"))
    if (lines.length === 0) return undefined
    return lines.length === 1 ? (
      lines[0]
    ) : (
      <span className="flex flex-col gap-0.5">
        {lines.map((line) => (
          <span key={line}>{line}</span>
        ))}
      </span>
    )
  })()

  return (
    <SettingsWorkspace
      title={title}
      groups={[worlds, distances]}
      focus={focus}
      beforeSave={(proceed) => {
        if (newlyMissing.length === 0) return true
        setConfirmSave({ packs: newlyMissing, proceed })
        return false
      }}
    >
      <FormSection title={worlds.group.schema.label || "Worlds"} columns={1}>
        <dl className="grid grid-cols-1 gap-4 md:grid-cols-3">
          {CORE_WORLDS.map(({ path, role }) => {
            const node = worlds.node(path)
            const value = worlds.values[path]
            const variable = worlds.envOverride(path)?.variable?.trim()
            const tip = variable ? t("steward.settings.pinned", { variable }) : t("steward.location.pinned")
            return (
              <div
                key={path}
                id={fieldId(worlds.id, path)}
                tabIndex={-1}
                data-slot="field"
                className="flex min-w-0 flex-col gap-1 rounded-md outline-none transition-shadow data-[field-highlight=true]:ring-2 data-[field-highlight=true]:ring-primary data-[field-highlight=true]:ring-offset-2 data-[field-highlight=true]:ring-offset-background"
              >
                <dt className="flex min-w-0 items-center gap-1.5 text-label font-medium text-foreground">
                  <WorldIcon role={role} />
                  <span className="truncate">{node.label}</span>
                  <Hint tip={tip}>
                    <span
                      tabIndex={0}
                      aria-label={tip}
                      className="inline-flex shrink-0 items-center rounded-sm text-muted-foreground hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
                    >
                      <InfoIcon className="size-3.5" aria-hidden />
                    </span>
                  </Hint>
                </dt>
                <dd className="truncate font-mono text-body text-foreground">{value}</dd>
              </div>
            )
          })}
        </dl>
        <div className="flex flex-col gap-1.5">
          <ChipComboboxSetting
            group={worlds}
            path="extra-worlds"
            mono
            normalize={stripPlainSpaces}
            check={(name) => extraWorldProblem(name, roles)}
            renderIcon={(world) => <WorldIcon world={world} />}
            options={worldOptions}
            catalogueState={worldState}
            emptyMessage={t("steward.worlds.no-other-worlds")}
            unavailableMessage={t("steward.worlds.worlds-unavailable")}
            onRetry={() => void gameQuery.refetch()}
            caption={worldCaption}
          />
          {removedUsages.map((usage) => {
            const message = t("steward.worlds.removed-in-use", {
              world: usage.world,
              count: usage.count,
              where: usage.where,
            })
            return (
              <p key={`${usage.world}:${usage.groupId}:${usage.fieldPath}`} className="text-caption text-warning">
                {jumpToTopic ? (
                  <button
                    type="button"
                    className="rounded-sm text-left underline underline-offset-4 hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
                    onClick={() => jumpToTopic(usage.topicId)}
                  >
                    {message}
                  </button>
                ) : (
                  message
                )}
              </p>
            )
          })}
        </div>
        <ChipComboboxSetting
          group={worlds}
          path="required-datapacks"
          normalize={stripPlainSpaces}
          fold={lower}
          check={packProblem}
          warningOf={(pack) =>
            smp != null && !packEnabled(pack, enabledPacks) ? t("steward.worlds.pack-missing") : null
          }
          options={packOptions}
          catalogueState={packState}
          emptyMessage={t("steward.worlds.packs-none")}
          unavailableMessage={t("steward.worlds.packs-unavailable")}
          onRetry={() => void gameQuery.refetch()}
          caption={packCaption}
        />
      </FormSection>
      <DistancesSection group={distances} />
      <ResponsiveAlertDialog
        open={confirmSave !== null}
        onOpenChange={(next) => {
          if (!next) setConfirmSave(null)
        }}
      >
        <ResponsiveAlertDialogContent>
          <ResponsiveAlertDialogHeader>
            <ResponsiveAlertDialogTitle>{t("steward.worlds.save-missing-packs-title")}</ResponsiveAlertDialogTitle>
            <ResponsiveAlertDialogDescription>
              {confirmSave === null
                ? ""
                : t("steward.worlds.save-missing-packs-body", {
                    count: confirmSave.packs.length,
                    packs: confirmSave.packs.join(", "),
                  })}
            </ResponsiveAlertDialogDescription>
          </ResponsiveAlertDialogHeader>
          <ResponsiveAlertDialogFooter>
            <ResponsiveAlertDialogCancel>{t("steward.form.cancel")}</ResponsiveAlertDialogCancel>
            <Button
              type="button"
              onClick={() => {
                const proceed = confirmSave?.proceed
                setConfirmSave(null)
                proceed?.()
              }}
            >
              {t("steward.worlds.save-anyway")}
            </Button>
          </ResponsiveAlertDialogFooter>
        </ResponsiveAlertDialogContent>
      </ResponsiveAlertDialog>
    </SettingsWorkspace>
  )
}
