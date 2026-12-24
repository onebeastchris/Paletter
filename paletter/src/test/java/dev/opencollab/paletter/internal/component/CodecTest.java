package dev.opencollab.paletter.internal.component;

import dev.opencollab.paletter.PaletteReport;
import dev.opencollab.paletter.data.DataVersion;
import dev.opencollab.paletter.internal.PaletteReportBuilder;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.cloudburstmc.nbt.NbtMap;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CodecTest {
    private static final WireContext.Registry NO_REGISTRY = new WireContext.Registry() {
        @Override
        public boolean itemExists(@NonNull String identifier) {
            return false;
        }

        @Override
        public NbtMap blockStates(@NonNull String identifier) {
            return null;
        }
    };

    private final PaletteReportBuilder report = new PaletteReportBuilder();

    private WireContext at(int protocol) {
        return WireContext.of(DataVersion.of("test", protocol), report, "test", NO_REGISTRY).subject("test:block");
    }

    /** The leaf {@code codec} sends for {@code value} in a palette of {@code protocol}. */
    private <V> Object encode(Codec<V> codec, V value, int protocol) {
        WireNode out = new WireNode();
        new EncoderOps(at(protocol), out, "test:component").field("value", codec, value, v -> v);
        return out.build().get("value");
    }

    @Test
    void aNarrowerWindowSendsTheBoundWithAReport() {
        // a synthetic window: before 26.60 the leaf takes [0, 0.9], from 26.60 the wider range the builder checks
        Codec<Float> narrower = Codec.versioned(Condition.until(ComponentIndex.V26_60), Codec.FLOAT.clamped("value", 0.0, 0.9), Codec.FLOAT);
        assertEquals(0.9f, encode(narrower, 0.95f, ComponentIndex.V26_50));
        assertEquals(1, report.warnings().size());
        PaletteReport.Entry entry = report.warnings().getFirst();
        assertEquals(PaletteReport.COMPONENT_CHANGED, entry.code());
        assertTrue(entry.message().contains("test:component value 0.95 is sent as 0.9: the range is [0, 0.9]"), entry.message());

        assertEquals(0.95f, encode(narrower, 0.95f, ComponentIndex.V26_60), "the wider window sends it as set");
        assertEquals(0.5f, encode(narrower, 0.5f, ComponentIndex.V26_50));
        assertEquals(1, report.warnings().size(), "a value inside both windows is not reported");

        // an int leaf gets an int bound; decoding is the codec's own
        assertEquals((byte) 1, encode(Codec.BYTE.clamped("count", 1.0, null), -3, ComponentIndex.V26_50));
        assertEquals(0.95f, narrower.resolve(new DecoderOps(at(ComponentIndex.V26_50), NbtMap.EMPTY)).decode(0.95f));
    }

    @Test
    void bitsDecodeInTheOrderOfTheirBitsWhateverTheTableOrder() {
        Map<String, Long> table = Map.ofEntries(Map.entry("up", 2L), Map.entry("down", 1L), Map.entry("north", 4L), Map.entry("south", 8L));
        Codec<List<String>> bits = Codec.bits("byte", table);
        assertEquals(List.of("down", "up", "north", "south"), bits.decode((byte) 15));
        assertEquals(List.of("up", "south"), bits.decode((byte) 10));
    }

    @Test
    void aLineComputesAsTheRuleSays() {
        // use_duration: 0.35 seconds is 7 ticks in float arithmetic (6.99999988 in double, which truncates to 6)
        assertEquals(7, Codec.linear("int").times(20).float32().encode(0.35f));
        assertEquals(6, Codec.linear("int").times(20).encode(0.35f));
        // degrees as quarter turns, wrapped into [0, 4)
        Codec<Number> quarterTurns = Codec.linear("int").divide(90).wrap(4);
        assertEquals(3, quarterTurns.encode(-90f));
        assertEquals(1, quarterTurns.encode(450f));
        assertEquals((byte) 5, Codec.linear("byte").times(2).plus(1).encode(2));
    }
}
