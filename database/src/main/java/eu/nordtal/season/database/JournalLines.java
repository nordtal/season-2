package eu.nordtal.season.database;

import static eu.nordtal.season.database.AdminTexts.TEXTS;

import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.messages.MessageRef;

/** Renders standalone journal actions and payment bookings. */
final class JournalLines {

    private JournalLines() {}

    static MessageRef withoutDetail(final JournalAction action) {
        return switch (action) {
            case ADMIN_ROOT -> TEXTS.journal().adminRoot();
            case GRANT_ADMIN -> TEXTS.journal().grantAdmin();
            case ENFORCE_PACK -> TEXTS.journal().enforcePack();
            case EXEMPT_PACK -> TEXTS.journal().exemptPack();
            case RESOLVE_PACK_OFFER -> TEXTS.journal().resolvePackOffer();
            case LINK -> TEXTS.journal().link();
            case ADD_AUTHENTICATOR -> TEXTS.journal().addAuthenticator();
            case WEB_PUSH_SUBSCRIBE -> TEXTS.journal().webPushSubscribe();
            case WEB_PUSH_UNSUBSCRIBE -> TEXTS.journal().webPushUnsubscribe();
            case START_GAME -> TEXTS.journal().startGame();
            case LINK_CODES_EXHAUSTED -> TEXTS.journal().linkCodesExhausted();
            default -> TEXTS.journal().action(action);
        };
    }

    static MessageRef settled(final JournalDetail.Settled booking) {
        final var received = booking.received();
        if (booking.note() != null && received != null) {
            return TEXTS.journal().settleWithNote(booking.reference(), received, booking.days(), booking.note());
        }
        return received == null
                ? TEXTS.journal()
                        .settleByHand(booking.reference(), booking.days(), booking.ordered(), booking.donation())
                : TEXTS.journal()
                        .settle(
                                booking.reference(),
                                booking.matched(),
                                booking.days(),
                                booking.ordered(),
                                received,
                                booking.donation());
    }
}
