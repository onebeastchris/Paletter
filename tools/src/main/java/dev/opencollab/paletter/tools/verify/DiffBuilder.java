package dev.opencollab.paletter.tools.verify;

import java.util.Collection;

/** The base of the classes that fill a {@link Diff}: each compares one kind of data and writes its sections. */
abstract class DiffBuilder {
    final Diff diff;

    DiffBuilder() {
        this(new Diff());
    }

    DiffBuilder(Diff diff) {
        this.diff = diff;
    }

    Diff.Section section(String title) {
        return diff.section(title);
    }

    void put(String title, Collection<String> lines) {
        section(title).differences.addAll(lines);
    }

    /** Like {@link #put}, but nothing for no lines. */
    void putIfAny(String title, Collection<String> lines) {
        if (!lines.isEmpty()) {
            put(title, lines);
        }
    }
}
