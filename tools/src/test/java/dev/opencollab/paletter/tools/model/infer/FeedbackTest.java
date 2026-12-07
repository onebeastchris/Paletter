package dev.opencollab.paletter.tools.model.infer;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.opencollab.paletter.tools.model.Schema;
import dev.opencollab.paletter.tools.model.SchemaExtract;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** The limits read from BDS's content log, on lines as BDS 1.26.63.1 writes them. */
class FeedbackTest {
    private static final String BLOCK = "ERROR [Blocks] block_definitions | behavior_packs/paletter_spec | blocks/b_x_1.json |  -> components -> ";

    private static String facts(String component, String path, String... lines) {
        Feedback feedback = new Feedback();
        for (String line : lines) {
            feedback.add("block", line, null);
        }
        JsonObject json = feedback.json();
        return json.getAsJsonObject(component).getAsJsonArray(path).toString();
    }

    @Test
    void aDeprecatedMemberRejectsTheWholeComponent() {
        assertEquals("[\"deprecated\"]", facts("block:minecraft:unit_cube", "",
            BLOCK + "minecraft:unit_cube: member \"minecraft:unit_cube\" is deprecated"));
    }

    @Test
    void whatEverySchemaStatesIsLeftOut() {
        Feedback feedback = new Feedback();
        feedback.add("block", BLOCK + "minecraft:liquid_detection -> detection_rules: too many input elements, expected no more than 1", null);
        feedback.add("block", BLOCK + "minecraft:tick -> interval_range: wrong number of elements in fixed size container, expected exactly 2", null);
        Schema states = schema("{\"minecraft:liquid_detection\": {\"type\": \"object\", \"properties\": {\"detection_rules\": "
            + "{\"type\": \"array\", \"maxItems\": 1}}}}");
        Schema silent = schema("{\"minecraft:liquid_detection\": {\"type\": \"object\", \"properties\": {\"detection_rules\": {\"type\": \"array\"}}}}");

        feedback.withoutStated(List.of(states, silent));
        assertEquals("[\"maxItems 1\"]", feedback.json().getAsJsonObject("block:minecraft:liquid_detection").getAsJsonArray("detection_rules").toString(),
            "one schema does not state it: an add-on of that build would miss it");

        feedback.withoutStated(List.of(states));
        assertFalse(feedback.json().has("block:minecraft:liquid_detection"));
        assertEquals("[\"items 2\"]", feedback.json().getAsJsonObject("block:minecraft:tick").getAsJsonArray("interval_range").toString(),
            "what no schema states stays");
    }

