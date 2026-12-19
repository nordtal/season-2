import { ArrowRightIcon, BellSlashIcon, PaperPlaneTiltIcon, TrashIcon } from "@/components/ui/icons"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Link } from "@tanstack/react-router"
import { useState } from "react"

import type { AlertChannel, AlertType, PushDevice } from "@/lib/api"
import { pushSupported } from "@/lib/push"
import {
  useAlertPreferences,
  useForgetWebPushDevice,
  useSetAlertPreference,
  useSubscribeWebPush,
  useTestWebPush,
  useUnsubscribeWebPush,
  useWebPushDevices,
  useWebPushPublicKey,
  useWebPushSubscription,
} from "@/lib/queries"
import { Empty, Skeleton, SkeletonText } from "@/components/steward/query-state"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover"
import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogHeader,
  ResponsiveDialogTitle,
} from "@/components/ui/responsive-dialog"
import { Switch } from "@/components/ui/switch"
import { t } from "@/lib/texts"

/**
 * The dialog is mounted outside the popover, like `SecurityKeyDialogs`, because a popover unmounts its dialog on the first outside click.
 */
export type NotificationActions = ReturnType<typeof useNotificationActions>

/**
 * `steward.notifications.type` names what a switch governs, and `steward.notifications.sample` holds the test's words.
 */
const TYPES: ReadonlyArray<{ key: AlertType; tone: "warn" | "down" }> = [
  { key: "service", tone: "down" },
  { key: "backup", tone: "down" },
  { key: "disk", tone: "warn" },
  { key: "memory", tone: "warn" },
  { key: "drift", tone: "warn" },
  { key: "pack", tone: "down" },
  { key: "run", tone: "down" },
  { key: "payment", tone: "down" },
  { key: "bot", tone: "warn" },
]

const CHANNELS: ReadonlyArray<{ key: AlertChannel; label: () => string }> = [
  { key: "push", label: () => t("steward.notifications.push") },
  { key: "discord", label: () => t("steward.notifications.discord") },
]

function typeName(type: AlertType): string {
  return t("steward.notifications.type", { type })
}

export function useNotificationActions() {
  const supported = pushSupported()
  const [open, setOpen] = useState(false)
  /**
   * Nothing is fetched until the dialog opens, so closed sessions never request push keys that may be unconfigured.
   */
  const publicKey = useWebPushPublicKey(supported && open)
  const subscription = useWebPushSubscription(supported && open)
  const devices = useWebPushDevices(open)
  const preferences = useAlertPreferences(open)
  const subscribe = useSubscribeWebPush()
  const unsubscribe = useUnsubscribeWebPush()
  const forget = useForgetWebPushDevice()
  const choose = useSetAlertPreference()
  const test = useTestWebPush()

  return {
    supported,
    open,
    setOpen,
    publicKey,
    subscription,
    devices,
    preferences,
    subscribe,
    unsubscribe,
    forget,
    choose,
    test,
  }
}

export function NotificationsDialog({ state }: { state: NotificationActions }) {
  return (
    <ResponsiveDialog open={state.open} onOpenChange={state.setOpen}>
      {/* Only `sm:max-w-md`: below it a sheet is as wide as the phone, and no row may widen it. */}
      <ResponsiveDialogContent
        className="flex max-h-[calc(var(--app-height)-(--spacing(8)))] flex-col sm:max-w-md"
        onOpenAutoFocus={(event) => {
          event.preventDefault()
          if (event.currentTarget instanceof HTMLElement) {
            event.currentTarget.focus({ preventScroll: true })
          }
        }}
      >
        <ResponsiveDialogHeader>
          <ResponsiveDialogTitle>{t("steward.notifications.title")}</ResponsiveDialogTitle>
        </ResponsiveDialogHeader>

        <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-x-hidden overflow-y-auto pb-1">
          {state.supported ? (
            <ThisDevice state={state} />
          ) : (
            <div className="flex flex-col gap-2">
              <span className="text-body font-medium">{t("steward.notifications.this-device")}</span>
              <Empty title={t("steward.notifications.no-push")} />
            </div>
          )}
          <Types state={state} />
          {state.supported ? <Devices state={state} /> : null}
          <div className="border-t border-border pt-3">
            <Link
              to="/journal"
              search={{ tab: "alerts" }}
              onClick={() => state.setOpen(false)}
              className="inline-flex items-center gap-1.5 rounded-sm text-body text-primary-text outline-none tap-target hover:underline focus-visible:ring-2 focus-visible:ring-ring"
            >
              <span>{t("steward.notifications.open-thresholds")}</span>
              <ArrowRightIcon aria-hidden className="size-3 shrink-0" />
            </Link>
          </div>
        </div>
      </ResponsiveDialogContent>
    </ResponsiveDialog>
  )
}

