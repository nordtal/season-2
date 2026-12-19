/** Steward's API as its Java records declare it; written by `./gradlew :steward:generateApiTypes`. */
import type { MessageRef } from "@/lib/texts"

export type AlertPreferences = Record<AlertType, Record<AlertChannel, boolean>>

export type MessageExamples = Record<string, Record<string, string>>

export type LiveEvent = {
  topic: Topic
  version: string
}

export type GuildList = {
  available: boolean
  reason?: MessageRef
  entries: GuildEntry[]
}

export type GuildRoleList = {
  available: boolean
  reason?: MessageRef
  guildId: string
  published?: string
  entries: GuildRoleEntry[]
}

export type Me = {
  signedIn: boolean
  id?: string
  name?: string
  csrf?: string
  signedInAt?: string
  expiresAt?: string
  signInUnavailable?: string
  keys?: SecurityKey[]
  authenticator?: Authenticator
  authenticatorOffered: boolean
  verified?: boolean
  verifiedAt?: string
  relyingPartyId?: string
  stepUpUntil?: string
  stepUpHolds: StepUpHold[]
  discordAvatarUrl?: string
  minecraftHeadBaseUrl: string
}

export type WebPushPublicKey = {
  configured: boolean
  publicKey?: string
}

export type PushDevice = {
  endpoint: string
  system?: string
  browser?: string
  subscribedAt: string
  lastSentAt?: string
}

export type Alerts = {
  checkedAt?: string
  unreadable?: string
  level: AlertLevel
  alerts: Alert[]
}

export type AlertPreference = {
  type: AlertType
  channel: AlertChannel
  enabled: boolean
}

export type AlertPreferenceRequest = {
  type?: string
  channel?: string
  enabled?: boolean
}

export type Metrics = {
  subject: string
  metric: string
  from: string
  points: MetricPoint[]
}

export type AgentState = {
  available: boolean
  reason?: MessageRef
  reachable?: boolean
}

export type Run = {
  id: number
  kind: UpdateKind
  status: UpdateStatus
  actorKind: ActorKind
  actorId: string
  scope: string[]
  recordedServices: string[]
  requested: string
  scheduledFor: string
  countdownEnd?: string
  moving: string[]
  started?: string
  finished?: string
  stage?: RunStage
  steps: RunStep[]
  summary: RunSummary
  restoreArchive?: string
  actor?: ActorRef
  packOffer?: PackOfferView
}

export type ActiveRun = {
  run?: Run
}

export type Incident = {
  failed?: Run
  rollback: RunChange[]
}

export type RunAsk = {
  kind?: string
  delaySeconds?: number
  services?: string[]
  replaceLocal?: boolean
  packPublicationId?: number
  packSha1?: string
  precondition?: string
}

export type UpdatePreconditionConflict = {
  error: string
  code: string
  conflictReason: UpdatePreconditionConflictReason
  preview: UpdatePreview
}

export type UpdatePreview = {
  scope: string[]
  evaluatedAt: string
  resolvedAt: string
  resolverRevision: string
  previewRevision?: string
  seasonTag?: string
  seasonPrerelease: boolean
  coverage: UpdatePreviewCoverage
  hasWork: boolean
  hasFailures: boolean
  precondition: string
  items: UpdatePreviewItem[]
  changes: AvailableChange[]
  findings: UpdatePreviewFinding[]
  steps: PlannedStep[]
  localReplacements: UpdateLocalReplacement[]
}

export type UpdateCheckAttempt = {
  id: string
  status: UpdateCheckStatus
  attemptedAt: string
  completedAt?: string
  service?: string
  resolverRevision?: string
  previewRevision?: string
  lastUsableResolvedAt?: string
  error?: string
}

export type UpdateCheckStart = {
  service?: string
}

export type PackStatus = {
  latest?: PackBuild
  active?: PackBuild
  currentAttempt?: PackAttempt
  main?: PackPublication
  map?: PackPublication
  inputError?: PackInputError
  apply: PackActionEligibility
  retry: PackRetryEligibility
  unresolvedOffers: PackUnresolvedOffer[]
  countdownSeconds: number
  watch?: PackWatchResolution
}

export type PackRetryAsk = {
  failedAttemptId?: number
}

export type PackRetryQueued = {
  attemptId: number
}

export type Router = {
  launch?: string
  opening: SeasonOpening
  maintenance: boolean
  mode: SeasonMode
  anchoredGrants: number
  lastMaintenance?: Maintenance
  lastSwitch?: Switch
  handStart?: HandStart
}

export type GateStatus = {
  proof: ProofState
  effectiveGate?: EffectiveGate
  observedHold?: EffectiveGate
  configuredGate: EffectiveGate
  maintenanceApplied: boolean
  switchHoldActive: boolean
  switchTarget?: string
  switchFailed: boolean
  failedSwitchRunId?: number
  cachedPolicy: boolean
  detail?: string
  evaluatedAt: string
  expiresAt?: string
  paths: GatePaths
  presence: NetworkPresence
  waitingRoom: WaitingRoomPresence
}

export type Players = {
  members: number
  admins: number
  withoutAccess: number
}

export type Switch = {
  target: SeasonMode
  reason?: string
  run: Run
}

export type SeasonChangeRequest = {
  at?: string
  on?: boolean
  target?: string
  reason?: string
}

export type SeasonChange = {
  previous: SeasonState
  current: SeasonState
  grants: number
  accounts: number
}

export type SmpTrack = {
  milestones: SmpMilestone[]
  resetPending: boolean
  resetGeneration: number
  appliedRevision?: string
  appliedBorderRevision?: string
  refusedRevision?: string
  refusedReason?: string
}

export type MilestonesEditorView = {
  settings?: ConfigDocument
  borderRevision?: string
  overworldName: string
  borderRegions: string[]
  milestoneNames: Record<string, MilestoneResolvedName>
  objectiveNames: Record<string, MilestoneResolvedName>
  live: MilestonesLiveTrack
}

export type HungerGamesRound = {
  state?: string
  registered?: number
}

export type CommandAsked = {
  id: string
  status: string
}

export type PlayerInventories = {
  linked: boolean
  binding?: string
  online?: string
  present: boolean
  states: InventoryState[]
  operatorLinked: boolean
  removals: RemovalReceipt[]
}

export type StackRemoval = {
  operation: string
  binding: string
  revision: string
  server: string
  mode: StateMode
  container: StateContainer
  slot: number
  fingerprint: string
}

export type InventoryRefresh = {
  binding: string
  server: string
  mode?: StateMode
}

export type Window = {
  from: string
  until: string
}

export type RemovalReceipt = {
  entry: string
  server: string
  mode: StateMode
  stack: InventoryStack
  settled: string
}

export type InventoryOpening = {
  server: string
  container: StateContainer
}

export type CommandRun = {
  id: string
  status: InboxStatus
  result?: MessageRef
  reason?: string
  answer?: Record<string, unknown>
}

export type PreviewTested = {
  language: string
  revision?: string
  approval?: number
}

export type TakeIn = {
  purpose: TakeInPurpose
}

export type TakePosition = {
  block: boolean
}

export type CaptureReadiness = {
  taker: Taker
}

export type EditAreas = {
  world: string
  heights: boolean
  shapes: AreaShape[]
  purpose?: string
  mode?: string
  requestId?: string
}

export type AreaDraft = {
  step: Step
  name?: string
  draftId?: string
  opId?: string
  expectedRevision?: number
}

export type EditSpawnExceptions = {
  entries: SpawnExceptionBlock[]
  requestId?: string
}

export type SpawnExceptionDraft = {
  step: SpawnExceptionDraftStep
  draftId?: string
  opId?: string
  expectedRevision?: number
}

export type NpcView = {
  npc: Npc
  version: number
  packWatch?: PackWatch
}

export type NpcPublication = {
  npc: Npc
  version?: number
}

export type NpcProblem = {
  stepIndex?: number
  field: string
  message: string
}

export type NpcVersion = {
  number: number
  npc?: Npc
  dialogue?: Dialogue
  removal: boolean
  actor: Actor
  saved: string
  actorName?: string
}

export type NpcSkinUploaded = {
  id: string
  model: NpcSkinModel
  address: string
}

