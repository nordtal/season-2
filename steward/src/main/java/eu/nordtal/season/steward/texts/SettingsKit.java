package eu.nordtal.season.steward.texts;

import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Name;
import eu.nordtal.season.messages.value.Example;

/** The texts of the settings kit and of the dedicated settings topics built on it. */
@Name("Settings kit")
public interface SettingsKit {

    @Name("Next scheduled run preview")
    MessageRef nextRunPreview(@Arg("at") @Example("Oct 20, 2026, 4:00 AM (Europe/Berlin)") String at);

    @Name("Topic gameplay")
    MessageRef topicGameplay();

    @Name("Topic awards")
    MessageRef topicAwards();

    @Name("Topic border")
    MessageRef topicBorder();

    @Name("Topic spawn")
    MessageRef topicSpawn();

    @Name("Topic duels")
    MessageRef topicDuels();

    @Name("Topic milestones")
    MessageRef topicMilestones();

    @Name("Topic wheel")
    MessageRef topicWheel();

    @Name("Topic worlds")
    MessageRef topicWorlds();

    @Name("Topic nametags")
    MessageRef topicNametags();

    @Name("Topic limbo")
    MessageRef topicLimbo();

    @Name("Topic Hunger Games")
    MessageRef topicHungerGames();

    @Name("Topic season")
    MessageRef topicSeason();

    @Name("Topic languages")
    MessageRef topicLanguages();

    @Name("Topic prestige")
    MessageRef topicPrestige();

    @Name("Topic appearance")
    MessageRef topicAppearance();

    @Name("Topic proxy gate")
    MessageRef topicProxyGate();

    @Name("Topic Discord access")
    MessageRef topicDiscordAccess();

    @Name("Topic Discord onboarding")
    MessageRef topicDiscordOnboarding();

    @Name("Topic alerts")
    MessageRef topicAlerts();

    @Name("Topic backup policy")
    MessageRef topicBackupPolicy();

    @Name("Topic Steward web and integrations")
    MessageRef topicStewardWeb();

    @Name("Topic Steward agent and runtime")
    MessageRef topicStewardAgent();

    @Name("Section world")
    MessageRef sectionWorld();

    @Name("Section play")
    MessageRef sectionPlay();

    @Name("Section rewards")
    MessageRef sectionRewards();

    @Name("Section appearance")
    MessageRef sectionAppearance();

    @Name("Section season")
    MessageRef sectionSeason();

    @Name("Section service")
    MessageRef sectionService();

    @Name("Reset")
    MessageRef reset(@Arg("setting") @Example("Top speed") String setting);

    @Name("Unsaved change")
    MessageRef unsavedChange();

    @Name("Saved override")
    MessageRef savedOverride();

    @Name("Saved value")
    MessageRef savedValue(@Arg("value") @Example("24") String value);

    @Name("Default on save")
    MessageRef defaultOnSave();

    @Name("Discard field edit")
    MessageRef discardEdit(@Arg("setting") @Example("Top speed") String setting);

    @Name("Field actions")
    MessageRef fieldActions(@Arg("setting") @Example("Top speed") String setting);

    @Name("Field help")
    MessageRef helpFor(@Arg("setting") @Example("Top speed") String setting);

    @Name("Review conflict")
    MessageRef reviewConflict();

    @Name("Conflict title")
    MessageRef conflictTitle();

    @Name("Conflict note")
    MessageRef conflictNote();

    @Name("Conflict blocks save")
    MessageRef conflictBlocks();

    @Name("Latest saved value")
    MessageRef conflictLatest();

    @Name("Draft value")
    MessageRef conflictDraft();

    @Name("Empty value")
    MessageRef conflictEmpty();

    @Name("Use latest saved")
    MessageRef useLatest();

    @Name("Apply my draft")
    MessageRef applyDraft();

    @Name("Draft applied")
    MessageRef draftApplied();

    @Name("Duplicate list entry")
    MessageRef duplicateEntry();

    @Name("Empty list entry")
    MessageRef emptyEntry();

    @Name("Unfinished list entry")
    MessageRef unfinishedEntry();

    @Name("Restart band")
    MessageRef restartBand(@Arg("service") @Example("SMP") String service);

    @Name("Restart badge")
    MessageRef restartBadge();

    @Name("Live badge")
    MessageRef liveBadge();

