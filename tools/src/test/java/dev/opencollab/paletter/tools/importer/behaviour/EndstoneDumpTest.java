package dev.opencollab.paletter.tools.importer.behaviour;

import dev.opencollab.paletter.behaviour.BlockBehaviour;
import dev.opencollab.paletter.behaviour.BlockShape;
import dev.opencollab.paletter.behaviour.ItemBehaviour;
import dev.opencollab.paletter.block.component.MapColor;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EndstoneDumpTest {
    /** The schema before October 2026 (CloudburstMC/Data block_properties.json, Allay block_states_raw.json). */
    private static final String OLD = """
        [{"name": "minecraft:ice", "blockStateHash": 4294967295, "hardness": 0.5, "friction": 0.98, "isSolid": true,
          "lightDampening": 2, "mapColor": "#a0a0ffff", "tintMethod": "DefaultFoliage", "liquidReactionOnTouch": "BLOCKING",
          "collisionShape": [[0.0, 0.0, 0.0, 1.0, 1.0, 1.0]], "outlineShape": [0.0, 0.0, 0.0, 1.0, 1.0, 1.0],
          "liquidClipShape": [-1.2e36, 0, 0, 0, 0, 0], "newField": 1}]
        """;
    /** CloudburstMC/Data since October 2026: shapes under geometry, six decimal truncated numbers. */
    private static final String NEW = """
        [{"name": "minecraft:oak_stairs", "blockStateHash": 7, "hardness": 1.799999,
          "geometry": {"collision": {"space": "sampled", "boxes": [[0.0, 0.0, 0.0, 1.0, 0.5, 1.0], [0.0, 0.5, 0.0, 0.5, 1.0, 1.0]]},
                       "outline": {"space": "model_base", "box": [0.15, 0.0, 0.15, 0.699999, 0.6, 0.699999], "translation": "native_result"},
                       "visual": [0, 0, 0, 1, 1, 1], "modelPosition": {"samples": []}}}]
        """;

    @Test
    void readsTheOldSchema() throws IOException {
        Values<Integer> values = EndstoneDump.blocks(new StringReader(OLD));
        assertEquals(Map.of(-1, 0.98f), values.byKey.get(BlockBehaviour.FRICTION), "unsigned hashes wrap to int");
        assertEquals(Map.of(-1, true), values.byKey.get(BlockBehaviour.SOLID));
        assertEquals(Map.of(-1, 0xa0a0ffff), values.byKey.get(BlockBehaviour.MAP_COLOR));
        assertEquals(Map.of(-1, MapColor.TintMethod.DEFAULT_FOLIAGE), values.byKey.get(BlockBehaviour.MAP_COLOR_TINT_METHOD), "the add-on value");
        // the reaction as the Script API's three booleans
        assertEquals(Map.of(-1, true), values.byKey.get(BlockBehaviour.LIQUID_BLOCKING));
        assertEquals(Map.of(-1, false), values.byKey.get(BlockBehaviour.DESTROYED_BY_LIQUID));
        assertEquals(Map.of(-1, false), values.byKey.get(BlockBehaviour.LIQUID_SPREAD_CAUSES_SPAWN));
        assertEquals(Map.of(-1, BlockShape.FULL_CUBE), values.byKey.get(BlockBehaviour.COLLISION_SHAPE));
        assertEquals(Map.of("newField", 1), values.unmappedFields, "liquidClipShape is ignored, unknown fields reported");
    }

    @Test
    void readsTheGeometrySchemaAndUndoesTheTruncation() throws IOException {
        Values<Integer> values = EndstoneDump.blocks(new StringReader(NEW));
        assertEquals(1.8f, values.byKey.get(BlockBehaviour.DESTROY_TIME).get(7));
        assertEquals(BlockShape.of(0, 0, 0, 1, 0.5f, 1, 0, 0.5f, 0, 0.5f, 1, 1), values.byKey.get(BlockBehaviour.COLLISION_SHAPE).get(7));
        assertEquals(BlockShape.of(0.15f, 0, 0.15f, 0.7f, 0.6f, 0.7f), values.byKey.get(BlockBehaviour.OUTLINE_SHAPE).get(7));
        assertTrue(values.unmappedFields.isEmpty(), values.unmappedFields.toString());
    }

    @Test
    void notesWhatTheSourceSaysItPostProcessed() throws IOException {
        Values<Integer> values = EndstoneDump.blocks(new StringReader("""
            [{"name": "minecraft:door", "blockStateHash": 1, "geometry": {"collision": {"space": "sampled", "boxes": [[0, 0, 0, 0.1875, 1, 1]]},
                "outline": {"space": "sampled", "box": [0, 0, 0, 0.1875, 1, 1]}, "shapeSource": "door_state_correction"}},
             {"name": "minecraft:stone", "blockStateHash": 2, "geometry": {"collision": {"space": "sampled", "boxes": [[0, 0, 0, 1, 1, 1]]}}}]
            """));
        assertEquals(Map.of(1, "shapeSource: door_state_correction"), values.postProcessed.get(BlockBehaviour.COLLISION_SHAPE));
        assertEquals(Map.of(1, "shapeSource: door_state_correction"), values.postProcessed.get(BlockBehaviour.OUTLINE_SHAPE));
        assertTrue(values.reportsPostProcessing.contains(BlockBehaviour.COLLISION_SHAPE), "the stone has no note: it was not post-processed");
        assertTrue(values.unmappedFields.isEmpty(), values.unmappedFields.toString());
    }

    @Test
    void decodesOnlyWhatATruncationExplains() {
        assertEquals(1.8f, EndstoneDump.decode(1.799999));
        assertEquals(0.9f, EndstoneDump.decode(0.899999), "0.899999f and 0.9f both print so: the shorter");
        assertEquals(0.6f, EndstoneDump.decode(0.6));
        assertEquals(0.375f, EndstoneDump.decode(0.375));
        assertEquals(0.8f, EndstoneDump.decode(0.800000011920929));
        assertEquals(-1f, EndstoneDump.decode(-1));
        assertEquals(0.123456f, EndstoneDump.decode(0.123456));
    }

    @Test
    void recognisesBlockDumps() throws IOException {
        assertTrue(EndstoneDump.isBlockDump(new StringReader(OLD)));
        assertFalse(EndstoneDump.isBlockDump(new StringReader("[{\"name\": \"minecraft:x\", \"properties\": {}}]")));
        assertFalse(EndstoneDump.isBlockDump(new StringReader("{}")));
    }
}