export type NpcArtworkUploaded = {
  id: string
  address: string
}

export type NpcSkinCopy = {
  player: string
}

export type NpcPreview = {
  npc: Npc
  language: string
}

export type NpcTextMeasureRequest = {
  text: string
  kind: NpcTextKind
  answers: number
  language?: string
}

export type NpcTextMeasurement = {
  lines: string[]
  fitted: string[]
  width: number
  room: number
  lineLimit: number
  fits: boolean
}

export type NpcMenu = {
  key: string
  hint: Words
}

export type AnnouncementsAsked = {
  ids: Record<string, string>
}

export type AnnouncementList = {
  drafts: AnnouncementView[]
  sent: AnnouncementView[]
  templates: AnnouncementTemplateView[]
  languages: string[]
  defaultChannels: Record<string, string>
  guildId?: string
  template?: DocumentView
  globals: Record<string, DocumentValue>
}

export type AnnouncementView = {
  id: number
  document: Document
  changed: string
  sent?: string
  scheduledAt?: string
  scheduledBy?: Actor
  targets: AnnouncementTarget[]
  frozenPreviews?: Record<string, Record<string, unknown>>
  observedPreviews?: Record<string, Record<string, unknown>>
  approvedRevision?: number
  sourceChanged?: boolean
  removed?: string
  posts: PostReceipt[]
  edits: EditReceipt[]
  removalConsequences: AnnouncementRemovalConsequence[]
}

export type AnnouncementDraft = {
  document: Document
  channels: Record<string, string>
  sourceTemplate?: number
}

export type AnnouncementCreated = {
  id: number
}

export type AnnouncementTemplateView = {
  id: number
  name: string
  document: Document
  changed: string
}

export type AnnouncementTemplateDraft = {
  name: string
  document: Document
}

export type AnnouncementTemplateCreated = {
  id: number
}

export type AnnouncementSchedule = {
  scheduledAt?: string
}

export type AnnouncementTestRequest = {
  language: string
  document?: Document
  revision?: string
  observed?: boolean
}

export type AnnouncementSendRequest = {
  languages?: string[]
}

export type AnnouncementCancelRequest = {
  languages?: string[]
}

export type AnnouncementCancelled = {
  cancelled: string[]
}

export type AnnouncementRemoval = {
  scheduledAt?: string
  consequences: AnnouncementRemovalConsequence[]
}

export type AnnouncementRemovalDrift = {
  code: string
  message: MessageRef
  changed: string
  scheduledAt?: string
  consequences: AnnouncementRemovalConsequence[]
}

export type AnnouncementEditRequest = {
  document: Document
  channels: Record<string, string>
  approvalKey?: string
  expectedTargets?: EditTargetExpectation[]
  acknowledgements?: Record<string, EditAcknowledgement>
}

export type AnnouncementEditConflict = {
  code: string
  message: MessageRef
  changed: string
  currentTargets: EditTargetExpectation[]
  unresolvedEdits: AnnouncementUnresolvedEdit[]
}

export type AnnouncementInspectRequest = {
  languages?: string[]
}

export type AccessRequest = {
  discordId?: string
  days?: number
  seconds?: number
  reference?: string
}

export type Settled = {
  outcome: SettleOutcome
  days?: number
  until?: string
  was?: string
}

export type CancelledPayment = {
  outcome: CancelOutcome
}

export type Person = {
  discordId: string
  memberState: string
  donor: boolean
  admin: boolean
  locale: string
  localeChosen: boolean
  country?: string
  timeZone?: string
  updated: string
  minecraftUuid?: string
  linked?: string
  accessUntil?: string
  accessActive: boolean
  validUntil?: string
  accessStatus: AccessStatus
  accessAt?: string
  discordUsername?: string
  discordUsernameUpdated?: string
  discordDisplayName?: string
  discordDisplayNameUpdated?: string
  discordAvatarUrl?: string
  discordAvatarUrlUpdated?: string
  mcName?: string
  mcNameUpdated?: string
  playtimeSeconds?: number
  adminGrantedBy?: string
  adminGrantedAt?: string
  packExemptBy?: string
  packExemptAt?: string
  aura: number
  spins: number
  online: boolean
  lastSeen?: string
}

export type PeopleView = {
  items: Person[]
  total: number
  next?: string
  adminNames: Record<string, string>
  revocableBranchSizes: Record<string, number>
  openPaymentDeadlines: Record<string, string>
}

export type PersonDetail = {
  person: Person
  adminGrantedByName?: string
  packExemptByName?: string
  canRevokeAdmin: boolean
  adminBranchSize: number
}

export type IdentityLookup = {
  items: PersonIdentity[]
}

export type Grant = {
  id: string
  discordId: string
  validFrom: string
  validUntil: string
  source: AccessSource
  paymentRequestId?: string
  paymentReference?: string
  revoked?: string
  created: string
}

export type Payment = {
  id: string
  reference: string
  discordId: string
  days: number
  amountCents: number
  donationCents: number
  status: PaymentRequestStatus
  bunqTabId?: number
  shareUrl?: string
  bunqPaymentId?: number
  created: string
  expires: string
  settled?: string
  tabRefusal?: TabRefusal
  tabFailed?: string
  tabCancelled?: string
  matchedCents?: number
  matchedBy?: PaymentMatch
}

export type PaymentsSlice = {
  items: PaymentSummary[]
  next?: string
  total: number
  totals: PaymentTotals
}

export type JournalEntry = {
  id: string
  occurred: string
  action: JournalAction
  actor: Actor
  subject?: string
  mcUuid?: string
  line: MessageRef
  inventoryRemoval?: string
  announcement?: number
}

export type JournalPage = {
  items: JournalItem[]
  next?: string
  terms: JournalTerm[]
  identities: Record<string, PersonIdentity>
}

export type JournalKind = "ALERTS" | "RUNS" | "ACCESS" | "SETTINGS"

export type SecondFactorAnswer = {
  label?: string
  credential?: string
  hold?: string
}

export type KeyRegistered = {
  label: string
  userVerified: boolean
  backedUp: boolean
}

export type KeyHeld = {
  label: string
  userVerified: boolean
}

export type KeyRenamed = {
  label: string
}

export type KeyRemoved = {
  removed: string
  left: number
}

export type AuthenticatorEnrolment = {
  secret: string
  uri: string
  qr: QrCode
}

export type AdminGranted = {
  outcome: GrantOutcome
}

export type AdminRevoked = {
  outcome: RevokeOutcome
  removed: string[]
}

export type Exempted = {
  outcome: ExemptionOutcome
}

export type PageSettings = {
  minecraftHeadBaseUrl: string
}

export type SystemEnvironment = {
  port: number
  agentUrl: string
  bunqUrl: string
  discordClientSecretConfigured: boolean
  totpKeyConfigured: boolean
  backupKeyConfigured: boolean
  planeBackupTokenConfigured: boolean
  googleDriveClientSecretConfigured: boolean
  webPushPrivateKeyConfigured: boolean
  agentTokenConfigured: boolean
  bunqTokenConfigured: boolean
}

export type GameData = {
  version?: string
  datapacks: string[]
  registries: Record<string, GameEntry[]>
  tags: Record<string, GameTag[]>
  icons?: GameIcons
  worlds: Record<string, string[]>
  smp?: SmpExport
  servers?: Record<string, GameServerCatalogue>
}

export type ConsoleTree = {
  nodes: CommandNode[]
}

export type ServiceTable = {
  services: Service[]
  drift: DriftReading
}

export type Host = {
  load1?: number
  cpus?: number
  cpuPercent?: number
  memoryTotalBytes?: number
  memoryAvailableBytes?: number
  diskTotalBytes?: number
  diskUsedBytes?: number
  imagesBytes?: number
  volumesBytes?: number
  unreadable?: string
  dockerDiskUnreadable?: string
}

export type Schedule = {
  backupAt?: string
  backupDays: string[]
  zone: string
  nextBackupAt?: string
  updateAt?: string
  updateDays: string[]
  nextUpdateAt?: string
}

