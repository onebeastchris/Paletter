package dev.opencollab.paletter.internal.behaviour;

import org.checkerframework.checker.nullness.qual.Nullable;
import dev.opencollab.paletter.annotation.Internal;

import java.util.HashMap;
import java.util.Map;

/**
 * The values of one key by dense position, dictionary coded: one byte per position when the column has at most 255
 * distinct values, which every key but the shapes has. Equal values are one shared instance, so reading a boxed value
 * allocates nothing. Immutable: its fields are final, so it can be published without a lock.
 */
@Internal
public final class Column {
    /** The code of each position (0: no value), or null if the column has more than 255 distinct values. */
    private final byte @Nullable [] codes;
    /** With {@link #codes}: the distinct values by code, null at 0. Without: the value of each position. */
    private final @Nullable Object[] values;

    private Column(byte @Nullable [] codes, @Nullable Object[] values) {
        this.codes = codes;
        this.values = values;
    }

    /** @return the column of these values by position, a missing value being null */
    static Column of(@Nullable Object[] values) {
        // Float.equals tells 0.0f from -0.0f, so they keep codes of their own
        Map<Object, Integer> codes = new HashMap<>();
        for (Object value : values) {
            if (value != null && codes.size() <= 255) {
                codes.putIfAbsent(value, codes.size() + 1);
            }
        }
        if (codes.size() > 255) {
            // shortcut: more than 255 distinct values (the shape columns) keep a 4-byte reference per position; char codes
            // would halve that, upgrade if MemoryBaselineTest shows the shapes dominate
            return new Column(null, values.clone());
        }
        Object[] dictionary = new Object[codes.size() + 1];
        codes.forEach((value, code) -> dictionary[code] = value);
        byte[] coded = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            coded[i] = values[i] == null ? 0 : (byte) (int) codes.get(values[i]);
        }
        return new Column(coded, dictionary);
    }

    /** @return the value at a position, or null if nothing says */
    public @Nullable Object get(int index) {
        byte[] c = codes;
        return values[c != null ? c[index] & 0xFF : index];
    }
}