/**
 * `onClick` calls `.mutate` without awaiting, because iOS prompts only while the tap is on the stack.
 */
function ThisDevice({ state }: { state: NotificationActions }) {
  const subscribed = Boolean(state.subscription.data)
  const busy = state.subscribe.isPending || state.unsubscribe.isPending
  const unavailable = !subscribed && !state.publicKey.isPending && state.publicKey.data?.configured === false
  const failure = state.subscribe.error ?? state.unsubscribe.error

  return (
    <div className="flex flex-col gap-1">
      <div className="flex items-center justify-between gap-2">
        <div className="flex min-w-0 flex-col">
          <span className="text-body font-medium">{t("steward.notifications.this-device")}</span>
          <span className="text-caption text-muted-foreground">
            {subscribed
              ? t("steward.notifications.on")
              : unavailable
                ? t("steward.notifications.not-configured")
                : t("steward.notifications.off")}
          </span>
        </div>
        <Button
          type="button"
          variant={subscribed ? "outline" : "secondary"}
          className="shrink-0"
          disabled={busy || (!subscribed && !state.publicKey.data?.publicKey)}
          onClick={() => {
            if (subscribed) {
              state.unsubscribe.mutate()
            } else if (state.publicKey.data?.publicKey) {
              state.subscribe.mutate(state.publicKey.data.publicKey)
            }
          }}
        >
          {subscribed ? <BellSlashIcon aria-hidden /> : <TERM_ICON.alert aria-hidden />}
          {subscribed ? t("steward.notifications.turn-off") : t("steward.notifications.turn-on")}
        </Button>
      </div>
      {failure ? (
        <p role="alert" className="text-caption break-words text-destructive-text">
          {failure.message}
        </p>
      ) : null}
    </div>
  )
}

function Types({ state }: { state: NotificationActions }) {
  const chosen = state.preferences.data

  return (
    <div className="flex flex-col gap-1">
      <div className="flex items-center gap-2">
        <span className="min-w-0 flex-1 text-caption text-muted-foreground">
          {t("steward.notifications.notify-about")}
        </span>
        {CHANNELS.map((channel) => (
          <span key={channel.key} className="w-14 shrink-0 text-center text-caption text-muted-foreground">
            {channel.label()}
          </span>
        ))}
      </div>
      <ul className="flex flex-col">
        {TYPES.map((type) => (
          <li key={type.key} className="flex items-center gap-2 py-1">
            <span className="min-w-0 flex-1 truncate text-body">{typeName(type.key)}</span>
            {CHANNELS.map((channel) => (
              <span key={channel.key} className="flex w-14 shrink-0 justify-center">
                <Switch
                  aria-label={t("steward.notifications.by-channel", {
                    type: typeName(type.key),
                    channel: channel.label(),
                  })}
                  checked={chosen?.[type.key]?.[channel.key] ?? false}
                  disabled={!chosen || (channel.key === "push" && !state.supported)}
                  onCheckedChange={(enabled) => state.choose.mutate({ type: type.key, channel: channel.key, enabled })}
                />
              </span>
            ))}
          </li>
        ))}
      </ul>
      {state.choose.error ? (
        <p role="alert" className="text-caption break-words text-destructive-text">
          {state.choose.error.message}
        </p>
      ) : null}
    </div>
  )
}