export type Backup = {
  name: string
  bytes: number
  human: string
  modified: string
  partial: boolean
  restoresInto?: string
  offsite: boolean
  inBackup: boolean
  runId?: number
  volume?: string
  stopVerified?: boolean
  tookMillis?: number
  restoreName?: string
  restoreStops?: string[]
}

export type BackupSummary = {
  latestAt?: string
  totalBytes: number
  archiveCount: number
  offsite: OffsiteStatus
  diskUsableBytes?: number
  diskTotalBytes?: number
}

export type ServicePlugins = {
  service: string
  loader: string
  gameVersion: string
  mounted: boolean
  plugins: ServicePlugin[]
}

export type PluginSearch = {
  service: string
  loader: string
  gameVersion: string
  query: string
  hits: PluginHit[]
}

export type Available = {
  resolvedAt: string
  seasonTag?: string
  seasonPrerelease: boolean
  hasWork: boolean
  hasFailures: boolean
  changes: AvailableChange[]
  steps: PlannedStep[]
}

export type RestoreAsked = {
  id: number
  kind: UpdateKind
  archive: string
}

export type RestoreConfirmation = {
  confirm?: string
  backupFirst?: boolean
}

export type ConsoleLine = {
  command?: string
  commandId?: string
}

export type RemovalAsked = {
  id: number
  kind: UpdateKind
  artifact: string
}

export type PluginFiles = {
  service: string
  mounted: boolean
  files: PluginFile[]
}

export type PluginFileView = {
  file: PluginFile
  text: string
  revision: string
}

export type PluginFileSaved = {
  file: PluginFile
  revision: string
  reload: ReloadOutcome
}

export type PluginFileEdit = {
  text: string
  revision: string
}

export type ConfigLocation = {
  service: string
  name: string
  path: string
  label: string
  live: boolean
  problem?: string
  readable: boolean
  writable: boolean
  overrides: Record<string, unknown>
  environment: string[]
  environmentOverrides: Record<string, ConfigEnvOverride>
}

export type ConfigDocument = {
  service: string
  name: string
  path: string
  label: string
  live: boolean
  problem?: string
  readable: boolean
  writable: boolean
  revision: string
  values: Record<string, unknown>
  overriddenPaths: string[]
  environment: string[]
  environmentOverrides: Record<string, ConfigEnvOverride>
  choiceLabels?: Record<string, ConfigChoiceLabels>
}

export type ConfigEntry = {
  path: string
  key: string
  label: string
  explanation: string
  noExplanationNeeded: boolean
  kind: ConfigShape
  type: SettingType
  editable: boolean
  secret: boolean
  environmentOverridden: boolean
  filled: boolean
  value?: string
  items?: string[]
  template?: ConfigEntry[]
  sections?: ConfigEntry[][]
  choices?: ConfigChoices
  refers?: ConfigReference
  appliesWhen?: ConfigCondition
  rules?: ConfigRule[]
  position?: Shape
}

export type ConfigSaved = {
  document: ConfigDocument
  reload: ReloadOutcome
  packWatch?: PackWatch
  generatedKeys?: Record<string, string>
}

export type ConfigBatchSaveRequest = {
  groups: ConfigGroupSaveRequest[]
}

export type ConfigBatchSaved = {
  groups: ConfigSaved[]
  packWatch?: PackWatch
}

export type ConfigRefused = {
  error: string
  code: string
  refusal?: ConfigBreach
  group?: string
  generatedKeys?: Record<string, string>
  issues?: ConfigBreach[]
}

export type PluginDescriptor = {
  service: string
  id: string
  editors: Record<string, string>
}

export type MessageTexts = {
  texts: MessageText[]
  globals: MessageArg[]
  languages: string[]
  colours: Record<string, Record<string, string>>
  places: Record<string, MessageSurface>
  uses: Record<string, Usage>
  revisions: Record<string, string>
}

export type MessageSaveResult = {
  texts: MessageTexts
  warnings: Warning[]
  reload: ReloadOutcome
}

export type MessageVersion = {
  id: number
  texts: string[]
  actor: Actor
  saved: string
}

export type Evaluation = {
  impacts: Impact[]
  issues: string[]
}

export type MessageFallback = {
  bundle: string
  key: string
  language: string
  reason: MessageFallbackReason
  override: string[]
  original?: string[]
  packaged: string[]
  problems: MessageRef[]
}

export type MessageSyntax = {
  tones: Record<string, string>
  kinds: Record<string, string[]>
}

export type DocumentList = {
  documents: DocumentView[]
  globals: Record<string, DocumentValue>
  languages: string[]
}

export type DocumentDraft = {
  declaration: DocumentDeclaration
  document: Document
  language: string
}

export type DocumentDrawing = {
  discord?: Record<string, unknown>
  menu?: MenuDrawing
  game?: string[]
  components: number
  most: number
  problems: DocumentProblem[]
}

export type Uploaded = {
  id: number
  address: string
}

export type DocumentVersion = {
  id: number
  document?: Document
  actor: Actor
  saved: string
}

export type Catalog = {
  blocks: TranslationBlock[]
  languages: string[]
  renderingRevision?: string
}

export type AdminBlockDraft = {
  name: string
  parameters?: Parameter[]
  texts: Record<string, string>
}

export type BlockVersion = {
  id: number
  block?: AdminBlock
  actor: Actor
  saved: string
}

export type MessageProblem = {
  error: boolean
  text: MessageRef
}

export type TranslationHit = {
  kind: TranslationKind
  id: string
  language: string
  field: TranslationField
  exact: boolean
  text: string
}

export type PluginAdded = {
  service: string
  artifact: string
  filePrefix: string
  fileName: string
  version: string
}

export type ConsoleSent = {
  sent: string
  where: string
  commandId?: string
  status: ConsoleReceiptStatus
  duplicate: boolean
}

export type NetworkMap = {
  services: NetworkBox[]
}

export type BackupDestinations = {
  offered: boolean
  accounts: BackupAccount[]
  series: BackupSeries[]
  repositories: BackupRepository[]
}

export type GoogleStart = {
  authorizeUrl: string
}

export type SeriesChoice = {
  accountId?: string
}

export type RecoveryDownload = {
  name: string
  text: string
}

export type WorldMapStatus = {
  worlds: WorldTerrain[]
}

export type AlertType = "service" | "backup" | "disk" | "memory" | "drift" | "pack" | "run" | "payment" | "bot"

export type AlertChannel = "push" | "discord"

export type Topic =
  | "RUNS"
  | "REQUESTS"
  | "JOURNAL"
  | "PEOPLE"
  | "SEASON"
  | "GATE"
  | "GAMES"
  | "SETTINGS"
  | "SERVICES"
  | "HOST"
  | "METRICS"
  | "ALERTS"
  | "TOPOLOGY"
  | "GAME_DATA"
  | "COMMANDS"
  | "PACK"
  | "NPCS"
  | "CONTENT"
  | "ANNOUNCEMENTS"
  | "BACKUP_DESTINATIONS"
  | "UPDATES"

export type GuildEntry = {
  id: string
  name: string
  type: number
}

export type GuildRoleEntry = {
  id: string
  name: string
  color: number
  assignable: boolean
}

export type SecurityKey = {
  id: string
  label: string
  registeredAt: string
  lastUsedAt?: string
  transports?: string[]
  backedUp?: boolean
}

export type Authenticator = {
  addedAt: string
  lastUsedAt?: string
}

export type StepUpHold = {
  hold: StepUpLength
  minutes: number
}

export type AlertLevel = "ok" | "warn" | "down"

export type Alert = {
  type: AlertType
  level: AlertLevel
  subject: string
  title: MessageRef
  detail: MessageRef[]
  measured: Measure[]
  path: string
  target: AlertTarget
  actor: ActorRef
}

export type MetricPoint = {
  at: string
  value: number
  resolution: Resolution
}

export type UpdateKind =
  | "UPDATE"
  | "RESTART"
  | "BACKUP"
  | "DOWN"
  | "START"
  | "RESTORE"
  | "RECREATE"
  | "DEPLOY"
  | "REMOVE_PLUGIN"
  | "SWITCH_MODE"
  | "LIVE_SWAP"
  | "ROLLBACK"
  | "INSTALL"

export type UpdateStatus = "PENDING" | "RUNNING" | "DONE" | "FAILED" | "CANCELLED"

