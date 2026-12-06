import {
  QueryObserver,
  keepPreviousData,
  queryOptions,
  useMutation,
  useMutationState,
  useQuery,
  useQueryClient,
  type QueryClient,
  type UseQueryOptions,
} from "@tanstack/react-query"

import {
  api,
  ApiError,
  rememberCsrf,
  stepUpFirst,
  type AuthenticatorEnrolment,
  type StepUpLength,
  type Backup,
  type BackupSummary,
  type SmpTrack,
  type MilestonesEditorView,
  type HungerGamesRound,
  type KeyRegistered,
  type KeyRenamed,
  type KeyRemoved,
  type ConsoleSent,
  type ConsoleTree,
  type PluginAdded,
  type RestoreAsked,
  type RemovalAsked,
  type AgentState,
  type GuildList,
  type GuildRoleList,
  type Host,
  type Me,
  type Metrics,
  type PluginSearch,
  type ServicePlugins,
  type Available,
  type UpdatePreview,
  type UpdateCheckAttempt,
  type UpdatePreconditionConflict,
  type Run,
  type ActiveRun,
  type Incident,
  type PackRetryQueued,
  type PackStatus,
  type Schedule,
  type Service,
  type ServiceTable,
  type NetworkMap,
} from "@/lib/api"
import { browserHasSecurityKeys, createSecurityKey, whyTheKeyFailed } from "@/lib/webauthn"
import { setDraftAccount } from "@/lib/drafts"
import { holdTheKey } from "@/lib/hold-key"
import { RECONCILE, live, type Topic } from "@/lib/live"
import type { CreationOptionsJson } from "@/lib/webauthn"
import { SECOND, keys } from "@/lib/query-keys"
import { t } from "@/lib/texts"
import { retryUnless404 } from "@/lib/queries-settings"
import { askUntilDone } from "@/lib/queries-commands"

/** One hook per endpoint. A hook's live topics are decided here and not at the call site. */

/**
 * Who is signed in, and the CSRF token that every write needs. The token goes where `api()` can read it synchronously.
 */
export function useMe() {
  return useQuery({
    queryKey: keys.me,
    queryFn: async () => {
      try {
        const me = await api<Me>("/api/me")
        rememberCsrf(me.csrf)
        setDraftAccount(me.signedIn ? me.id : undefined)
        return me
      } catch (error) {
        if (error instanceof ApiError && error.isSignedOut) setDraftAccount(undefined)
        throw error
      }
    },
    staleTime: 60 * 60 * SECOND,
    retry: false,
  })
}

/**
 * Registers a security key in one mutation, because a challenge is single-use and a half-done ceremony must not outlive a re-render.
 */
export function useRegisterKey() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: async (label: string) => {
      if (!browserHasSecurityKeys()) {
        throw new Error(t("steward.keys.browser-cannot"))
      }
      const started = await startRegistration()
      let credential: string
      try {
        credential = await createSecurityKey(started)
      } catch (refused) {
        /** A plain Error, so the form prints one sentence and not "NotAllowedError". */
        throw new Error(whyTheKeyFailed(refused), { cause: refused })
      }
      const registered = await api<KeyRegistered>("/auth/webauthn/register/finish", {
        method: "POST",
        body: { label, credential },
      })
      await client.invalidateQueries({ queryKey: keys.me })
      return registered
    },
  })
}

const askForRegistration = () => api<CreationOptionsJson>("/auth/webauthn/register/start", { method: "POST" })

/** A further key needs a step-up, so a refusal opens the sheet once and asks again. */
const startRegistration = () => afterAStepUp(askForRegistration)

/**
 * An `/auth/` request that adds a further factor, asked again once after the step-up sheet if it was refused for want of one. The sheet offers whichever factor the account has.
 */
async function afterAStepUp<T>(ask: () => Promise<T>): Promise<T> {
  try {
    return await ask()
  } catch (refused) {
    if (!(refused instanceof ApiError) || !refused.needsTheKeyAgain) {
      throw refused
    }
    await stepUpFirst()
    return await ask()
  }
}

