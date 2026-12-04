package eu.nordtal.season.steward.texts;

import eu.nordtal.season.database.access.AccessSource;
import eu.nordtal.season.database.access.MemberState;
import eu.nordtal.season.database.mode.ModeStateStore.Container;
import eu.nordtal.season.database.mode.ModeStateStore.Mode;
import eu.nordtal.season.database.mode.ModeStateStore.Status;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Name;
import eu.nordtal.season.messages.value.Example;
import java.time.Duration;
import java.time.Instant;

/** The texts of the Users page and of the page of one person for access, periods, roles and their changes. */
@Name("People")
public interface PeoplePage {

    @Name("Payment open")
    MessageRef paymentOpen();

    @Name("Link your Minecraft account to edit inventories in game")
    MessageRef editorLinkRequired();

    @Name("Title")
    MessageRef title();

    @Name("Back to users")
    MessageRef back();

    @Name("Details")
    MessageRef details();

    @Name("Item filter")
    MessageRef filterItems();

    @Name("Person column")
    MessageRef person();

    @Name("Access column")
    MessageRef access();

    @Name("Minecraft")
    MessageRef minecraft();

    @Name("Roles column")
    MessageRef roles();

    @Name("Playtime")
    MessageRef playtime();

    @Name("Aura")
    MessageRef aura();

    @Name("Spins")
    MessageRef spins();

    @Name("Last seen column")
    MessageRef lastSeen();

    @Name("Online now")
    MessageRef online();

    @Name("Seen at")
    MessageRef seenAt(@Arg("at") @Example("2026-10-23T16:00:00Z") Instant at);

    @Name("Never seen")
    MessageRef neverSeen();

    @Name("Active until")
    MessageRef activeUntil(@Arg("until") @Example("2026-11-22T00:00:00Z") Instant until);

    @Name("Active access")
    MessageRef active();

    @Name("Exact time tip")
    MessageRef exactTip(@Arg("at") @Example("2026-10-23T16:00:00Z") Instant at);

    @Name("Never")
    MessageRef never();

    @Name("No access")
    MessageRef noAccess();

    @Name("No access tip")
    MessageRef noAccessTip(@Arg("until") @Example("2026-11-22T00:00:00Z") Instant until);

    @Name("Expired")
    MessageRef expired(@Arg("at") @Example("2026-10-01T00:00:00Z") Instant at);

    @Name("Not linked")
    MessageRef notLinked();

    @Name("Not linked tip")
    MessageRef notLinkedTip(@Arg("paid") boolean paid);

    @Name("Filter")
    MessageRef filter();

    @Name("Filter name")
    MessageRef filterName();

    @Name("With access only")
    MessageRef withAccess();

    @Name("Admins")
    MessageRef admins();

    @Name("Supporters")
    MessageRef supporters();

    @Name("Linked only")
    MessageRef onlyLinked();

    @Name("Not linked only")
    MessageRef onlyUnlinked();

    @Name("Nobody")
    MessageRef nobody();

    @Name("No match")
    MessageRef noMatch();

    @Name("Supporter")
    MessageRef supporter();

    @Name("Admin")
    MessageRef admin();

    @Name("Root admin")
    MessageRef rootAdmin();

    @Name("Granted by")
    MessageRef grantedBy(@Arg("name") @Example("Kim") String name);

    @Name("No resource pack")
    MessageRef noPack();

    @Name("No resource pack tip")
    MessageRef noPackTip(@Arg("by") @Example("Kim") String by, @Arg("at") @Example("2026-10-20T09:30:00Z") Instant at);

    @Name("Some admin")
    MessageRef someAdmin();

    @Name("Actions for")
    MessageRef actionsFor(@Arg("name") @Example("Alex") String name);

    @Name("Count")
    MessageRef count(@Arg("count") @Example("120") int count);

    @Name("Range")
    MessageRef range(
            @Arg("from") @Example("1") int from,
            @Arg("to") @Example("50") int to,
            @Arg("total") @Example("120") int total);

    @Name("Previous")
    MessageRef previous();

    @Name("Next")
    MessageRef next();

