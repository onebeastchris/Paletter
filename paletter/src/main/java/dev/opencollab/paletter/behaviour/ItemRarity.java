package dev.opencollab.paletter.behaviour;

/**
 * The rarity of an item, which colours its name: {@link ItemBehaviour#RARITY} is an item type's base rarity, and
 * {@link ItemValues#rarity} the rarity of a stack.
 *
 * @since 1.0.0
 */
public enum ItemRarity {
    /**
     * White name.
     *
     * @since 1.0.0
     */
    COMMON,
    /**
     * Yellow name.
     *
     * @since 1.0.0
     */
    UNCOMMON,
    /**
     * Aqua name.
     *
     * @since 1.0.0
     */
    RARE,
    /**
     * Light purple name.
     *
     * @since 1.0.0
     */
    EPIC
}
