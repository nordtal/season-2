package eu.nordtal.season.steward.journal;

import io.javalin.security.RouteRole;

/** Why a changing route writes no journal line of its own; {@code JournaledRoutesTest} names every such route. */
public enum Unjournaled implements RouteRole {

    /** The database writes the line in the transaction of the change, with the admin as actor. */
    IN_THE_CHANGE,

    /** Signing out or ending one's own step-up, as signing in is not journaled either. */
    OWN_SESSION,

    /** The first step of a ceremony, whose second step writes the line. */
    CEREMONY_START,

    /** A text shown to the admin alone. */
    SHOWN_TO_ONESELF,

    /**
     * Something brought in for a draft, an uploaded image or an item taken in from the game, which its save journals.
     */
    SHOWN_ONCE_SAVED,

    /** A draft only the admins see: its send journals what goes out, and a draft deleted unsent reached nobody. */
    DRAFT,

    /** Another try of work a journaled change asked for, which changes nothing that change did not. */
    RETRY,

    /** A service of the stack reports how its own scheduled work went, which no admin asked for. */
    SERVICE_REPORT,

    /** An unmatched endpoint fallback that changes nothing and answers 404. */
    FALLBACK
}