    @Name("Periods")
    MessageRef periods();

    @Name("Grant")
    MessageRef grant();

    @Name("Revoke")
    MessageRef revoke();

    @Name("Unlink")
    MessageRef unlink();

    @Name("Make admin")
    MessageRef makeAdmin();

    @Name("Revoke admin")
    MessageRef revokeAdmin();

    @Name("Pack action")
    MessageRef pack(@Arg("exempted") boolean exempted);

    @Name("Membership")
    MessageRef member(@Arg("state") MemberState state);

    @Name("Source")
    MessageRef source(@Arg("source") AccessSource source);

    @Name("Revoked")
    MessageRef revoked(@Arg("at") @Example("2026-10-20T09:30:00Z") Instant at);

    @Name("Begins")
    MessageRef begins(@Arg("at") @Example("2026-10-31T18:00:00Z") Instant at);

    @Name("Running")
    MessageRef running();

    @Name("Over")
    MessageRef over();

    @Name("Grant access")
    MessageRef grantAccess();

    @Name("Grant title")
    MessageRef grantTitle(@Arg("name") @Example("Alex") String name);

    @Name("Granted")
    MessageRef granted();

    @Name("Valid until")
    MessageRef validUntil(@Arg("until") @Example("2026-11-22T00:00:00Z") Instant until);

    @Name("Most days")
    MessageRef mostDays(@Arg("most") @Example("365") int most);

    @Name("Play time title")
    MessageRef playtimeTitle();

    @Name("Play time set")
    MessageRef playtimeSet(@Arg("name") @Example("Alex") String name);

    @Name("Play time from")
    MessageRef playtimeFrom(@Arg("time") @Example("PT12H5M") Duration time);

    @Name("Aura title")
    MessageRef auraTitle();

    @Name("Aura set")
    MessageRef auraSet(@Arg("name") @Example("Alex") String name, @Arg("aura") @Example("250") int aura);

    @Name("Spins title")
    MessageRef spinsTitle();

    @Name("Spins set")
    MessageRef spinsSet(@Arg("name") @Example("Alex") String name, @Arg("spins") @Example("3") int spins);

    @Name("Hours")
    MessageRef hours();

    @Name("Minutes")
    MessageRef minutes();

    @Name("Counted")
    MessageRef counted(
            @Arg("counted") @Example("PT1H40M") Duration counted,
            @Arg("becoming") @Example("PT2H") Duration becoming,
            @Arg("usable") boolean usable);

    @Name("Unlink title")
    MessageRef unlinkTitle();

    @Name("Nothing to unlink")
    MessageRef nothingToUnlink();

    @Name("None linked")
    MessageRef noneLinked();

    @Name("Unlinked")
    MessageRef unlinked();

    @Name("Pack title")
    MessageRef packTitle(@Arg("exempted") boolean exempted, @Arg("name") @Example("Alex") String name);

    @Name("Pack changed")
    MessageRef packChanged(@Arg("exempted") boolean exempted);

    @Name("Make admin title")
    MessageRef makeAdminTitle(@Arg("name") @Example("Alex") String name);

    @Name("Revoke admin title")
    MessageRef revokeAdminTitle(@Arg("name") @Example("Alex") String name);

    @Name("Revoke admin note")
    MessageRef revokeAdminNote(@Arg("branch") @Example("1") int branch);

    @Name("No longer admin")
    MessageRef noLongerAdmin();

    @Name("Below too")
    MessageRef belowToo(@Arg("count") @Example("2") int count);

    @Name("Revoke title")
    MessageRef revokeTitle();

    @Name("Revoke note")
    MessageRef revokeNote();

    @Name("Nothing to revoke")
    MessageRef nothingToRevoke();

    @Name("None running")
    MessageRef noneRunning();

    @Name("Revoked for")
    MessageRef revokedFor(@Arg("count") @Example("2") int count);

    @Name("Thrown out")
    MessageRef thrownOut();

    @Name("Guild")
    MessageRef guild();

    @Name("Unknown person")
    MessageRef unknownPerson();

    @Name("No payment request")
    MessageRef noPayment();