export function useStartEnrolment() {
  return useMutation({
    mutationFn: () => afterAStepUp(() => api<AuthenticatorEnrolment>("/auth/totp/enrol/start", { method: "POST" })),
  })
}

export function useFinishEnrolment() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: async (code: string) => {
      await afterAStepUp(() => api<void>("/auth/totp/enrol/finish", { method: "POST", body: { code } }))
      await client.invalidateQueries({ queryKey: keys.me })
    },
  })
}

/**
 * A step-up, or the first factor, with the app's code instead of the key. `length` is what the key's split button chooses.
 */
export function useEnterCode() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: async ({ code, length }: { code: string; length?: StepUpLength }) => {
      await api<void>("/auth/totp/verify", { method: "POST", body: length ? { code, hold: length } : { code } })
      await client.invalidateQueries({ queryKey: keys.me })
    },
  })
}

export function useRemoveAuthenticator() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: async () => {
      await api<void>("/api/authenticator", { method: "DELETE" })
      await client.invalidateQueries({ queryKey: keys.me })
    },
  })
}

export function useHoldKey() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: async () => {
      const held = await holdTheKey()
      await client.invalidateQueries({ queryKey: keys.me })
      return held
    },
  })
}

/** Ends this session's step-up now, so the next change asks for the key. */
export function useEndStepUp() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: async () => {
      await api<void>("/api/step-up", { method: "DELETE" })
      await client.invalidateQueries({ queryKey: keys.me })
    },
  })
}

export function useRenameKey() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: async ({ id, label }: { id: string; label: string }) => {
      const renamed = await api<KeyRenamed>(`/api/keys/${encodeURIComponent(id)}`, {
        method: "PUT",
        body: { label },
      })
      await client.invalidateQueries({ queryKey: keys.me })
      return renamed
    },
  })
}

export function useRemoveKey() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: async (id: string) => {
      const removed = await api<KeyRemoved>(`/api/keys/${encodeURIComponent(id)}`, {
        method: "DELETE",
      })
      await client.invalidateQueries({ queryKey: keys.me })
      return removed
    },
  })
}

/** The services that the network page draws, as the labels in compose.yml place and wire them. */
export function useTopology(enabled = true) {
  return useQuery({
    queryKey: keys.topology,
    queryFn: () => api<NetworkMap>("/api/topology"),
    ...live("TOPOLOGY"),
    enabled,
  })
}

export function useServices(enabled = true) {
  return useQuery({
    queryKey: keys.services,
    queryFn: () => api<ServiceTable>("/api/services"),
    ...live("SERVICES"),
    enabled,
  })
}

export function useService(name: string, enabled = true) {
  return useQuery({
    queryKey: keys.service(name),
    queryFn: () => api<Service>(`/api/services/${encodeURIComponent(name)}`),
    ...live("SERVICES"),
    enabled,
  })
}

export function useHost(enabled = true) {
  return useQuery({
    queryKey: keys.host,
    queryFn: () => api<Host>("/api/host"),
    ...live("HOST"),
    enabled,
  })
}

export function useSchedule(enabled = true) {
  return useQuery({
    queryKey: keys.schedule,
    queryFn: () => api<Schedule>("/api/schedule"),
    ...live("SETTINGS"),
    enabled,
  })
}

export function useBackups(enabled = true) {
  return useQuery({
    queryKey: keys.backups,
    queryFn: () => api<Backup[]>("/api/backups"),
    ...live("RUNS", "BACKUP_DESTINATIONS"),
    enabled,
  })
}

export function useBackupSummary(enabled = true) {
  return useQuery({
    queryKey: keys.backupSummary,
    queryFn: () => api<BackupSummary>("/api/backups/summary"),
    ...live("RUNS", "BACKUP_DESTINATIONS"),
    enabled,
  })
}

/**
 * What a run would do, without a run. There is no refetch interval, because steward caches the answer for six hours.
 */
export function useAvailable(enabled = true) {
  return useQuery({
    queryKey: keys.available,
    queryFn: () => api<Available>("/api/updates/available"),
    staleTime: 5 * 60 * SECOND,
    enabled,
  })
}

/**
 * Asks every source again and writes the answer into the cache. It is a mutation so the busy state belongs to this press. It can take up to two minutes.
 */
