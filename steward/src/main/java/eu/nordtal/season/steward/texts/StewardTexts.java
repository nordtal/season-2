package eu.nordtal.season.steward.texts;

import eu.nordtal.season.common.season.SeasonMode;
import eu.nordtal.season.database.npc.Npc;
import eu.nordtal.season.internalapi.agent.ImageResult;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Display;
import eu.nordtal.season.messages.spec.MessageSpec;
import eu.nordtal.season.messages.spec.MessageSpecs;
import eu.nordtal.season.messages.spec.Name;
import eu.nordtal.season.messages.spec.Shown;
import eu.nordtal.season.messages.spec.TextFormat;
import eu.nordtal.season.messages.value.Example;
import java.time.Duration;
import java.time.Instant;

/** The English texts of Steward, which the browser renders and an admin may override. */
@MessageSpec(value = "steward", format = TextFormat.PLAIN)
@Shown(Display.STEWARD)
public interface StewardTexts {

    /** The shared instance. */
    StewardTexts TEXTS = MessageSpecs.create(StewardTexts.class);

    Steward steward();

    @Name("Steward")
    interface Steward {

        Service service();

        Artifact artifact();

        Image image();

        Answer answer();

        Said said();

        JournalPage journal();

        OperationsPage operations();

        UpdatesPage updates();

        BackupsPage backups();

        Forms form();

        GameTexts game();

        SettingsEditor settings();

        SettingsKit settingsKit();

        LocationTexts location();

        WorldsTexts worlds();

        MessageEditorTexts messageEditor();

        DocumentEditorTexts documentEditor();

        AnnouncementsPage announcements();

        Failures failure();

        NetworkPanel network();

        IdentityCard identity();

        Shell shell();

        NotificationsPanel notifications();

        OverviewPage overview();

        RouterTab router();

        TranslationsPage texts();

        ServicePage servicePage();

        KeysPage keys();

        PeoplePage people();

        PaymentsPage payments();

        NpcsPage npcs();

        ShortcutsTexts shortcuts();

        SystemPage system();

        PendingPage pending();

        AccountPage account();

        TableControls table();

        @Name("Table")
        interface TableControls {

            @Name("Sort by")
            MessageRef sortBy();

            @Name("Sort descending")
            MessageRef sortDescending();

            @Name("Sort ascending")
            MessageRef sortAscending();
        }

        @Name("Service")
        interface Service {

            @Name("Service state")
            MessageRef state(@Arg("state") ServiceWord state);

            @Name("Docker's word")
            MessageRef dockerState(@Arg("state") @Example("restarting") String state);

            @Name("Held down")
            MessageRef heldSince(
                    @Arg("since") @Example("2026-10-23T18:40:00Z") Instant since,
                    @Arg("state") @Example("exited") String state);

            @Name("How a one-shot ended")
            MessageRef exited(
                    @Arg("code") @Example("137") int code, @Arg("at") @Example("2026-10-23T18:40:00Z") Instant at);

            @Name("Failing healthcheck")
            MessageRef unhealthy();

            @Name("No verdict yet")
            MessageRef starting();

            @Name("Started by hand")
            MessageRef byHand();

            @Name("Healthcheck")
            MessageRef health(@Arg("health") @Example("unhealthy") String health);

            @Name("No healthcheck")
            MessageRef noHealth();

            @Name("Healthy tip")
            MessageRef healthyTip();

            @Name("Healthcheck retrying")
            MessageRef healthRetrying();

            @Name("Healthcheck reading expired")
            MessageRef healthExpired();

            @Name("Healthcheck unreadable")
            MessageRef healthUnreadable();

            @Name("Not read yet")
            MessageRef notRead();

            @Name("Service name")
            MessageRef name(@Arg("service") ServiceKnown service);
        }

        @Name("Artifact")
        interface Artifact {

            @Name("Artifact status")
            MessageRef status(@Arg("status") ArtifactStatus status);
        }

        @Name("Image")
        interface Image {

            @Name("Image drift")
            MessageRef drift(@Arg("drift") ImageResult.State drift);

            @Name("Unchecked image explained")
            MessageRef uncheckedTip();

            @Name("Image")
            MessageRef label();

