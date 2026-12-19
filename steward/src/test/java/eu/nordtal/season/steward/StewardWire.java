package eu.nordtal.season.steward;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.access.AccessGrant;
import eu.nordtal.season.database.access.AdminTree;
import eu.nordtal.season.database.access.PackExemptions;
import eu.nordtal.season.database.access.Person;
import eu.nordtal.season.database.audit.AuditEntry;
import eu.nordtal.season.database.command.CommandTree;
import eu.nordtal.season.database.npc.Dialogue;
import eu.nordtal.season.database.npc.Npc;
import eu.nordtal.season.database.npc.NpcMenu;
import eu.nordtal.season.database.npc.NpcSkin;
import eu.nordtal.season.database.payment.PaymentRequest;
import eu.nordtal.season.database.payment.PaymentsSlice;
import eu.nordtal.season.database.season.SeasonChange;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.ImageResult;
import eu.nordtal.season.messages.document.DocumentCheck;
import eu.nordtal.season.messages.document.DocumentMerge;
import eu.nordtal.season.messages.document.DocumentSpec;
import eu.nordtal.season.messages.document.Item;
import eu.nordtal.season.messages.document.Line;
import eu.nordtal.season.messages.document.Part;
import eu.nordtal.season.messages.document.Slot;
import eu.nordtal.season.messages.document.Value;
import eu.nordtal.season.messages.spec.Display;
import eu.nordtal.season.messages.text.Declaration;
import eu.nordtal.season.messages.text.MessageCheck;
import eu.nordtal.season.messages.value.Kind;
import eu.nordtal.season.settings.Refers;
import eu.nordtal.season.settings.rule.DeclaredRule;
import eu.nordtal.season.settings.rule.SettingRules;
import eu.nordtal.season.steward.access.AccessApi;
import eu.nordtal.season.steward.access.JournalPage;
import eu.nordtal.season.steward.access.PackExemptionApi;
import eu.nordtal.season.steward.access.RosterRoutes;
import eu.nordtal.season.steward.alert.AlertRoutes;
import eu.nordtal.season.steward.alert.PushEndpoints;
import eu.nordtal.season.steward.auth.AdminApi;
import eu.nordtal.season.steward.auth.AuthenticatorApp;
import eu.nordtal.season.steward.auth.Profile;
import eu.nordtal.season.steward.auth.SecondFactor;
import eu.nordtal.season.steward.auth.WebAuthn;
import eu.nordtal.season.steward.backup.DestinationRoutes;
import eu.nordtal.season.steward.game.AnnouncementDeliveryApi;
import eu.nordtal.season.steward.game.Announcements;
import eu.nordtal.season.steward.game.CommandApi;
import eu.nordtal.season.steward.game.ConsoleCommands;
import eu.nordtal.season.steward.game.GameActions;
import eu.nordtal.season.steward.game.GameDataRoutes;
import eu.nordtal.season.steward.game.Inventories;
import eu.nordtal.season.steward.game.MilestonesEditorRead;
import eu.nordtal.season.steward.game.TrackNames;
import eu.nordtal.season.steward.map.WorldMapApi;
import eu.nordtal.season.steward.messages.DocumentsApi;
import eu.nordtal.season.steward.messages.MessagesApi;
import eu.nordtal.season.steward.messages.TranslationBlocksApi;
import eu.nordtal.season.steward.messages.TranslationSearch;
import eu.nordtal.season.steward.messages.TranslationStatus;
import eu.nordtal.season.steward.metric.Metrics;
import eu.nordtal.season.steward.npc.NpcApi;
import eu.nordtal.season.steward.npc.NpcTextMeasure;
import eu.nordtal.season.steward.season.SeasonRoutes;
import eu.nordtal.season.steward.settings.Reloading;
import eu.nordtal.season.steward.settings.Settings;
import eu.nordtal.season.steward.settings.SettingsApi;
import eu.nordtal.season.steward.settings.SettingsDocument;
import eu.nordtal.season.steward.settings.SettingsRefusal;
import eu.nordtal.season.steward.stack.AgentApi;
import eu.nordtal.season.steward.stack.PluginsForward;
import eu.nordtal.season.steward.stack.Routes;
import eu.nordtal.season.steward.stack.StackApi;
import eu.nordtal.season.steward.update.Updates;
import java.util.List;
import java.util.Map;

/** The records that the routes answer and read, for the generated TypeScript types. */
public final class StewardWire {

