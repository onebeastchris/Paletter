package dev.opencollab.paletter.tools.capture;

import dev.opencollab.paletter.tools.importer.Nbt;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The update report's table per experiment run, on a made-up spec capture with runs like those of BDS 1.26.70.26: a toggle that
 * changes a default (offhand_parity), one that gates a component (upcoming_creator_features) and one that changes nothing.
 */
class ExperimentReportTest {
    private static final String REJECTED = "ERROR [Blocks] block_definitions | behavior_packs/paletter_spec | blocks/b_climbable_1.json |"
        + " needs the experiment";

    private static NbtMap item(String name, int offHand) {
        return NbtMap.builder().putString("name", name).putBoolean("componentBased", true).putCompound("data", NbtMap.builder()
            .putCompound("components", NbtMap.builder().putCompound("item_properties", NbtMap.builder()
                .putByte("allow_off_hand", (byte) offHand).build()).build()).build()).build();
    }

    private static Path capture(Path dir, int offHand, List<NbtMap> blocks) throws Exception {
        Files.createDirectories(dir);
        Nbt.writeGzip(dir.resolve(ExperimentOverlay.ITEMS), NbtMap.builder().putList("items", NbtType.COMPOUND,
            List.of(item("paletter:allow_off_hand_1", offHand), item("paletter:allow_off_hand_2", offHand))).build());
        Nbt.writeGzip(dir.resolve(ExperimentOverlay.BLOCKS), NbtMap.builder().putList("blocks", NbtType.COMPOUND, blocks).build());
        return dir;
    }

    @Test
    void eachToggleSaysWhatItGatesAndWhichValuesItChanges(@TempDir Path tmp) throws Exception {
        Path spec = capture(tmp.resolve("spec"), 0, List.of());
        Files.writeString(spec.resolve("variants.json"), """
            [{"identifier": "paletter:allow_off_hand_1", "component": "item:minecraft:allow_off_hand"},
             {"identifier": "paletter:allow_off_hand_2", "component": "item:minecraft:allow_off_hand"},
             {"identifier": "paletter:b_climbable_1", "component": "block:minecraft:climbable"}]
            """);
        Files.writeString(spec.resolve("content-log.txt"), REJECTED + "\n");
        Map<String, List<String>> log = Map.of("paletter:b_climbable_1", List.of(REJECTED));
        Path runs = tmp.resolve(ExperimentOverlay.DIRECTORY);
        ExperimentOverlay.write(runs.resolve("offhand_parity"), "offhand_parity", "1.0.0.1", 1, List.of(), SpecCapture.leaves(spec), log,
            capture(tmp.resolve("offhand"), 1, List.of()), log);
        NbtMap climbable = NbtMap.builder().putString("name", "paletter:b_climbable_1").putCompound("properties", NbtMap.builder()
            .putCompound("components", NbtMap.builder().putCompound("minecraft:climbable", NbtMap.EMPTY).build()).build()).build();
        ExperimentOverlay.write(runs.resolve("upcoming_creator_features"), "upcoming_creator_features", "1.0.0.1", 1, List.of(),
            SpecCapture.leaves(spec), log, capture(tmp.resolve("creator"), 0, List.of(climbable)), Map.of());
        ExperimentOverlay.write(runs.resolve("nether_spawning_balance"), "nether_spawning_balance", "1.0.0.1", 1, List.of(),
            SpecCapture.leaves(spec), log, spec, log);

        Map<String, List<String>> tables = ExperimentReport.tables(spec);
        String header = "| Change | Component | Wire leaf | Without | With | Variants |";
        assertEquals(List.of(header, "|---|---|---|---|---|---|",
                "| value | `item:minecraft:allow_off_hand` | `item item_properties.allow_off_hand` | `0 (byte)` | `1 (byte)` | 2 |"),
            tables.get("offhand_parity"));
        assertEquals(List.of(header, "|---|---|---|---|---|---|", "| gates | `block:minecraft:climbable` | | rejected | taken | 1 |"),
            tables.get("upcoming_creator_features"));
        assertEquals(List.of("Changes nothing of the spec add-on (0 variants logged differently)."), tables.get("nether_spawning_balance"),
            "a toggle that changes nothing is one line");
    }
}
