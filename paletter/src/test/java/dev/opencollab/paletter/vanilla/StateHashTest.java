package dev.opencollab.paletter.vanilla;

import dev.opencollab.paletter.block.BlockProperty;
import dev.opencollab.paletter.block.CustomBlock;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * {@code hashCode} and {@code equals} of block states read the values in place: the hash is still that of the type and
 * {@link BedrockBlockState#values()}, states of two layouts are still equal by value, and neither builds the values map.
 */
class StateHashTest {
    /** A fresh custom block of bool, int and string properties: each call owns its type and states. */
    private static CustomBlock custom() {
        return CustomBlock.builder("hash:custom")
            .property(BlockProperty.bool("hash:lit"))
            .property(BlockProperty.range("hash:level", 0, 3))
            .property(BlockProperty.strings("hash:colour", "red", "blue"))
            .build();
    }

    @Test
    void theHashIsThatOfTheTypeAndTheValues() {
        for (BedrockBlockType type : List.of(BedrockBlocks.WOODEN_DOOR, BedrockBlocks.REDSTONE_WIRE, custom().type())) {
            for (BedrockBlockState state : type.states()) {
                assertEquals(31 * state.type().hashCode() + state.values().hashCode(), state.hashCode(), state.toString());
            }
        }
    }

    @Test
    void statesOfEqualCustomBlocksAreEqualByValueWithEqualHashes() {
        List<BedrockBlockState> states = custom().type().states();
        List<BedrockBlockState> others = custom().type().states();
        assertEquals(16, states.size());
        for (int i = 0; i < states.size(); i++) {
            assertNotSame(states.get(i), others.get(i));
            assertEquals(states.get(i).hashCode(), others.get(i).hashCode());
            for (int j = 0; j < others.size(); j++) {
                assertEquals(i == j, states.get(i).equals(others.get(j)), states.get(i) + " and " + others.get(j));
            }
        }
    }

    @Test
    void hashingAndComparingBuildNoValuesMap() throws ReflectiveOperationException {
        BedrockBlockState state = custom().type().defaultState();
        BedrockBlockState same = custom().type().defaultState();
        assertNotSame(state, same);
        assertEquals(state.hashCode(), same.hashCode());
        assertEquals(state, same);
        Field values = BedrockBlockState.class.getDeclaredField("values");
        values.setAccessible(true);
        assertNull(values.get(state));
        assertNull(values.get(same));
    }
}