export type ActorKind = "PERSON" | "STEWARD" | "HOST" | "BOT"

export type RunStage =
  | "RESOLVING"
  | "PLANNED"
  | "COUNTDOWN"
  | "STOPPING"
  | "BACKING_UP"
  | "INSTALLING"
  | "STARTING"
  | "VERIFYING"
  | "DONE"
  | "NOTHING_TO_DO"
  | "FAILED"
  | "CANCELLED"

export type RunStep = {
  seq: number
  step: StepKind
  service?: string
  started?: string
  finished?: string
  outcome?: StepOutcome
  reason?: StepReason
  lines: MessageRef[]
  changes: RunChange[]
  players: RunMove[]
  imagesRemoved: RunImageRemoved[]
  cacheFreed?: number
  offsite?: RunOffsite
  saved: RunArchive[]
  pruned: RunArchive[]
}

export type RunSummary = {
  saved: number
  services: number
  artefacts: number
  notes: StepNote[]
}

export type ActorRef = {
  kind: ActorKind
  person?: string
  name?: string
}

export type PackOfferView = {
  source: PackSwapSource
  targetPublicationId?: number
  targetSha1?: string
  offerId?: string
  mainSha1?: string
  mapSha1?: string
  state?: PackOfferState
  refusalReason?: string
  zeroOfferProved: boolean
  audienceUnknown: boolean
  sentCount: number
  loadedCount: number
  failedCount: number
  unresolvedCount: number
  affectedPlayers: string[]
}

export type RunChange = {
  artefact: string
  from?: string
  to?: string
  image?: ChangeImage
}

export type UpdatePreconditionConflictReason =
  | "PLAN_CHANGED"
  | "LOCAL_REPLACEMENT_CHANGED"
  | "LOCAL_REPLACEMENT_CONFIRMATION_REQUIRED"
  | "NO_ELIGIBLE_WORK"
  | "INVALID_PRECONDITION"

export type UpdatePreviewCoverage = "COMPLETE" | "INCOMPLETE"

export type UpdatePreviewItem = {
  workKey: string
  kind: UpdatePreviewWorkKind
  service?: string
  artifact: string
  installed?: string
  installedDigest?: string
  proposed?: string
  proposedFileName?: string
  proposedDigest?: string
  disposition: UpdatePreviewDisposition
  blockingReasons: UpdatePreviewBlockingReason[]
  localReplacement?: UpdateLocalReplacement
  lookupStatus?: string
  reason?: MessageRef
}

export type AvailableChange = {
  service?: string
  artifact: string
  status: string
  work: boolean
  failure: boolean
  held: boolean
  installed?: string
  version?: string
  fileName?: string
  reason?: MessageRef
}

export type UpdatePreviewFinding = {
  service?: string
  workKeys: string[]
  outcome: string
  reason?: string
  sourceFailure: boolean
  message?: MessageRef
}

export type PlannedStep = {
  step: string
  service?: string
  outcome?: string
  reason?: string
  lines: MessageRef[]
}

export type UpdateLocalReplacement = {
  targetKind: UpdateLocalTargetKind
  service: string
  artifact: string
  installed: string
  installedDigest?: string
  proposed?: string
  proposedDigest?: string
}

export type UpdateCheckStatus = "PENDING" | "SUCCEEDED" | "PARTIAL" | "FAILED"

export type PackBuild = {
  id: number
  state: PackBuildState
  started: string
  finished?: string
  sha1?: string
  sizeBytes?: number
  durationMs?: number
  error?: string
}

export type PackAttempt = {
  id: number
  state: PackAttemptState
  startedAt: string
  finishedAt?: string
  publicationId?: number
  publishedSha1?: string
  error?: string
  retryOf?: number
}

export type PackPublication = {
  publicationId: number
  sha1: string
  url: string
  sizeBytes?: number
  builtAt?: string
  legacy: boolean
}

export type PackInputError = {
  message: string
  at: string
}

export type PackActionEligibility = {
  eligible: boolean
  reasons: PackBlockReason[]
}

export type PackRetryEligibility = {
  eligible: boolean
  failedAttemptId?: number
  reasons: PackBlockReason[]
}

export type PackUnresolvedOffer = {
  offerId: string
  runId?: number
  mainSha1: string
  mapSha1?: string
  state: PackOfferState
  audienceUnknown: boolean
  affectedPlayers: string[]
  createdAt: string
}

export type PackWatchResolution = {
  saveXid: string
  state: PackWatchState
  attemptId?: number
  publicationId?: number
  sha1?: string
  changed: boolean
  error?: string
}

export type SeasonOpening = "CLOSED" | "COUNTDOWN" | "LAUNCHED"

export type SeasonMode = "SMP" | "HUNGER_GAMES"

export type Maintenance = {
  on: string
  off?: string
  byKind: ActorKind
  byId: string
}

export type HandStart = {
  service: string
  byKind: ActorKind
  byId: string
  byName?: string
  at: string
}

export type ProofState = "CONFIRMED" | "UPDATING" | "UNAVAILABLE"

export type EffectiveGate = "CLOSED" | "COUNTDOWN" | "MAINTENANCE" | "SWITCH_HOLD" | "LIVE"

export type GatePaths = {
  serverList: PathProof
  knownLogin: PathProof
  unknownLogin: PathProof
  release: PathProof
  fallbackCache: FallbackScope
}

export type NetworkPresence = {
  state: PresenceState
  total?: number
  observedAt?: string
  expiresAt?: string
  proxies: ProxyPresence[]
  serverCounts: Record<string, number>
  roster: Connected[]
}

export type WaitingRoomPresence = {
  state: WaitingRoomState
  players?: number
  coveredRooms: string[]
  missingRooms: string[]
  observedAt?: string
  expiresAt?: string
}

export type SeasonState = {
  launch?: string
  maintenance: boolean
  mode: SeasonMode
}

export type SmpMilestone = {
  key: string
  name: string
  nameDe: string
  state: string
  unlocked?: string
  objectives: SmpObjective[]
}

export type MilestoneResolvedName = {
  en: string
  de: string
  enFromLegacy: boolean
  deFromLegacy: boolean
}

export type MilestonesLiveTrack = {
  available: boolean
  error?: string
  resetPending: boolean
  resetGeneration: number
  appliedRevision?: string
  appliedBorderRevision?: string
  appliedAt?: string
  refusedRevision?: string
  refusedBorderRevision?: string
  refusedReason?: string
  milestones: SmpMilestone[]
  appliedMilestones: AppliedMilestone[]
}

export type InventoryState = {
  server: string
  mode: StateMode
  status: StateStatus
  level: number
  progress: number
  saved: string
  editable: boolean
  revision: string
  stacks: InventoryStack[]
}

export type StateMode = "SURVIVAL" | "CREATIVE"

export type StateContainer = "INVENTORY" | "ENDER_CHEST"

export type InventoryStack = {
  container: StateContainer
  slot: number
  item: string
  amount: number
  displayName?: string
  enchantments: Enchantment[]
  lore: string[]
  damage?: number
  maxDamage?: number
  contentsCount?: number
  contents?: ContainedStack[]
  fingerprint: string
}

export type InboxStatus = "PENDING" | "RUNNING" | "DONE" | "REFUSED" | "FAILED" | "EXPIRED" | "CANCELLED"

export type TakeInPurpose = "WHEEL_PRIZE" | "DUEL_KIT" | "NPC_ITEM"

export type Taker = "READY" | "UNLINKED" | "ELSEWHERE"

export type AreaShape = {
  name: string
  corners: Corner[]
  bottom: number
  top: number
}

export type Step = "OPEN" | "ADD" | "READ" | "CLOSE"

export type SpawnExceptionBlock = {
  world: string
  x: number
  y: number
  z: number
  kind: SpawnExceptionKind
  facing: SpawnExceptionFacing
  defaultOpen: boolean
}

export type SpawnExceptionDraftStep = "OPEN" | "READ" | "CLOSE"

export type Npc = {
  id: string
  name: Words
  place: NpcPlace
  pose: Pose
  pitch: number
  equipment: Partial<Record<Slot, Equipment>>
  dialogue: Dialogue
  skin?: string
  skinModel: NpcSkinModel
  plate: Plate
  artwork?: string
}