    public static final List<Class<?>> ROOTS = List.of(
            Profile.Me.class,
            PushEndpoints.WebPushPublicKey.class,
            PushEndpoints.PushDevice.class,
            AlertRoutes.Alerts.class,
            AlertRoutes.AlertPreference.class,
            AlertRoutes.PreferenceBody.class,
            Metrics.Curve.class,
            AgentApi.AgentState.class,
            Updates.Run.class,
            Updates.ActiveRun.class,
            Updates.Incident.class,
            Updates.Ask.class,
            Updates.PreconditionConflict.class,
            AgentWire.UpdatePreview.class,
            eu.nordtal.season.steward.stack.UpdateChecks.CheckAttempt.class,
            eu.nordtal.season.steward.stack.UpdateChecks.StartCheck.class,
            eu.nordtal.season.steward.pack.PackApi.PackStatus.class,
            eu.nordtal.season.steward.pack.PackApi.RetryAsk.class,
            eu.nordtal.season.steward.pack.PackApi.RetryQueued.class,
            SeasonRoutes.Router.class,
            eu.nordtal.season.steward.season.GateEvaluator.GateStatus.class,
            SeasonRoutes.Players.class,
            SeasonRoutes.Switch.class,
            SeasonRoutes.Change.class,
            SeasonChange.class,
            GameActions.SmpTrack.class,
            MilestonesEditorRead.View.class,
            GameActions.HungerGamesRound.class,
            GameActions.CommandAsked.class,
            Inventories.PlayerInventories.class,
            Inventories.StackRemoval.class,
            Inventories.InventoryRefresh.class,
            eu.nordtal.season.database.access.Grants.Window.class,
            Inventories.RemovalReceipt.class,
            Inventories.InventoryOpening.class,
            CommandApi.CommandRun.class,
            CommandApi.PreviewTested.class,
            CommandApi.TakeIn.class,
            CommandApi.TakePosition.class,
            CommandApi.CaptureReadiness.class,
            CommandApi.EditAreas.class,
            CommandApi.AreaDraft.class,
            CommandApi.EditSpawnExceptions.class,
            CommandApi.SpawnExceptionDraft.class,
            NpcApi.NpcView.class,
            NpcApi.NpcPublication.class,
            eu.nordtal.season.database.npc.Dialogue.Problem.class,
            NpcApi.NpcVersion.class,
            NpcApi.NpcSkinUploaded.class,
            NpcApi.NpcArtworkUploaded.class,
            NpcApi.NpcSkinCopy.class,
            NpcApi.NpcPreview.class,
            NpcTextMeasure.Request.class,
            NpcTextMeasure.Measurement.class,
            NpcMenu.class,
            Announcements.AnnouncementsAsked.class,
            Announcements.AnnouncementList.class,
            Announcements.AnnouncementView.class,
            Announcements.AnnouncementDraft.class,
            Announcements.AnnouncementCreated.class,
            Announcements.AnnouncementTemplateView.class,
            Announcements.AnnouncementTemplateDraft.class,
            Announcements.AnnouncementTemplateCreated.class,
            Announcements.AnnouncementSchedule.class,
            Announcements.AnnouncementTestRequest.class,
            AnnouncementDeliveryApi.AnnouncementSendRequest.class,
            AnnouncementDeliveryApi.AnnouncementCancelRequest.class,
            AnnouncementDeliveryApi.AnnouncementCancelled.class,
            AnnouncementDeliveryApi.AnnouncementRemoval.class,
            AnnouncementDeliveryApi.AnnouncementRemovalDrift.class,
            AnnouncementDeliveryApi.AnnouncementEditRequest.class,
            AnnouncementDeliveryApi.AnnouncementEditConflict.class,
            AnnouncementDeliveryApi.AnnouncementInspectRequest.class,
            AccessApi.Body.class,
            AccessApi.Settled.class,
            AccessApi.CancelledPayment.class,
            Person.class,
            RosterRoutes.PeopleView.class,
            RosterRoutes.PersonDetail.class,
            RosterRoutes.IdentityLookup.class,
            AccessGrant.class,
            PaymentRequest.class,
            PaymentsSlice.class,
            AuditEntry.class,
            JournalPage.class,
            eu.nordtal.season.database.journal.JournalKind.class,
            SecondFactor.Answer.class,
            SecondFactor.KeyRegistered.class,
            WebAuthn.Held.class,
            SecondFactor.KeyRenamed.class,
            SecondFactor.KeyRemoved.class,
            AuthenticatorApp.Enrolment.class,
            AdminApi.Granted.class,
            AdminTree.Revocation.class,
            PackExemptionApi.Exempted.class,
            Settings.PageSettings.class,
            Settings.SystemEnvironment.class,
            GameDataRoutes.GameData.class,
            ConsoleCommands.ConsoleTree.class,
            StackApi.ServiceTable.class,
            StackApi.Host.class,
            StackApi.Schedule.class,
            StackApi.BackupArchive.class,
            AgentWire.BackupSummary.class,
            AgentWire.Plugins.class,
            AgentWire.PluginSearch.class,
            AgentWire.Resolve.class,
            StackApi.RestoreAsked.class,
            StackApi.Confirmation.class,
            StackApi.ConsoleLine.class,
            PluginsForward.RemovalAsked.class,
            AgentWire.PluginFiles.class,
            PluginsForward.PluginFileView.class,
            PluginsForward.PluginFileSaved.class,
            PluginsForward.PluginFileEdit.class,
            SettingsDocument.Location.class,
            SettingsDocument.Document.class,
            // The schema nodes in settings.gen.json and the place fields of the settings kit use its shape.
            SettingsDocument.Entry.class,
            SettingsApi.Saved.class,
            SettingsApi.BatchSaveRequest.class,
            SettingsApi.BatchSaved.class,
            SettingsRefusal.Answer.class,
            AgentWire.Descriptor.class,
            MessagesApi.Texts.class,
            MessagesApi.Saved.class,
            MessagesApi.MessageVersion.class,
            eu.nordtal.season.steward.messages.ContentDependencies.Evaluation.class,
            MessagesApi.Fallback.class,
            MessagesApi.Syntax.class,
            DocumentsApi.DocumentList.class,
            DocumentsApi.DocumentDraft.class,
            DocumentsApi.DocumentDrawing.class,
            DocumentsApi.Uploaded.class,
            DocumentsApi.DocumentVersion.class,
            TranslationBlocksApi.Catalog.class,
            TranslationBlocksApi.AdminBlockDraft.class,
            TranslationBlocksApi.BlockVersion.class,
            MessageCheck.Problem.class,
            TranslationSearch.Hit.class,
            AgentWire.PluginAdded.class,
            Routes.ConsoleSent.class,
            StackApi.NetworkMap.class,
            DestinationRoutes.BackupDestinations.class,
            DestinationRoutes.GoogleStart.class,
            DestinationRoutes.SeriesChoice.class,
            DestinationRoutes.RecoveryDownload.class,
            WorldMapApi.WorldMapStatus.class);

