package eu.nordtal.season.discordbot.access.discord;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.alert.Alert;
import eu.nordtal.season.database.audit.AuditLine;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.discordbot.StoredDocumentsStandIn;
import eu.nordtal.season.discordrendering.DocumentRenderer;
import eu.nordtal.season.messages.document.DocumentSpec;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.dv8tion.jda.api.components.label.Label;
import net.dv8tion.jda.api.components.textinput.TextInput;
import net.dv8tion.jda.api.components.textinput.TextInputStyle;
import net.dv8tion.jda.api.interactions.DiscordLocale;
import net.dv8tion.jda.api.modals.Modal;
import net.dv8tion.jda.api.utils.messages.MessageEditData;
import org.junit.jupiter.api.Test;

/** Only the texts of the modal come from its document. */
class LinkFlowTest {

    private static final DocumentRenderer RENDERER = StoredDocumentsStandIn.renderer();

    @Test
    void theCodeModalIsTitledAndLabelledByItsTextsAroundTheFieldTheCodeBuilds() {
        final Modal modal = RENDERER.modal(
                LinkFlow.CODE,
                "link-modal",
                new DocumentSpec.None(),
                Map.of(
                        "code",
                        new DocumentRenderer.FilledInput(placeholder -> TextInput.create("code", TextInputStyle.SHORT)
                                .setPlaceholder(placeholder)
                                .build())),
                Locale.ENGLISH);
        final Label label = (Label) modal.getComponents().getFirst();

        assertAll(
                () -> assertEquals("Link your Minecraft account", modal.getTitle()),
                () -> assertEquals("link-modal", modal.getId()),
                () -> assertEquals("Code", label.getLabel()),
                () -> assertEquals(
                        "Code shown when you join",
                        label.getChild().asTextInput().getPlaceHolder()));
    }

    @Test
    void unlinkFailureAlertsAndEditsOriginalReplyInsteadOfHanging() {
        final List<AuditLine> audits = new ArrayList<>();
        final List<Alert> alerts = new ArrayList<>();
        final List<MessageEditData> edits = new ArrayList<>();

        LinkFlow.runUnlink(
                DiscordId.of("100000000000000001"),
                () -> {
                    throw new IllegalStateException("locale lookup failed");
                },
                DiscordLocale.ENGLISH_US,
                Optional::empty,
                () -> {
                    throw new IllegalStateException("database unreachable");
                },
                audits::add,
                alerts::add,
                RENDERER,
                edits::add);

        assertEquals(List.of(), audits);
        assertEquals(1, alerts.size());
        assertEquals(JournalAction.LINK_FAILED, alerts.getFirst().action());
        assertEquals(1, edits.size());
        assertFalse(edits.getFirst().toData().toString().isBlank());
    }
}
