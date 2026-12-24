package dev.opencollab.paletter.behaviour;

import dev.opencollab.paletter.annotation.Internal;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.nbt.NbtMap;
import dev.opencollab.paletter.Palette;
import dev.opencollab.paletter.item.RegisteredItem;
import dev.opencollab.paletter.item.component.Rarity;
import dev.opencollab.paletter.internal.behaviour.Behaviour;
import dev.opencollab.paletter.internal.behaviour.Column;
import dev.opencollab.paletter.internal.behaviour.RarityRules;

/**
 * The behaviour values of one item type in one palette: {@code palette.resolve(BedrockItems.APPLE).behaviour()}. Values are per
 * item type, not per aux value. A handle is the palette's values and the position of the item in them: reading a value
 * reads two arrays and allocates nothing (a boxed value is one shared instance). Handles are equal for the same item in
 * the same palette.
 * <p>
 * The value is what the user's component sets (on a custom item or an override of a vanilla one), else the vanilla value,
 * else BDS's default for custom content. Where none is known (e.g. {@link ItemBehaviour#USE_DURATION} of an item whose use
 * is native code: bow, trident, potion; or a key of a custom item whose BDS default is not captured), {@code get} returns
 * null, {@code getOrElse} its fallback, and {@code getOrThrow} throws {@link IllegalStateException}. With
 * {@code Paletter.Builder#behaviour(false)}, every one of them throws {@link IllegalStateException}. The keys are typed by
 * whose values they read: the compiler rejects a {@link BlockBehaviour} key here.
 *
 * @since 1.0.0
 */
public final class ItemValues {
    private final Behaviour behaviour;
    private final int index;

    /**
     * Plumbing of {@link dev.opencollab.paletter.item.ResolvedItem#behaviour()}: public for it, not part of the
     * API.
     *
     * @param behaviour the palette's behaviour values
     * @param index the position of the item in them
     * @hidden
     */
    @Internal
    public ItemValues(@NonNull Behaviour behaviour, int index) {
        this.behaviour = behaviour;
        this.index = index;
    }

    /**
     * The item these values are of.
     *
     * @return the registered item (the definition sent to the client) these values are of
     * @since 1.0.0
     */
    public @NonNull RegisteredItem item() {
        return behaviour.itemAt(index);
    }

    /**
     * Returns the value of a float key.
     *
     * @param key a float key of items
     * @return the value, or null if none is known
     * @since 1.0.0
     */
    public @Nullable Float get(@NonNull FloatKey<ItemValues> key) {
        return (Float) value(key);
    }

    /**
     * Returns the value of an int key.
     *
     * @param key an int key of items
     * @return the value, or null if none is known
     * @since 1.0.0
     */
    public @Nullable Integer get(@NonNull IntKey<ItemValues> key) {
        return (Integer) value(key);
    }

    /**
     * Returns the value of a boolean key.
     *
     * @param key a boolean key of items
     * @return the value, or null if none is known
     * @since 1.0.0
     */
    public @Nullable Boolean get(@NonNull BooleanKey<ItemValues> key) {
        return (Boolean) value(key);
    }

    /**
     * Returns the value of an object key.
     *
     * @param <T> the value type of the key
     * @param key an object key of items
     * @return the value, or null if none is known
     * @since 1.0.0
     */
    @SuppressWarnings("unchecked")
    public <T> @Nullable T get(@NonNull ObjectKey<ItemValues, T> key) {
        return (T) value(key);
    }

    /**
     * Returns the value of a float key, or a fallback where none is known.
     *
     * @param key a float key of items
     * @param fallback what to return if no value is known
     * @return the value, or {@code fallback} if no value is known
     * @since 1.0.0
     */
    public float getOrElse(@NonNull FloatKey<ItemValues> key, float fallback) {
        return value(key) instanceof Float v ? v : fallback;
    }

    /**
     * Returns the value of an int key, or a fallback where none is known.
     *
     * @param key an int key of items
     * @param fallback what to return if no value is known
     * @return the value, or {@code fallback} if no value is known
     * @since 1.0.0
     */
    public int getOrElse(@NonNull IntKey<ItemValues> key, int fallback) {
        return value(key) instanceof Integer v ? v : fallback;
    }

    /**
     * Returns the value of a boolean key, or a fallback where none is known.
     *
     * @param key a boolean key of items
     * @param fallback what to return if no value is known
     * @return the value, or {@code fallback} if no value is known
     * @since 1.0.0
     */
    public boolean getOrElse(@NonNull BooleanKey<ItemValues> key, boolean fallback) {
        return value(key) instanceof Boolean v ? v : fallback;
    }

