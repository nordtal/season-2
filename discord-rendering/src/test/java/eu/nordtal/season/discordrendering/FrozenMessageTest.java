package eu.nordtal.season.discordrendering;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.OptionalInt;
import net.dv8tion.jda.api.utils.FileUpload;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import org.junit.jupiter.api.Test;

class FrozenMessageTest {

    @Test
    void openWithMarkerStampsFirstTopLevelComponentAndPreservesUploads() {
        final String payload = """
                {"components":[{"type":10,"content":"Approved text"},{"type":12,"items":[
                    {"media":{"url":"upload://12"}}]}]}""";
        try (MessageCreateData message = FrozenMessage.openWithMarker(
                payload,
                address -> Optional.of(FileUpload.fromData(new byte[] {1}, "stored.png")),
                FrozenMessage.MARKER_BASE + 42)) {
            assertEquals(
                    OptionalInt.of(FrozenMessage.MARKER_BASE + 42), FrozenMessage.markerOf(message.getComponents()));
            assertEquals(
                    FrozenMessage.MARKER_BASE + 42,
                    message.getComponents().getFirst().getUniqueId());
            final String json = message.toData().toString();
            assertTrue(json.contains("\"id\":1000042"), json);
            assertEquals(1, message.getFiles().size());
        }
    }

    @Test
    void openWithMarkerStampsContainerTopLevelComponent() {
        final String payload = """
                {"components":[{"type":17,"components":[{"type":10,"content":"Inside container"}]}]}""";
        try (MessageCreateData message =
                FrozenMessage.openWithMarker(payload, _ -> Optional.empty(), FrozenMessage.MARKER_BASE + 7)) {
            assertEquals(
                    OptionalInt.of(FrozenMessage.MARKER_BASE + 7), FrozenMessage.markerOf(message.getComponents()));
        }
    }

    @Test
    void openRefusesPayloadCarryingReservedMarkerId() {
        final String payload = """
                {"components":[{"type":10,"id":1000005,"content":"Spoofed"}]}""";
        assertThrows(IllegalArgumentException.class, () -> FrozenMessage.open(payload, _ -> Optional.empty()));
        assertThrows(
                IllegalArgumentException.class,
                () -> FrozenMessage.openWithMarker(payload, _ -> Optional.empty(), FrozenMessage.MARKER_BASE + 9));
    }

    @Test
    void openWithMarkerRefusesLegacyContentOnlyAndEmptyComponents() {
        final String legacy = "{\"content\":\"Plain message\"}";
        final String empty = "{\"components\":[]}";
        try (MessageCreateData plain = FrozenMessage.open(legacy, _ -> Optional.empty())) {
            assertEquals("Plain message", plain.getContent());
        }
        assertThrows(
                IllegalArgumentException.class,
                () -> FrozenMessage.openWithMarker(legacy, _ -> Optional.empty(), FrozenMessage.MARKER_BASE + 1));
        assertThrows(
                IllegalArgumentException.class,
                () -> FrozenMessage.openWithMarker(empty, _ -> Optional.empty(), FrozenMessage.MARKER_BASE + 2));
    }
}
