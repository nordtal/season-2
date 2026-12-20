package eu.nordtal.season.steward.texts;

import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Name;
import eu.nordtal.season.messages.value.Example;

/** The texts of the System page: infrastructure services, Steward settings, settings index and pending review. */
@Name("System page")
public interface SystemPage {

    @Name("Infrastructure tab")
    MessageRef services();

    @Name("Steward settings tab")
    MessageRef settings();

    @Name("Settings index tab")
    MessageRef index();

    @Name("Pending review tab")
    MessageRef pending();

    @Name("Service column")
    MessageRef service();

    @Name("Settings index search")
    MessageRef indexSearch();

    @Name("Settings index service filter")
    MessageRef indexServiceFilter();

    @Name("Settings index all services")
    MessageRef indexAllServices();

    @Name("Settings index owner filter")
    MessageRef indexOwnerFilter();

    @Name("Settings index all owners")
    MessageRef indexAllOwners();

    @Name("Settings index Steward owner")
    MessageRef indexOwnerSteward();

    @Name("Settings index state filter")
    MessageRef indexStateFilter();

    @Name("Settings index all states")
    MessageRef indexStateAll();

    @Name("Settings index all states compact")
    MessageRef indexStateAllCompact();

    @Name("Settings index changed state")
    MessageRef indexStateChanged();

    @Name("Settings index draft state")
    MessageRef indexStateDraft();

    @Name("Settings index restart state")
    MessageRef indexStateRestart();

    @Name("Settings index view switcher")
    MessageRef indexViewLabel();

    @Name("Settings index homes view")
    MessageRef indexViewTopics();

    @Name("Settings index fields view")
    MessageRef indexViewFields();

    @Name("Settings index environment variable")
    MessageRef indexEnvVar(@Arg("variable") @Example("SMP_VIEW_DISTANCE") String variable);

    @Name("Settings index draft badge")
    MessageRef indexDraftBadge();

    @Name("Settings index field count")
    MessageRef indexFieldCount(@Arg("count") @Example("12") int count);

    @Name("Settings index empty")
    MessageRef indexEmpty();
}