    @Name("Scope badge")
    MessageRef scopeBadge(@Arg("scope") @Example("SMP") String scope);

    @Name("Admin permission badge")
    MessageRef permissionAdmin();

    @Name("Admin permission tip")
    MessageRef permissionAdminTip();

    @Name("Security key permission badge")
    MessageRef permissionStepUp();

    @Name("Security key permission tip")
    MessageRef permissionStepUpTip();

    @Name("Mixed security key permission badge")
    MessageRef permissionStepUpMixed();

    @Name("Mixed security key permission tip")
    MessageRef permissionStepUpMixedTip();

    @Name("Provisioning owner badge")
    MessageRef ownerProvisioning();

    @Name("Provisioning owner tip")
    MessageRef ownerProvisioningTip();

    @Name("Repository owner badge")
    MessageRef ownerRepository();

    @Name("Repository owner tip")
    MessageRef ownerRepositoryTip();

    @Name("Unit chunks")
    MessageRef unitChunks();

    @Name("Not published")
    MessageRef notPublished(@Arg("service") @Example("SMP") String service);

    @Name("Duplicate")
    MessageRef duplicate(@Arg("name") @Example("Spawn") String name);

    @Name("Position")
    MessageRef position();

    @Name("Row actions")
    MessageRef rowActions();

    @Name("Plan view")
    MessageRef planView();

    @Name("Plan zoom in")
    MessageRef planZoomIn();

    @Name("Plan zoom out")
    MessageRef planZoomOut();

    @Name("Plan fit")
    MessageRef planFit();

    @Name("Plan corner")
    MessageRef planCorner(
            @Arg("index") @Example("2") int index,
            @Arg("area") @Example("Spawn") String area,
            @Arg("x") @Example("120") int x,
            @Arg("z") @Example("-340") int z);

    @Name("Plan expand")
    MessageRef planExpand();

    @Name("Plan close")
    MessageRef planClose();

    @Name("Plan close hint")
    MessageRef planCloseHint();

    @Name("Plan select area hint")
    MessageRef planSelectAreaHint();

    @Name("Plan select area map hint")
    MessageRef planSelectAreaMapHint();

    @Name("Plan layers")
    MessageRef planLayers();

    @Name("Plan layer saved")
    MessageRef planLayerSaved();

    @Name("Plan layer start border")
    MessageRef planLayerStartBorder();

    @Name("Plan layer spawn point")
    MessageRef planLayerSpawnPoint();

    @Name("Plan layer protected areas")
    MessageRef planLayerProtectedAreas();

    @Name("Plan layer spawn exceptions")
    MessageRef planLayerSpawnExceptions();

    @Name("Plan layer failed")
    MessageRef planLayerFailed(@Arg("layer") @Example("Protected areas") String layer);

    @Name("Plan start border hint")
    MessageRef planStartBorderHint(
            @Arg("diameter") @Example("1000") int diameter,
            @Arg("x") @Example("0") int x,
            @Arg("z") @Example("0") int z);

    @Name("Plan terrain from")
    MessageRef planTerrainFrom(@Arg("date") @Example("13 Nov, 05:48") String date);

    @Name("Plan terrain pending")
    MessageRef planTerrainPending();

    @Name("Plan terrain failed")
    MessageRef planTerrainFailed();

    @Name("Plan terrain unavailable")
    MessageRef planTerrainUnavailable();

    @Name("Plan terrain retry")
    MessageRef planTerrainRetry();

    @Name("Plan exception stack")
    MessageRef planExceptionStack(
            @Arg("count") @Example("2") int count, @Arg("x") @Example("10") int x, @Arg("z") @Example("20") int z);

    @Name("Plan exception at")
    MessageRef planExceptionAt(@Arg("label") @Example("Front door") String label, @Arg("y") @Example("64") int y);

    @Name("Plan world draft dot")
    MessageRef planWorldDraftDot(@Arg("world") @Example("nordtal") String world);

    @Name("Corner revert")
    MessageRef cornerRevert(
            @Arg("index") @Example("2") int index,
            @Arg("axis") @Example("X") String axis,
            @Arg("value") @Example("3920") String value);

    @Name("Corner moved")
    MessageRef cornerMoved();

    @Name("Corner was")
    MessageRef cornerWas(@Arg("index") @Example("2") int index);

