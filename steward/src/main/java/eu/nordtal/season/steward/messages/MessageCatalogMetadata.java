package eu.nordtal.season.steward.messages;

import eu.nordtal.season.internalapi.agent.MessageArg;
import eu.nordtal.season.messages.MessageJson;
import eu.nordtal.season.messages.context.Contexts;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Shared metadata builders for {@link MessagesApi#list}. */
final class MessageCatalogMetadata {
    private MessageCatalogMetadata() {}

    /** Returns the global placeholders once, in {@link Contexts#GLOBAL_ROLES} order, with typed examples. */
    static List<MessageArg> globalArgs() {
        final List<MessageArg> globals = new ArrayList<>();
        for (final String role : Contexts.GLOBAL_ROLES) {
            final Class<?> type = Objects.requireNonNull(Contexts.GLOBALS.get(role), role);
            final String contextType = Contexts.type(type);
            for (final Contexts.Attribute attribute : Contexts.globalAttributes(role)) {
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
}