export type PackWatch = {
  saveXid: string
  observedPublicationId?: number
  observedSha1?: string
}

export type Dialogue = {
  start: string
  steps: NpcStep[]
}

export type Actor = {
  kind: ActorKind
  person?: string
}

export type NpcSkinModel = "CLASSIC" | "SLIM"

export type NpcTextKind = "NAME" | "BODY" | "ANSWER"

export type Words = {
  en: string
  de: string
}

export type DocumentView = {
  declaration: DocumentDeclaration
  slotLabels: Record<string, DocumentValue>
  services: string[]
  game: boolean
  packaged: Document
  hash: string
  written?: Document
  outdated: boolean
  adapted: DocumentAdaptation[]
  status: TranslationStatus
  revision: string
}

export type DocumentValue = {
  kind: string
  example: string
  type?: string
  choices?: string[]
  takes?: string[]
  exampleValue?: unknown
}

export type Document = {
  parts: DocumentPart[]
}

export type AnnouncementTarget = {
  language: string
  channel: string
  delivery: Delivery
  discordMessageId?: string
  editedAt?: string
  lastError?: DeliveryError
  editing: boolean
  postId?: number
  lock?: AnnouncementLock
  expires?: string
  nextCheck?: string
  reasonChannel?: string
  approvedEditRevision?: number
  observedState?: AnnouncementObservedState
  observedRevision?: number
  observedAt?: string
  observedDiscordEditedAt?: string
  readbackRequested: boolean
  unresolvedEditId?: number
  unresolvedEditState?: AnnouncementEditState
  unresolvedEditRevision?: number
}

export type PostReceipt = {
  id: number
  language: string
  channel: string
  revision?: number
  request?: number
  state: AnnouncementPostState
  reason?: DeliveryError
  messageId?: string
  nextCheck?: string
  watchUntil?: string
  created: string
  settled?: string
  legacy: boolean
  attempts: PostAttemptReceipt[]
}

export type EditReceipt = {
  id: number
  language: string
  channel: string
  messageId: string
  revision: number
  request?: number
  actor: Actor
  acknowledgedEdit?: number
  state: AnnouncementEditState
  error?: DeliveryError
  discordEditedAt?: string
  created: string
  claimed?: string
  settled?: string
}

export type AnnouncementRemovalConsequence = {
  language: string
  channel: string
  consequence: AnnouncementRemovalConsequenceKind
}

export type EditTargetExpectation = {
  language: string
  channel: string
  messageId: string
}

export type EditAcknowledgement = {
  editId: number
  state?: AnnouncementEditState
}

export type AnnouncementUnresolvedEdit = {
  id: number
  language: string
  channel: string
  messageId: string
  revision: number
  state: AnnouncementEditState
  created: string
}

export type SettleOutcome = "BOOKED" | "NOT_OPEN" | "UNKNOWN"

export type CancelOutcome = "CANCELLED" | "NOT_OPEN" | "UNKNOWN"

export type AccessStatus = "NONE" | "EXPIRED" | "REVOKED" | "SCHEDULED" | "ACTIVE"

export type PersonIdentity = {
  discordId: string
  discordUsername?: string
  discordDisplayName?: string
  discordAvatarUrl?: string
  minecraftUuid?: string
  mcName?: string
}

export type AccessSource = "PURCHASE" | "ADMIN"

export type PaymentRequestStatus = "OPEN" | "PAID" | "EXPIRED" | "CANCELLED" | "SUPERSEDED"

export type TabRefusal =
  | "NOT_CONFIGURED"
  | "UNREACHABLE"
  | "BAD_REQUEST"
  | "UNAUTHORIZED"
  | "FORBIDDEN"
  | "NOT_FOUND"
  | "TOO_MANY_REQUESTS"
  | "BUNQ_ERROR"
  | "UNKNOWN"

export type PaymentMatch = "TAB" | "REFERENCE" | "MANUAL"

export type PaymentSummary = {
  id: string
  reference: string
  discordId: string
  days: number
  amountCents: number
  donationCents: number
  status: PaymentRequestStatus
  bunqTabId?: number
  shareUrl?: string
  bunqPaymentId?: number
  created: string
  expires: string
  settled?: string
  tabRefusal?: TabRefusal
  tabFailed?: string
  tabCancelled?: string
  cancellationPending: boolean
  matchedCents?: number
  matchedBy?: PaymentMatch
  discordUsername?: string
  discordDisplayName?: string
  discordAvatarUrl?: string
  minecraftUuid?: string
  mcName?: string
}

export type PaymentTotals = {
  openCount: number
  overdueCount: number
  paidCount: number
  paidCents: number
  donationCents: number
  requestedCents: number
}

export type JournalAction =
  | "ADMIN_ROOT"
  | "GRANT_ADMIN"
  | "REVOKE_ADMIN"
  | "ENFORCE_PACK"
  | "EXEMPT_PACK"
  | "GRANT_ACCESS"
  | "REVOKE_ACCESS"
  | "SET_PLAYTIME"
  | "LINK"
  | "UNLINK"
  | "SETTLE"
  | "CANCEL_PAYMENT"
  | "REGISTER_KEY"
  | "HELD_KEY"
  | "RENAME_KEY"
  | "REMOVE_KEY"
  | "ADD_AUTHENTICATOR"
  | "USED_AUTHENTICATOR"
  | "REMOVE_AUTHENTICATOR"
  | "FORGET_FACTORS"
  | "WEB_PUSH_SUBSCRIBE"
  | "WEB_PUSH_UNSUBSCRIBE"
  | "WEB_PUSH_TEST"
  | "SET_ALERT_PREFERENCE"
  | "CONSOLE"
  | "SAVE_SETTINGS"
  | "SAVE_MESSAGES"
  | "SAVE_NPC"
  | "REMOVE_NPC"
  | "ADD_PLUGIN"
  | "REMOVE_PLUGIN"
  | "REQUEST_RUN"
  | "CANCEL_RUN"
  | "RESOLVE_PACK_OFFER"
  | "DOWNLOAD_BACKUP"
  | "CONNECT_BACKUP_ACCOUNT"
  | "DISCONNECT_BACKUP_ACCOUNT"
  | "CHOOSE_BACKUP_ACCOUNT"
  | "DOWNLOAD_RECOVERY_FILE"
  | "ANNOUNCE"
  | "REMOVE_ANNOUNCEMENT"
  | "DELETE_STRAY_ANNOUNCEMENT"
  | "COMPLETE_OBJECTIVE"
  | "UNLOCK_MILESTONE"
  | "START_GAME"
  | "LINK_CODES_EXHAUSTED"
  | "SET_AURA"
  | "SET_SPINS"
  | "REMOVE_STACK"
  | "OPEN_INVENTORY"
  | "RESET_TRACK"
  | "SET_LAUNCH_DATE"
  | "LAUNCH_NOW"
  | "CLOSE_SEASON"
  | "SET_MAINTENANCE"
  | "SWITCH_MODE"
  | "SERVICE_DOWN"
  | "BACKUP_STALE"
  | "DISK_FULL"
  | "MEMORY_FULL"
  | "IMAGE_DRIFT"
  | "PACK_DEAD"
  | "RUN_FAILED"
  | "PAYMENT_NEEDS_LOOK"
  | "LINK_REFUSED"
  | "LINK_FAILED"
  | "PURCHASE_FAILED"
  | "DM_NOT_DELIVERED"
  | "ROLE_NOT_CHANGED"
  | "ROLE_AMBIGUOUS"
  | "ROLE_NOT_CREATED"
  | "LOCK_NOT_KEPT"
  | "LOCK_WITHOUT_CHANNEL"
  | "START_CHANNEL_HIDDEN"
  | "LANGUAGE_NOT_KEPT"
  | "CHANNEL_SEEN"

export type JournalItem = {
  key: string
  occurred: string
  actor: ActorRef
  entry?: JournalEntry
  alert?: Alert
  opened?: string
  run?: JournalRun
  packOffer?: PackOfferView
}

export type JournalTerm = {
  kind: TermKind
  word: string
  values: string[]
}

