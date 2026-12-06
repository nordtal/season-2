import { useId, useState } from "react"

import {
  ApiError,
  type AnnouncementRemoval,
  type AnnouncementRemovalConsequence,
  type AnnouncementRemovalDrift,
  type Document,
} from "@/lib/api"
import { notify } from "@/lib/notify"
import { dateTime, relative } from "@/lib/format"
import { languageName } from "@/lib/language-names"
import { useCreateAnnouncementTemplate, useDeleteAnnouncement, useGuildChannels } from "@/lib/queries"
import { choice, t } from "@/lib/texts"
import { useNow } from "@/lib/use-now"
import { Failure } from "@/components/steward/query-state"
import { localInput } from "@/components/steward/router/router-dialogs"
import { zone } from "@/components/steward/router/router-dialogs"
import { Parts } from "@/components/steward/router/router-parts"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Label } from "@/components/ui/label"
import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogDescription,
  ResponsiveDialogFooter,
  ResponsiveDialogHeader,
  ResponsiveDialogTitle,
} from "@/components/ui/responsive-dialog"

/** Dialog to pick or clear a future send time for an announcement draft. */
export function ScheduleDialog({
  open,
  onOpenChange,
  current,
  pending,
  error,
  onResetError,
  onSchedule,
}: {
  open: boolean
  onOpenChange: (open: boolean) => void
  current?: string
  pending: boolean
  error?: Error | null
  onResetError: () => void
  onSchedule: (scheduledAt: string | null) => Promise<void>
}) {
  const inputId = useId()
  const errorId = `${inputId}-error`
  const now = useNow()
  const [value, setValue] = useState(() => toLocalInput(current, now))
  const [seen, setSeen] = useState(open)
  if (seen !== open) {
    setSeen(open)
    if (open) setValue(toLocalInput(current, now))
  }
  const parsed = value === "" ? null : new Date(value)
  const valid = parsed !== null && !Number.isNaN(parsed.getTime())
  const past = valid && parsed.getTime() < now

  return (
    <ResponsiveDialog open={open} onOpenChange={onOpenChange}>
      <ResponsiveDialogContent className="sm:max-w-md">
        <ResponsiveDialogHeader>
          <ResponsiveDialogTitle>{t("steward.announcements.schedule-title")}</ResponsiveDialogTitle>
          <ResponsiveDialogDescription className="sr-only">
            {t("steward.announcements.schedule-title")}
          </ResponsiveDialogDescription>
        </ResponsiveDialogHeader>
        <div className="flex flex-col gap-2 py-2">
          <Label htmlFor={inputId}>{t("steward.announcements.schedule")}</Label>
          <Input
            id={inputId}
            type="datetime-local"
            className="tnum"
            value={value}
            min={localInput(new Date(now))}
            aria-invalid={past || Boolean(error) || undefined}
            aria-describedby={past ? errorId : undefined}
            onChange={(event) => {
              setValue(event.target.value)
              if (error) onResetError()
            }}
            disabled={pending}
          />
          {valid ? (
            <Parts className="text-xs text-muted-foreground tnum">
              <span className="whitespace-nowrap">{dateTime(parsed)}</span>
              {past ? null : <span className="whitespace-nowrap">{relative(parsed, now)}</span>}
              <span className="whitespace-nowrap">{zone()}</span>
            </Parts>
          ) : null}
          {past ? (
            <p id={errorId} role="alert" className="flex items-center gap-1.5 text-xs text-destructive">
              <TERM_ICON.warning aria-hidden className="size-3.5 shrink-0" />
              {t("steward.router.not-in-past", { earliest: new Date(now) })}
            </p>
          ) : null}
          {error ? <Failure error={error} write /> : null}
        </div>
        <ResponsiveDialogFooter className="gap-2">
          {current ? (
            <Button
              type="button"
              variant="ghost"
              disabled={pending}
              onClick={() => void onSchedule(null).catch(() => {})}
            >
              {t("steward.announcements.unschedule")}
            </Button>
          ) : null}
          <Button type="button" variant="outline" disabled={pending} onClick={() => onOpenChange(false)}>
            {t("steward.form.cancel")}
          </Button>
          <Button
            type="button"
            disabled={pending || !valid || past}
            onClick={() => {
              if (!valid) return
              void onSchedule(parsed.toISOString()).catch(() => {})
            }}
          >
            {t("steward.announcements.schedule")}
          </Button>
        </ResponsiveDialogFooter>
      </ResponsiveDialogContent>
    </ResponsiveDialog>
  )
}

