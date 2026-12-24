package dev.opencollab.paletter.internal.component;

import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;

import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Both directions of a component codec: one {@code describe(Ops ops, C c)} per component names each leaf once; the
 * {@link EncoderOps} writes it from the value, the {@link DecoderOps} reads the value from it (gophertunnel's
 * {@code protocol.IO} over an NBT compound by dotted path, in DataFixerUpper's words). A field is a getter of the value
 * and a setter of its builder: encoding calls the getter, decoding the setter.
 * <p>
 * What only one direction has: a {@link #field} without a setter encodes a leaf another leaf already decodes (a fan-out
 * into {@code item_properties}); {@link #notDecoded} names a field nothing decodes, which decoding reports as not
 * recoverable. Versions and experiments are {@link Condition}s: {@link #when} and {@link Codec#versioned}. A leaf several
 * components write ({@link ComponentIndex#OWNERS}) keeps its owner's value.
 */
public interface Ops {
    /** The palette's version, experiments, registry and report. */
    @NonNull WireContext ctx();

    boolean decoding();

    /**
     * A field on one leaf.
     *
     * @param c   the value being encoded, null when decoding (or when an enclosing object is not set)
     * @param get the field of the value; a null field encodes what BDS sends unset ({@link Codec#unset}), else nothing
     * @param set the field of the builder, given what the leaf decodes to
     */
    <T, V> void field(@NonNull String path, @NonNull Codec<V> codec, @Nullable T c, @NonNull Function<T, ? extends V> get,
                      @NonNull Consumer<? super V> set);

    /**
     * A leaf encoded from a field that another leaf decodes (a fan-out, a second leaf of the value): decoding skips it.
     */
    <T, V> void field(@NonNull String path, @NonNull Codec<V> codec, @Nullable T c, @NonNull Function<T, ? extends V> get);

    /**
     * The report of a value of {@code field} ({@code key}, each of a list) that no table of the field has a leaf for, once for
     * all the field's tables of the same {@code known} values: dropped where no other leaf sends the value ({@code sent}
     * empty), else sent through the leaves {@code sent} while the leaves {@code unset} keep their default. Decoding has
     * nothing to report.
     */
    <T> void unknown(@NonNull String field, @Nullable T c, @NonNull Function<T, ?> key, java.util.@NonNull Set<String> known,
                     @NonNull List<String> sent, @NonNull List<String> unset);

    /** A field that leaves encoded nothing decodes: decoding reports {@code what} as not recoverable when it is set. */
    void notDecoded(@NonNull String what);

    /** {@link #drop} where the value is set and {@code when} holds for it (a value this version cannot send). */
    default <T> void drop(@NonNull String message, @Nullable T c, java.util.function.@NonNull Predicate<T> when) {
        if (!decoding() && c != null && when.test(c)) {
            drop(message);
        }
    }

    /**
     * A nested value: {@code body} describes its fields against {@code x}, the value of {@code get} (null where it is not set,
     * so the {@link Codec#unset} of its leaves apply), and returns {@code o.build(x, builder::build)}. Decoding sets it if a
     * field below it decoded.
     */
    <T, X> void object(@Nullable T c, @NonNull Function<T, X> get, @NonNull Consumer<? super X> set, @NonNull BiFunction<Ops, X, X> body);

    /** A leaf BDS sends whatever the value ({@link Codec#REMOVE} to leave it out): encoded, not decoded. */
    void constant(@NonNull String path, @NonNull Object nbt);

    /** A list of objects: one compound per entry, each described by {@code element} (with a null entry when decoding). */
    <T, E> void list(@NonNull String path, @Nullable T c, @NonNull Function<T, List<E>> get, @NonNull Consumer<List<E>> set,
                     @NonNull BiFunction<Ops, E, E> element);

    /**
     * Reports a value left out of this version ({@link WireContext#drop}) for the component of the ops; decoding has nothing
     * to report.
     */
    void drop(@NonNull String message);

    /**
     * Reports a value this version sends otherwise than it was given ({@link WireContext#changed}) for the component of the
     * ops; decoding has nothing to report.
     */
    void changed(@NonNull String message);

    /** @return the value: encoding the one given, decoding the builder's, or null if it does not build */
    <T> @Nullable T build(@Nullable T c, @NonNull Supplier<T> build);

    /** Runs {@code body} where {@code condition} holds: a part for some versions or experiments only. */
    default void when(@NonNull Condition condition, @NonNull Runnable body) {
        if (condition.test(this)) {
            body.run();
        }
    }
}