export function useRefreshAvailable() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: () => api<Available>("/api/updates/available?refresh"),
    onSuccess: (fresh) => client.setQueryData(keys.available, fresh),
  })
}

/** Shared read-only planner preview for the whole stack or a single service. */
export function useUpdatePreview(service?: string, enabled = true) {
  const path = service ? `/api/updates/preview?service=${encodeURIComponent(service)}` : "/api/updates/preview"
  return useQuery({
    queryKey: keys.updatePreview(service),
    queryFn: () => api<UpdatePreview>(path),
    ...live("UPDATES", "RUNS"),
    staleTime: 5 * 60 * SECOND,
    enabled,
  })
}

function isTerminalUpdateCheck(attempt: UpdateCheckAttempt | undefined): attempt is UpdateCheckAttempt {
  return attempt !== undefined && attempt.status !== "PENDING"
}

function updateCheckQuery(id: string) {
  return queryOptions({
    queryKey: keys.updateCheck(id),
    queryFn: () => api<UpdateCheckAttempt>(`/api/updates/checks/${encodeURIComponent(id)}`),
    meta: { topics: ["UPDATES"] satisfies Topic[] },
    refetchIntervalInBackground: true,
    refetchInterval: (query) => {
      if (query.state.error) return false
      return isTerminalUpdateCheck(query.state.data) ? false : RECONCILE
    },
  })
}

function finalUpdateCheck(client: QueryClient, id: string): Promise<UpdateCheckAttempt> {
  const observer = new QueryObserver(client, updateCheckQuery(id))
  return new Promise((resolve, reject) => {
    const stop = observer.subscribe((result) => {
      if (result.error) reject(result.error)
      else if (isTerminalUpdateCheck(result.data)) resolve(result.data)
      else return
      stop()
    })
  })
}

const updateCheckMutationKey = (service?: string) =>
  service ? (["update-check-action", service] as const) : (["update-check-action"] as const)

/** Starts or joins a manual update check attempt and refreshes cached previews only when the attempt produces data. */
export function useCheckUpdates(service?: string) {
  const client = useQueryClient()
  return useMutation({
    mutationKey: updateCheckMutationKey(service),
    mutationFn: async () => {
      const started = await api<UpdateCheckAttempt>("/api/updates/checks", {
        method: "POST",
        body: service ? { service } : {},
      })
      const settled = started.status === "PENDING" ? await finalUpdateCheck(client, started.id) : started
      if (settled.status === "FAILED") {
        throw new Error(settled.error || t("steward.updates.check-again-failed"))
      }
      await client.refetchQueries({ queryKey: keys.updatePreview(service) }, { throwOnError: true })
      void client.invalidateQueries({ queryKey: ["update-preview"] })
      void client.invalidateQueries({ queryKey: keys.available })
      return settled
    },
  })
}

/** Returns the error of the most recent manual check attempt for `service` (or whole stack) when it failed. */
export function useLastUpdateCheckError(service?: string): Error | null {
  const states = useMutationState({
    filters: { mutationKey: updateCheckMutationKey(service), exact: true },
    select: (mutation) => ({ status: mutation.state.status, error: mutation.state.error }),
  })
  const latest = states.at(-1)
  if (!latest || latest.status !== "error" || !latest.error) return null
  return latest.error instanceof Error ? latest.error : new Error(String(latest.error))
}

const CONFLICT_REASONS: ReadonlySet<string> = new Set([
  "PLAN_CHANGED",
  "LOCAL_REPLACEMENT_CHANGED",
  "LOCAL_REPLACEMENT_CONFIRMATION_REQUIRED",
  "NO_ELIGIBLE_WORK",
  "INVALID_PRECONDITION",
])

function isConflictReason(value: unknown): value is UpdatePreconditionConflict["conflictReason"] {
  return typeof value === "string" && CONFLICT_REASONS.has(value)
}

function isPreviewPayload(value: unknown): value is UpdatePreview {
  if (typeof value !== "object" || value === null) return false
  return (
    "precondition" in value &&
    typeof value.precondition === "string" &&
    "items" in value &&
    Array.isArray(value.items) &&
    "changes" in value &&
    Array.isArray(value.changes)
  )
}