    @Name("No journal entry")
    MessageRef noEntry();

    @Name("Linked at")
    MessageRef linkedAt(@Arg("at") @Example("2026-10-01T12:00:00Z") Instant at);

    @Name("Language")
    MessageRef language();

    @Name("Region")
    MessageRef country();

    @Name("Time zone")
    MessageRef timeZone();

    @Name("Not chosen")
    MessageRef notChosen();

    @Name("The network's zone")
    MessageRef networkZone();

    @Name("Last changed")
    MessageRef lastChanged(@Arg("at") @Example("2026-10-21T18:40:00Z") Instant at);

    @Name("No period")
    MessageRef noPeriod();

    @Name("Source column")
    MessageRef sourceColumn();

    @Name("Window")
    MessageRef window();

    @Name("State")
    MessageRef state();

    @Name("Request")
    MessageRef request();

    @Name("Request gone")
    MessageRef requestGone(@Arg("source") AccessSource source);

    @Name("Inventories")
    MessageRef inventories();

    @Name("No inventory")
    MessageRef noInventory();

    @Name("Inventory server")
    MessageRef inventoryServer();

    @Name("Game mode")
    MessageRef mode(@Arg("mode") Mode mode);

    @Name("Inventory status")
    MessageRef inventoryStatus(@Arg("status") Status status, @Arg("server") @Example("smp") String server);

    @Name("Level")
    MessageRef level(@Arg("level") @Example("30") int level);

    @Name("Armour and offhand")
    MessageRef armour();

    /** Empty armour and offhand slot labels in the inventory view. */
    enum ArmourSlot {
        HELMET,
        CHESTPLATE,
        LEGGINGS,
        BOOTS,
        OFFHAND
    }

    @Name("Armour slot")
    MessageRef armourSlot(@Arg("slot") ArmourSlot slot);

    @Name("Main inventory")
    MessageRef mainInventory();

    @Name("Hotbar")
    MessageRef hotbar();

    @Name("Ender chest")
    MessageRef enderChest();

    @Name("Stack")
    MessageRef stack(@Arg("item") @Example("Diamond") String item, @Arg("amount") @Example("16") int amount);

    @Name("Remove stack")
    MessageRef removeStack(@Arg("item") @Example("Diamond") String item, @Arg("amount") @Example("16") int amount);

    @Name("Remove stack loss")
    MessageRef removeStackLoss(@Arg("server") @Example("smp") String server);

    @Name("Stack removed")
    MessageRef stackRemoved(@Arg("item") @Example("Diamond") String item, @Arg("amount") @Example("16") int amount);

    @Name("Edit in the game")
    MessageRef editInGame(@Arg("container") Container container);

    @Name("Editor opened")
    MessageRef editorOpened(@Arg("server") @Example("smp") String server);

    @Name("Editor not opened")
    MessageRef editorNotOpened();

    @Name("Edit playtime")
    MessageRef editPlaytime();

    @Name("Edit aura")
    MessageRef editAura();

    @Name("Edit extra spins")
    MessageRef editSpins();

    @Name("Refresh inventory")
    MessageRef refreshInventory();

    @Name("Inventory refreshed")
    MessageRef inventoryRefreshed(@Arg("server") @Example("smp") String server);

    @Name("Inventory refresh failed")
    MessageRef inventoryRefreshFailed();

    @Name("Stack slot")
    MessageRef stackSlot(@Arg("slot") @Example("0") int slot);

    @Name("Stack amount")
    MessageRef stackAmount(@Arg("amount") @Example("16") int amount);

    @Name("Stack durability")
    MessageRef stackDurability(@Arg("remaining") @Example("1611") int remaining, @Arg("max") @Example("2031") int max);

    @Name("Stack damage")
    MessageRef stackDamage(@Arg("damage") @Example("420") int damage);

    @Name("Stack contents")
    MessageRef stackContents(@Arg("count") @Example("3") int count);

    @Name("Remove stack action")
    MessageRef stackRemove();

    @Name("Copy Discord ID")
    MessageRef copyDiscordId();

    @Name("Discord ID copied")
    MessageRef discordIdCopied();
}