            @Name("Jars built here")
            MessageRef localJars();
        }

        /** The reasons for which Steward refuses a request. */
        @Name("Answer")
        interface Answer {

            @Name("Manual settlement needs an amount and reason")
            MessageRef settleEvidence();

            @Name("No longer an admin")
            MessageRef notAdmin();

            @Name("Already an admin")
            MessageRef alreadyAdmin();

            @Name("Not a Discord server member")
            MessageRef notAMember();

            @Name("Too many grants this hour")
            MessageRef grantsPerHour(@Arg("count") @Example("10") int count);

            @Name("Revoking oneself")
            MessageRef self();

            @Name("Not granted below")
            MessageRef notBelow();

            @Name("Exempt already")
            MessageRef exemptAlready();

            @Name("Enforced already")
            MessageRef enforcedAlready();

            @Name("Nobody by that id")
            MessageRef unknownPerson();

            @Name("No sources")
            MessageRef noSources();

            @Name("No such request")
            MessageRef noRequest(@Arg("request") @Example("42") String request);

            @Name("No such announcement")
            MessageRef noAnnouncement(@Arg("announcement") @Example("7") long announcement);

            @Name("No such announcement template")
            MessageRef noAnnouncementTemplate(@Arg("template") @Example("7") long template);

            @Name("No such bundle")
            MessageRef noBundle(@Arg("bundle") @Example("smp-chat") String bundle);

            @Name("Not the JSON taken")
            MessageRef notJson();

            @Name("Empty body")
            MessageRef empty();

            @Name("Announcement already sent")
            MessageRef announcementSent();

            @Name("Announcement already scheduled")
            MessageRef announcementScheduled();

            @Name("Announcement without a channel")
            MessageRef noAnnouncementChannel();

            @Name("Announcement schedule in the past")
            MessageRef announcementSchedulePast();

            @Name("Announcement cannot be edited on Discord")
            MessageRef announcementNotEditable();

            @Name("Announcement has no approved message in a language")
            MessageRef announcementNotApproved(@Arg("language") @Example("de") String language);

            @Name("Announcement language not configured")
            MessageRef announcementLanguage(@Arg("language") @Example("fr") String language);

            @Name("Announcement language already sending")
            MessageRef announcementSending();

            @Name("Announcement delivery already claimed")
            MessageRef announcementDeliveryStarted();

            @Name("Announcement removal consequences changed")
            MessageRef announcementConsequencesChanged();

            @Name("Announcement edit requires unresolved write acknowledgement")
            MessageRef announcementEditAcknowledgementRequired();

            @Name("Announcement edit targets changed")
            MessageRef announcementEditTargetsChanged();

            @Name("Announcement edit state changed")
            MessageRef announcementEditStateChanged();

            @Name("Announcement deleted in Discord")
            MessageRef announcementDeletedInDiscord();

            @Name("Invalid configuration file")
            MessageRef invalidConfigFile(
                    @Arg("format") @Example("YAML") String format,
                    @Arg("detail") @Example("at line 2, column 1: expected key") String detail);

            @Name("Run cannot be repeated")
            MessageRef cannotRunAgain();

            @Name("Countdown over")
            MessageRef tooLate();

            @Name("Runs cursor stale")
            MessageRef staleRunsCursor();

            @Name("Published resource pack changed")
            MessageRef packChanged();

            @Name("Resource pack cannot be applied now")
            MessageRef packIneligible(@Arg("reason") GameTexts.PackBlockReason reason);

            @Name("Resource pack retry unavailable")
            MessageRef packRetryUnavailable(
                    @Arg("reason") @Example("no-failed-build") GameTexts.PackBlockReason reason);

            @Name("No such pack offer")
            MessageRef noPackOffer(@Arg("offer") @Example("00000000-0000-0000-0000-000000000000") String offer);

            @Name("Game mode switch open")
            MessageRef switchOpen();

            @Name("Switch to the active game mode")
            MessageRef switchToActive(@Arg("mode") SeasonMode mode);

            @Name("Key not held")
            MessageRef keyNotHeld();

            @Name("Key not held lately")
            MessageRef keyNotRecent();

            @Name("No key")
            MessageRef noKey();

