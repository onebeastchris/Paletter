package dev.opencollab.paletter.tools.verify.whitebox;

import com.github.icedland.iced.x86.Instruction;
import org.junit.jupiter.api.Test;

import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The parts of {@link Rarity} that read code, on the code of the skull items' {@code getRarity} from two BDS builds. */
class RarityTest {
    /** BDS 1.26.66.1 at 0x142e2f6a0: dragon_head (A) at 0x14d55d220, wither_skeleton_skull (B) at 0x14d55dc50. */
    private static final String SKULL_66 = "488b4a08b8010000004885c9743e488b094885c97436488b89780100004885c9742a488b91e0000000b803000000"
        + "483b154bdb720a7415488b1572e5720a31c0483991e00000000f94c0ffc0c3";
    /** BDS 1.26.45.1 at 0x142cac650, the block behind one more pointer: A at 0x14c9912a8, B at 0x14c9912d8. */
    private static final String SKULL_45 = "488b4a08b8010000004885c97453488b094885c9744b488b89780100004885c9743f488b114885d27437488b92e0000000"
        + "b803000000483b151b4cce097422488b09b8010000004885c97415488b15354cce0931c0483991e00000000f94c0ffc0c3";

    private static List<Instruction> code(String hex, long at) {
        return Rarity.decode(HexFormat.of().parseHex(hex), at, true);
    }

    private static LongFunction<Long> statics(long a, long b) {
        return address -> address == a || address == b ? address : null;
    }

    @Test
    void readsTheSkullRule() {
        Rarity.ByBlock rule = Rarity.byBlock(code(SKULL_66, 0x142e2f6a0L), statics(0x14d55d220L, 0x14d55dc50L));
        assertEquals(new Rarity.ByBlock(Map.of(0x14d55d220L, 3, 0x14d55dc50L, 2), 1), rule);
        Rarity.ByBlock older = Rarity.byBlock(code(SKULL_45, 0x142cac650L), statics(0x14c9912a8L, 0x14c9912d8L));
        assertEquals(new Rarity.ByBlock(Map.of(0x14c9912a8L, 3, 0x14c9912d8L, 2), 1), older);
    }

    @Test
    void rejectsOtherCode() {
        LongFunction<Long> statics = statics(0x14d55d220L, 0x14d55dc50L);
        // sete al -> setne al: another rule
        assertNull(Rarity.byBlock(code(SKULL_66.replace("0f94c0", "0f95c0"), 0x142e2f6a0L), statics));
        // mov eax, 1 -> mov eax, 2: other blocks would not be uncommon
        assertNull(Rarity.byBlock(code(SKULL_66.replaceFirst("b801000000", "b802000000"), 0x142e2f6a0L), statics));
        // The names compared are not name statics
        assertThrows(Rarity.Unexpected.class, () -> Rarity.byBlock(code(SKULL_66, 0x142e2f6a0L), address -> null));
    }

    @Test
    void looksForTheItemsBlocksAndBlockItemsOfTheDump() {
        // A block's item is in the item registry, not among the dump's items: acacia_double_slab is one
        assertEquals(Set.of("minecraft:stick", "minecraft:acacia_double_slab", "minecraft:acacia_slab", "minecraft:stone"),
            Rarity.items(List.of("minecraft:stick"), List.of("minecraft:stone", "minecraft:acacia_double_slab"),
                Map.of("minecraft:acacia_double_slab", "minecraft:acacia_slab")));
    }

    @Test
    void failsWithoutThePattern() {
        // A binary without name statics: the first step fails, nothing is guessed
        Image image = new Image(ImageTest.elf());
        assertThrows(Rarity.Unexpected.class, () -> Rarity.read(image, Set.of("minecraft:stone"), "0"));
    }
}