/** Extracts a structured 409 precondition conflict payload from an ApiError when present. */
export function preconditionConflictOf(error: unknown): UpdatePreconditionConflict | null {
  if (!(error instanceof ApiError) || error.status !== 409 || error.code !== "UPDATE_PRECONDITION_FAILED") {
    return null
  }
  const body = error.body
  if (
    !body ||
    typeof body.error !== "string" ||
    typeof body.code !== "string" ||
    !isConflictReason(body.conflictReason) ||
    !isPreviewPayload(body.preview)
  ) {
    return null
  }
  return {
    error: body.error,
    code: body.code,
    conflictReason: body.conflictReason,
    preview: body.preview,
  }
}

export function useRuns(limit = 20, enabled = true) {
  return useQuery({
    queryKey: keys.runs(limit),
    queryFn: () => api<Run[]>(`/api/updates?limit=${limit}`),
    ...live("RUNS"),
    enabled,
  })
}

/** Reads one search, filter, order and cursor position of the Operations runs list. */
export function useRunsPage(params: {
  kind: string
  status: string
  service: string
  q: string
  sort: string
  dir: "asc" | "desc"
  after?: string
  limit: number
}) {
  return useQuery({
    queryKey: keys.runsPage(params),
    queryFn: async ({ signal }) => {
      const query = new URLSearchParams({
        paginate: "keyset",
        limit: String(params.limit),
        sort: params.sort,
        dir: params.dir,
      })
      if (params.kind) query.set("kind", params.kind)
      if (params.status) query.set("status", params.status)
      if (params.service) query.set("service", params.service)
      if (params.q) query.set("q", params.q)
      if (params.after !== undefined) query.set("after", params.after)
      let next: string | undefined
      let offset = 0
      const items = await api<Run[]>(`/api/updates?${query}`, {
        signal,
        onHeaders: (headers) => {
          next = headers.get("X-Next-Cursor") ?? undefined
          const rawOffset = headers.get("X-Runs-Offset")
          const parsed = rawOffset ? Number(rawOffset) : 0
          offset = Number.isInteger(parsed) && parsed >= 0 ? parsed : 0
        },
      })
      return { items, next, offset }
    },
    placeholderData: keepPreviousData,
    ...live("RUNS"),
  })
}

export function useServiceIncident(service: string) {
  return useQuery({
    queryKey: ["runs", "incident", service],
    queryFn: () => api<Incident>(`/api/updates/failed/${encodeURIComponent(service)}`),
    ...live("RUNS"),
  })
}

export function useRollback() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: ({ run, service }: { run: number; service: string }) =>
      api<Run>(`/api/updates/${run}/rollback/${encodeURIComponent(service)}`, { method: "POST" }),
    onSuccess: () => void client.invalidateQueries({ queryKey: ["runs"] }),
  })
}

/** The one open run, or none. An open run locks Update, Take down and Recreate everywhere. */
export function useActiveRun(enabled = true) {
  return useQuery({
    queryKey: keys.activeRun,
    queryFn: () => api<ActiveRun>("/api/updates/active"),
    ...live("RUNS"),
    enabled,
  })
}

/**
 * One run, read again on every change of the runs while it is open, because its report carries the progress.
 */
export function useRun(id: string, enabled = true) {
  return useQuery({
    queryKey: keys.run(id),
    queryFn: () => api<Run>(`/api/updates/${encodeURIComponent(id)}`),
    ...live("RUNS"),
    enabled,
  })
}

export function useMetrics(subject: string, metric: string, minutes: number, enabled = true) {
  return useQuery({
    queryKey: keys.metrics(subject, metric, minutes),
    queryFn: () =>
      api<Metrics>(
        `/api/metrics?subject=${encodeURIComponent(subject)}&metric=${encodeURIComponent(metric)}&minutes=${minutes}`,
      ),
    ...live("METRICS"),
    enabled,
  })
}

export function useSmpTrack() {
  return useQuery({
    queryKey: keys.smpTrack,
    queryFn: () => api<SmpTrack>("/api/smp/track"),
    ...live("GAMES"),
  })
}

