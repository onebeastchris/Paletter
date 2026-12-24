package dev.opencollab.paletter.behaviour;

import dev.opencollab.paletter.annotation.Internal;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import dev.opencollab.paletter.Palette;
import dev.opencollab.paletter.block.RegisteredBlockState;
import dev.opencollab.paletter.internal.behaviour.Behaviour;

/**
 * The behaviour values of one block state in one palette: {@code palette.resolve(state).behaviour()}. A handle is the
 * palette's values and the position of the state in them: reading a value reads two arrays and allocates nothing (a
 * boxed value is one shared instance). Call {@code palette.resolve(...).behaviour().getOrThrow(key)} on the hot path as it
 * is; inlined, the handle costs nothing. Handles are equal for the same state in the same palette; compare them with
 * {@code equals}, not {@code ==}.
 * <p>
 * The value is what the user's component sets, else the vanilla value, else BDS's default for custom content. Where none
 * is known (a custom block that does not set a key whose BDS default is not captured, such as
 * {@link BlockBehaviour#DESTROY_TIME} or {@link BlockBehaviour#OUTLINE_SHAPE}), {@code get} returns null,
 * {@code getOrElse} its fallback, and {@code getOrThrow} throws {@link IllegalStateException}. With
 * {@code Paletter.Builder#behaviour(false)}, every one of them throws {@link IllegalStateException}. The keys are typed by
 * whose values they read: the compiler rejects an {@link ItemBehaviour} key here.
 *
 * @since 1.0.0
 */
public final class BlockValues {
    private final Behaviour behaviour;
    private final int index;

    /**
     * Plumbing of
     * {@link Palette#resolve(dev.opencollab.paletter.vanilla.BedrockBlockState)}: public for it, not part of the API.
     *
     * @param behaviour the palette's behaviour values
     * @param index the position of the state in them
     * @hidden
     */
    @Internal
    public BlockValues(@NonNull Behaviour behaviour, int index) {
        this.behaviour = behaviour;
        this.index = index;
    }

    /**
     * The block these values are of.
     *
     * @return the registered block state (the definition sent to the client) these values are of
     * @since 1.0.0
     */
    public @NonNull RegisteredBlockState state() {
        return behaviour.stateAt(index);
    }

    /**
     * Returns the value of a float key.
     *
     * @param key a float key of blocks
     * @return the value, or null if none is known
     * @since 1.0.0
     */
    public @Nullable Float get(@NonNull FloatKey<BlockValues> key) {
        return (Float) value(key);
    }

    /**
     * Returns the value of an int key.
     *
     * @param key an int key of blocks
     * @return the value, or null if none is known
     * @since 1.0.0
     */
    public @Nullable Integer get(@NonNull IntKey<BlockValues> key) {
        return (Integer) value(key);
    }

    /**
     * Returns the value of a boolean key.
     *
     * @param key a boolean key of blocks
     * @return the value, or null if none is known
     * @since 1.0.0
     */
    public @Nullable Boolean get(@NonNull BooleanKey<BlockValues> key) {
        return (Boolean) value(key);
    }

    /**
     * Returns the value of an object key.
     *
     * @param <T> the value type of the key
     * @param key an object key of blocks
     * @return the value, or null if none is known
     * @since 1.0.0
     */
    @SuppressWarnings("unchecked")
    public <T> @Nullable T get(@NonNull ObjectKey<BlockValues, T> key) {
        return (T) value(key);
    }

    /**
     * Returns the value of a float key, or a fallback where none is known.
     *
     * @param key a float key of blocks
     * @param fallback what to return if no value is known
     * @return the value, or {@code fallback} if no value is known
     * @since 1.0.0
     */
    public float getOrElse(@NonNull FloatKey<BlockValues> key, float fallback) {
        return value(key) instanceof Float v ? v : fallback;
    }

    /**
     * Returns the value of an int key, or a fallback where none is known.
     *
     * @param key an int key of blocks
     * @param fallback what to return if no value is known
     * @return the value, or {@code fallback} if no value is known
     * @since 1.0.0
     */
    public int getOrElse(@NonNull IntKey<BlockValues> key, int fallback) {
        return value(key) instanceof Integer v ? v : fallback;
    }