export type QrCode = {
  size: number
  path: string
}

export type GrantOutcome = "GRANTED" | "ACTOR_NOT_ADMIN" | "ALREADY_ADMIN" | "NOT_A_MEMBER" | "RATE_LIMITED"

export type RevokeOutcome = "REVOKED" | "ACTOR_NOT_ADMIN" | "SELF" | "NOT_BELOW"

export type ExemptionOutcome = "CHANGED" | "UNCHANGED" | "ACTOR_NOT_ADMIN" | "UNKNOWN"

export type GameEntry = {
  id: string
  key?: string
  text?: string
  parent?: string
  description?: string
  frame?: string
  icon?: string
  hidden?: boolean
  subject?: string
}

export type GameTag = {
  id: string
  values: string[]
}

export type GameIcons = {
  url: string
  columns: number
  slots: Record<string, number>
}

export type SmpExport = {
  datapacks: string[]
  exportedAt: string
  worldHeights: Record<string, WorldHeight>
}

export type GameServerCatalogue = {
  version: string
  exportedAt?: string
  datapacks: string[]
  registries: Record<string, GameEntry[]>
  tags: Record<string, GameTag[]>
  completeRegistries: string[]
}

export type CommandNode = {
  name: string
  argument?: boolean
  executes?: boolean
  children?: number[]
  redirect?: number
}

export type Service = {
  service: string
  containerId: string
  image?: string
  state: string
  status?: string
  hasConsole: boolean
  group: ServiceGroup
  inTopology: boolean
  drift: ImageState
  localBuild?: LocalBuild
  players?: number
  playersObservedAt?: string
  playersExpiresAt?: string
  roster?: Connected[]
  standby?: boolean
  inactiveMode?: boolean
  hold?: Hold
  oneShot?: boolean
  lastRun?: LastRun
  health?: string
  healthProof?: HealthProof
  alert?: AlertLevel
  startedAt?: string
  restarts?: number
  restartPending?: RestartPending
  memoryBytes?: number
  memoryLimitBytes?: number
  cpuPercent?: number
  digests?: string[]
  hasPlugins?: boolean
  logCapacity?: number
  diskBytes?: number
  diskMeasuredAt?: string
}

export type DriftReading = {
  checkedAt: string
  reached: boolean
  unverifiable: string[]
  message?: string
}

export type OffsiteStatus = "all" | "partial" | "none"

export type ServicePlugin = {
  name: string
  group: PluginGroup
  rank?: number
  running: boolean
  removable: boolean
  filePrefix?: string
  fileName?: string
  version?: string
  release?: string
  dataFolder?: string
  artifact?: string
  projectId?: string
  added?: string
  addedBy?: Actor
  iconUrl?: string
  pageUrl?: string
  configFiles: string[]
}

export type PluginHit = {
  projectId: string
  slug: string
  title: string
  description?: string
  iconUrl?: string
  pageUrl: string
  downloads: number
  added: boolean
  fixed: boolean
}

export type PluginFile = {
  service: string
  plugin: string
  name?: string
  iconUrl?: string
  path: string
  size: number
  readable: boolean
  writable: boolean
}

export type ReloadOutcome = {
  status: ReloadStatus
  message: MessageRef
}

export type ConfigEnvOverride = {
  variable: string
  value?: unknown
}

export type ConfigChoiceLabels = {
  names?: Record<string, string>
  icons?: Record<string, string>
}

export type ConfigShape = "SCALAR" | "LIST" | "MAP" | "SECTIONS"

export type SettingType = "STRING" | "INTEGER" | "DECIMAL" | "BOOLEAN"

export type ConfigChoices = {
  values: string[]
  strict: boolean
  names?: Record<string, string>
  icons?: Record<string, string>
}

export type ConfigReference = {
  to: ReferenceKind
  dependsOn?: string
  optional: boolean
  except?: string[]
}

export type ConfigCondition = {
  key: string
  values: string[]
}

export type ConfigRule = {
  rule: SettingRule
  limit?: number
  field?: string
}

export type Shape = "SPOT" | "BLOCK" | "AREA" | "CENTRE"

export type ConfigGroupSaveRequest = {
  service: string
  name: string
  revision: string
  changes: Record<string, unknown>
  counterpartRevision?: string
}

export type ConfigBreach = {
  setting: string
  entries: number[]
  rule: SettingRule
  value?: string
  reason?: string
}

export type MessageText = {
  entry: MessageEntry
  path: string
  services: string[]
  previews: Record<string, MessagePreviewTarget>
  status: TranslationStatus
}

export type MessageArg = {
  name: string
  kind?: string
  type?: string
  global: boolean
  example?: string
  action: boolean
  takes?: string[]
  exampleValue?: unknown
}

export type MessageSurface = "GAME" | "DISCORD" | "STEWARD"

export type Usage = {
  texts: string[]
  documents: string[]
  blocks: string[]
  announcements: number[]
  announcementTemplates: number[]
  npcs: NpcUse[]
  places: UsePlace[]
}

export type Warning = {
  bundle: string
  key: string
  language: string
  text: MessageRef
}

export type Impact = {
  consumer: Consumer
  id: string
  label: string
  path: string
  language: string
  before: string
  after: string
  issues: string[]
  frozen: boolean
}

export type MessageFallbackReason = "STALE" | "REFUSED"

export type DocumentDeclaration = {
  namespace: string
  name: string
  title: string
  englishOnly: boolean
  area: string
  shape: DocumentShape
  rows: number
  values: Record<string, DocumentValue>
  slots: DocumentSlot[]
}

export type MenuDrawing = {
  title: string
  parts: MenuPart[]
}

export type DocumentProblem = {
  error: boolean
  text: string
  part: number[]
  language?: string
}

export type TranslationBlock = {
  key: string
  bundle: string
  name: string
  custom: boolean
  parameters: BlockParameter[]
  texts: Record<string, string>
  examples: Record<string, string>
  uses: Usage
  revision?: string
}

export type Parameter = {
  name: string
  kind: string
  example: string
}

export type AdminBlock = {
  key: string
  name: string
  parameters: Parameter[]
  texts: Record<string, string>
}

export type TranslationKind = "TEXT" | "DOCUMENT"

export type TranslationField = "NAME" | "KEY" | "PARENT" | "TEXT"

export type ConsoleReceiptStatus = "HANDED_OFF" | "UNCERTAIN"

export type NetworkBox = {
  name: string
  section: string
  entry: boolean
  reaches: string[]
  storesIn: string[]
}

export type BackupAccount = {
  id: string
  email: string
  folderId: string
  folderName: string
  connected: boolean
  connectedAt: string
}

export type BackupSeries = {
  series: string
  accountId?: string
  email?: string
  lastCopiedAt?: string
  lastSnapshotId?: string
  lastBytes?: number
  lastError?: string
  lastFailedAt?: string
  verified?: VerifiedProof
}

export type BackupRepository = {
  id: string
  accountId: string
  series: string
  subpath: string
  createdAt: string
  recoveryDownloadedAt?: string
}

export type WorldTerrain = {
  world: string
  state: TerrainState
  generation?: string
  sourceAt?: string
  renderedAt?: string
  lastAttempt?: TerrainAttempt
  nextExpectedAt?: string
  bounds?: TerrainBounds
  tileSize: number
  blocksPerPixel: number
}

export type StepUpLength = "QUARTER_HOUR" | "ONE_HOUR" | "SIX_HOURS"

export type Measure = {
  gauge: Gauge
  subject: string
  value?: number
  limit?: number
  state?: string
}

export type AlertTarget = {
  kind: AlertTargetKind
  id?: string
}

export type Resolution = "RAW" | "HOUR"

export type StepKind =
  | "RUNTIME"
  | "SCOPE"
  | "RESOLVE"
  | "HAND_OVER"
  | "ROOM_CHECK"
  | "PRUNE"
  | "DUMP_DATABASE"
  | "STANDBY_UP"
  | "COUNTDOWN"
  | "PLAYERS_MOVED"
  | "STOP"
  | "SAVE_VOLUME"
  | "HOLD"
  | "UNHOLD"
  | "MIGRATE"
  | "INSTALL"
  | "RESTORE"
  | "START"
  | "VERIFY"
  | "PLAYERS_BACK"
  | "STANDBY_DOWN"
  | "CLEANUP"
  | "OFFSITE_COPY"