            @Name("Ceremony from elsewhere")
            MessageRef ceremonyElsewhere(@Arg("registration") boolean registration);

            @Name("No such key")
            MessageRef noSuchKey();

            @Name("Last factor")
            MessageRef lastFactor();

            @Name("No authenticator")
            MessageRef noAuthenticator();

            @Name("Authenticator there")
            MessageRef authenticatorThere();

            @Name("Authenticator not offered")
            MessageRef authenticatorNotOffered();

            @Name("Code wrong")
            MessageRef codeWrong();

            @Name("Code taken")
            MessageRef codeTaken();

            @Name("Too many codes")
            MessageRef tooManyCodes(@Arg("until") @Example("2026-10-23T18:55:00Z") Instant until);

            @Name("Sign-in not configured")
            MessageRef signInUnconfigured(@Arg("missing") @Example("STEWARD_DISCORD_CLIENT_ID") String missing);

            @Name("Sign-in from elsewhere")
            MessageRef signInElsewhere();

            @Name("Too many sign-in attempts")
            MessageRef tooManySignIns(@Arg("wait") @Example("PT45S") Duration wait);

            @Name("No code")
            MessageRef noCode();

            @Name("Not on the Discord server")
            MessageRef notInGuild();

            @Name("Discord server member without admin access")
            MessageRef notAnAdmin(@Arg("name") @Example("Alex") String name);

            @Name("Discord refused the sign-in")
            MessageRef signInRefused(
                    @Arg("status") @Example("400") int status,
                    @Arg("uri") @Example("https://steward.nordtal.eu/auth/discord") String uri);

            @Name("No access token")
            MessageRef noAccessToken();

            @Name("Discord answered")
            MessageRef discordAnswered(@Arg("status") @Example("429") int status);

            @Name("Discord unreachable")
            MessageRef discordUnreachable(@Arg("error") @Example("Connection refused") String error);

            @Name("Interrupted")
            MessageRef interrupted();

            @Name("Agent not configured")
            MessageRef agentUnconfigured();

            @Name("No such service")
            MessageRef noService(@Arg("service") @Example("smp") String service);

            @Name("No such settings group")
            MessageRef noSettings(
                    @Arg("service") @Example("smp") String service, @Arg("group") @Example("chat") String group);

            @Name("No such setting")
            MessageRef noSetting(
                    @Arg("group") @Example("chat") String group, @Arg("path") @Example("format.join") String path);

            @Name("Settings changed meanwhile")
            MessageRef settingsChanged(
                    @Arg("service") @Example("smp") String service, @Arg("group") @Example("chat") String group);

            @Name("Settings refused by the server")
            MessageRef settingsRefused(
                    @Arg("refusal") @Example("view-distance must be between 2 and 32") String refusal);

            @Name("A secret setting")
            MessageRef secretSetting(@Arg("path") @Example("bank.key") String path);

            @Name("A setting of another type")
            MessageRef notOfType(
                    @Arg("path") @Example("view-distance") String path,
                    @Arg("expected") Expected expected,
                    @Arg("text") @Example("far") String text);

            @Name("No such backup")
            MessageRef noBackup(@Arg("backup") @Example("17") String backup);

            @Name("Backup not finished")
            MessageRef backupUnfinished(@Arg("backup") @Example("nordtal-20261020-0400.dump") String backup);

            @Name("Google Drive not configured")
            MessageRef driveUnconfigured();

            @Name("No such backup account")
            MessageRef noBackupAccount();

            @Name("No such backup series")
            MessageRef noBackupSeries(@Arg("series") @Example("stack") String series);

            @Name("Recovery file already downloaded")
            MessageRef recoveryTaken();

            @Name("Restore not confirmed")
            MessageRef confirmRestore(@Arg("replaces") @Example("smp-world") String replaces);

            @Name("No such message")
            MessageRef noMessage(
                    @Arg("bundle") @Example("steward") String bundle,
                    @Arg("key") @Example("steward.answer.no-bundle") String key);

            @Name("Messages changed meanwhile")
            MessageRef messagesChanged(@Arg("bundle") @Example("smp") String bundle);

