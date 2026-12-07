package eu.nordtal.season.steward.texts;

import eu.nordtal.season.internalapi.agent.AgentWire.PluginGroup;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Name;
import eu.nordtal.season.messages.value.Example;
import java.time.Instant;

/** The texts of the service page for its head, the console, Recreate and the plugins. */
@Name("Service page")
public interface ServicePage {

    @Name("Service incident")
    MessageRef incident();

    @Name("Last failed run")
    MessageRef lastFailedRun();

    @Name("Recent diagnostic output")
    MessageRef diagnosticTail();

    @Name("No diagnostic output available")
    MessageRef diagnosticUnavailable();

    @Name("Roll back")
    MessageRef rollback();

    @Name("Rollback warning")
    MessageRef rollbackWarning(@Arg("service") @Example("SMP") String service);

    @Name("Console")
    MessageRef console();

    @Name("Settings")
    MessageRef settings();

    @Name("Plugins")
    MessageRef plugins();

    @Name("More actions")
    MessageRef moreActions();

    @Name("CPU")
    MessageRef cpu();

    @Name("RAM")
    MessageRef ram();

    @Name("Disk")
    MessageRef disk();

    @Name("A one-shot's last run")
    MessageRef lastRun();

    @Name("A one-shot's exit code")
    MessageRef exitCode();

    @Name("How far back the curves reach")
    MessageRef range();

    @Name("A curve's reading at a moment")
    MessageRef reading(
            @Arg("metric") @Example("CPU 12 %") String metric, @Arg("at") @Example("2026-10-23T18:40:00Z") Instant at);

    @Name("Find")
    MessageRef find();

    @Name("Find in the console")
    MessageRef findIn();

    @Name("Find matches")
    MessageRef matches(@Arg("count") @Example("3") int count);

    @Name("Log region")
    MessageRef log();

    @Name("Lines")
    MessageRef lines();

    @Name("Line count")
    MessageRef lineCount(@Arg("lines") @Example("200") int lines);

    @Name("Download")
    MessageRef download();

    @Name("Going offline")
    MessageRef goingOffline();

    @Name("Offline")
    MessageRef offline();

    @Name("Log unreachable")
    MessageRef logUnreachable();

    @Name("Waiting for the log")
    MessageRef waitingForLog();

    @Name("Newest")
    MessageRef newest();

    @Name("Nothing older")
    MessageRef nothingOlder();

    @Name("Stopped log")
    MessageRef stoppedLog();

    @Name("Anchor evicted")
    MessageRef anchorEvicted();

    @Name("Log history restarted")
    MessageRef logGap();

    @Name("No matching log lines")
    MessageRef noLogMatches();

    @Name("Console session ended")
    MessageRef sessionEnded();

    @Name("Show charts")
    MessageRef charts();

    @Name("Hide charts")
    MessageRef hideCharts();

    @Name("No chart readings")
    MessageRef noReadings();

    @Name("Send a line")
    MessageRef sendLine();

    @Name("Commands")
    MessageRef commands();

    @Name("Send")
    MessageRef send();

    @Name("Not sent")
    MessageRef notSent();

    @Name("Recreate a service")
    MessageRef recreateService(@Arg("service") @Example("smp") String service);

    @Name("Recreate title")
    MessageRef recreateTitle(@Arg("service") @Example("smp") String service);

    @Name("Restart pending")
    MessageRef restartPending();

    @Name("Restart pending detail")
    MessageRef restartPendingDetail(@Arg("service") @Example("SMP") String service);

    @Name("Apply and restart")
    MessageRef applyAndRestart();

    @Name("Agent silent")
    MessageRef agentSilent();

    @Name("Agent unknown")
    MessageRef agentUnknown();

    @Name("Agent not yet")
    MessageRef agentNotYet();

    @Name("Resting, start first")
    MessageRef restingFirst();

    @Name("Add plugin")
    MessageRef addPlugin();

    @Name("Config file")
    MessageRef configFile();

    @Name("Config files")
    MessageRef configFiles();

    @Name("Config files for a plugin")
    MessageRef configFilesFor(@Arg("plugin") @Example("LuckPerms") String plugin);

    @Name("Config file for a plugin")
    MessageRef configFileFor(
            @Arg("plugin") @Example("Chunky") String plugin, @Arg("file") @Example("config.yml") String file);

    @Name("Check for updates")
    MessageRef checkUpdates();

    @Name("Uncheckable")
    MessageRef uncheckable(@Arg("error") @Example("GitHub did not answer") String error);

    @Name("No volume")
    MessageRef noVolume();

    @Name("Nothing installed")
    MessageRef nothingInstalled();

    @Name("Plugin group")
    MessageRef group(@Arg("group") PluginGroup group);

    @Name("Not installed")
    MessageRef notInstalled();

    @Name("No build")
    MessageRef noBuild();

    @Name("No build for")
    MessageRef noBuildFor(@Arg("version") @Example("1.21.10") String version);

    @Name("Held back")
    MessageRef heldBack();

    @Name("Held down")
    MessageRef heldDown();

    @Name("Replaces local build")
    MessageRef localBuildReplace();

    @Name("Last checked")
    MessageRef lastChecked(@Arg("when") @Example("5 minutes ago") String when);

    @Name("Update available")
    MessageRef updateAvailable();

    @Name("Plugin update available")
    MessageRef pluginUpdateAvailable();

    @Name("Installed by")
    MessageRef installedBy(@Arg("release") @Example("0.57.0") String release);

    @Name("Jar version")
    MessageRef jarVersion(@Arg("version") @Example("1.4.0") String version);

    @Name("Release version")
    MessageRef releaseVersion(@Arg("release") @Example("0.57.0") String release);

    @Name("Remove a plugin")
    MessageRef removePlugin(@Arg("name") @Example("Chunky") String name);

    @Name("Remove title")
    MessageRef removeTitle(@Arg("name") @Example("Chunky") String name);

    @Name("Not yet installed")
    MessageRef notYetInstalled();

    @Name("Remove the jar")
    MessageRef removeJar(@Arg("jar") @Example("Chunky-1.4.40.jar") String jar);

    @Name("Remove the jar and folder")
    MessageRef removeJarAndFolder(
            @Arg("jar") @Example("Chunky-1.4.40.jar") String jar, @Arg("folder") @Example("Chunky") String folder);

    @Name("The jar")
    MessageRef theJar();

    @Name("Search Modrinth")
    MessageRef searchModrinth();

    @Name("Search placeholder")
    MessageRef searchPlaceholder();

    @Name("Nothing found")
    MessageRef nothingFound();

    @Name("Nothing on")
    MessageRef nothingOn(
            @Arg("loader") @Example("paper") String loader, @Arg("version") @Example("1.21.10") String version);

    @Name("Provided by Nordtal")
    MessageRef given();

    @Name("Added")
    MessageRef added();

    @Name("Install")
    MessageRef install(@Arg("title") @Example("Chunky") String title);

    @Name("Plugin added")
    MessageRef pluginAdded(@Arg("title") @Example("Chunky") String title);

    @Name("Arrives")
    MessageRef arrives(@Arg("file") @Example("Chunky-1.4.40.jar") String file);

    @Name("Not added")
    MessageRef notAdded();

    @Name("On Modrinth")
    MessageRef onModrinth(@Arg("title") @Example("Chunky") String title);

    @Name("Service not in stack")
    MessageRef notInStack(@Arg("service") @Example("Discord Bot") String service);

    @Name("Service not in stack detail")
    MessageRef notInStackDetail();

    @Name("Back to Overview")
    MessageRef backToOverview();
}