/** Dialog to save an announcement's document as a reusable template. */
export function SaveTemplateDialog({
  open,
  onOpenChange,
  defaultName,
  document,
}: {
  open: boolean
  onOpenChange: (open: boolean) => void
  defaultName: string
  document: Document
}) {
  const [name, setName] = useState(defaultName)
  const [seen, setSeen] = useState(open)
  const create = useCreateAnnouncementTemplate()
  if (seen !== open) {
    setSeen(open)
    if (open) {
      setName(defaultName)
      create.reset()
    }
  }

  const handleSave = () => {
    const trimmed = name.trim()
    if (!trimmed || create.isPending) return
    create.mutate(
      { name: trimmed, document },
      {
        onSuccess: () => {
          notify.saved(t("steward.announcements.template-saved"))
          onOpenChange(false)
        },
      },
    )
  }

  return (
    <ResponsiveDialog open={open} onOpenChange={onOpenChange}>
      <ResponsiveDialogContent className="sm:max-w-md">
        <ResponsiveDialogHeader>
          <ResponsiveDialogTitle>{t("steward.announcements.save-template")}</ResponsiveDialogTitle>
          <ResponsiveDialogDescription className="sr-only">
            {t("steward.announcements.save-template")}
          </ResponsiveDialogDescription>
        </ResponsiveDialogHeader>
        <form
          onSubmit={(event) => {
            event.preventDefault()
            handleSave()
          }}
        >
          <div className="flex flex-col gap-2 py-2">
            <Label htmlFor="announcement-template-name">{t("steward.announcements.template-name")}</Label>
            <Input
              id="announcement-template-name"
              value={name}
              onChange={(event) => setName(event.target.value)}
              disabled={create.isPending}
            />
            {create.error ? <Failure error={create.error} write /> : null}
          </div>
          <ResponsiveDialogFooter>
            <Button type="submit" disabled={create.isPending || name.trim() === ""}>
              {t("steward.document-editor.save")}
            </Button>
          </ResponsiveDialogFooter>
        </form>
      </ResponsiveDialogContent>
    </ResponsiveDialog>
  )
}

function isRemovalDrift(error: unknown): error is ApiError & { body: AnnouncementRemovalDrift } {
  return (
    error instanceof ApiError &&
    error.status === 409 &&
    typeof error.body === "object" &&
    error.body !== null &&
    error.body.code === "consequencesChanged" &&
    Array.isArray(error.body.consequences) &&
    typeof error.body.changed === "string"
  )
}

/** Confirmation dialog showing per-language removal consequences and refreshing in place on 409 drift. */
export function RemoveAnnouncementDialog({
  open,
  onOpenChange,
  id,
  revision,
  scheduledAt,
  consequences = [],
  onRemoved,
}: {
  open: boolean
  onOpenChange: (open: boolean) => void
  id: number
  revision: string
  scheduledAt?: string
  consequences?: AnnouncementRemovalConsequence[]
  onRemoved: () => void
}) {
  const remove = useDeleteAnnouncement()
  const guild = useGuildChannels()
  const [seen, setSeen] = useState(open)
  const [plan, setPlan] = useState<{
    revision: string
    scheduledAt?: string
    consequences: AnnouncementRemovalConsequence[]
    drifted: boolean
  }>({ revision, scheduledAt, consequences, drifted: false })

  if (seen !== open) {
    setSeen(open)
    if (open) {
      remove.reset()
      setPlan({ revision, scheduledAt, consequences, drifted: false })
    }
  }

  const channelName = (channelId: string) =>
    `#${guild.data?.entries.find((entry) => entry.id === channelId)?.name ?? channelId}`

  const handleConfirm = async () => {
    const removal: AnnouncementRemoval = {
      ...(plan.scheduledAt ? { scheduledAt: plan.scheduledAt } : {}),
      consequences: plan.consequences,
    }
    try {
      await remove.mutateAsync({ id, revision: plan.revision, removal })
      onOpenChange(false)
      onRemoved()
    } catch (error) {
      if (isRemovalDrift(error)) {
        setPlan({
          revision: error.body.changed,
          scheduledAt: error.body.scheduledAt,
          consequences: error.body.consequences,
          drifted: true,
        })
      }
    }
  }

  return (
    <ResponsiveDialog open={open} onOpenChange={onOpenChange}>
      <ResponsiveDialogContent className="sm:max-w-md">
        <ResponsiveDialogHeader>
          <ResponsiveDialogTitle>{t("steward.announcements.remove-ask")}</ResponsiveDialogTitle>
          <ResponsiveDialogDescription className="sr-only">
            {t("steward.announcements.delete")}
          </ResponsiveDialogDescription>
        </ResponsiveDialogHeader>
        <div className="flex flex-col gap-3 py-2">
          {plan.drifted ? (
            <p role="alert" className="text-caption text-warning">
              {t("steward.announcements.remove-consequences-changed")}
            </p>
          ) : null}
          {plan.scheduledAt ? (
            <p className="text-label text-foreground">
              {t("steward.announcements.remove-scheduled", { time: dateTime(plan.scheduledAt) })}
            </p>
          ) : null}
          {plan.consequences.length > 0 ? (
            <ul className="flex flex-col gap-1.5 text-label text-muted-foreground">
              {plan.consequences.map((item) => (
                <li key={item.language}>
                  {t("steward.announcements.remove-consequence", {
                    consequence: choice(item.consequence),
                    language: languageName(item.language),
                    channel: channelName(item.channel),
                  })}
                </li>
              ))}
            </ul>
          ) : null}
          {remove.error && !isRemovalDrift(remove.error) ? <Failure error={remove.error} write /> : null}
        </div>
        <ResponsiveDialogFooter className="gap-2">
          <Button type="button" variant="outline" disabled={remove.isPending} onClick={() => onOpenChange(false)}>
            {t("steward.form.cancel")}
          </Button>
          <Button type="button" variant="destructive" disabled={remove.isPending} onClick={() => void handleConfirm()}>
            {t("steward.announcements.delete")}
          </Button>
        </ResponsiveDialogFooter>
      </ResponsiveDialogContent>
    </ResponsiveDialog>
  )
}

function toLocalInput(iso: string | undefined, now: number): string {
  return localInput(iso ? new Date(iso) : new Date(now + 3_600_000))
}
