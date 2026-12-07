package dev.opencollab.paletter.internal.behaviour;

import dev.opencollab.paletter.behaviour.ItemRarity;
import org.cloudburstmc.nbt.NbtMap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class RarityRulesTest {
    private static final RarityRules RULES = RarityRules.builder()
        .enchanted(ItemRarity.COMMON, ItemRarity.RARE)
        .enchanted(ItemRarity.UNCOMMON, ItemRarity.RARE)
        .enchanted(ItemRarity.RARE, ItemRarity.EPIC)
        .exempt("test:book")
        .fixed("test:head", ItemRarity.EPIC)
        .tagged("test:banner", "Type", 1, ItemRarity.UNCOMMON)
        .build();

    @Test
    void ownRarity() {
        assertEquals(ItemRarity.EPIC, RULES.own("test:head", null));
        assertEquals(ItemRarity.UNCOMMON, RULES.own("test:banner", NbtMap.builder().putInt("Type", 1).build()));
        assertNull(RULES.own("test:banner", NbtMap.builder().putInt("Type", 2).build()));
        assertNull(RULES.own("test:banner", NbtMap.builder().putString("Type", "1").build()), "only an int");
        assertNull(RULES.own("test:banner", null));
        assertNull(RULES.own("test:stone", null));
    }

    @Test
    void enchantedUpgrade() {
        assertEquals(ItemRarity.COMMON, RULES.of("test:stone", ItemRarity.COMMON, false));
        assertEquals(ItemRarity.RARE, RULES.of("test:stone", ItemRarity.COMMON, true));
        assertEquals(ItemRarity.RARE, RULES.of("test:stone", ItemRarity.UNCOMMON, true));
        assertEquals(ItemRarity.EPIC, RULES.of("test:stone", ItemRarity.RARE, true));
        assertEquals(ItemRarity.EPIC, RULES.of("test:stone", ItemRarity.EPIC, true), "no upgrade: stays");
        assertEquals(ItemRarity.UNCOMMON, RULES.of("test:book", ItemRarity.UNCOMMON, true), "exempt");
    }
}
