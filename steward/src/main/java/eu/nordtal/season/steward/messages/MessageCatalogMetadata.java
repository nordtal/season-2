package eu.nordtal.season.steward.messages;

import eu.nordtal.season.database.announce.AnnouncementBook;
import eu.nordtal.season.internalapi.agent.MessageArg;
import eu.nordtal.season.internalapi.agent.MessageEntry;
import eu.nordtal.season.messages.MessageJson;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.messages.context.Contexts;
import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.messages.text.MessageSyntaxException;
import eu.nordtal.season.messages.text.MessageText;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Shared metadata builders for {@link MessagesApi#list}. */
final class MessageCatalogMetadata {
    private MessageCatalogMetadata() {}

    /** Returns the global placeholders once, in {@link Contexts#GLOBAL_ROLES} order, with typed examples. */
    static List<MessageArg> globalArgs() {
        final List<MessageArg> globals = new ArrayList<>();
        for (final String role : Contexts.GLOBAL_ROLES) {
            final Class<?> type = Objects.requireNonNull(Contexts.GLOBALS.get(role), role);
            final String contextType = Contexts.type(type);
            for (final Contexts.Attribute attribute : Contexts.attributes(type)) {
                final Object typed = attribute.kind().typedExample(attribute.example(), false);
                globals.add(new MessageArg(
                        role + "." + attribute.name(),
                        attribute.kind().token(),
                        contextType,
                        true,
                        attribute.example(),
                        false,
                        null,
                        typed == null ? null : MessageJson.typed(typed)));
            }
        }
        return List.copyOf(globals);
    }

    /** Returns each building block with the texts, documents, unsent announcements and templates that name it. */
    static Map<String, MessagesApi.BlockUses> uses(
            final List<MessageEntry> entries,
            final DocumentsApi documents,
            final List<AnnouncementBook.Announcement> announcements,
            final List<AnnouncementBook.Template> templates) {
        final Map<String, Set<String>> texts = new TreeMap<>();
        final Map<String, Set<String>> named = new TreeMap<>();
        final Map<String, Set<Long>> drafts = new TreeMap<>();
        final Map<String, Set<Long>> savedTemplates = new TreeMap<>();
        for (final MessageEntry entry : entries) {
            if (Messages.BLOCKS.contains(entry.bundle())) {
                texts.putIfAbsent(entry.key(), new TreeSet<>());
                named.putIfAbsent(entry.key(), new TreeSet<>());
                drafts.putIfAbsent(entry.key(), new TreeSet<>());
                savedTemplates.putIfAbsent(entry.key(), new TreeSet<>());
            }
        }
        for (final MessageEntry entry : entries) {
            final boolean markup =
                    entry.described() && OverrideCheck.declaration(entry).markup();
            final Set<String> languages = new TreeSet<>(entry.overrides().keySet());
            languages.addAll(entry.texts().keySet());
            for (final String language : languages) {
                for (final String version : entry.overrides().getOrDefault(language, entry.packaged(language))) {
                    try {
                        for (final String block :
                                MessageText.parse(version, markup).blocks()) {
                            final Set<String> uses = texts.get(block);
                            if (uses != null) {
                                uses.add(entry.bundle() + "/" + entry.key());
                            }
                        }
                    } catch (final MessageSyntaxException unreadable) {
                        // The check reports it.
                    }
                }
            }
        }
        for (final DocumentsApi.DocumentView view : documents.documents().documents()) {
            final Document document = Objects.requireNonNullElse(view.written(), view.packaged());
            for (final String block : DocumentsApi.blocksOf(document)) {
                final Set<String> uses = named.get(block);
                if (uses != null) {
                    uses.add(view.declaration().id());
                }
            }
        }
        collectAnnouncementUses(announcements, templates, drafts, savedTemplates);
        final Map<String, MessagesApi.BlockUses> uses = new TreeMap<>();
        texts.forEach((key, users) -> uses.put(
                key,
                new MessagesApi.BlockUses(
                        List.copyOf(users),
                        List.copyOf(named.get(key)),
                        List.copyOf(drafts.get(key)),
                        List.copyOf(savedTemplates.get(key)))));
        return uses;
    }

    private static void collectAnnouncementUses(
            final List<AnnouncementBook.Announcement> announcements,
            final List<AnnouncementBook.Template> templates,
            final Map<String, Set<Long>> drafts,
            final Map<String, Set<Long>> savedTemplates) {
        for (final AnnouncementBook.Announcement announcement : announcements) {
            if (announcement.sent() != null) {
                continue;
            }
            for (final String block : DocumentsApi.blocksOf(announcement.document())) {
                final Set<Long> uses = drafts.get(block);
                if (uses != null) {
                    uses.add(announcement.id());
                }
            }
        }
        for (final AnnouncementBook.Template template : templates) {
            for (final String block : DocumentsApi.blocksOf(template.document())) {
                final Set<Long> uses = savedTemplates.get(block);
                if (uses != null) {
                    uses.add(template.id());
                }
            }
        }
    }
}