export type StepOutcome = "DONE" | "SKIPPED" | "WARNING" | "FAILED"

export type StepReason =
  | "UNREACHABLE"
  | "UNEXPECTED"
  | "CANCELLED"
  | "INTERRUPTED"
  | "NO_CONTAINER"
  | "REFUSED"
  | "NOT_HEALTHY"
  | "UNVERIFIED_STOP"
  | "PLAYERS_STAYED"
  | "PLAYERS_UNKNOWN"
  | "PLAYERS_LOST"
  | "NO_ROOM"
  | "TOOL_FAILED"
  | "NO_REPOSITORY"
  | "REFUSED_LOCAL_BUILD"
  | "RELEASED_MEANWHILE"
  | "OLDER_RELEASE"
  | "HELD"
  | "NOT_IN_SCOPE"
  | "NOTHING_HELD"
  | "UNNAMED"
  | "NEVER_DOWN"
  | "SELF"
  | "UNKNOWN"
  | "NOT_A_VOLUME"
  | "NO_VOLUMES"
  | "NOTHING_TO_REMOVE"
  | "NOT_SAVED"
  | "LEFT_DOWN"
  | "SOURCE_FAILED"
  | "NOT_IN_RELEASE"
  | "UNCLAIMED"
  | "UNVERIFIABLE"
  | "LOCAL_BUILD"
  | "FOREIGN_NEWER"
  | "VELOCITY_AHEAD"
  | "MISSING_SECRET"
  | "PROTOCOL_MISMATCH"
  | "PACK_CHANGED"
  | "RECOVERY_GUARD"

export type RunMove = {
  from: string
  to: string
  moved: number
  returned: number
}

export type RunImageRemoved = {
  image: string
  bytes: number
}

export type RunOffsite = {
  snapshot: string
  bytesAdded: number
}

export type RunArchive = {
  volume: string
  file: string
  bytes: number
  tookMillis: number
  stopVerified: boolean
  rule?: PruneRule
}

export type StepNote = {
  step: StepKind
  outcome: StepOutcome
  reason?: StepReason
  services: string[]
}

export type PackSwapSource = "MANUAL" | "POST_UPDATE" | "LEGACY"

export type PackOfferState = "QUEUED" | "CLAIMED" | "SENDING" | "SENT" | "REFUSED" | "UNCERTAIN"

export type ChangeImage = "PULLED" | "KEPT"

export type UpdatePreviewWorkKind =
  | "ARTIFACT"
  | "SERVER_JAR"
  | "RETIRE_PLUGIN"
  | "IMAGE"
  | "FOREIGN_IMAGE"
  | "AGENT_IMAGE"
  | "RESOURCE_PACK"
  | "RELEASE"

export type UpdatePreviewDisposition = "READY" | "NEEDS_REPLACEMENT_CONFIRMATION" | "HELD" | "BLOCKED"

export type UpdatePreviewBlockingReason =
  | "ADMINISTRATIVE_HOLD"
  | "SIBLING_LOOKUP_FAILURE"
  | "OLDER_RELEASE"
  | "REGISTRY_UNAVAILABLE"

export type UpdateLocalTargetKind = "JAR" | "IMAGE"

export type PackBuildState = "BUILDING" | "ACTIVE" | "SUPERSEDED" | "FAILED"

export type PackAttemptState = "QUEUED" | "BUILDING" | "PUBLISHED" | "UNCHANGED" | "FAILED" | "SUPERSEDED"

export type PackBlockReason =
  | "NO_PUBLISHED_PACK"
  | "BUILD_RUNNING"
  | "RUN_OPEN"
  | "AGENT_UNAVAILABLE"
  | "SMP_NOT_RUNNING"
  | "SMP_HELD"
  | "SMP_GENERATION_MISSING"
  | "SMP_GENERATION_INCOMPATIBLE"
  | "RECOVERY_GUARD"
  | "NO_FAILED_BUILD"
  | "RETRY_QUEUED"

export type PackWatchState = "PENDING" | "PUBLISHED" | "UNCHANGED" | "FAILED"

export type PathProof = {
  state: PathState
  detail?: string
  observedAt?: string
  expiresAt?: string
  scopeProxies: number
}

export type FallbackScope = {
  activeEntries: number
  windowSeconds: number
  oldestEntryAt?: string
}

export type PresenceState = "EXACT" | "TRANSFER" | "UNAVAILABLE"

export type ProxyPresence = {
  service: string
  standby: boolean
  players: number
  pendingHandshakes: number
  acceptingAdmissions: boolean
  observedAt: string
  expiresAt: string
  fresh: boolean
}

export type Connected = {
  uuid: string
  name: string
}

export type WaitingRoomState = "EXACT" | "UNAVAILABLE"

export type SmpObjective = {
  key: string
  name: string
  nameDe: string
  type: string
  amount: number
  target: number
  completed: boolean
  completedAt?: string
}

export type AppliedMilestone = {
  key: string
  name: string
  nameDe: string
  unlock: string
  borderRegions: string[]
  objectives: AppliedObjective[]
}

export type StateStatus = "STORED" | "AWAY" | "HELD"

export type Enchantment = {
  id: string
  level: number
}

export type ContainedStack = {
  item: string
  amount: number
  displayName?: string
  contents?: ContainedStack[]
}

export type Corner = {
  x: number
  z: number
}

export type SpawnExceptionKind = "DOOR" | "TRAPDOOR"

export type SpawnExceptionFacing = "NORTH" | "SOUTH" | "EAST" | "WEST"

export type NpcPlace = {
  world: string
  x: number
  y: number
  z: number
  yaw: number
}

export type Pose = "STAND" | "SIT" | "CROUCH"

export type Slot = "HEAD" | "CHEST" | "LEGS" | "FEET" | "HAND" | "OFF_HAND"

export type Equipment = {
  item: string
  data: string
}

export type Plate = {
  colour: PlateColour
  icon?: PlateIcon
}

export type NpcStep = {
  id: string
  x: number
  y: number
  pages: Words[]
  answers: NpcAnswer[]
  next?: string
  menu?: string
}

export type DocumentAdaptation = {
  change: DocumentChange
  subject: string
}

export type TranslationStatus = {
  changed: boolean
  missing: boolean
  identical: boolean
  fallenBack: boolean
  languages: Record<string, TranslationLanguageStatus>
}

export type DocumentPart = {
  type: DocumentPartType
  when?: string
  accent?: string
  parts?: DocumentPart[]
  lines?: DocumentLine[]
  button?: DocumentItem
  thumbnail?: string
  media?: string[]
  items?: DocumentItem[]
  slot?: string
}

export type Delivery = "UNSENT" | "SENDING" | "POSTED" | "NOT_POSTED"

export type DeliveryError =
  | "ANNOUNCEMENT_MISSING"
  | "RENDER_FAILED"
  | "CHANNEL_NOT_FOUND"
  | "CHANNEL_GONE"
  | "CHANNEL_NOT_POSTABLE"
  | "MISSING_PERMISSIONS"
  | "MESSAGE_NOT_FOUND"
  | "TIMED_OUT"
  | "DISCORD_REJECTED"
  | "DISCORD_UNAVAILABLE"
  | "DELIVERY_FAILED"
  | "REQUEST_CANCELLED"
  | "REQUEST_EXPIRED"
  | "REQUEST_INTERRUPTED"
  | "HISTORY_TOO_LONG"
  | "LEGACY_UNVERIFIABLE"

export type AnnouncementLock = "QUEUED" | "POSTING" | "CHECKING" | "BLOCKED" | "UPDATING"

export type AnnouncementObservedState = "UNKNOWN" | "PRESENT" | "UNCERTAIN" | "DELETED"

export type AnnouncementEditState =
  | "PENDING"
  | "IN_FLIGHT"
  | "UNSETTLED"
  | "APPLIED"
  | "FAILED"
  | "DELETED_TARGET"
  | "SUPERSEDED"

export type AnnouncementPostState = "PENDING" | "IN_FLIGHT" | "UNSETTLED" | "POSTED" | "ABSENT"

