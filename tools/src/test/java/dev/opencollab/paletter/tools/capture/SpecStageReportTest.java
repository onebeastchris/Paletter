package dev.opencollab.paletter.tools.capture;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.opencollab.paletter.tools.model.infer.SpecDiff.Change;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class SpecStageReportTest {
    private static Change change(String component, String variant, String path) {
        return new Change(component, variant, "label", path, "0 (byte)", "1 (byte)");
    }

    @Test
    void aFieldChangedInSeveralComponentsNamesTheirNumberInTheComponentCell() {
        List<String> table = SpecStage.fieldTable(List.of(
            change("item:minecraft:a", "a1", "item_properties.allow_off_hand"), change("item:minecraft:a", "a2", "item_properties.allow_off_hand"),
            change("item:minecraft:b", "b1", "item_properties.allow_off_hand"),
            change("item:minecraft:c", "c1", "minecraft:c.value")), List.of("offhand_parity"));
        assertEquals("| 2 components | `item_properties.allow_off_hand` | `0 (byte)` | `1 (byte)` | 3 variants | offhand_parity |", table.get(2));
        assertEquals("| `item:minecraft:c` | `minecraft:c.value` | `0 (byte)` | `1 (byte)` | 1 variants |  |", table.get(3));
    }

    private static final JsonObject MAPPINGS = JsonParser.parseString("""
        {"item:minecraft:dyeable": {"windows": [{"protocols": [1], "wire": ["minecraft:dyeable"]}]},
         "block:minecraft:geometry": {"windows": [{"protocols": [1], "wire": ["minecraft:geometry"]}]}}""").getAsJsonObject();

    @Test
    void aHandTransformIsReportedWhenItsOwnFieldChanged() {
        assertEquals("rgbColor", SpecStage.transformChanged(MAPPINGS, "item:minecraft:dyeable",
            List.of(change("item:minecraft:dyeable", "d1", "minecraft:dyeable.default_color[]"))));
        // a component-level transform: any change of the component's own wire data
        assertEquals("geometry", SpecStage.transformChanged(MAPPINGS, "block:minecraft:geometry",
            List.of(change("block:minecraft:geometry", "g1", "minecraft:geometry.identifier"))));
    }

    @Test
    void aSharedLeafOrAnotherFieldIsNoChangeOfTheTransform() {
        // the offhand_parity flip: the component only got a new protocol window
        assertNull(SpecStage.transformChanged(MAPPINGS, "item:minecraft:dyeable",
            List.of(change("item:minecraft:dyeable", "d1", "item_properties.allow_off_hand"))));
        assertNull(SpecStage.transformChanged(MAPPINGS, "item:minecraft:dyeable",
            List.of(change("item:minecraft:dyeable", "d1", "minecraft:dyeable.other_field"))));
    }
}