    @Name("Corner restore")
    MessageRef cornerRestore(@Arg("index") @Example("3") int index);

    @Name("Corner new")
    MessageRef cornerNew(@Arg("index") @Example("4") int index);

    @Name("Corner revert area")
    MessageRef cornerRevertArea();

    @Name("Border wall prefix")
    MessageRef borderWallPrefix();

    @Name("Unit aura")
    MessageRef unitAura();

    @Name("Unit hours")
    MessageRef unitHours(@Arg("count") @Example("24") int count);

    @Name("Unit blocks")
    MessageRef unitBlocks();

    @Name("Unit blocks per second")
    MessageRef unitBlocksPerSecond();

    @Name("Unit blocks per hour")
    MessageRef unitBlocksPerHour();

    @Name("Unit blocks per second squared")
    MessageRef unitBlocksPerSecondSquared();

    @Name("Numbered wheel block")
    MessageRef wheelBlockNumbered(@Arg("index") @Example("2") int index);

    @Name("Add a wheel block")
    MessageRef wheelAddBlock();

    @Name("Suggestions label")
    MessageRef suggestions();

    @Name("Add a suggestion")
    MessageRef addSuggestion(@Arg("name") @Example("farmworld") String name);

    @Name("Chip removed announcement")
    MessageRef chipRemoved(@Arg("name") @Example("farmworld") String name);

    @Name("Loading options")
    MessageRef loadingOptions();

    @Name("Unit degrees")
    MessageRef unitDegrees();

    @Name("Unit euros")
    MessageRef unitEuros();

    @Name("Prestige hours")
    MessageRef prestigeHours();

    @Name("Prestige colour")
    MessageRef prestigeColour();

    @Name("Gameplay deaths")
    MessageRef gameplayDeaths();

    @Name("Gameplay rails")
    MessageRef gameplayRails();

    @Name("Gameplay tunnel miner")
    MessageRef gameplayTunnelMiner();

    @Name("Gameplay set station")
    MessageRef gameplaySetStation();

    @Name("Gameplay add board")
    MessageRef gameplayAddBoard();

    @Name("Gameplay no boards")
    MessageRef gameplayNoBoards();

    @Name("Gameplay board at")
    MessageRef gameplayBoardAt(
            @Arg("world") @Example("nordtal") String world,
            @Arg("x") @Example("120") double x,
            @Arg("y") @Example("64") double y,
            @Arg("z") @Example("-340") double z);

    @Name("Border vanilla")
    MessageRef borderVanilla();

    @Name("Border plan")
    MessageRef borderPlan(@Arg("world") @Example("nordtal") String world);

    @Name("Border add world")
    MessageRef borderAddWorld();

    @Name("Border no worlds")
    MessageRef borderNoWorlds();

    @Name("Border add area")
    MessageRef borderAddArea();

    @Name("Border corners")
    MessageRef borderCorners(@Arg("count") @Example("4") int count);

    @Name("Border no corners")
    MessageRef borderNoCorners();

    @Name("Border add corners")
    MessageRef borderAddCorners();

    @Name("Border corner axis")
    MessageRef borderCornerAxis(@Arg("index") @Example("2") int index, @Arg("axis") @Example("X") String axis);

    @Name("Unit days")
    MessageRef unitDays(@Arg("count") @Example("7") int count);

    @Name("Unit weeks")
    MessageRef unitWeeks(@Arg("count") @Example("4") int count);

    @Name("Unit months")
    MessageRef unitMonths(@Arg("count") @Example("3") int count);

    @Name("Unit minutes")
    MessageRef unitMinutes();

    @Name("Unit seconds")
    MessageRef unitSeconds();

    @Name("Unit ticks")
    MessageRef unitTicks();

    @Name("Unit percent")
    MessageRef unitPercent();

    @Name("Alerts thresholds")
    MessageRef alertsThresholds();

    @Name("Appearance colours")
    MessageRef appearanceColours();

    @Name("Appearance sounds")
    MessageRef appearanceSounds();

    @Name("Backup schedule")
    MessageRef backupSchedule();

    @Name("Backup schedule no day")
    MessageRef backupScheduleNoDay();

    @Name("Backup retention")
    MessageRef backupRetention();

    @Name("Backup storage")
    MessageRef backupStorage();

    @Name("Discord roles")
    MessageRef discordRoles();