export type PostAttemptReceipt = {
  id: number
  request?: number
  historyFloor: string
  started: string
  finished?: string
  result?: AnnouncementAttemptResult
  error?: DeliveryError
  messageId?: string
}

export type AnnouncementRemovalConsequenceKind =
  | "NONE"
  | "CANCEL_SCHEDULE"
  | "CANCEL_QUEUED"
  | "LEGACY_BATCH_QUEUED"
  | "KEEP_IN_FLIGHT"
  | "KEEP_UNSETTLED"
  | "KEEP_POSTED"
  | "KEEP_FAILED"

export type JournalRun = {
  id: number
  kind: UpdateKind
  status: UpdateStatus
  stage?: RunStage
  services: string[]
  summary: RunSummary
}

export type TermKind =
  | "PAYMENT"
  | "DISCORD"
  | "UUID"
  | "DAYS"
  | "SERVICE"
  | "LEVEL"
  | "RUN_KIND"
  | "RUN_STATUS"
  | "GAUGE"
  | "ACTION"
  | "NAME"

export type WorldHeight = {
  minY: number
  maxYExclusive: number
}

export type ServiceGroup = "game" | "network" | "infrastructure"

export type ImageState = "OUTDATED" | "UP_TO_DATE" | "LOCAL" | "UNKNOWN"

export type LocalBuild = {
  image?: string
  jars: string[]
  imageId?: string
  jarDigests?: Record<string, string>
}

export type Hold = {
  since: string
}

export type LastRun = {
  startedAt?: string
  finishedAt: string
  exitCode: number
}

export type HealthProof = {
  kind: HealthCheckKind
  verified: boolean
  retrying: boolean
  unreadableInspection: boolean
  listReadAt: string
  inspectedAt?: string
  probeCompletedAt?: string
  probeExitCode?: number
  failingStreak: number
  probeSequence?: number
  healthExpiresAt?: string
  observedExpiresAt: string
  producerGeneration: string
  readSequence: number
}

export type RestartPending = {
  since: string
  reasons: RestartReason[]
}

export type PluginGroup = "nordtal" | "preinstalled" | "added"

export type ReloadStatus = "APPLIED" | "RESTART_REQUIRED"

export type ReferenceKind =
  | "ITEM"
  | "BLOCK"
  | "ENTITY_TYPE"
  | "ADVANCEMENT"
  | "STATISTIC"
  | "SUBJECT"
  | "ENCHANTMENT"
  | "BIOME"
  | "MOB_EFFECT"
  | "SOUND_EVENT"
  | "DAMAGE_TYPE"
  | "COLOUR"
  | "DISCORD_CHANNEL"
  | "DISCORD_TEXT_CHANNEL"
  | "DISCORD_CATEGORY"
  | "DISCORD_ROLE"
  | "DISCORD_ROLE_NAME"
  | "DISCORD_USER"
  | "WORLD"

export type SettingRule =
  | "REQUIRED"
  | "POSITIVE"
  | "NOT_NEGATIVE"
  | "AT_LEAST"
  | "AT_MOST"
  | "ABOVE"
  | "ENTRIES"
  | "MOST_ENTRIES"
  | "LONGEST"
  | "UNIQUE"
  | "ASCENDING"
  | "KNOWN"
  | "TRACK"
  | "OBJECTIVE_NAMES"
  | "VALID"

export type MessageEntry = {
  key: string
  bundle: string
  texts: Record<string, string[]>
  overrides: Record<string, string[]>
  inBundle: boolean
  name?: string
  description?: string
  args: MessageArg[]
  section: (string | null)[]
  format?: string
  shown: string[]
  limit: number
}

export type MessagePreviewTarget = "GAME" | "DISCORD"

export type NpcUse = {
  id: string
  name: string
}

export type UsePlace = {
  consumer: Consumer
  id: string
  path: string
  language: string
}

export type Consumer = "TEXT" | "DOCUMENT" | "BLOCK" | "ANNOUNCEMENT" | "TEMPLATE" | "NPC"

export type DocumentShape =
  | "MESSAGE"
  | "MODAL"
  | "PLAIN"
  | "CHANNEL_NAME"
  | "MENU"
  | "CHAT"
  | "TAB_LIST"
  | "KICK_SCREEN"
  | "TITLE"
  | "BOSS_BAR"
  | "SERVER_LIST"
  | "ACTION_BAR"
  | "HOLOGRAM"

export type DocumentSlot = {
  id: string
  type: DocumentSlotType
  required: boolean
  values: Record<string, DocumentValue>
  at: number[]
  link: boolean
}

export type MenuPart = {
  slot: string
  type: DocumentPartType
  lines: string[]
}

export type BlockParameter = {
  name: string
  kind: string
  example: string
  choices?: string[]
}

export type VerifiedProof = {
  folderId: string
  folderPath: string
  verifiedAt: string
  files: VerifiedFile[]
}

export type TerrainState = "ready" | "pending" | "stale" | "unsupported"

export type TerrainAttempt = {
  startedAt: string
  endedAt?: string
  ok: boolean
  reason?: string
}

export type TerrainBounds = {
  minX: number
  maxX: number
  minZ: number
  maxZ: number
}

export type Gauge =
  | "DISK_PERCENT"
  | "MEMORY_PERCENT"
  | "BACKUP_AGE_HOURS"
  | "CONTAINER_STATE"
  | "HEALTH"
  | "RESTARTS"
  | "EXIT_CODE"
  | "OLDER_IMAGE"
  | "REGISTRY"
  | "PACK"

export type AlertTargetKind =
  | "service"
  | "system"
  | "backups"
  | "updates"
  | "network"
  | "payments"
  | "users"
  | "overview"

export type PruneRule = "RETENTION" | "OVER_BUDGET"

export type PathState = "CONFIRMED" | "FALLBACK_ONLY" | "UPDATING" | "BLOCKED" | "UNAVAILABLE"

export type AppliedObjective = {
  key: string
  name: string
  nameDe: string
  type: string
  target: number
  auraBudget: number
  spinBudget: number
}

export type PlateColour = "BLUE" | "RED" | "AMBER" | "GREEN" | "TEAL" | "VIOLET" | "ROSE" | "SLATE"

export type PlateIcon =
  | "STAR"
  | "PIN"
  | "RAIL"
  | "MEDAL"
  | "FLAG"
  | "WHEEL"
  | "SWORDS"
  | "SHIELD"
  | "HAND_IN"
  | "CHEST"
  | "EYE"
  | "PICKAXE"
  | "BOX"
  | "HEART"

export type NpcAnswer = {
  text: Words
  next?: string
  menu?: string
}

export type DocumentChange = "SLOT_ADDED" | "SLOT_REMOVED" | "SET_ASIDE"

export type TranslationLanguageStatus = {
  changed: boolean
  missing: boolean
  identical: boolean
  fallenBack: boolean
}

export type DocumentPartType =
  | "CONTAINER"
  | "TEXT"
  | "SECTION"
  | "SEPARATOR"
  | "GALLERY"
  | "FILE"
  | "ROW"
  | "LANGUAGES"
  | "ITEM"
  | "LABEL"

export type DocumentLine = {
  text: Record<string, string | string[]>
  style?: DocumentLineStyle
  when?: string
  list?: string
}

export type DocumentItem = {
  slot?: string
  link?: string
  label?: Record<string, string | string[]>
  placeholder?: Record<string, string | string[]>
  option?: Record<string, string | string[]>
  when?: string
}

export type AnnouncementAttemptResult = "POSTED" | "REFUSED" | "AMBIGUOUS" | "ORPHANED"

export type HealthCheckKind = "checked" | "absent" | "unreadable"

export type RestartReason = {
  kind: RestartSourceKind
  key: string
  markedAt: string
}

export type DocumentSlotType = "BUTTON" | "SELECT" | "LIST" | "LANGUAGES" | "INPUT" | "ITEM" | "LABEL"

export type VerifiedFile = {
  name: string
  bytes: number
  driveFileId: string
}

export type DocumentLineStyle = "TITLE" | "HEADING"

export type RestartSourceKind = "SETTING" | "PLUGIN_FILE"
