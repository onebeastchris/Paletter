package dev.opencollab.paletter.internal.behaviour;

import dev.opencollab.paletter.annotation.Internal;
import dev.opencollab.paletter.item.component.Rarity;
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
    private record Tagged(String tag, int value, Rarity.Value rarity) {
    }

    /** The rarity of an enchanted stack by its base rarity; a base not in it keeps itself. */
    private final Map<Rarity.Value, Rarity.Value> enchanted;
    private final Set<String> exempt;
    private final Map<String, Rarity.Value> fixed;
    private final Map<String, Tagged> tagged;

    private RarityRules(Builder builder) {
        this.enchanted = Map.copyOf(builder.enchanted);
        this.exempt = Set.copyOf(builder.exempt);
        this.fixed = Map.copyOf(builder.fixed);
        this.tagged = Map.copyOf(builder.tagged);
    }

    /**
     * @param identifier the item's identifier
     * @param tag the stack's NBT, or null
     * @return the rarity the item's class gives without its base rarity, or null if it uses the base rarity
     */
    public Rarity.@Nullable Value own(@NonNull String identifier, @Nullable NbtMap tag) {
        Rarity.Value rarity = fixed.get(identifier);
        if (rarity != null) {
            return rarity;
        }
        Tagged rule = tagged.get(identifier);
        return rule != null && tag != null && tag.get(rule.tag()) instanceof Integer value && value == rule.value() ? rule.rarity() : null;
    }

    /** @return the rarity of a stack of the item with the base rarity, upgraded if it is enchanted and the item is not exempt */
    public Rarity.@NonNull Value of(@NonNull String identifier, Rarity.@NonNull Value base, boolean enchanted) {
        Rarity.Value upgraded = enchanted && !exempt.contains(identifier) ? this.enchanted.get(base) : null;
        return upgraded != null ? upgraded : base;
    }

    public static @NonNull Builder builder() {
        return new Builder();
    }

    /** What the generated data calls. */
    public static final class Builder {
        private final Map<Rarity.Value, Rarity.Value> enchanted = new HashMap<>();
        private final Set<String> exempt = new HashSet<>();
        private final Map<String, Rarity.Value> fixed = new HashMap<>();
        private final Map<String, Tagged> tagged = new HashMap<>();

        private Builder() {
        }

        /** An enchanted stack of base rarity {@code base} has {@code rarity}. */
        public @NonNull Builder enchanted(Rarity.@NonNull Value base, Rarity.@NonNull Value rarity) {
            enchanted.put(base, rarity);
            return this;
        }

        /** An enchanted stack of the item keeps its base rarity. */
        public @NonNull Builder exempt(@NonNull String identifier) {
            exempt.add(identifier);
            return this;
        }

        /** The item always has {@code rarity}. */
        public @NonNull Builder fixed(@NonNull String identifier, Rarity.@NonNull Value rarity) {
            fixed.put(identifier, rarity);
            return this;
        }

        /** The item has {@code rarity} when the int {@code tag} of its NBT is {@code value}, else the rarity by its base. */
        public @NonNull Builder tagged(@NonNull String identifier, @NonNull String tag, int value, Rarity.@NonNull Value rarity) {
            tagged.put(identifier, new Tagged(tag, value, rarity));
            return this;
        }

        public @NonNull RarityRules build() {
            return new RarityRules(this);
        }
    }
}