    /**
     * Returns the value of an object key, or a fallback where none is known.
     *
     * @param <T> the value type of the key
     * @param key an object key of items
     * @param fallback what to return if no value is known; may be null
     * @return the value, or {@code fallback} if no value is known
     * @since 1.0.0
     */
    @SuppressWarnings("unchecked")
    public <T> T getOrElse(@NonNull ObjectKey<ItemValues, T> key, @Nullable T fallback) {
        Object value = value(key);
        return value == null ? fallback : (T) value;
    }

    /**
     * Returns the value of a float key, which must be known.
     *
     * @param key a float key of items
     * @return the value
     * @throws IllegalStateException if no value is known; the message says why ({@link #explain})
     * @since 1.0.0
     */
    public float getOrThrow(@NonNull FloatKey<ItemValues> key) {
        return (Float) known(key);
    }

    /**
     * Returns the value of an int key, which must be known.
     *
     * @param key an int key of items
     * @return the value
     * @throws IllegalStateException if no value is known; the message says why ({@link #explain})
     * @since 1.0.0
     */
    public int getOrThrow(@NonNull IntKey<ItemValues> key) {
        return (Integer) known(key);
    }

    /**
     * Returns the value of a boolean key, which must be known.
     *
     * @param key a boolean key of items
     * @return the value
     * @throws IllegalStateException if no value is known; the message says why ({@link #explain})
     * @since 1.0.0
     */
    public boolean getOrThrow(@NonNull BooleanKey<ItemValues> key) {
        return (Boolean) known(key);
    }

    /**
     * Returns the value of an object key, which must be known.
     *
     * @param <T> the value type of the key
     * @param key an object key of items
     * @return the value, never null
     * @throws IllegalStateException if no value is known; the message says why ({@link #explain})
     * @since 1.0.0
     */
    @SuppressWarnings("unchecked")
    public <T> @NonNull T getOrThrow(@NonNull ObjectKey<ItemValues, T> key) {
        return (T) known(key);
    }

    private @Nullable Object value(BehaviourKey<?> key) {
        return behaviour.itemColumn(key).get(index);
    }

    private Object known(BehaviourKey<?> key) {
        Object value = value(key);
        if (value == null) {
            throw behaviour.missing(item(), key);
        }
        return value;
    }

    /**
     * The rarity of a stack of the item, as BDS's {@code Item::getRarity} gives it: the rarity some items have of their own
     * (skulls), else the one an int of the stack's NBT gives (an ominous banner, {@code Type} 1), else the base rarity
     * {@link ItemBehaviour#RARITY}, one step higher for an enchanted stack (common and uncommon to rare, rare to epic),
     * except for items BDS exempts (the enchanted book). The rules are those of the palette's data version. Reads two
     * fields and the base rarity: nothing is loaded.
     *
     * @param enchanted whether the stack is enchanted: BDS checks that its NBT has an {@code ench} list
     * @param tag the stack's NBT, or null
     * @return the rarity, or null if the base rarity is needed and not known, or no rules are known for the version
     * @throws IllegalStateException if behaviour values are switched off ({@code Paletter.Builder#behaviour(false)})
     * @since 1.0.0
     */
    public Rarity.@Nullable Value rarity(boolean enchanted, @Nullable NbtMap tag) {
        // Asked first: it throws if behaviour values are switched off
        Column column = behaviour.itemColumn(ItemBehaviour.RARITY);
        RarityRules rules = behaviour.rarityRules();
        if (rules == null) {
            return null;
        }
        String identifier = item().getIdentifier();
        Rarity.Value own = rules.own(identifier, tag);
        if (own != null) {
            return own;
        }
        Rarity.Value base = (Rarity.Value) column.get(index);
        return base == null ? null : rules.of(identifier, base, enchanted);
    }

    /**
     * For debugging: the value and where it comes from, e.g.
     * {@code 16 from Paletter <capture file> (SCRIPT_API), 26.60}. Says whether the user set the
     * value, whether it is inherited from an older version's capture, and the other values of a disputed one. Builds the
     * text on each call from the bundled vanilla values, which it loads again (a second or two) if the garbage collector
     * cleared them: not for the hot path.
     *
     * @param key the key to explain, of items
     * @return the explanation
     * @throws IllegalArgumentException if the key is not an item key
     * @since 1.0.0
     */
    public @NonNull String explain(@NonNull BehaviourKey<?> key) {
        return behaviour.explain(item(), key);
    }

    /**
     * @return true for the handle of the same item in the same palette (or in the palette that palette extends)
     */
    @Override
    public boolean equals(Object o) {
        return o instanceof ItemValues other && other.behaviour == behaviour && other.index == index;
    }

    @Override
    public int hashCode() {
        return System.identityHashCode(behaviour) * 31 + index;
    }

    @Override
    public String toString() {
        return "ItemValues{" + item() + "}";
    }
}
