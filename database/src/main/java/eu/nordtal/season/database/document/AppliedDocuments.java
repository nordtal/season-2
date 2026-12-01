package eu.nordtal.season.database.document;

import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.database.inbox.DocumentPreview;
import eu.nordtal.season.database.notify.Channel;
import eu.nordtal.season.database.notify.SignalHub;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.messages.document.DocumentMerge;
import eu.nordtal.season.messages.document.DocumentSpec;
import eu.nordtal.season.messages.document.Documents;
import eu.nordtal.season.messages.text.Filling;
import eu.nordtal.season.messages.text.MessageCheck;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/** Holds a process's packaged documents and the ones admins wrote over them, each merged into this release. */
public final class AppliedDocuments implements Documents.Source {

    private final Set<String> namespaces;
    /** By namespace, then name. */
    private final Map<String, Map<String, Documents.Packaged>> packaged = new HashMap<>();

    private volatile Function<String, Filling.Blocks> blocks;

    private volatile List<DocumentStore.StoredDocument> stored = List.of();

    private volatile Map<String, Document> written = Map.of();

    /** Reads the documents of {@code namespaces} that the jar ships. */
    public AppliedDocuments(final ClassLoader loader, final Set<String> namespaces) {
        this(loader, namespaces, language -> MessageCheck.PACKAGED_BLOCKS);
    }

    /** Reads the documents of {@code namespaces} and merges overrides against {@code messages}'s live blocks. */
    public AppliedDocuments(final ClassLoader loader, final Set<String> namespaces, final Messages messages) {
        this(
                loader,
                namespaces,
                language -> Objects.requireNonNull(messages, "messages").blocks(Locales.parse(language)));
    }

    /** Reads the documents of {@code namespaces} and merges overrides against {@code blocks}. */
    public AppliedDocuments(
            final ClassLoader loader, final Set<String> namespaces, final Function<String, Filling.Blocks> blocks) {
        this.namespaces = Set.copyOf(namespaces);
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.namespaces.forEach(namespace -> packaged.put(namespace, Documents.packaged(loader, namespace)));
    }

    /** Takes the admins' documents on connect and on every change, then runs {@code changed}. */
    public void follow(final DocumentStore store, final SignalHub hub, final Runnable changed) {
        store.follow(namespaces, hub, read -> {
            hold(read);
            changed.run();
        });
        hub.on(Channel.MESSAGES, "documents against building blocks", () -> {
            if (remerge()) {
                changed.run();
            }
        });
    }

    /**
     * Takes the admins' documents on connect and on every change, merging against {@code messages}'s live blocks.
     * Register {@link eu.nordtal.season.database.message.MessageOverrideStore#follow} before this call so admin
     * blocks load before documents merge.
     */
    public void follow(
            final DocumentStore store, final Messages messages, final SignalHub hub, final Runnable changed) {
        Objects.requireNonNull(messages, "messages");
        this.blocks = language -> messages.blocks(Locales.parse(language));
        follow(store, hub, changed);
    }

    /** Takes the admins' documents, each merged into this jar's declaration. */
    public void hold(final List<DocumentStore.StoredDocument> read) {
        final List<DocumentStore.StoredDocument> copy = List.copyOf(read);
        this.stored = copy;
        this.written = mergeAll(copy);
    }

    /** Re-merges the stored documents against the current building blocks and returns whether any changed. */
    public boolean remerge() {
        final List<DocumentStore.StoredDocument> current = this.stored;
        if (current.isEmpty()) {
            return false;
        }
        final Map<String, Document> next = mergeAll(current);
        if (next.equals(this.written)) {
            return false;
        }
        this.written = next;
        return true;
    }

    private Map<String, Document> mergeAll(final List<DocumentStore.StoredDocument> read) {
        final Function<String, Filling.Blocks> liveBlocks = this.blocks;
        final Map<String, Document> byId = new HashMap<>();
        for (final DocumentStore.StoredDocument entry : read) {
            final Documents.Packaged own =
                    packaged.getOrDefault(entry.namespace(), Map.of()).get(entry.name());
            if (own != null) {
                byId.put(
                        own.declaration().id(),
                        DocumentMerge.merge(own, entry.document(), entry.replaced(), liveBlocks)
                                .document());
            }
        }
        return Map.copyOf(byId);
    }

    @Override
    public Documents.Packaged applied(final DocumentSpec<?> spec) {
        final Documents.Packaged own = own(spec.namespace(), spec.name());
        final Document document = written.get(spec.id());
        return document == null ? own : new Documents.Packaged(own.declaration(), document);
    }

    /**
     * Returns the document {@code namespace}/{@code name} as it applies, for a reader without its spec class.
     *
     * @throws IllegalStateException if the jar packages no such document
     */
    public Documents.Packaged applied(final String namespace, final String name) {
        final Documents.Packaged own = own(namespace, name);
        final Document document = written.get(own.declaration().id());
        return document == null ? own : new Documents.Packaged(own.declaration(), document);
    }

    /**
     * Returns an admin's draft with the declaration this jar packages for its document.
     *
     * @throws IllegalStateException if the jar packages no such document
     */
    public Documents.Packaged drafted(final DocumentPreview preview) {
        return new Documents.Packaged(own(preview.namespace(), preview.name()).declaration(), preview.document());
    }

    private Documents.Packaged own(final String namespace, final String name) {
        final Documents.Packaged own =
                packaged.getOrDefault(namespace, Map.of()).get(name);
        if (own == null) {
            throw new IllegalStateException("the jar packages no document " + namespace + "/" + name);
        }
        return own;
    }
}