export function useMilestonesEditor() {
  return useQuery({
    queryKey: keys.milestonesEditor,
    queryFn: () => api<MilestonesEditorView>("/api/smp/milestones-editor"),
    ...live("GAMES", "SETTINGS", "CONTENT"),
  })
}

export function useHungerGamesRound() {
  return useQuery({
    queryKey: keys.hungerGamesRound,
    queryFn: () => api<HungerGamesRound>("/api/hunger-games/round"),
    ...live("GAMES"),
  })
}

/** Steward stamps the reset and answers at once. The SMP applies it when it next looks, which the track's `resetPending` says. */
export function useResetTrack() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: (reason: string) => api<SmpTrack>("/api/smp/track/reset", { method: "POST", body: { reason } }),
    onSuccess: (track) => {
      client.setQueryData(keys.smpTrack, track)
      void client.invalidateQueries({ queryKey: keys.milestonesEditor })
      void client.invalidateQueries({ queryKey: ["journal"] })
    },
  })
}

/** Pends until the server has done the request, and fails with its reason in words otherwise. */
export function useGameAction() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: ({ path, body }: { path: string; body: unknown }) => askUntilDone(client, path, body),
    onSettled: () => {
      void client.invalidateQueries({ queryKey: ["journal"] })
    },
  })
}

/**
 * The guild's channels. Fresh for five minutes with no refetch on focus, so a page with eleven pickers sends one request.
 */
export function useGuildChannels(enabled = true) {
  return useQuery({
    queryKey: keys.guildChannels,
    queryFn: () => api<GuildList>("/api/discord/channels"),
    staleTime: 5 * 60 * SECOND,
    refetchOnWindowFocus: false,
    enabled,
  })
}

/**
 * The guild's roles. Fresh for five minutes with no refetch on focus.
 */
export function useGuildRoles(enabled = true) {
  return useQuery({
    queryKey: keys.guildRoles,
    queryFn: () => api<GuildRoleList>("/api/discord/roles"),
    staleTime: 5 * 60 * SECOND,
    refetchOnWindowFocus: false,
    enabled,
  })
}

export function useAgent(enabled = true) {
  return useQuery({
    queryKey: keys.agent,
    queryFn: () => api<AgentState>("/api/agent"),
    staleTime: 60 * SECOND,
    enabled,
  })
}

/**
 * Asks for a run by writing a row into steward's inbox. The run can be cancelled and never touches a container.
 */
export function useAskForRun() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: (ask: {
      kind: "UPDATE" | "BACKUP" | "RESTART" | "DOWN" | "START" | "RECREATE" | "DEPLOY" | "LIVE_SWAP"
      delaySeconds?: number
      /** Without it the run is for the whole network. */
      services?: string[]
      /** For an update: whether it may replace the builds made on the host. */
      replaceLocal?: boolean
      /** For a live swap: exact published main pack publication id approved by the admin. */
      packPublicationId?: number
      /** For a live swap: exact published main pack SHA-1 approved by the admin. */
      packSha1?: string
      /** For an update: opaque reviewed plan precondition verified before enqueue and execution. */
      precondition?: string
    }) => api<Run>("/api/updates", { method: "POST", body: ask }),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ["runs"] })
      void client.invalidateQueries({ queryKey: keys.pack })
      void client.invalidateQueries({ queryKey: ["update-preview"] })
    },
  })
}

/** The newest build of the resource pack and the active one, which the proxy offers. */
export function usePackStatus(enabled = true) {
  return useQuery({
    queryKey: keys.pack,
    queryFn: () => api<PackStatus>("/api/pack"),
    ...live("PACK"),
    enabled,
  })
}

/** Asks for a build retry of the latest failed attempt. Its progress arrives through the pack's topic. */
export function useBuildPackAgain() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: (failedAttemptId?: number) =>
      api<PackRetryQueued>("/api/pack/build", {
        method: "POST",
        body: failedAttemptId === undefined ? {} : { failedAttemptId },
      }),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: keys.pack })
    },
  })
}

