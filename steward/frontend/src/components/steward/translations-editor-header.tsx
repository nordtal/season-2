import type { ReactNode, Ref } from "react"

import { blockUseCount, PackagedBlockVersions } from "@/components/steward/building-block-panels"
import { DocumentMarks } from "@/components/steward/document-editor"
import { ComponentCount } from "@/components/steward/document-versions"
import { DraftDot } from "@/components/steward/draft-dot"
import { StatusBadge } from "@/components/steward/status"
import { Pills, type TextsModel } from "@/components/steward/texts"
import { documentFor } from "@/components/steward/translation-workspace-items"
import type { WorkspaceItem } from "@/components/steward/translations-list"
import type { WorkspaceLayout } from "@/components/steward/workspace"
import { Button } from "@/components/ui/button"
import { Badge } from "@/components/ui/badge"
import { CaretRightIcon, EyeIcon, EyeSlashIcon, ListIcon } from "@/components/ui/icons"
import type { Usage } from "@/lib/api"
import { ENGLISH, type Language } from "@/lib/message-text"
import { isBuildingBlock } from "@/lib/text-places"
import { choice, t } from "@/lib/texts"

/** Compact breadcrumb trail for an open translation item. */
function Trail({ labels }: { labels: string[] }) {
  if (labels.length === 0) return null
  return (
    <span className="flex min-w-0 flex-wrap items-center gap-1 text-caption text-muted-foreground">
      {labels.map((label, index) => (
        <span key={`${label}-${index}`} className="flex min-w-0 items-center gap-1">
          {index > 0 ? <CaretRightIcon aria-hidden className="size-3 shrink-0" /> : null}
          <span className="truncate">{label}</span>
        </span>
      ))}
    </span>
  )
}

/** Metadata badges for the open translation item's header. */
function ItemMarks({
  model,
  item,
  language,
  uses,
}: {
  model: TextsModel
  item: WorkspaceItem
  language: Language
  uses: Usage | undefined
}) {
  const card = item.card
  const customBlock = item.customBlock
  const useTotal = uses ? blockUseCount(uses) : undefined
  const docLang: Language = card?.kind === "document" && card.view.declaration.englishOnly ? ENGLISH : language
  return (
    <>
      {customBlock ? (
        <Badge variant="outline" className="shrink-0 text-muted-foreground">
          {t("steward.texts.custom-block")}
        </Badge>
      ) : null}
      {useTotal !== undefined ? (
        <Badge variant="outline" className="shrink-0 tabular-nums text-muted-foreground">
          {t("steward.texts.uses-count", { count: useTotal })}
        </Badge>
      ) : null}
      {card ? (
        card.kind === "text" ? (
          isBuildingBlock(card.text.entry) ? null : (
            <Pills entry={card.text.entry} places={model.shared.places} />
          )
        ) : (
          <>
            <DocumentMarks view={card.view} />
            <ComponentCount view={card.view} draft={documentFor(model, card)} language={docLang} />
          </>
        )
      ) : null}
      {card?.kind === "text" && !card.text.entry.inBundle ? (
        <Badge variant="outline" className="shrink-0 text-muted-foreground">
          {t("steward.settings.not-in-bundle")}
        </Badge>
      ) : null}
      {item.status.fallenBack ? (
        <StatusBadge tone="down">{t("steward.texts.status", { status: choice("FALLEN_BACK") })}</StatusBadge>
      ) : null}
      {item.status.draft ? <DraftDot /> : null}
      {item.status.missing && card?.kind !== "document" ? (
        <StatusBadge tone="warn">{t("steward.texts.status", { status: choice("MISSING") })}</StatusBadge>
      ) : null}
      {item.status.changed && card?.kind === "text" && Object.keys(card.text.entry.overrides).length > 0 ? (
        <StatusBadge tone="idle">{t("steward.texts.status", { status: choice("CHANGED") })}</StatusBadge>
      ) : null}
    </>
  )
}
export function TranslationsEditorHeader({
  item,
  titleRef,
  layout,
  model,
  language,
  uses,
  setVersionsTarget,
  testAction,
  previewOpen,
  onTogglePreview,
  onOpenList,
}: {
  item: WorkspaceItem
  titleRef: Ref<HTMLHeadingElement>
  layout: WorkspaceLayout
  model: TextsModel
  language: Language
  uses: Usage | undefined
  setVersionsTarget: Ref<HTMLDivElement>
  testAction: ReactNode
  previewOpen: boolean
  onTogglePreview: () => void
  onOpenList: () => void
}) {
  return (
    <div
      data-slot="translations-editor-head"
      className="flex shrink-0 flex-col justify-center gap-1.5 border-b border-border px-4 py-2.5 xl:min-h-22"
    >
      <div className="flex min-w-0 items-center gap-2">
        {!layout.phone && layout.drawerList ? (
          <Button type="button" variant="outline" size="xs" onClick={onOpenList}>
            <ListIcon aria-hidden />
            {t("steward.texts.open-list")}
          </Button>
        ) : null}
        <h2 ref={titleRef} tabIndex={-1} className="min-w-0 flex-1 truncate text-heading font-semibold text-foreground">
          {item.name}
        </h2>
        <div ref={setVersionsTarget} className="shrink-0 empty:hidden">
          {item.card?.kind === "text" && isBuildingBlock(item.card.text.entry) ? (
            <PackagedBlockVersions key={item.id} entry={item.card.text.entry} model={model} language={language} />
          ) : null}
        </div>
        {testAction}
        {!layout.phone && layout.togglePreview ? (
          <Button type="button" variant="outline" size="xs" aria-pressed={previewOpen} onClick={onTogglePreview}>
            {previewOpen ? <EyeSlashIcon aria-hidden /> : <EyeIcon aria-hidden />}
            {t("steward.texts.preview")}
          </Button>
        ) : null}
      </div>
      <div className="flex min-w-0 flex-wrap items-center gap-x-2 gap-y-1">
        <Trail labels={[item.area.label, item.section.label, ...item.trail].filter((label) => label !== "")} />
        <ItemMarks model={model} item={item} language={language} uses={uses} />
      </div>
    </div>
  )
}