    @Name("Discord role server")
    MessageRef discordRoleServer(@Arg("id") @Example("100000000000000001") String id);

    @Name("Discord roles last observed")
    MessageRef discordRoleObserved(@Arg("time") @Example("Dec 5, 2026, 9:15 AM") String time);

    @Name("Pick a legacy Discord role again")
    MessageRef discordRolePickAgain();

    @Name("Discord role is missing")
    MessageRef discordRoleMissing();

    @Name("Discord role cannot be assigned")
    MessageRef discordRoleUnassignable();

    @Name("Discord timers")
    MessageRef discordTimers();

    @Name("Discord bind")
    MessageRef discordBind(@Arg("language") @Example("English") String language);

    @Name("Discord not set up")
    MessageRef discordNotSetUp();

    @Name("Discord not set up note")
    MessageRef discordNotSetUpNote(@Arg("language") @Example("Deutsch") String language);

    @Name("Discord extra language")
    MessageRef discordExtraLanguage(@Arg("language") @Example("Français") String language);

    @Name("Discord onboarding channels")
    MessageRef discordOnboardingChannels();

    @Name("Discord no countries")
    MessageRef discordNoCountries();

    @Name("Discord country fallback")
    MessageRef discordCountryFallback();

    @Name("Discord country numbered")
    MessageRef discordCountryNumbered(@Arg("index") @Example("1") int index);

    @Name("Duels areas")
    MessageRef duelsAreas();

    @Name("Duels plan")
    MessageRef duelsPlan();

    @Name("Duels spots")
    MessageRef duelsSpots();

    @Name("Duels negotiation numbered")
    MessageRef duelsNegotiationNumbered(@Arg("index") @Example("1") int index);

    @Name("Duels arena numbered")
    MessageRef duelsArenaNumbered(@Arg("index") @Example("1") int index);

    @Name("Duels items count")
    MessageRef duelsItemsCount(@Arg("count") @Example("4") int count);

    @Name("Hunger Games round")
    MessageRef hgRound();

    @Name("Hunger Games no loot")
    MessageRef hgNoLoot();

    @Name("Hunger Games loot point")
    MessageRef hgLootPoint();

    @Name("Hunger Games tier numbered")
    MessageRef hgTierNumbered(@Arg("index") @Example("1") int index);

    @Name("Hunger Games distances")
    MessageRef hgDistances();

    @Name("English default")
    MessageRef englishDefault();

    @Name("Onboarding language choice")
    MessageRef onboardingLanguageChoice();

    @Name("Languages unbound")
    MessageRef languagesUnbound();

    @Name("Languages unbound note")
    MessageRef languagesUnboundNote(@Arg("languages") @Example("de, fr") String languages);

    @Name("Languages open access")
    MessageRef languagesOpenAccess();

    @Name("Limbo world")
    MessageRef limboWorld();

    @Name("Milestones empty")
    MessageRef milestonesEmpty();

    @Name("Milestones fallback")
    MessageRef milestonesFallback();

    @Name("Milestones numbered")
    MessageRef milestonesNumbered(@Arg("index") @Example("1") int index);

    @Name("Milestones missing border")
    MessageRef milestonesMissingBorder(@Arg("world") @Example("nordtal") String world);

    @Name("Milestones add border area")
    MessageRef milestonesAddBorderRegion(@Arg("world") @Example("nordtal") String world);

    @Name("Milestones no border areas")
    MessageRef milestonesNoBorderPolygons(@Arg("world") @Example("nordtal") String world);

    @Name("Milestones all border areas")
    MessageRef milestonesAllBorderPolygons(@Arg("world") @Example("nordtal") String world);

    @Name("Milestones objective numbered")
    MessageRef milestonesObjectiveNumbered(@Arg("index") @Example("1") int index);

    @Name("Milestones remove reward")
    MessageRef milestonesRemoveReward();

    @Name("Nametags visibility")
    MessageRef nametagsVisibility();

    @Name("Nametags appearance")
    MessageRef nametagsAppearance();

    @Name("Prestige admin badge")
    MessageRef prestigeAdminBadge();

    @Name("Prestige tiers")
    MessageRef prestigeTiers();

    @Name("Prices no tiers")
    MessageRef pricesNoTiers();

    @Name("Prices donations")
    MessageRef pricesDonations();

