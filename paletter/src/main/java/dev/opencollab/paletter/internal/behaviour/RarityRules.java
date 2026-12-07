package dev.opencollab.paletter.internal.behaviour;

import dev.opencollab.paletter.annotation.Internal;
import dev.opencollab.paletter.behaviour.ItemRarity;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.nbt.NbtMap;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * How BDS turns an item's base rarity into a stack's ({@code Item::getRarity} and its overrides), as one data version's
 * capture read it from the server binary: the items with a rarity of their own (skulls), the items whose rarity an int of
 * the stack's NBT sets (the ominous banner), and the upgrade of an enchanted stack, which some items are exempt from (the
 * enchanted book). Generated per version ({@code internal.behaviour.vanilla.BehaviourMarks}). Immutable.
 */
@Internal
public final class RarityRules {
    /** An item whose rarity is {@code rarity} when the int {@code tag} of its NBT is {@code value}. */
    private record Tagged(String tag, int value, ItemRarity rarity) {
    }

    /** The rarity of an enchanted stack, by the ordinal of its base rarity; null: the base. */
    private final @Nullable ItemRarity[] enchanted;
    private final Set<String> exempt;
    private final Map<String, ItemRarity> fixed;
    private final Map<String, Tagged> tagged;

    private RarityRules(Builder builder) {
        this.enchanted = builder.enchanted.clone();
        this.exempt = Set.copyOf(builder.exempt);
        this.fixed = Map.copyOf(builder.fixed);
        this.tagged = Map.copyOf(builder.tagged);
    }

    /**
     * @param identifier the item's identifier
     * @param tag the stack's NBT, or null
     * @return the rarity the item's class gives without its base rarity, or null if it uses the base rarity
     */
    public @Nullable ItemRarity own(@NonNull String identifier, @Nullable NbtMap tag) {
        ItemRarity rarity = fixed.get(identifier);
        if (rarity != null) {
            return rarity;
        }
        Tagged rule = tagged.get(identifier);
        return rule != null && tag != null && tag.get(rule.tag()) instanceof Integer value && value == rule.value() ? rule.rarity() : null;
    }

    /** @return the rarity of a stack of the item with the base rarity, upgraded if it is enchanted and the item is not exempt */
    public @NonNull ItemRarity of(@NonNull String identifier, @NonNull ItemRarity base, boolean enchanted) {
        ItemRarity upgraded = enchanted && !exempt.contains(identifier) ? this.enchanted[base.ordinal()] : null;
        return upgraded != null ? upgraded : base;
    }

    public static @NonNull Builder builder() {
        return new Builder();
    }

    /** What the generated data calls. */
    public static final class Builder {
        private final @Nullable ItemRarity[] enchanted = new ItemRarity[ItemRarity.values().length];
        private final Set<String> exempt = new HashSet<>();
        private final Map<String, ItemRarity> fixed = new HashMap<>();
        private final Map<String, Tagged> tagged = new HashMap<>();

        private Builder() {
        }

        /** An enchanted stack of base rarity {@code base} has {@code rarity}. */
        public @NonNull Builder enchanted(@NonNull ItemRarity base, @NonNull ItemRarity rarity) {
            enchanted[base.ordinal()] = rarity;
            return this;
        }

        /** An enchanted stack of the item keeps its base rarity. */
        public @NonNull Builder exempt(@NonNull String identifier) {
            exempt.add(identifier);
            return this;
        }

        /** The item always has {@code rarity}. */
        public @NonNull Builder fixed(@NonNull String identifier, @NonNull ItemRarity rarity) {
            fixed.put(identifier, rarity);
            return this;
        }

        /** The item has {@code rarity} when the int {@code tag} of its NBT is {@code value}, else the rarity by its base. */
        public @NonNull Builder tagged(@NonNull String identifier, @NonNull String tag, int value, @NonNull ItemRarity rarity) {
            tagged.put(identifier, new Tagged(tag, value, rarity));
            return this;
        }

        public @NonNull RarityRules build() {
            return new RarityRules(this);
        }
    }
}