/** Marks an investigated uncertain pack offer resolved so manual and automatic offers can resume. */
export function useResolvePackOffer() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: (offerId: string) =>
      api<PackStatus>(`/api/pack/offers/${encodeURIComponent(offerId)}/resolve`, {
        method: "POST",
        body: {},
      }),
    onSuccess: (status) => {
      client.setQueryData(keys.pack, status)
      void client.invalidateQueries({ queryKey: ["runs"] })
      void client.invalidateQueries({ queryKey: ["journal"] })
    },
  })
}

/** Takes back the pending run. A 409 means that the countdown ran out first. */
export function useRetryRun() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: (id: number) => api<Run>(`/api/updates/${id}/retry`, { method: "POST" }),
    onSuccess: () => void client.invalidateQueries({ queryKey: ["runs"] }),
  })
}

export function useCancelRun() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: (runId: number) => api<Run>("/api/updates/cancel", { method: "POST", body: { runId } }),
    onSuccess: (cancelled) => {
      void client.invalidateQueries({ queryKey: ["runs"] })
      void client.invalidateQueries({ queryKey: keys.run(String(cancelled.id)) })
    },
  })
}

export function useConsole(service: string) {
  return useMutation({
    mutationFn: (input: string | { command: string; commandId: string }) => {
      const payload = typeof input === "string" ? { command: input } : input
      return api<ConsoleSent>(`/api/services/${encodeURIComponent(service)}/console`, {
        method: "POST",
        body: payload,
      })
    },
  })
}

export function useCommandTree(service: string) {
  return useQuery({
    queryKey: keys.commandTree(service),
    queryFn: () => api<ConsoleTree>(`/api/services/${encodeURIComponent(service)}/commands`),
    ...live("COMMANDS"),
  })
}

export function usePlugins(service: string, enabled = true) {
  return useQuery({
    queryKey: keys.plugins(service),
    queryFn: () => api<ServicePlugins>(`/api/services/${encodeURIComponent(service)}/plugins`),
    ...live("RUNS"),
    retry: retryUnless404,
    enabled,
  })
}

export function usePluginSearch(service: string, query: string, enabled: boolean) {
  return useQuery({
    queryKey: keys.pluginSearch(service, query),
    queryFn: () =>
      api<PluginSearch>(`/api/services/${encodeURIComponent(service)}/plugins/search?q=${encodeURIComponent(query)}`),
    enabled,
    staleTime: 5 * 60 * SECOND,
    /** The list does not flash skeletons on every letter. */
    placeholderData: keepPreviousData,
  })
}

export function useInstallPlugin(service: string) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: (hit: { projectId: string; slug: string; title: string; iconUrl?: string }) =>
      api<PluginAdded>(`/api/services/${encodeURIComponent(service)}/plugins`, { method: "POST", body: hit }),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: keys.plugins(service) })
      // The search rows carry `added`, so they are wrong once this succeeds.
      void client.invalidateQueries({ queryKey: ["plugin-search", service] })
    },
  })
}

/**
 * Asks for a RESTORE run of one archive. The confirmation is the text of what the run replaces, typed back.
 */
export function useRestore() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: ({ archive, confirm, backupFirst }: { archive: string; confirm: string; backupFirst: boolean }) =>
      api<RestoreAsked>(`/api/backups/${encodeURIComponent(archive)}/restore`, {
        method: "POST",
        body: { confirm, backupFirst },
      }),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ["runs"] })
    },
  })
}

/** Asks for a REMOVE_PLUGIN run: the server stops, and the row, the jar and the data folder go. */
export function useRemovePlugin(service: string) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: (artifact: string) =>
      api<RemovalAsked>(`/api/services/${encodeURIComponent(service)}/plugins/${encodeURIComponent(artifact)}`, {
        method: "DELETE",
      }),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ["runs"] })
    },
  })
}

export type { UseQueryOptions }

export * from "@/lib/queries-access"
export * from "@/lib/queries-announcements"
export * from "@/lib/queries-alerts"
export * from "@/lib/queries-backups"
export * from "@/lib/queries-season"
export * from "@/lib/queries-commands"
export * from "@/lib/queries-settings"