            @Name("Override refused")
            MessageRef overrideRefused(
                    @Arg("key") @Example("steward.answer.no-bundle") String key,
                    @Arg("language") @Example("Deutsch") String language,
                    @Arg("problem") @Example("expected , before the cases (at character 14)") String problem);

            @Name("Building block refused")
            MessageRef blockRefused(
                    @Arg("output") @Example("bot/rules") String output,
                    @Arg("problem")
                            @Example("a text block in German: with its examples the text has 4,055 characters, and its"
                                    + " place fits 4,000")
                            String problem);

            @Name("Preview refused")
            MessageRef previewRefused(
                    @Arg("key") @Example("steward.answer.no-bundle") String key,
                    @Arg("language") @Example("Deutsch") String language,
                    @Arg("problem") @Example("expected , before the cases (at character 14)") String problem);

            @Name("Nowhere to preview")
            MessageRef noPreview(@Arg("key") @Example("steward.answer.no-bundle") String key);

            @Name("Draft not drawn")
            MessageRef draftUndrawable(
                    @Arg("document") @Example("rules") String document,
                    @Arg("reason") @Example("an embed holds at most 25 fields") String reason);

            @Name("No such document")
            MessageRef noDocument(
                    @Arg("namespace") @Example("bot") String namespace, @Arg("name") @Example("rules") String name);

            @Name("Document changed meanwhile")
            MessageRef documentChanged(
                    @Arg("namespace") @Example("bot") String namespace, @Arg("name") @Example("rules") String name);

            @Name("Document refused")
            MessageRef documentRefused(
                    @Arg("document") @Example("rules") String document,
                    @Arg("problem") @Example("the title is empty") String problem);

            @Name("Draft not sent")
            MessageRef draftRefused(
                    @Arg("document") @Example("rules") String document,
                    @Arg("problem") @Example("the title is empty") String problem);

            @Name("Draft not a message")
            MessageRef draftNotMessage(@Arg("document") @Example("rules") String document);

            @Name("Image refused")
            MessageRef imageRefused();

            @Name("Image too large")
            MessageRef imageTooLarge(@Arg("most") @Example("8") int most);

            @Name("No player to preview to")
            MessageRef previewUnlinked();

            @Name("Player not in a game")
            MessageRef previewOffline();

            @Name("Player not on the SMP")
            MessageRef takeInOffline();

            @Name("NPC changed meanwhile")
            MessageRef npcChanged(@Arg("name") @Example("Warden Runa") String name);

            @Name("NPC without a name")
            MessageRef npcNameMissing();

            @Name("NPC name too long")
            MessageRef npcNameLong(@Arg("most") @Example("32") int most);

            @Name("NPC without a position")
            MessageRef npcNoPlace();

            @Name("NPC position refused")
            MessageRef npcPlaceRefused();

            @Name("NPC pitch out of range")
            MessageRef npcPitchRange();

            @Name("NPC item unreadable")
            MessageRef npcItemUnreadable(@Arg("slot") Npc.Slot slot);

            @Name("NPC dialogue refused")
            MessageRef npcDialogueRefused(@Arg("problem") @Example("Step work has no German text.") String problem);

            @Name("No such NPC")
            MessageRef noNpc();

            @Name("Skin refused")
            MessageRef skinRefused();

            @Name("No skin to copy")
            MessageRef noSkinToCopy(@Arg("player") @Example("Notch") String player);

            @Name("No such Minecraft account")
            MessageRef noMinecraftAccount(@Arg("player") @Example("Notch") String player);

            @Name("Skin not loaded")
            MessageRef skinUnavailable(@Arg("player") @Example("Notch") String player);

            @Name("No such skin")
            MessageRef noSkin();

            @Name("Portrait picture refused")
            MessageRef artworkRefused(
                    @Arg("smallest") @Example("40") int smallest, @Arg("largest") @Example("1024") int largest);

            @Name("No such portrait picture")
            MessageRef noArtwork();

            @Name("Grant too long")
            MessageRef grantDays(@Arg("most") @Example("365") int most);

            @Name("Play time out of range")
            MessageRef playtimeRange(@Arg("most") @Example("PT2400H") Duration most);

            @Name("Aura out of range")
            MessageRef auraRange(@Arg("most") @Example("10000") int most);

