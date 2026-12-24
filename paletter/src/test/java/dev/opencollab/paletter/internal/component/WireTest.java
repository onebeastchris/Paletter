package dev.opencollab.paletter.internal.component;

import dev.opencollab.paletter.Paletter;
import dev.opencollab.paletter.internal.PaletteReportBuilder;
import org.cloudburstmc.nbt.NbtMap;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The shared wire values of {@link Wire} the hand codecs and the generated codecs build on, as BDS sends them. */
class WireTest {
    private static final Paletter PALETTER = Paletter.bundled();

    private final PaletteReportBuilder report = new PaletteReportBuilder();
    private final WireContext ctx = WireContext.of(PALETTER.vanillaData(PALETTER.newest()), report, "test").subject("test:thing");

    @Test
    void aMolangNumberIsTheFloatInSixDecimals() {
        // every shape of the captures of BDS 1.26.36.1 to 1.26.70.26, as BDS sent it
        Map<String, String> captured = new java.util.LinkedHashMap<>();
        captured.put("0", "0.000000");
        captured.put("0.0", "0.000000");
        captured.put("1", "1.000000");
        captured.put("1.0", "1.000000");
        captured.put("0.5", "0.500000");
        captured.put("-1", "-1.000000");
        captured.put("0.1234567", "0.123457");
        captured.put("0.0078125", "0.007812");
        captured.put("16777217", "16777216.000000");
        captured.put("2", "2.000000");
        captured.put("-0", "-0.000000");
        captured.put("-0.5", "-0.500000");
        captured.put(".5", "0.500000");
        captured.put("1.", "1.000000");
        captured.put(" 1 ", "1.000000");
        captured.put("1e3", "1000.000000");
        captured.put("1e-3", "0.001000");
        captured.put("1.5E2", "150.000000");
        captured.forEach((text, sent) -> assertEquals(sent, Wire.molangNumber(text), text));
        for (String text : List.of("+1", "1 + 1", "1e+3", "0x10", "1f", "NaN", "Infinity", "1e39", "", "q.life_time")) {
            assertNull(Wire.molangNumber(text), text + " is not a number of a captured shape");
        }
    }

    /** A permutation's condition ({@link BlockCompiler#permutationComponents}): a number constant as a Molang number. */
    @Test
    void aPermutationConditionNumberIsAMolangNumber() {
        assertEquals("1.000000", Wire.molang("1"));
        assertEquals("0.007812", Wire.molang("0.0078125"));
        assertEquals("16777216.000000", Wire.molang("16777217"));
        assertEquals("0.500000", Wire.molang(".5"));
        assertEquals("q.block_state('a')", Wire.molang("q.block_state('a')"));
        assertEquals("paletter_b", Wire.molang("paletter_b"));
    }

    @Test
    void uvLockBonesAreInBdsOrder() {
        // the JSON list, then the list BDS 1.26.63.1 sent for it
        assertEquals(List.of("c", "b", "a"), Wire.byNameHash(List.of("a", "b", "c")));
        assertEquals(List.of("alpha", "beta", "zeta", "mid"), Wire.byNameHash(List.of("zeta", "alpha", "mid", "beta")));
        assertEquals(List.of("bone_a"), Wire.byNameHash(List.of("bone_a", "bone_a")));
        assertEquals(List.of("", "up", "body", "pivot", "root", "0", "Top", "lid"),
            Wire.byNameHash(List.of("lid", "pivot", "root", "up", "body", "0", "", "Top")));
        assertEquals(List.of("ÿ", "é", "ñandú", "🦴", "bone_ä", "~", "z", "e", "骨"),
            Wire.byNameHash(List.of("é", "e", "ñandú", "骨", "🦴", "z", "ÿ", "~", "bone_ä")));
    }

    @Test
    void descriptorStatesAreIntsAndAStringIsReportedAsZero() {
        // BDS 1.26.36.1 to 1.26.70.26: a state name the block lacks is sent as given
        assertEquals(1, Wire.states(ctx, Map.of("paletter_state", 1)).getInt("paletter_state"));
        assertTrue(report.entries().isEmpty(), report.entries().toString());
        // a string is 0 (pillar_axis x, y, z and w alike), a boolean 1 or 0
        assertEquals(NbtMap.builder().putInt("lever_direction", 0).putInt("open_bit", 1).build(),
            Wire.states(ctx, Map.of("lever_direction", "east", "open_bit", true)));
        assertEquals(1, report.warnings().size(), "the string's value is lost");
    }
}
