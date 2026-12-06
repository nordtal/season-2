package eu.nordtal.season.database;

import static eu.nordtal.season.database.AdminTexts.TEXTS;
import static eu.nordtal.season.database.JournalRows.row;

import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.messages.document.Line;
import eu.nordtal.season.messages.document.Part;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jdbi.v3.core.Handle;
import org.jspecify.annotations.Nullable;

/** Journal details for announcement sends, removals and duplicate message cleanups. */
public final class AnnouncementDetail {

    /** Fallback title when an announcement document holds no readable text line. */
    public static final String UNTITLED = "Untitled announcement";

    private static final Pattern MARKDOWN_MARKS = Pattern.compile("[*_~`#>]");

    private AnnouncementDetail() {}

    /** Returns the first non-empty English line of {@code document} without Markdown marks, or {@link #UNTITLED}. */
    public static String titleOf(final @Nullable Document document) {
        if (document == null) {
            return UNTITLED;
        }
        for (final Part part : document.allParts()) {
            for (final Line line : part.allLines()) {
                final List<String> versions = line.text().versions(Locales.DEFAULT_TAG);
                final String raw = String.join(" ", versions).trim();
                if (!raw.isEmpty()) {
                    final String plain =
                            MARKDOWN_MARKS.matcher(raw).replaceAll("").trim();
                    if (!plain.isEmpty()) {
                        return plain;
                    }
                }
            }
        }
        return UNTITLED;
    }

    private static List<String> languageNames(final List<String> tags) {
        return tags.stream().map(tag -> Locales.englishName(Locales.parse(tag))).toList();
    }

    /** An announcement send or update request covering {@code languages}. */
    public record Announced(@Nullable Long announcement, List<String> languages) implements JournalDetail.Announcement {

        public Announced {
            languages = List.copyOf(languages);
        }

        public Announced(final List<String> languages) {
            this(null, languages);
        }

        @Override
        public MessageRef line() {
            return TEXTS.journal().announce(languageNames(languages));
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            for (int position = 0; position < languages.size(); position++) {
                row(handle, "journal_language", entry, "position", position, "language", languages.get(position));
            }
        }
    }

    /** An announcement draft removed while keeping its delivery receipts, naming any cancelled languages. */
    public record Removed(@Nullable Long announcement, List<String> cancelled) implements JournalDetail.Announcement {

        public Removed {
            cancelled = List.copyOf(cancelled);
        }

        @Override
        public MessageRef line() {
            return TEXTS.journal().removeAnnouncement(languageNames(cancelled), cancelled.size());
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            for (int position = 0; position < cancelled.size(); position++) {
                row(handle, "journal_language", entry, "position", position, "language", cancelled.get(position));
            }
        }
    }

    /** A duplicate Discord announcement message deleted by reconciliation during the watch window. */
    public record StrayDeleted(
            @Nullable Long announcement,
            String title,
            String channel,
            @Nullable String channelName,
            String messageId) implements JournalDetail.Announcement {

        public StrayDeleted {
            Objects.requireNonNull(title, "title");
            Objects.requireNonNull(channel, "channel");
            Objects.requireNonNull(messageId, "messageId");
        }

        /** Returns the recorded channel name when known, else the channel id. */
        public String displayChannel() {
            return channelName != null && !channelName.isBlank() ? channelName : channel;
        }

        @Override
        public MessageRef line() {
            return TEXTS.journal().deleteStrayAnnouncement(title, displayChannel());
        }

        @Override
        public void insert(final Handle handle, final UUID entry) {
            row(
                    handle,
                    "journal_stray_announcement",
                    entry,
                    "channel",
                    channel,
                    "channel_name",
                    channelName,
                    "message_id",
                    messageId);
        }
    }
}