            @Name("Spins out of range")
            MessageRef spinsRange(@Arg("most") @Example("100") int most);

            @Name("Player not linked")
            MessageRef inventoryUnlinked();

            @Name("Inventory held elsewhere")
            MessageRef inventoryHeld();

            @Name("Server did not answer")
            MessageRef serverSilent(@Arg("server") @Example("smp") String server);

            @Name("Admin not on the server")
            MessageRef editorAway(@Arg("server") @Example("smp") String server);

            @Name("Server opened no editor")
            MessageRef editorSilent(@Arg("server") @Example("smp") String server);

            @Name("Web push not configured")
            MessageRef pushUnconfigured();

            @Name("No such push subscription")
            MessageRef noSubscription();

            @Name("Push subscription gone")
            MessageRef subscriptionGone();

            @Name("Push not accepted")
            MessageRef pushNotAccepted();

            @Name("Key name length")
            MessageRef keyName(@Arg("most") @Example("64") int most);

            @Name("Ceremony from an older Steward")
            MessageRef ceremonyStale(@Arg("registration") boolean registration);

            @Name("Browser answer unreadable")
            MessageRef answerUnreadable();

            @Name("Ceremony for another account")
            MessageRef ceremonyOtherAccount(@Arg("registration") boolean registration);

            @Name("Key refused")
            MessageRef keyRefused(
                    @Arg("registration") boolean registration,
                    @Arg("why") @Example("the key is already registered") String why);

            @Name("Key not accepted")
            MessageRef keyNotAccepted();
        }

        /** The messages that Steward shows after an action. */
        @Name("Said")
        interface Said {

            @Name("A setting saved")
            MessageRef setting(
                    @Arg("network") boolean network,
                    @Arg("service") @Example("smp") String service,
                    @Arg("live") boolean live);

            @Name("A setting saved unchecked")
            MessageRef settingUnchecked(@Arg("service") @Example("smp") String service, @Arg("live") boolean live);

            @Name("A message saved")
            MessageRef message();

            @Name("An announcement's line not posted")
            MessageRef notAnnounced(@Arg("language") @Example("Deutsch") String language);

            @Name("An announcement's line not updated in Discord")
            MessageRef notEdited(@Arg("language") @Example("Deutsch") String language);

            @Name("An announcement's line deleted in Discord")
            MessageRef announcementDeleted(@Arg("language") @Example("Deutsch") String language);

            @Name("No Discord server ID")
            MessageRef noGuildId();

            @Name("The channels not published")
            MessageRef channelsNotPublished();

            @Name("Discord channels not listed")
            MessageRef guildNotListed();

            @Name("The roles not published")
            MessageRef rolesNotPublished();

            @Name("Discord roles not listed")
            MessageRef guildRolesNotListed();

            @Name("A service's own words")
            MessageRef words(@Arg("text") @Example("The End opens tonight at eight.") String text);
        }
    }

    /** The type of a setting value. A game's key is a text the settings form checks by its shape. */
    enum Expected {
        INTEGER,
        DECIMAL,
        BOOLEAN,
        KEY
    }

    /** The words of a service's badge and dot: Docker states and health states. */
    enum ServiceWord {
        RUNNING,
        HEALTHY,
        STARTING,
        UNHEALTHY,
        HELD,
        STANDBY,
        RESTING,
        BY_HAND,
        COMPLETED,
        FAILED,
        CREATED,
        RESTARTING,
        REMOVING,
        PAUSED,
        EXITED,
        DEAD
    }

    /** The compose services that go by a name of their own; any other shows its compose name. */
    enum ServiceKnown {
        CADDY,
        PROXY,
        PROXY_STANDBY,
        LIMBO,
        LIMBO_STANDBY,
        SMP,
        HUNGER_GAMES,
        DISCORD_BOT,
        STEWARD,
        STEWARD_AGENT,
        STEWARD_BUNQ,
        POSTGRES,
        PACK_HOST,
        MIGRATE
    }

    /** The status of an artifact in the plan of the agent. */
    enum ArtifactStatus {
        UP_TO_DATE,
        OUTDATED,
        MISSING,
        UNSUPPORTED,
        MOUNT_MISSING,
        UNRESOLVED,
        NOT_IN_RELEASE
    }
}
