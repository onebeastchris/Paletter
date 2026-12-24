package dev.opencollab.paletter.internal.behaviour;

import dev.opencollab.paletter.item.component.Rarity;
import org.cloudburstmc.nbt.NbtMap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class RarityRulesTest {
    private static final RarityRules RULES = RarityRules.builder()
        .enchanted(Rarity.Value.COMMON, Rarity.Value.RARE)
        .enchanted(Rarity.Value.UNCOMMON, Rarity.Value.RARE)
        .enchanted(Rarity.Value.RARE, Rarity.Value.EPIC)
        .exempt("test:book")
        .fixed("test:head", Rarity.Value.EPIC)
        .tagged("test:banner", "Type", 1, Rarity.Value.UNCOMMON)
        .build();

    @Test
    void ownRarity() {
        assertEquals(Rarity.Value.EPIC, RULES.own("test:head", null));
        assertEquals(Rarity.Value.UNCOMMON, RULES.own("test:banner", NbtMap.builder().putInt("Type", 1).build()));
        assertNull(RULES.own("test:banner", NbtMap.builder().putInt("Type", 2).build()));
        assertNull(RULES.own("test:banner", NbtMap.builder().putString("Type", "1").build()), "only an int");
        assertNull(RULES.own("test:banner", null));
        assertNull(RULES.own("test:stone", null));
    }

    @Test
    void enchantedUpgrade() {
        assertEquals(Rarity.Value.COMMON, RULES.of("test:stone", Rarity.Value.COMMON, false));
        assertEquals(Rarity.Value.RARE, RULES.of("test:stone", Rarity.Value.COMMON, true));
        assertEquals(Rarity.Value.RARE, RULES.of("test:stone", Rarity.Value.UNCOMMON, true));
        assertEquals(Rarity.Value.EPIC, RULES.of("test:stone", Rarity.Value.RARE, true));
        assertEquals(Rarity.Value.EPIC, RULES.of("test:stone", Rarity.Value.EPIC, true), "no upgrade: stays");
        assertEquals(Rarity.Value.UNCOMMON, RULES.of("test:book", Rarity.Value.UNCOMMON, true), "exempt");
        assertEquals(Rarity.Value.of("legendary"), RULES.of("test:stone", Rarity.Value.of("legendary"), true), "a rarity Paletter does not know stays");
    }
}