    public static final Map<Class<?>, String> NAMES = Map.ofEntries(
            Map.entry(Metrics.Curve.class, "Metrics"),
            Map.entry(GameDataRoutes.Icons.class, "GameIcons"),
            Map.entry(GameDataRoutes.ServerCatalogue.class, "GameServerCatalogue"),
            Map.entry(MilestonesEditorRead.View.class, "MilestonesEditorView"),
            Map.entry(MilestonesEditorRead.LiveTrack.class, "MilestonesLiveTrack"),
            Map.entry(MilestonesEditorRead.AppliedMilestone.class, "AppliedMilestone"),
            Map.entry(MilestonesEditorRead.AppliedObjective.class, "AppliedObjective"),
            Map.entry(TrackNames.ResolvedName.class, "MilestoneResolvedName"),
            Map.entry(eu.nordtal.season.database.mode.ModeStateStore.Mode.class, "StateMode"),
            Map.entry(eu.nordtal.season.database.mode.ModeStateStore.Container.class, "StateContainer"),
            Map.entry(eu.nordtal.season.steward.pack.PackApi.Build.class, "PackBuild"),
            Map.entry(eu.nordtal.season.steward.pack.PackApi.AttemptView.class, "PackAttempt"),
            Map.entry(eu.nordtal.season.steward.pack.PackApi.PublicationView.class, "PackPublication"),
            Map.entry(eu.nordtal.season.steward.pack.PackApi.InputErrorView.class, "PackInputError"),
            Map.entry(eu.nordtal.season.steward.pack.PackApi.UnresolvedOffer.class, "PackUnresolvedOffer"),
            Map.entry(eu.nordtal.season.steward.pack.PackApi.WatchState.class, "PackWatchState"),
            Map.entry(eu.nordtal.season.steward.pack.PackApi.WatchResolution.class, "PackWatchResolution"),
            Map.entry(eu.nordtal.season.steward.pack.PackApi.RetryAsk.class, "PackRetryAsk"),
            Map.entry(eu.nordtal.season.steward.pack.PackApi.RetryQueued.class, "PackRetryQueued"),
            Map.entry(eu.nordtal.season.steward.pack.PackEligibility.BlockReason.class, "PackBlockReason"),
            Map.entry(eu.nordtal.season.steward.pack.PackEligibility.ActionEligibility.class, "PackActionEligibility"),
            Map.entry(eu.nordtal.season.steward.pack.PackEligibility.RetryEligibility.class, "PackRetryEligibility"),
            Map.entry(eu.nordtal.season.database.pack.PackBuildStore.State.class, "PackBuildState"),
            Map.entry(eu.nordtal.season.database.pack.PackBuildStore.AttemptState.class, "PackAttemptState"),
            Map.entry(eu.nordtal.season.database.pack.PackOfferStore.OfferState.class, "PackOfferState"),
            Map.entry(eu.nordtal.season.database.inbox.StewardRequest.LiveSwap.Source.class, "PackSwapSource"),
            Map.entry(eu.nordtal.season.database.mode.ModeStateStore.Status.class, "StateStatus"),
            Map.entry(CommandTree.Node.class, "CommandNode"),
            Map.entry(eu.nordtal.season.database.game.GameCatalogue.Entry.class, "GameEntry"),
            Map.entry(eu.nordtal.season.database.game.GameCatalogue.Tag.class, "GameTag"),
            Map.entry(AccessGrant.class, "Grant"),
            Map.entry(PaymentRequest.class, "Payment"),
            Map.entry(AlertRoutes.CurrentAlert.class, "Alert"),
            Map.entry(eu.nordtal.season.database.npc.Dialogue.Problem.class, "NpcProblem"),
            Map.entry(eu.nordtal.season.database.alert.Alert.Target.class, "AlertTarget"),
            Map.entry(eu.nordtal.season.database.alert.Alert.Target.Kind.class, "AlertTargetKind"),
            Map.entry(AuditEntry.class, "JournalEntry"),
            Map.entry(JournalPage.Item.class, "JournalItem"),
            Map.entry(eu.nordtal.season.database.journal.JournalSearch.Term.class, "JournalTerm"),
            Map.entry(eu.nordtal.season.database.journal.JournalSearch.Term.Kind.class, "TermKind"),
            Map.entry(Actor.Kind.class, "ActorKind"),
            Map.entry(eu.nordtal.season.database.inbox.BotRequest.DeliveryError.class, "DeliveryError"),
            Map.entry(eu.nordtal.season.database.announce.AnnouncementPost.State.class, "AnnouncementPostState"),
            Map.entry(
                    eu.nordtal.season.database.announce.AnnouncementPost.AttemptResult.class,
                    "AnnouncementAttemptResult"),
            Map.entry(eu.nordtal.season.database.announce.AnnouncementPost.Lock.class, "AnnouncementLock"),
            Map.entry(
                    eu.nordtal.season.database.announce.AnnouncementPost.Consequence.class,
                    "AnnouncementRemovalConsequenceKind"),
            Map.entry(
                    eu.nordtal.season.database.announce.AnnouncementPost.RemovalConsequence.class,
                    "AnnouncementRemovalConsequence"),
            Map.entry(eu.nordtal.season.database.announce.AnnouncementEdit.State.class, "AnnouncementEditState"),
            Map.entry(
                    eu.nordtal.season.database.announce.AnnouncementEdit.ObservedState.class,
                    "AnnouncementObservedState"),
            Map.entry(
                    eu.nordtal.season.database.announce.AnnouncementEdit.UnresolvedEdit.class,
                    "AnnouncementUnresolvedEdit"),
            Map.entry(Updates.Step.class, "RunStep"),
            Map.entry(eu.nordtal.season.database.update.RunStep.Kind.class, "StepKind"),
            Map.entry(eu.nordtal.season.database.update.RunStep.Outcome.class, "StepOutcome"),
            Map.entry(eu.nordtal.season.database.update.RunStep.Reason.class, "StepReason"),
            Map.entry(eu.nordtal.season.database.update.RunStep.Archive.class, "RunArchive"),
            Map.entry(eu.nordtal.season.database.update.RunStep.Change.class, "RunChange"),
            Map.entry(eu.nordtal.season.database.update.RunStep.Move.class, "RunMove"),
            Map.entry(eu.nordtal.season.database.update.RunStep.ImageRemoved.class, "RunImageRemoved"),
            Map.entry(eu.nordtal.season.database.update.RunStep.Offsite.class, "RunOffsite"),
            Map.entry(eu.nordtal.season.database.update.RunStep.Image.class, "ChangeImage"),
            Map.entry(eu.nordtal.season.database.update.RunStep.PruneRule.class, "PruneRule"),
            Map.entry(WebAuthn.Held.class, "KeyHeld"),
            Map.entry(AuthenticatorApp.Enrolment.class, "AuthenticatorEnrolment"),
            Map.entry(AuthenticatorApp.Qr.class, "QrCode"),
            Map.entry(AdminApi.Granted.class, "AdminGranted"),
            Map.entry(AdminTree.Grant.class, "GrantOutcome"),
            Map.entry(AdminTree.Revocation.class, "AdminRevoked"),
            Map.entry(AdminTree.Revocation.Outcome.class, "RevokeOutcome"),
            Map.entry(PackExemptions.Outcome.class, "ExemptionOutcome"),
            Map.entry(StackApi.BackupArchive.class, "Backup"),
            Map.entry(AgentWire.BackupSummary.class, "BackupSummary"),
            Map.entry(AgentWire.OffsiteStatus.class, "OffsiteStatus"),
            Map.entry(AgentWire.ServiceGroup.class, "ServiceGroup"),
            Map.entry(eu.nordtal.season.database.setting.RestartMarkStore.SourceKind.class, "RestartSourceKind"),
            Map.entry(AgentWire.Descriptor.class, "PluginDescriptor"),
            Map.entry(AgentWire.Plugin.class, "ServicePlugin"),
            Map.entry(AgentWire.Plugins.class, "ServicePlugins"),
            Map.entry(AgentWire.Resolve.class, "Available"),
            Map.entry(AgentWire.ResolvedChange.class, "AvailableChange"),
            Map.entry(AgentWire.UpdatePreview.class, "UpdatePreview"),
            Map.entry(eu.nordtal.season.internalapi.agent.UpdatePreviewWire.Coverage.class, "UpdatePreviewCoverage"),
            Map.entry(eu.nordtal.season.internalapi.agent.UpdatePreviewWire.WorkKind.class, "UpdatePreviewWorkKind"),
            Map.entry(
                    eu.nordtal.season.internalapi.agent.UpdatePreviewWire.Disposition.class,
                    "UpdatePreviewDisposition"),
            Map.entry(
                    eu.nordtal.season.internalapi.agent.UpdatePreviewWire.BlockingReason.class,
                    "UpdatePreviewBlockingReason"),
            Map.entry(
                    eu.nordtal.season.internalapi.agent.UpdatePreviewWire.LocalTargetKind.class,
                    "UpdateLocalTargetKind"),
            Map.entry(
                    eu.nordtal.season.internalapi.agent.UpdatePreviewWire.LocalReplacement.class,
                    "UpdateLocalReplacement"),
            Map.entry(eu.nordtal.season.internalapi.agent.UpdatePreviewWire.PreviewItem.class, "UpdatePreviewItem"),
            Map.entry(
                    eu.nordtal.season.internalapi.agent.UpdatePreviewWire.PreviewFinding.class, "UpdatePreviewFinding"),
            Map.entry(
                    eu.nordtal.season.internalapi.agent.UpdatePreviewWire.PreconditionConflictReason.class,
                    "UpdatePreconditionConflictReason"),
            Map.entry(Updates.PreconditionConflict.class, "UpdatePreconditionConflict"),
            Map.entry(eu.nordtal.season.steward.stack.UpdateChecks.CheckAttempt.class, "UpdateCheckAttempt"),
            Map.entry(eu.nordtal.season.steward.stack.UpdateChecks.AttemptStatus.class, "UpdateCheckStatus"),
            Map.entry(eu.nordtal.season.steward.stack.UpdateChecks.StartCheck.class, "UpdateCheckStart"),
            Map.entry(ImageResult.State.class, "ImageState"),
            Map.entry(SettingsDocument.Location.class, "ConfigLocation"),
            Map.entry(SettingsDocument.Document.class, "ConfigDocument"),
            Map.entry(SettingsDocument.EnvOverride.class, "ConfigEnvOverride"),
            Map.entry(SettingsDocument.ChoiceLabels.class, "ConfigChoiceLabels"),
            Map.entry(SettingsApi.Saved.class, "ConfigSaved"),
            Map.entry(SettingsApi.GroupSaveRequest.class, "ConfigGroupSaveRequest"),
            Map.entry(SettingsApi.BatchSaveRequest.class, "ConfigBatchSaveRequest"),
            Map.entry(SettingsApi.BatchSaved.class, "ConfigBatchSaved"),
            Map.entry(SettingsRefusal.Answer.class, "ConfigRefused"),
            Map.entry(SettingRules.Breach.class, "ConfigBreach"),
            Map.entry(DeclaredRule.class, "ConfigRule"),
            Map.entry(SettingsDocument.Entry.class, "ConfigEntry"),
            Map.entry(SettingsDocument.Shape.class, "ConfigShape"),
            Map.entry(SettingsDocument.Choices.class, "ConfigChoices"),
            Map.entry(SettingsDocument.Condition.class, "ConfigCondition"),
            Map.entry(SettingsDocument.Reference.class, "ConfigReference"),
            Map.entry(Refers.To.class, "ReferenceKind"),
            Map.entry(Reloading.class, "ReloadOutcome"),
            Map.entry(Reloading.Status.class, "ReloadStatus"),
            Map.entry(MessagesApi.Texts.class, "MessageTexts"),
            Map.entry(MessagesApi.Text.class, "MessageText"),
            Map.entry(TranslationStatus.LanguageStatus.class, "TranslationLanguageStatus"),
            Map.entry(MessagesApi.Saved.class, "MessageSaveResult"),
            Map.entry(MessagesApi.Fallback.class, "MessageFallback"),
            Map.entry(MessagesApi.FallbackReason.class, "MessageFallbackReason"),
            Map.entry(MessagesApi.PreviewTarget.class, "MessagePreviewTarget"),
            Map.entry(Display.Surface.class, "MessageSurface"),
            Map.entry(MessagesApi.Syntax.class, "MessageSyntax"),
            Map.entry(MessageCheck.Problem.class, "MessageProblem"),
            Map.entry(TranslationSearch.Hit.class, "TranslationHit"),
            Map.entry(TranslationSearch.Kind.class, "TranslationKind"),
            Map.entry(TranslationSearch.Field.class, "TranslationField"),
            Map.entry(Part.class, "DocumentPart"),
            Map.entry(Part.Type.class, "DocumentPartType"),
            Map.entry(Line.class, "DocumentLine"),
            Map.entry(Line.Style.class, "DocumentLineStyle"),
            Map.entry(Item.class, "DocumentItem"),
            Map.entry(Value.class, "DocumentValue"),
            Map.entry(Slot.class, "DocumentSlot"),
            Map.entry(Slot.Type.class, "DocumentSlotType"),
            Map.entry(DocumentSpec.Shape.class, "DocumentShape"),
            Map.entry(DocumentMerge.Adaptation.class, "DocumentAdaptation"),
            Map.entry(DocumentMerge.Change.class, "DocumentChange"),
            Map.entry(DocumentCheck.Problem.class, "DocumentProblem"),
            Map.entry(Declaration.class, "MessageDeclaration"),
            Map.entry(Kind.class, "ValueKind"),
            Map.entry(NpcTextMeasure.Request.class, "NpcTextMeasureRequest"),
            Map.entry(NpcTextMeasure.Measurement.class, "NpcTextMeasurement"),
            Map.entry(NpcTextMeasure.Kind.class, "NpcTextKind"),
            Map.entry(Npc.Place.class, "NpcPlace"),
            Map.entry(NpcSkin.SkinModel.class, "NpcSkinModel"),
            Map.entry(Dialogue.Step.class, "NpcStep"),
            Map.entry(Dialogue.Answer.class, "NpcAnswer"),
            Map.entry(
                    eu.nordtal.season.database.inbox.SmpRequest.SpawnExceptionDraft.Step.class,
                    "SpawnExceptionDraftStep"),
            Map.entry(Updates.Ask.class, "RunAsk"),
            Map.entry(SeasonRoutes.Change.class, "SeasonChangeRequest"),
            Map.entry(AccessApi.Body.class, "AccessRequest"),
            Map.entry(StackApi.Confirmation.class, "RestoreConfirmation"),
            Map.entry(AlertRoutes.PreferenceBody.class, "AlertPreferenceRequest"),
            Map.entry(SecondFactor.Answer.class, "SecondFactorAnswer"),
            Map.entry(eu.nordtal.season.database.inbox.SpawnExceptionBlock.Kind.class, "SpawnExceptionKind"),
            Map.entry(eu.nordtal.season.database.inbox.SpawnExceptionBlock.Facing.class, "SpawnExceptionFacing"));

    private StewardWire() {}
}