    @Name("Proxy gate")
    MessageRef proxyGate();

    @Name("Proxy queue")
    MessageRef proxyQueue();

    @Name("Proxy pack")
    MessageRef proxyPack();

    @Name("Season section")
    MessageRef seasonSection();

    @Name("Season players")
    MessageRef seasonPlayers();

    @Name("Spawn marker")
    MessageRef spawnMarker();

    @Name("Spawn exception fallback")
    MessageRef spawnExceptionFallback();

    @Name("Steward updates")
    MessageRef stewardUpdates();

    @Name("Steward updates no day")
    MessageRef stewardUpdatesNoDay();

    @Name("Steward updates time placeholder")
    MessageRef stewardUpdatesAtPlaceholder();

    @Name("Steward updates disabled")
    MessageRef stewardUpdatesDisabled();

    @Name("Steward web and security keys")
    MessageRef stewardWebKeys();

    @Name("Steward Discord sign-in")
    MessageRef stewardDiscord();

    @Name("Steward Web Push")
    MessageRef stewardWebPush();

    @Name("Steward Google Drive backups")
    MessageRef stewardGoogleDrive();

    @Name("Steward avatars")
    MessageRef stewardAvatars();

    @Name("Steward agent")
    MessageRef stewardAgent();

    @Name("Steward runtime")
    MessageRef stewardRuntime();

    @Name("Wheel no blocks")
    MessageRef wheelNoBlocks();

    @Name("Wheel no prizes")
    MessageRef wheelNoPrizes();

    @Name("Wheel new prize")
    MessageRef wheelNewPrize();

    @Name("Wheel prize fallback")
    MessageRef wheelPrizeFallback();

    @Name("bunq polling")
    MessageRef bunqPolling();

    @Name("Environment")
    MessageRef environment();

    @Name("Environment port")
    MessageRef environmentPort();

    @Name("Environment agent")
    MessageRef environmentAgent();

    @Name("Environment bunq")
    MessageRef environmentBunq();

    @Name("Secret Discord client")
    MessageRef secretDiscordClient();

    @Name("Secret authenticator")
    MessageRef secretAuthenticator();

    @Name("Secret backup")
    MessageRef secretBackup();

    @Name("Secret Plane backup")
    MessageRef secretPlaneBackup();

    @Name("Secret Google Drive")
    MessageRef secretGoogleDrive();

    @Name("Secret Web Push")
    MessageRef secretWebPush();

    @Name("Secret agent")
    MessageRef secretAgent();

    @Name("Secret bunq")
    MessageRef secretBunq();

    @Name("Secret configured")
    MessageRef secretConfigured();

    @Name("Secret not set")
    MessageRef secretNotSet();

    @Name("Backup schedule disabled")
    MessageRef backupScheduleDisabled();

    @Name("Weekly retention off")
    MessageRef backupRetentionWeeklyOff();

    @Name("Monthly retention off")
    MessageRef backupRetentionMonthlyOff();

    @Name("Duel kit German name fallback")
    MessageRef duelKitGermanFallback();

    @Name("Duel kits count and limit")
    MessageRef duelKitsLimit(@Arg("count") @Example("2") int count, @Arg("most") @Example("4") int most);

    @Name("Duel exit overlaps negotiation area")
    MessageRef duelsExitOverlap(@Arg("area") @Example("Lobby") String area);

    @Name("Minimum corners validation")
    MessageRef cornersMinimum();

    @Name("Supported languages")
    MessageRef languagesSupported();

    @Name("Legacy languages")
    MessageRef languagesLegacy();

    @Name("Regions using legacy language")
    MessageRef languagesLegacyRegions(@Arg("regions") @Example("France") String regions);

    @Name("Remove legacy language title")
    MessageRef languagesLegacyRemoveTitle(@Arg("language") @Example("Français") String language);

    @Name("Remove legacy language with dependent regions")
    MessageRef languagesLegacyRemoveBody(@Arg("language") @Example("Français") String language);

    @Name("Remove unused legacy language")
    MessageRef languagesLegacyRemoveBodyUnused(@Arg("language") @Example("Français") String language);

    @Name("Open Discord onboarding")
    MessageRef languagesOpenOnboarding();

    @Name("Discord language picker emoji preview")
    MessageRef discordEmojiPreview();
}