    /**
     * Returns the value of a boolean key, or a fallback where none is known.
     *
     * @param key a boolean key of blocks
     * @param fallback what to return if no value is known
     * @return the value, or {@code fallback} if no value is known
     * @since 1.0.0
     */
    public boolean getOrElse(@NonNull BooleanKey<BlockValues> key, boolean fallback) {
        return value(key) instanceof Boolean v ? v : fallback;
    }

    /**
     * Returns the value of an object key, or a fallback where none is known.
     *
     * @param <T> the value type of the key
     * @param key an object key of blocks
     * @param fallback what to return if no value is known; may be null
     * @return the value, or {@code fallback} if no value is known
     * @since 1.0.0
     */
    @SuppressWarnings("unchecked")
    public <T> T getOrElse(@NonNull ObjectKey<BlockValues, T> key, @Nullable T fallback) {
        Object value = value(key);
        return value == null ? fallback : (T) value;
    }

    /**
     * Returns the value of a float key, which must be known.
     *
     * @param key a float key of blocks
     * @return the value
     * @throws IllegalStateException if no value is known; the message says why ({@link #explain})
     * @since 1.0.0
     */
    public float getOrThrow(@NonNull FloatKey<BlockValues> key) {
        return (Float) known(key);
    }

    /**
     * Returns the value of an int key, which must be known.
     *
     * @param key an int key of blocks
     * @return the value
     * @throws IllegalStateException if no value is known; the message says why ({@link #explain})
     * @since 1.0.0
     */
    public int getOrThrow(@NonNull IntKey<BlockValues> key) {
        return (Integer) known(key);
    }

    /**
     * Returns the value of a boolean key, which must be known.
     *
     * @param key a boolean key of blocks
     * @return the value
     * @throws IllegalStateException if no value is known; the message says why ({@link #explain})
     * @since 1.0.0
     */
    public boolean getOrThrow(@NonNull BooleanKey<BlockValues> key) {
        return (Boolean) known(key);
    }

    /**
     * Returns the value of an object key, which must be known.
     *
     * @param <T> the value type of the key
     * @param key an object key of blocks
     * @return the value, never null
     * @throws IllegalStateException if no value is known; the message says why ({@link #explain})
     * @since 1.0.0
     */
    @SuppressWarnings("unchecked")
    public <T> @NonNull T getOrThrow(@NonNull ObjectKey<BlockValues, T> key) {
        return (T) known(key);
    }

    private @Nullable Object value(BehaviourKey<?> key) {
        return behaviour.blockColumn(key).get(index);
    }

    private Object known(BehaviourKey<?> key) {
        Object value = value(key);
        if (value == null) {
            throw behaviour.missing(state(), key);
        }
        return value;
    }

    /**
     * For debugging: the value and where it comes from, e.g.
     * {@code 0.989 from CloudburstMC/Data@0021592 (CLOUDBURST_DATA, third party), 26.60}. Says whether the user set the
     * value, whether it is inherited from an older version's capture, and the other values of a disputed one. Builds the
     * text on each call from the bundled vanilla values, which it loads again (a second or two) if the garbage collector
     * cleared them: not for the hot path.
     *
     * @param key the key to explain, of blocks
     * @return the explanation
     * @throws IllegalArgumentException if the key is not a block key
     * @since 1.0.0
     */
    public @NonNull String explain(@NonNull BehaviourKey<?> key) {
        return behaviour.explain(state(), key);
    }

    /**
     * @return true for the handle of the same state in the same palette (or in the palette that palette extends)
     */
    @Override
    public boolean equals(Object o) {
        return o instanceof BlockValues other && other.behaviour == behaviour && other.index == index;
    }

    @Override
    public int hashCode() {
        return System.identityHashCode(behaviour) * 31 + index;
    }

    @Override
    public String toString() {
        return "BlockValues{" + state() + "}";
    }
}