    /** A schema with one stable block format holding these components. */
    private static Schema schema(String properties) {
        try {
            java.nio.file.Path docs = java.nio.file.Files.createTempDirectory("schema");
            java.nio.file.Path file = docs.resolve("json_schemas/server/block/1.26.60/Block Components.json");
            java.nio.file.Files.createDirectories(file.getParent());
            java.nio.file.Files.writeString(file, "{\"properties\": " + properties + "}");
            return Schema.of(SchemaExtract.extract(docs, "1.26.99.1"));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Test
    void listLengths() {
        assertEquals("[\"maxItems 1\"]", facts("block:minecraft:liquid_detection", "detection_rules",
            BLOCK + "minecraft:liquid_detection -> detection_rules: too many input elements, expected no more than 1"));
        assertEquals("[\"items 2\"]", facts("block:minecraft:tick", "interval_range",
            BLOCK + "minecraft:tick -> interval_range: wrong number of elements in fixed size container, expected exactly 2"));
    }

    @Test
    void theLimitOfTheSumOfTwoVectorMembers() {
        assertEquals("[\"box origin size -8,0,-8 8,16,8\"]", facts("block:minecraft:selection_box", "",
            BLOCK + "minecraft:selection_box: Invalid box size\"origin\" + \"size\", must be inside the following limit: Vec3(-8,0,-8) and Vec3(8,16,8)"));
        assertEquals("[\"box origin size -8,0,-8 8,24,8\"]", facts("block:minecraft:collision_box", "",
            BLOCK + "minecraft:collision_box: Invalid box sizeThe total of each \"origin\" + \"size\" pair, must be inside the following limit: "
                + "Vec3(-8,0,-8) and Vec3(8,24,8)"));
    }

    @Test
    void aRegexOfPlainAlternativesListsTheAcceptedStrings() {
        // an item line as BDS writes it (the enchantable slot): the alternation is the list of accepted strings
        Feedback item = new Feedback();
        item.add("item", "ERROR [Item]  'paletter:enchantable_5': Failed to parse field ' -> components -> minecraft:enchantable -> slot: "
            + "expected string to match the \"none|all|sword\" regex'", null);
        assertEquals("[\"values 'none', 'all', 'sword'\"]", item.json().getAsJsonObject("item:minecraft:enchantable").getAsJsonArray("slot").toString());
        // the anchors of a regex that is still a plain alternation do not matter
        assertEquals("[\"values 'a', 'b'\"]", facts("block:minecraft:x", "mode", BLOCK + "minecraft:x -> mode: expected string to match the \"^a|b$\" regex"));
        // a pattern that is more than an alternation (a character class, a group) lists nothing
        Feedback pattern = new Feedback();
        pattern.add("block", "ERROR [Blocks] block_definitions | behavior_packs/paletter_spec | blocks/b_x_1.json |  -> description -> menu_category -> group: "
            + "expected string to match the \"^\\S+$\" regex", null);
        assertEquals(1, pattern.json().size(), "only the generated marker");
    }

    @Test
    void theOrderOfTwoMembers() {
        assertEquals("[\"order min max\"]", facts("block:minecraft:random_offset", "x.range",
            BLOCK + "minecraft:random_offset -> x -> range: max value cannot be lower than min value"));
    }

    @Test
    void aValueAnotherFieldIsRefusedWith() {
        String line = BLOCK + "minecraft:geometry: Invalid bones: Cannot use bone visibility feature with: minecraft:geometry.full_block";
        // a variant of bone_visibility whose base has the identifier BDS names
        Feedback bones = new Feedback();
        bones.add("block", line, variant("bone_visibility", "{\"identifier\": \"minecraft:geometry.full_block\", \"bone_visibility\": {\"arm\": \"1.0\"}}"));
        String fact = "[\"conflicts identifier 'minecraft:geometry.full_block'\"]";
        assertEquals(fact, bones.json().getAsJsonObject("block:minecraft:geometry").getAsJsonArray("bone_visibility").toString());
        // a variant of the identifier whose base has bone_visibility: the same fact, of the field the message names
        Feedback identifier = new Feedback();
        identifier.add("block", line, variant("identifier", "{\"identifier\": \"minecraft:geometry.full_block\", \"bone_visibility\": {\"arm\": \"1.0\"}}"));
        assertEquals(fact, identifier.json().getAsJsonObject("block:minecraft:geometry").getAsJsonArray("bone_visibility").toString());
        assertEquals(1, identifier.json().getAsJsonObject("block:minecraft:geometry").size(), "nothing about the identifier itself");
        // a line about the value the variant gives its own field ties nothing, whatever else of the variant it quotes
        Feedback expression = new Feedback();
        expression.add("block", "ERROR [Components] block_definitions | behavior_packs/paletter_spec | blocks/b_geometry_1.json | Bad expression: +1, "
            + "for bone visibilities of bone bone_a of geometry geometry.paletter_cube",
            variant("bone_visibility", "{\"identifier\": \"geometry.paletter_cube\", \"uv_lock\": [\"bone_a\"], \"bone_visibility\": {\"bone_a\": \"+1\"}}"));
        assertEquals(1, expression.json().size(), "only the generated marker");
        // also when the value names the add-on's own identifiers, which the message writes as <id> without apostrophes (a
        // version BDS calls bad, 1.26.36.1 to 1.26.70.26)
        Feedback versioned = new Feedback();
        versioned.add("block", "ERROR [Components] block_definitions | behavior_packs/paletter_spec | blocks/b_geometry_1.json | Bad expression: "
            + "q.block_state('paletter:flag'), for bone visibilities of bone bone_a of geometry geometry.paletter_cube",
            variant("bone_visibility", "{\"identifier\": \"geometry.paletter_cube\", \"uv_lock\": [\"bone_a\"], \"bone_visibility\": "
                + "{\"bone_a\": {\"expression\": \"q.block_state('paletter:flag')\", \"version\": 50}}}"));
        assertEquals(1, versioned.json().size(), "only the generated marker");
        // a message that names no other field says nothing about one
        Feedback unnamed = new Feedback();
        unnamed.add("block", BLOCK + "minecraft:geometry: no geometry minecraft:geometry.full_block", variant("identifier",
            "{\"identifier\": \"minecraft:geometry.full_block\", \"bone_visibility\": {\"arm\": \"1.0\"}}"));
        assertEquals(1, unnamed.json().size(), "only the generated marker");
    }

    private static SpecCaptures.Variant variant(String path, String json) {
        return new SpecCaptures.Variant("paletter:b_geometry_1", "block", "blocks/b_geometry_1.json", "block:minecraft:geometry", "field", path,
            "label", null, JsonParser.parseString(json), List.of());
    }

    @Test
    void stepsOfRules() {
        Feedback feedback = new Feedback();
        feedback.step("block:minecraft:transformation", "rotation", 90);
        assertEquals("[\"step 90\"]", feedback.json().getAsJsonObject("block:minecraft:transformation").getAsJsonArray("rotation").toString());
    }
}