function Devices({ state }: { state: NotificationActions }) {
  const mine = state.subscription.data
  const devices = state.devices.data ?? []
  const failure = state.devices.error ?? state.test.error ?? state.forget.error

  return (
    <div className="flex flex-col gap-2">
      <span className="text-caption text-muted-foreground">{t("steward.notifications.devices")}</span>

      {state.devices.isPending ? (
        <ul className="flex flex-col">
          {WAITING_DEVICES.map((index) => (
            <li key={index} className="flex items-center gap-2 py-1">
              <div className="flex min-w-0 flex-1 flex-col">
                <SkeletonText width="long" className="max-w-48 text-body" />
                <SkeletonText width="medium" className="max-w-36 text-caption" />
              </div>
              <Skeleton className="size-8 shrink-0 rounded-md" />
              <Skeleton className="size-8 shrink-0 rounded-md" />
            </li>
          ))}
        </ul>
      ) : devices.length === 0 ? (
        <Empty title={t("steward.notifications.no-device")} />
      ) : (
        <ul className="flex flex-col">
          {devices.map((device) => (
            <DeviceRow key={device.endpoint} device={device} isThisOne={device.endpoint === mine} state={state} />
          ))}
        </ul>
      )}

      {failure ? (
        <p role="alert" className="text-caption break-words text-destructive-text">
          {failure.message}
        </p>
      ) : null}
    </div>
  )
}

const WAITING_DEVICES = [0, 1]

function DeviceRow({
  device,
  isThisOne,
  state,
}: {
  device: PushDevice
  isThisOne: boolean
  state: NotificationActions
}) {
  const name = [device.system, device.browser].filter(Boolean).join(", ") || t("steward.notifications.unnamed")
  const busy = state.test.isPending || state.forget.isPending
  const [testing, setTesting] = useState(false)

  return (
    <li className="flex items-center gap-2 py-1">
      <div className="flex min-w-0 flex-1 flex-col">
        <span className="truncate text-body">{name}</span>
        <span className="truncate text-caption text-muted-foreground">
          {isThisOne
            ? t("steward.notifications.this-one")
            : device.lastSentAt
              ? t("steward.notifications.last-notified", { at: device.lastSentAt })
              : t("steward.notifications.added", { at: device.subscribedAt })}
        </span>
      </div>
      <Popover open={testing} onOpenChange={setTesting}>
        <Hint tip={testing ? undefined : t("steward.notifications.send-test", { name })}>
          <PopoverTrigger asChild>
            <Button
              type="button"
              variant="ghost"
              size="icon"
              className="shrink-0"
              disabled={busy}
              aria-label={t("steward.notifications.send-test", { name })}
            >
              <PaperPlaneTiltIcon aria-hidden />
            </Button>
          </PopoverTrigger>
        </Hint>
        <PopoverContent align="end" className="w-60 p-1">
          <p className="px-2 py-1.5 text-caption text-muted-foreground">
            {t("steward.notifications.test-notifications")}
          </p>
          <ul className="flex flex-col">
            {TYPES.map((type) => (
              <li key={type.key}>
                <Button
                  type="button"
                  variant="ghost"
                  className="w-full justify-start gap-2 font-normal"
                  onClick={() => {
                    setTesting(false)
                    state.test.mutate({ endpoint: device.endpoint, type: type.key })
                  }}
                >
                  {type.tone === "down" ? (
                    <TERM_ICON.failed aria-hidden className="text-destructive-text" />
                  ) : (
                    <TERM_ICON.warning aria-hidden className="text-warning" />
                  )}
                  <span className="min-w-0 truncate">{t("steward.notifications.sample", { type: type.key })}</span>
                </Button>
              </li>
            ))}
          </ul>
        </PopoverContent>
      </Popover>
      <Hint tip={t("steward.notifications.remove-device", { name })}>
        <Button
          type="button"
          variant="ghost"
          size="icon"
          className="shrink-0"
          disabled={busy}
          aria-label={t("steward.notifications.remove-device", { name })}
          onClick={() => state.forget.mutate(device.endpoint)}
        >
          <TrashIcon aria-hidden />
        </Button>
      </Hint>
    </li>
  )
}
