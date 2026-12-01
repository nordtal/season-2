package eu.nordtal.season.messages;

import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.messages.text.Declaration;
import eu.nordtal.season.messages.text.Filling;
import eu.nordtal.season.messages.text.MessageCheck;
import eu.nordtal.season.messages.text.MessageSyntaxException;
import eu.nordtal.season.messages.text.MessageText;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Live catalog of packaged and admin-defined building blocks.
 * Services update it from {@code admin_block} and pass it into validators and renderers.
 */
public final class BlockCatalog {

    private static final Logger LOGGER = LoggerFactory.getLogger(BlockCatalog.class);

    private static final BlockCatalog PACKAGED = new BlockCatalog();

    private volatile Map<String, ParsedAdminBlock> adminBlocks = Map.of();

    private volatile List<AdminBlock> rawAdminBlocks = List.of();

    public BlockCatalog() {}

    /** Returns an immutable catalog holding only the packaged {@code terms.*} and {@code values.*} blocks. */
    public static BlockCatalog packaged() {
        return PACKAGED;
    }

    /** Returns a catalog seeded with {@code blocks} layered over the packaged blocks. */
    public static BlockCatalog of(final List<AdminBlock> blocks) {
        final BlockCatalog catalog = new BlockCatalog();
        catalog.update(blocks);
        return catalog;
    }

    /** Replaces the admin-defined building blocks held by this catalog. */
    public void update(final List<AdminBlock> blocks) {
        if (this == PACKAGED) {
            throw new UnsupportedOperationException("the packaged catalog is immutable");
        }
        final List<AdminBlock> copy = List.copyOf(Objects.requireNonNull(blocks, "blocks"));
        final Map<String, ParsedAdminBlock> parsed = new LinkedHashMap<>();
        for (final AdminBlock block : copy) {
            final Map<String, MessageText> texts = new LinkedHashMap<>();
            block.texts().forEach((language, source) -> {
                try {
                    texts.put(language, MessageText.parse(source, false));
                } catch (final MessageSyntaxException unreadable) {
                    LOGGER.warn(
                            "admin block text unreadable, shown as written: key={} language={} cause={}",
                            block.key(),
                            language,
                            unreadable.getMessage());
                    texts.put(language, MessageText.verbatim(source, false));
                }
            });
            parsed.put(block.key(), new ParsedAdminBlock(block.declaration(), Map.copyOf(texts)));
        }
        this.adminBlocks = Map.copyOf(parsed);
        this.rawAdminBlocks = copy;
    }

    /** Returns the current admin-defined building blocks in this catalog. */
    public List<AdminBlock> adminBlocks() {
        return rawAdminBlocks;
    }

    /** Returns what block {@code key} declares, preferring an admin block over a packaged one. */
    public @Nullable Declaration declaration(final String key) {
        final @Nullable ParsedAdminBlock admin = adminBlocks.get(key);
        return admin != null ? admin.declaration() : Messages.blocks().get(key);
    }

    /** Returns every block key known to this catalog, packaged and admin-defined. */
    public Set<String> keys() {
        final Set<String> all = new TreeSet<>(Messages.blocks().keySet());
        all.addAll(adminBlocks.keySet());
        return Set.copyOf(all);
    }

    /** Returns a {@link Filling.Blocks} view combining admin blocks in {@code language} with {@code packaged}. */
    public Filling.Blocks blocks(final Locale language, final Filling.Blocks packaged) {
        final String tag = Locales.tag(language);
        final Map<String, ParsedAdminBlock> custom = adminBlocks;
        return new Filling.Blocks() {
            @Override
            public Filling.@Nullable Block block(final String key) {
                final @Nullable ParsedAdminBlock admin = custom.get(key);
                if (admin != null) {
                    final @Nullable MessageText text = admin.text(tag);
                    return text == null
                            ? null
                            : new Filling.Block(text, admin.declaration().values(), language);
                }
                return packaged.block(key);
            }

            @Override
            public @Nullable Declaration declaration(final String key) {
                final @Nullable ParsedAdminBlock admin = custom.get(key);
                return admin != null ? admin.declaration() : Messages.blocks().get(key);
            }
        };
    }

    /** Returns a {@link Filling.Blocks} view for checking texts in {@code language} against packaged and admin blocks. */
    public Filling.Blocks forCheck(final String language) {
        return blocks(Locales.parse(language), MessageCheck.PACKAGED_BLOCKS);
    }

    /** Returns a per-language lookup suitable for {@link eu.nordtal.season.messages.document.DocumentCheck}. */
    public Function<String, Filling.Blocks> forDocumentCheck() {
        return this::forCheck;
    }

    private record ParsedAdminBlock(Declaration declaration, Map<String, MessageText> texts) {

        @Nullable
        MessageText text(final String language) {
            final @Nullable MessageText direct = texts.get(language);
            return direct != null ? direct : texts.get(Locales.DEFAULT_TAG);
        }
    }
}
