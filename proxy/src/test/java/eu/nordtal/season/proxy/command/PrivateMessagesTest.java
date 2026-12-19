package eu.nordtal.season.proxy.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.tree.CommandNode;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.season.SeasonMode;
import eu.nordtal.season.common.season.SeasonState;
import eu.nordtal.season.database.access.AccessState;
import eu.nordtal.season.database.access.MemberState;
import eu.nordtal.season.messages.document.DocumentSpec;
import eu.nordtal.season.messages.document.Sent;
import eu.nordtal.season.packrendering.Glyphs;
import eu.nordtal.season.proxy.ProxyRenderer;
import eu.nordtal.season.proxy.gate.LoginRoster;
import eu.nordtal.season.settings.network.PlayersSpec;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The private message commands: their tree, message lines, delivery filtering and reply partners. */
class PrivateMessagesTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(PrivateMessagesTest.class);

    private static final UUID ONE = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
    private static final UUID TWO = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
    private static final UUID THREE = UUID.fromString("00000000-0000-0000-0000-0000000000b3");

    private final LoginRoster roster = new LoginRoster();
    private final PrivateMessages commands = new PrivateMessages(noProxy(), roster, ProxyRenderer.RENDERER, LOGGER);

    // the tree

    @Test
    void theShapeIsWhatTheDeclarationsSaid() {
        assertEquals(List.of("msg", "whisper", "r"), literals());

        for (final String literal : List.of("msg", "whisper")) {
            final CommandNode<CommandSource> root = node(literal);
            assertEquals(List.of(PrivateMessages.PLAYER), names(root), literal + " no longer takes a recipient first");
            assertEquals(List.of(PrivateMessages.MESSAGE), names(root.getChild(PrivateMessages.PLAYER)));
        }
        assertEquals(List.of(PrivateMessages.MESSAGE), names(node("r")));
    }

    @Test
    void nothingInTheTreeIsADeadEnd() {
        // Written out by hand, a forgotten `executes` answers "Unknown command" for a word typed correctly.
        final List<String> dead = new ArrayList<>();
        for (final BrigadierCommand command : commands.commands()) {
            walk(command.getNode(), command.getNode().getName(), dead);
        }
        assertEquals(List.of(), dead, "a node in the tree runs nothing");
    }

    @Test
    void tabCompletionFiltersByPrefixAndExcludesTheSender() throws Exception {
        final Player alice = player(ONE, "Alice");
        final Player alex = player(TWO, "alex");
        final Player bob = player(THREE, "Bob");
        final ProxyServer server = (ProxyServer) Proxy.newProxyInstance(
                PrivateMessagesTest.class.getClassLoader(),
                new Class<?>[] {ProxyServer.class},
                (self, method, arguments) -> {
                    if ("getAllPlayers".equals(method.getName())) {
                        return List.of(alice, alex, bob);
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        final PrivateMessages live = new PrivateMessages(server, roster, ProxyRenderer.RENDERER, LOGGER);
        final com.mojang.brigadier.tree.ArgumentCommandNode<CommandSource, ?> who =
                (com.mojang.brigadier.tree.ArgumentCommandNode<CommandSource, ?>)
                        live.commands().getFirst().getNode().getChild(PrivateMessages.PLAYER);
        final com.mojang.brigadier.context.CommandContext<CommandSource> context =
                new com.mojang.brigadier.context.CommandContext<>(
                        alice, "msg al", Map.of(), null, null, List.of(), null, null, null, false);
        final com.mojang.brigadier.suggestion.Suggestions suggestions = who.getCustomSuggestions()
                .getSuggestions(context, new com.mojang.brigadier.suggestion.SuggestionsBuilder("msg al", 4))
                .join();

        assertEquals(
                List.of("alex"),
                suggestions.getList().stream()
                        .map(com.mojang.brigadier.suggestion.Suggestion::getText)
                        .toList());
    }

    @Test
    void theDefaultAllowlistCarriesThem() {
        // The failure this catches: a command registered but refused by CommandGate, tab-completing yet unusable.
        final List<String> allowed = new PlayersSpec() {}.commandAllowlist();
        for (final String literal : literals()) {
            assertTrue(allowed.contains(literal), "/" + literal + " is registered and the default allowlist omits it");
        }
    }

    // the two lines

    @Test
    void theLineIsDrawnForItsReaderAndAboutTheOther() {
        roster.remember(ONE, session(ONE, Locale.ENGLISH, "flag-united-states", false));
        roster.remember(TWO, session(TWO, Locale.GERMAN, "flag-austria", false));

        final String sent =
                flat(commands.line(PrivateMessages.Half.SENT, Locale.ENGLISH, player(TWO, "zwei"), "hello"));
        assertTrue(sent.startsWith("to "), sent);
        assertTrue(
                sent.contains(Glyphs.FLAG_AUSTRIA),
                "the flag belongs to the person the line is about, and is their country, not their language");

        final String received =
                flat(commands.line(PrivateMessages.Half.RECEIVED, Locale.GERMAN, player(ONE, "eins"), "hello"));
        assertTrue(received.startsWith("von "), received);
        assertTrue(received.contains(Glyphs.FLAG_UNITED_STATES), received);
    }

    @Test
    void theAdminTagIsOnlyOnAdmins() {
        roster.remember(ONE, session(ONE, Locale.ENGLISH, true));
        roster.remember(TWO, session(TWO, Locale.ENGLISH, false));

        assertTrue(flat(commands.line(PrivateMessages.Half.RECEIVED, Locale.ENGLISH, player(ONE, "eins"), "hi"))
                .contains(Glyphs.TAG_ADMIN));
        assertFalse(flat(commands.line(PrivateMessages.Half.RECEIVED, Locale.ENGLISH, player(TWO, "zwei"), "hi"))
                .contains(Glyphs.TAG_ADMIN));
    }

    @Test
    void aPlayerCannotColourSomebodyElsesChat() {
        // The component slot: a substituted string would rely on escaping, but a component never reaches the parser.
        roster.remember(TWO, session(TWO, Locale.ENGLISH, false));
        final Component line =
                commands.line(PrivateMessages.Half.SENT, Locale.ENGLISH, player(TWO, "zwei"), "<red>look at me</red>");

        assertTrue(
                flat(line).contains("<red>look at me</red>"),
                "the tags reached the reader as the characters they typed: " + flat(line));
    }

    @Test
    void aPrivateMessageLosesPrivateUseCodePoints() throws ReflectiveOperationException {
        roster.remember(ONE, session(ONE, Locale.ENGLISH, false));
        roster.remember(TWO, session(TWO, Locale.ENGLISH, false));
        final List<Component> sent = new ArrayList<>();
        final List<Component> received = new ArrayList<>();

        deliver(
                player(ONE, "eins", sent),
                player(TWO, "zwei", received),
                "hello " + Character.toString(0xFE000) + " world");

        assertEquals(1, sent.size());
        assertEquals(1, received.size());
        assertTrue(flat(sent.getFirst()).contains("hello  world"));
        assertTrue(flat(received.getFirst()).contains("hello  world"));
        assertFalse(flat(sent.getFirst()).contains(Character.toString(0xFE000)));
        assertFalse(flat(received.getFirst()).contains(Character.toString(0xFE000)));
    }

    @Test
    void aPrivateMessageThatIsEmptyAfterFilteringIsNotDelivered() throws ReflectiveOperationException {
        roster.remember(ONE, session(ONE, Locale.ENGLISH, false));
        roster.remember(TWO, session(TWO, Locale.ENGLISH, false));
        final List<Component> sent = new ArrayList<>();
        final List<Component> received = new ArrayList<>();

        deliver(player(ONE, "eins", sent), player(TWO, "zwei", received), Character.toString(0xFE000));

        assertTrue(sent.isEmpty());
        assertTrue(received.isEmpty());
        assertEquals(Optional.empty(), commands.partnerOf(ONE));
    }

    // the reply partner

    @Test
    void theReplyPartnerIsSetOnBothSides() {
        commands.remember(ONE, TWO);

        assertEquals(Optional.of(TWO), commands.partnerOf(ONE));
        assertEquals(
                Optional.of(ONE),
                commands.partnerOf(TWO),
                "a reply has to work without the recipient ever having typed a name");
    }

    @Test
    void leavingClearsBothEnds() {
        commands.remember(ONE, TWO);
        commands.forget(TWO);

        assertEquals(Optional.empty(), commands.partnerOf(TWO));
        assertEquals(
                Optional.empty(),
                commands.partnerOf(ONE),
                "the one who stayed was left pointing at a UUID that has gone, so every /r they "
                        + "type from now on says 'they are not here' rather than 'nobody has "
                        + "written to you'");
    }

    @Test
    void forgettingIsNotAReset() {
        commands.remember(ONE, TWO);
        commands.remember(THREE, ONE);
        commands.forget(TWO);

        assertEquals(Optional.of(THREE), commands.partnerOf(ONE));
        assertEquals(Optional.of(ONE), commands.partnerOf(THREE));
    }

    // the sentences

    @Test
    void everyReplyIsThereInBothLanguages() {
        for (final DocumentSpec<DocumentSpec.None> reply :
                List.of(Replies.SELF, Replies.NO_PARTNER, Replies.FAILED, Replies.PLAYER_OFFLINE)) {
            final String english = rendered(Locale.ENGLISH, Sent.of(reply));
            assertFalse(english.isBlank(), reply.name() + " is empty");
            assertNotEquals(english, rendered(Locale.GERMAN, Sent.of(reply)), reply.name() + " has no German text");
        }
    }

    @Test
    void theHelpDescribesEachCommandAndTheConsoleGetsTheUsageAlone() {
        final Set<String> descriptions = new HashSet<>();
        for (final Replies.Described command : Replies.Described.values()) {
            final String help = rendered(Locale.ENGLISH, Replies.HELP.with(new Replies.Help("/r <message>", command)));
            assertEquals(2, help.lines().count(), help);
            descriptions.add(help.lines().toList().get(1));
        }
        assertEquals(Replies.Described.values().length, descriptions.size(), "two commands share a description");
        assertEquals(
                "Usage: /r <message>",
                rendered(Locale.ENGLISH, Replies.HELP.with(new Replies.Help("/r <message>", null))));
    }

    private static String rendered(final Locale locale, final Sent<?> sent) {
        return PlainTextComponentSerializer.plainText().serialize(ProxyRenderer.RENDERER.format(locale, sent));
    }

    // helpers

    private List<String> literals() {
        return commands.commands().stream()
                .map(command -> command.getNode().getName())
                .toList();
    }

    private CommandNode<CommandSource> node(final String literal) {
        return commands.commands().stream()
                .map(BrigadierCommand::getNode)
                .filter(node -> node.getName().equals(literal))
                .findFirst()
                .orElseThrow(() -> new AssertionError("/" + literal + " is not registered"));
    }

    private static List<String> names(final CommandNode<CommandSource> node) {
        return node.getChildren().stream().map(CommandNode::getName).toList();
    }

    private static void walk(final CommandNode<CommandSource> node, final String path, final List<String> dead) {
        if (node.getCommand() == null) {
            dead.add(path);
        }
        node.getChildren().forEach(child -> walk(child, path + " " + child.getName(), dead));
    }

    private static String flat(final Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    /** What a login query would have said about somebody, which is all the roster keeps. */
    private static AccessState session(final UUID mcUuid, final Locale locale, final boolean admin) {
        return session(mcUuid, locale, null, admin);
    }

    private static AccessState session(
            final UUID mcUuid, final Locale locale, final @Nullable String flag, final boolean admin) {
        return new AccessState(
                mcUuid,
                DiscordId.of("1"),
                MemberState.MEMBER,
                true,
                Instant.now().plus(Duration.ofDays(1)),
                false,
                admin,
                false,
                0L,
                locale,
                flag,
                new SeasonState(Instant.EPOCH, false, SeasonMode.SMP));
    }

    private void deliver(final Player sender, final Player recipient, final String text)
            throws ReflectiveOperationException {
        final java.lang.reflect.Method method =
                PrivateMessages.class.getDeclaredMethod("deliver", Player.class, Player.class, String.class);
        method.setAccessible(true);
        method.invoke(commands, sender, recipient, text);
    }

    private static Player player(final UUID uuid, final String name) {
        return player(uuid, name, null);
    }

    /** A name, a UUID and optionally the messages sent to the player. */
    private static Player player(final UUID uuid, final String name, final @Nullable List<Component> messages) {
        return (Player) Proxy.newProxyInstance(
                PrivateMessagesTest.class.getClassLoader(), new Class<?>[] {Player.class}, (InvocationHandler)
                        (self, method, arguments) -> switch (method.getName()) {
                            case "getUniqueId" -> uuid;
                            case "getUsername" -> name;
                            case "sendMessage" -> {
                                messages.add((Component) arguments[0]);
                                yield null;
                            }
                            default -> throw new UnsupportedOperationException(method.getName());
                        });
    }

    /** Never asked anything: every test here is below the point where a player is looked up. */
    private static ProxyServer noProxy() {
        return (ProxyServer) Proxy.newProxyInstance(
                PrivateMessagesTest.class.getClassLoader(), new Class<?>[] {ProxyServer.class}, (InvocationHandler)
                        (self, method, arguments) -> {
                            throw new UnsupportedOperationException(method.getName());
                        });
    }
}
