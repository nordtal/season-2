import { useEffect, useRef } from "react"
import type { Document, DocumentPart } from "@/lib/api"
import { titleOf } from "@/lib/announcements"
import type { PartPath } from "@/lib/document-edit"
import { ReferencePicker } from "@/components/steward/reference-picker"
import { Label } from "@/components/ui/label"
import { languageName } from "@/lib/language-names"
import { t } from "@/lib/texts"

const CHANNEL = { to: "DISCORD_TEXT_CHANNEL", optional: true } as const

export function ChannelField({
  tag,
  channel,
  disabled,
  onChange,
}: {
  tag: string
  channel: string
  disabled: boolean
  onChange: (channel: string) => void
}) {
  const id = `announcement-channel-${tag}`
  const label = t("steward.announcements.channel", { language: languageName(tag) })
  return (
    <div className="flex min-w-0 flex-col gap-1.5">
      <Label htmlFor={id}>{label}</Label>
      <ReferencePicker
        id={id}
        label={label}
        reference={CHANNEL}
        values={channel === "" ? [] : [channel]}
        multi={false}
        disabled={disabled}
        typed={null}
        face={
          channel === "" ? (
            <span className="text-muted-foreground">{t("steward.announcements.no-channel")}</span>
          ) : undefined
        }
        onChange={(values) => onChange(values[0] ?? "")}
      />
    </div>
  )
}

/** Opens the source part named by an impact link while the schedule is locked. */
export function ScheduledSourcePart({
  document,
  path,
  language,
}: {
  document: Document
  path: PartPath
  language: string
}) {
  const section = useRef<HTMLElement>(null)
  const part = path.reduce<DocumentPart | undefined>((current, index) => current?.parts?.[index], {
    type: "CONTAINER",
    parts: document.parts,
  })
  useEffect(() => {
    if (!part) return
    section.current?.scrollIntoView?.({ block: "nearest" })
    section.current?.focus()
  }, [part])
  if (!part) return null
  return (
    <section ref={section} tabIndex={-1} className="rounded-md border p-3">
      <h3 className="text-label font-medium">{t("steward.announcements.scheduled-source-part")}</h3>
      <p className="whitespace-pre-wrap text-caption">{titleOf({ parts: [part] }, language)}</p>
    </section>
  )
}
