package eu.nordtal.season.steward.texts;

import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Name;

/** The texts of the keyboard shortcuts sheet and keycap chord labels. */
@Name("Shortcuts")
public interface ShortcutsTexts {

    @Name("Title")
    MessageRef title();

    @Name("Description")
    MessageRef description();

    @Name("Chord joiner")
    MessageRef then();

    @Name("Scope heading")
    MessageRef scope(@Arg("scope") Scope scope);

    /** A group heading in the keyboard shortcuts sheet. */
    enum Scope {
        GLOBAL,
        NAVIGATION,
        LIST,
        EDITOR
    }
}
