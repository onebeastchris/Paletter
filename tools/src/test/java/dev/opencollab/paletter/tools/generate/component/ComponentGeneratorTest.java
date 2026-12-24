package dev.opencollab.paletter.tools.generate.component;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.opencollab.paletter.tools.generate.component.ComponentGenerator.GenerationException;
import dev.opencollab.paletter.tools.generate.component.ComponentGenerator.Inputs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The component API generator on a small synthetic model, whose output is compiled. The model has every field kind the generator handles: a scalar with a
 * default and a BDS range, a required string, an enum written through a value table, a default BDS contradicts (left
 * unset), a nested object, a list of scalars, a list of objects, a map compiled by a hand transform, a union with a
 * scalar shorthand, a map for the keys of a keyed set, a vector, a boolean value form, a component constant, a protocol split (a field only the newer window
 * sends is dropped with a report warning in the older one), and deprecated and
 * experiment-gated components; a server-only component is left out.
 */
class ComponentGeneratorTest {

    // ---- Fixture -------------------------------------------------------------------------------------------------

    static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    static JsonObject components() {
        return json("""
            {"lists": {"item": "creator/Reference/Content/ItemReference/Examples/ItemComponentList.md",
                       "block": "creator/Reference/Content/BlockReference/Examples/BlockComponents/BlockComponentsList.md"},
             "components": [
              {"id": "item:test:widget", "kind": "item", "category": "component", "name": "test:widget", "status": "active",
               "doc": "A widget with `every` field kind.", "page": "creator/Reference/Content/ItemReference/Examples/ItemComponents/test_widget.md", "minFormatVersion": "1.20.0", "experiments": [],
               "forms": [{"type": "object"}],
               "fields": [
                 {"path": "count", "types": [{"type": "integer"}], "defaultValue": 1, "required": false, "enumValues": [], "examples": [], "doc": "How many."},
                 {"path": "label", "types": [{"type": "string"}], "required": true, "enumValues": [], "examples": [], "doc": "The label."},
                 {"path": "mode", "types": [{"type": "string", "ref": "Mode"}], "defaultValue": "fast", "required": false,
                  "enumValues": ["fast", "slow"], "examples": [], "doc": "The mode."},
                 {"path": "speed", "types": [{"type": "number"}], "defaultValue": 2, "required": false, "enumValues": [], "examples": [],
                  "doc": "The docs say 2; BDS sends 1.5 when omitted."},
                 {"path": "nested", "types": [{"type": "object", "ref": "Nested Thing"}], "required": false, "enumValues": [], "examples": [], "doc": "An object."},
                 {"path": "nested.x", "types": [{"type": "number"}], "defaultValue": 0, "required": false, "enumValues": [], "examples": [], "doc": ""},
                 {"path": "nested.flag", "types": [{"type": "boolean"}], "defaultValue": false, "required": false, "enumValues": [], "examples": [], "doc": ""},
                 {"path": "tags", "types": [{"type": "array", "items": {"type": "string"}}], "defaultValue": [], "required": false,
                  "enumValues": [], "examples": [], "doc": "Tags."},
                 {"path": "entries", "types": [{"type": "array", "items": {"type": "object", "ref": "Entry"}}], "required": false,
                  "enumValues": [], "examples": [], "doc": "Entries."},
                 {"path": "entries[].name", "types": [{"type": "string"}], "required": false, "enumValues": [], "examples": [], "doc": ""},
                 {"path": "colors", "types": [{"type": "map", "items": {"type": "string"}}], "required": false, "enumValues": [],
                  "examples": [], "doc": "Colors by part."},
                 {"path": "shape", "types": [{"type": "string"}, {"type": "object", "ref": "Shape"}], "required": false, "enumValues": [],
                  "examples": [], "doc": "A shape or its id."},
                 {"path": "shape.id", "types": [{"type": "string"}], "required": false, "enumValues": [], "examples": [], "doc": ""},
                 {"path": "shape.size", "types": [{"type": "integer"}], "defaultValue": 1, "required": false, "enumValues": [], "examples": [], "doc": ""},
                 {"path": "offset", "types": [{"type": "vec3"}], "defaultValue": [0, 1, 0], "required": false, "enumValues": [], "examples": [], "doc": ""},
                 {"path": "rarity", "types": [{"type": "string"}], "required": false, "enumValues": ["common", "rare"], "examples": [], "doc": "How rare."},
                 {"path": "stripes", "types": [{"type": "boolean"}, {"type": "array", "items": {"type": "string"}}], "required": false,
                  "enumValues": [], "examples": [], "doc": "Stripes on or off, or the striped parts."},
                 {"path": "outline", "types": [{"type": "boolean"}, {"type": "array", "items": {"type": "string"}}], "required": false,
                  "enumValues": [], "examples": [], "doc": "The outline on or off, or the outlined parts."},
                 {"path": "fuel", "types": [{"type": "string"}], "required": false, "enumValues": [], "examples": [], "doc": "The item it burns."},
                 {"path": "reach", "types": [{"type": "number"}], "defaultValue": 3, "required": true, "enumValues": [], "examples": [],
                  "doc": "The docs require it; BDS takes it omitted."}
               ], "notes": ["Renamed from `test:former` in 1.0."]},
              {"id": "item:test:gadget", "kind": "item", "category": "component", "name": "test:gadget", "status": "deprecated",
               "doc": "Old. Use test:widget instead.", "page": "", "experiments": ["Test Toggle"], "forms": [{"type": "object"}, {"type": "boolean"}],
               "fields": [{"path": "value", "types": [{"type": "boolean"}], "required": false, "enumValues": [], "examples": [], "doc": "On."},
                          {"path": "level", "types": [{"type": "integer"}], "required": false, "enumValues": [], "examples": [],
                           "doc": "Only sent from protocol 200 on."}],
               "notes": []},
              {"id": "block:test:hidden", "kind": "block", "category": "component", "name": "test:hidden", "status": "active",
               "doc": "Server side.", "page": "creator/Reference/Content/BlockReference/Examples/BlockComponents/minecraftBlock_hidden.md", "experiments": [], "forms": [{"type": "object"}], "fields": [], "notes": []},
              {"id": "block:test:slab", "kind": "block", "category": "component", "name": "test:slab", "status": "active",
               "doc": "Parts.", "page": "creator/Reference/Content/BlockReference/Examples/BlockComponents/minecraftBlock_slab.md", "experiments": [],
               "forms": [{"type": "array", "items": {"type": "object"}}, {"type": "object"}],
               "fields": [{"path": "[].size", "types": [{"type": "number"}], "defaultValue": 16, "required": false, "enumValues": [], "examples": [], "doc": "Size."}],
               "notes": []},
              {"id": "block:test:glow", "kind": "block", "category": "component", "name": "test:glow", "status": "active",
               "doc": "Light.", "page": "creator/Reference/Content/BlockReference/Examples/BlockComponents/minecraftBlock_glow.md", "experiments": [], "forms": [{"type": "integer"}], "fields": [], "notes": []},
              {"id": "item:test:old", "kind": "item", "category": "component", "name": "test:old", "status": "deprecated",
               "doc": "Gone.", "page": "creator/Reference/Content/ItemReference/Examples/ItemComponents/test_old.md", "experiments": [],
               "forms": [{"type": "object"}], "fields": [], "notes": []},
              {"id": "item:test:former", "kind": "item", "category": "component", "name": "test:former", "status": "deprecated",
               "doc": "Gone.", "page": "creator/Reference/Content/ItemReference/Examples/ItemComponents/test_former.md", "experiments": [],
               "forms": [{"type": "object"}], "fields": [], "notes": []},
              {"id": "item:test:count", "kind": "item", "category": "component", "name": "test:count", "status": "deprecated",
               "doc": "Gone.", "page": "creator/Reference/Content/ItemReference/Examples/ItemComponents/test_count.md", "experiments": [],
               "forms": [{"type": "object"}], "fields": [], "notes": []},
              {"id": "item:test:quiet", "kind": "item", "category": "component", "name": "test:quiet", "status": "active",
               "doc": "Server side.", "page": "creator/Reference/Content/ItemReference/Examples/ItemComponents/test_quiet.md", "experiments": [],
               "forms": [{"type": "object"}], "fields": [], "notes": []},
              {"id": "item:test:ancient", "kind": "item", "category": "component", "name": "test:ancient", "status": "deprecated",
               "doc": "Gone.", "page": "not/below/creator.md", "experiments": [], "forms": [{"type": "object"}], "fields": [], "notes": []}
            ]}""");
    }

    static JsonObject mappings() {
        return json("""
            {"captures": [{"capture": "data/bds/8.8.8/spec", "bdsVersion": "8.8.8", "dataVersion": "8.8", "protocol": 100, "windowProtocol": 100,
                           "firstCustomBlockId": 10000, "blockItemIdPlusBlockId": 255},
                         {"capture": "data/bds/9.9.9/spec", "bdsVersion": "9.9.9", "dataVersion": "9.9", "protocol": 200, "windowProtocol": 200,
                           "firstCustomBlockId": 10000, "blockItemIdPlusBlockId": 255}],
             "traitStates": {"test:turn": {
               "test:facing": {"windows": [{"protocols": [100, 200], "states": [{"name": "test:facing", "type": "string", "values": ["south", "north"],
                                "valuesFrom": "the vanilla state test:facing", "default": "verified (name and default): a hash"}]}]},
               "test:links": {"windows": [{"protocols": [100, 200], "states": [
                               {"name": "test:link_a", "type": "bool", "values": [0, 1], "valuesFrom": "the vanilla state test:link_a",
                               "default": "unverified: no hash"},
                              {"name": "test:part", "type": "int", "values": [0, 1, 2], "valuesFrom": "the docs", "default": "unverified: no hash"}]}]},
               "test:spin": {"windows": [{"protocols": [100], "unsupported": {"state": "test:spin", "reason": "BDS 8.8.8 lists test:spin as [a, a]",
                               "evidence": ["BDS 8.8.8's Script API dump lists test:spin as [a, a]"]}},
                             {"protocols": [200], "states": [{"name": "test:spin", "type": "int", "values": [0, 1], "valuesFrom": "BDS 9.9.9",
                               "default": "unverified: no hash"}]}]}}},
             "components": {
              "item:test:widget": {"windows": [{"protocols": [100, 200], "status": "sent", "wire": ["test:widget"], "constants": {"test:widget.version": "2 (int)"},
                "fields": {
                  "count": {"status": "inferred", "rules": [{"kind": "identity", "nbt": "int", "tags": [], "wire": "test:widget.count"}],
                            "whenAbsent": {"test:widget.count": "1 (int)"}},
                  "label": {"status": "inferred", "rules": [{"kind": "identity", "nbt": "string", "tags": [], "wire": "test:widget.label"}]},
                  "mode": {"status": "inferred", "rules": [{"kind": "table", "table": {"fast": "0", "slow": "1"}, "nbt": "byte", "tags": [],
                           "wire": "test:widget.mode"}], "whenAbsent": {"test:widget.mode": "0 (byte)"}},
                  "speed": {"status": "inferred", "rules": [{"kind": "linear", "scale": 20.0, "offset": 0.0, "nbt": "int", "tags": [],
                            "wire": "test:widget.ticks"}], "whenAbsent": {"test:widget.ticks": "30 (int)"}},
                  "nested": {"status": "inferred", "rules": [], "whenAbsent": {"test:widget.nested.x": "omitted", "test:widget.nested.flag": "omitted"}},
                  "nested.x": {"status": "inferred", "rules": [{"kind": "identity", "nbt": "float", "tags": [], "wire": "test:widget.nested.x"}]},
                  "nested.flag": {"status": "inferred", "rules": [{"kind": "identity", "nbt": "byte", "tags": [], "wire": "test:widget.nested.flag"}]},
                  "tags": {"status": "inferred", "rules": [{"kind": "identity", "element": 0, "nbt": "string", "tags": [], "wire": "test:widget.tags[]"}]},
                  "entries": {"status": "inferred", "rules": [{"kind": "structure", "tags": [], "wire": "test:widget.entries[].name"}]},
                  "entries[].name": {"status": "inferred", "rules": [{"kind": "identity", "nbt": "string", "tags": [], "wire": "test:widget.entries[].name"}]},
                  "colors": {"status": "hand-rule"},
                  "shape": {"status": "inferred", "rules": [{"kind": "identity", "nbt": "string", "tags": [], "wire": "test:widget.shape.id"}]},
                  "shape.id": {"status": "inferred", "rules": [{"kind": "identity", "nbt": "string", "tags": [], "wire": "test:widget.shape.id"}]},
                  "shape.size": {"status": "inferred", "rules": [{"kind": "identity", "nbt": "short", "tags": [], "wire": "test:widget.shape.size"}]},
                  "rarity": {"status": "inferred", "rules": [{"kind": "table", "table": {"common": "common", "odd": "common", "rare": "rare"}, "nbt": "string",
                             "tags": [], "wire": "test:widget.rarity"}], "whenAbsent": {"test:widget.rarity": "common (string)"}},
                  "stripes": {"status": "hand-rule"},
                  "outline": {"status": "hand-rule"},
                  "fuel": {"status": "inferred", "rules": [{"kind": "identity", "nbt": "string", "tags": [], "wire": "test:widget.fuel"}]},
                  "reach": {"status": "inferred", "rules": [{"kind": "identity", "nbt": "float", "tags": [], "wire": "test:widget.reach"}],
                            "whenAbsent": {"test:widget.reach": "3.0 (float)"}},
                  "offset": {"status": "inferred", "rules": [{"kind": "identity", "element": 0, "nbt": "float", "tags": [], "wire": "test:widget.ox"},
                             {"kind": "identity", "element": 1, "nbt": "float", "tags": [], "wire": "test:widget.oy"},
                             {"kind": "identity", "element": 2, "nbt": "float", "tags": [], "wire": "test:widget.oz"}]}
                }}]},
              "item:test:gadget": {"windows": [{"protocols": [100], "status": "sent", "wire": ["test:gadget"],
                "forms": {"boolean": {"status": "inferred", "rules": [{"kind": "identity", "nbt": "byte", "tags": [], "wire": "test:gadget.value"}]}},
                "fields": {"value": {"status": "inferred", "rules": [{"kind": "identity", "nbt": "byte", "tags": [], "wire": "test:gadget.value"}]}}},
                {"protocols": [200], "status": "sent", "wire": ["test:gadget"],
                  "fields": {"value": {"status": "inferred", "rules": [{"kind": "identity", "nbt": "byte", "tags": [], "wire": "test:gadget.on"}]},
                             "level": {"status": "inferred", "rules": [{"kind": "identity", "nbt": "int", "tags": [], "wire": "test:gadget.level"}]}}}]},
              "block:test:hidden": {"windows": [{"protocols": [100, 200], "status": "server-only", "fields": {}}]},
              "block:test:slab": {"windows": [{"protocols": [100], "status": "sent", "wire": ["test:slab"], "fields": {"[].size": {"status": "hand-rule"}}},
                {"protocols": [200], "status": "sent", "wire": ["test:slab"], "forms": {"object": {"status": "rejected"}},
                  "fields": {"[].size": {"status": "hand-rule"}}}]},
              "block:test:glow": {"windows": [{"protocols": [100], "status": "server-only", "fields": {}},
                {"protocols": [200], "status": "sent", "wire": ["test:glow"],
                  "forms": {"integer": {"status": "inferred", "rules": [{"kind": "identity", "nbt": "byte", "tags": [], "wire": "test:glow.emission"}]}},
                  "fields": {}}]},
              "item:test:old": {"windows": [{"protocols": [100, 200], "status": "rejected", "note": "item:test:old has been deprecated. Use test:widget instead", "fields": {}}]},
              "item:test:former": {"windows": [{"protocols": [100, 200], "status": "rejected", "fields": {}}]},
              "item:test:count": {"windows": [{"protocols": [100, 200], "status": "rejected", "fields": {}}]},
              "item:test:quiet": {"windows": [{"protocols": [100, 200], "status": "server-only", "fields": {}}]},
              "item:test:ancient": {"windows": [{"protocols": [100, 200], "status": "rejected", "fields": {}}]}
            }}""");
    }

    /** The window of a fixture component that holds for every protocol (the fixture's components with one window). */
    static JsonObject window(JsonObject mappings, String id) {
        return dev.opencollab.paletter.tools.model.MappingWindows.oldest(mappings.getAsJsonObject("components").getAsJsonObject(id));
    }

    /** A component of one window for the given protocols. */
    static JsonObject oneWindow(JsonObject window, int... protocols) {
        JsonArray list = new JsonArray();
        for (int p : protocols) {
            list.add(p);
        }
        window.add("protocols", list);
        JsonArray windows = new JsonArray();
        windows.add(window);
        JsonObject component = new JsonObject();
        component.add("windows", windows);
        return component;
    }

    /** One union shape for two fields: they share the sealed type. */
    private static final String STRIPES = "{\"name\": \"Stripes\", \"variants\": {\"boolean\": \"On\", \"array<string>\": \"Names\"}}";

    static Inputs inputs() {
        return new Inputs(components(), json("{\"errata\": [], \"replacedBy\": {\"item:test:ancient\": {\"by\": [\"item:test:widget\"], \"evidence\": \"hand evidence\"}}}"),
            json("{\"item:test:widget\": {\"count\": [\"range 1 64\"]}}"), mappings(),
            Map.of("item:test:widget:colors", "iconTextures", "item:test:widget:stripes", "iconTextures", "item:test:widget:outline", "iconTextures",
                "block:test:slab:[]", "iconTextures"),
            json("{\"since\": \"1.0.0\", \"keyedExtras\": {\"item:test:widget\": "
                + "{\"from\": \"nested\", \"field\": \"moreNested\", \"doc\": \"Nested things under any other key.\"}}, "
                + "\"openEnums\": [\"item:test:widget:rarity\"], \"optional\": [\"item:test:widget:reach\"], "
                + "\"descriptors\": {\"item:test:widget:fuel\": \"item\"}, "
                + "\"unions\": {\"item:test:widget:stripes\": " + STRIPES + ", \"item:test:widget:outline\": " + STRIPES + "}, "
                + "\"rootLists\": {\"block:test:slab\": \"parts\"}, "
                + "\"forms\": {\"block:test:slab\": {\"object\": {\"listElementOf\": \"parts\"}}}}"), "9.0.0",
            new ComponentGenerator.Context(Set.of()), new JsonObject(), dev.opencollab.paletter.tools.model.Schema.NONE);
    }

    // ---- Golden files --------------------------------------------------------------------------------------------

    @Test
    void theSyntheticOutputCompiles(@TempDir Path temp) throws IOException {
        compile(ComponentGenerator.generate(inputs()), temp.resolve("main"));
        compile(ComponentGenerator.generate(lamp()), temp.resolve("lamp"));
        compile(ComponentGenerator.generate(sharedLeafToggle()), temp.resolve("toggle"));
    }

    /** Compiles generated sources against the paletter classes, as they are compiled in the paletter module. */
    private static void compile(Map<String, String> files, Path dir) throws IOException {
        // The fixture's hand transforms borrow the name of a hand codec (iconTextures): a stub of its class (used in place of
        // the real one) takes any value
        Map<String, String> all = new java.util.TreeMap<>(files);
        all.put("dev/opencollab/paletter/internal/component/LookupCodecs.java", """
            package dev.opencollab.paletter.internal.component;

            public final class LookupCodecs {
                public static void iconTextures(Ops ops, Object c, Object b) {
                }
            }
            """);
        List<String> sources = new ArrayList<>();
        for (Map.Entry<String, String> file : all.entrySet()) {
            if (file.getKey().endsWith(".java")) {
                Path path = dir.resolve("src").resolve(file.getKey());
                Files.createDirectories(path.getParent());
                Files.writeString(path, file.getValue());
                sources.add(path.toString());
            }
        }
        List<String> args = new ArrayList<>(List.of("-d", dir.resolve("classes").toString(), "-classpath", System.getProperty("java.class.path"),
            "-proc:none", "-Xlint:-options"));
        args.addAll(sources);
        java.io.ByteArrayOutputStream errors = new java.io.ByteArrayOutputStream();
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, errors, errors, args.toArray(String[]::new)),
            "generated sources do not compile: " + errors);
    }

    @Test
    void aRetiredComponentIsOmittedWithItsReasonAndItsReplacement() {
        Inputs in = inputs();
        in.api().add("retired", json("{\"item:test:former\": \"BDS sends nothing for it\"}"));
        ApiModel model = ComponentGenerator.model(in);
        assertEquals("retired, never on the wire: BDS sends nothing for it", model.omitted.get("item:test:former"));
        assertTrue(model.components.stream().noneMatch(c -> c.id.equals("item:test:former")));
        assertTrue(model.components.stream().anyMatch(c -> c.id.equals("item:test:old")), "the others stay generated");
    }

    @Test
    void theModelHasTheComponentsOfTheFixture() {
        ApiModel model = ComponentGenerator.model(inputs());
        assertEquals(Set.of("item:test:gadget", "block:test:glow", "item:test:widget", "block:test:hidden", "item:test:old", "item:test:former",
                "item:test:count", "item:test:ancient", "item:test:quiet", "block:test:slab"),
            model.components.stream().map(c -> c.id).collect(java.util.stream.Collectors.toSet()));
        assertEquals(Set.of(), model.omitted.keySet(), "server only and rejected components are generated too");
        // Server only in every window: the whole range, no bounds
        ApiModel.Comp hidden = model.component("block:test:hidden");
        assertTrue(hidden.serverOnly != null && !hidden.serverOnly.bounded());
        assertTrue(hidden.neverSent());
        assertEquals(null, hidden.rejected);
        // Rejected in every window (the oldest capture included)
        ApiModel.Comp old = model.component("item:test:old");
        assertTrue(old.rejected != null && old.rejected.since() == Integer.MIN_VALUE);
        assertEquals(null, old.serverOnly);
        ApiModel.Comp widget = model.components.stream().filter(c -> c.id.equals("item:test:widget")).findFirst().orElseThrow();
        ApiModel.Field speed = widget.root.fields.stream().filter(f -> f.json.equals("speed")).findFirst().orElseThrow();
        // BDS contradicts the docs default 2: the default is what BDS sends when it is omitted, back through the line (30 / 20)
        assertEquals(1.5, speed.defaultValue.getAsDouble());
        assertFalse(speed.nullable());
        ApiModel.Field count = widget.root.fields.stream().filter(f -> f.json.equals("count")).findFirst().orElseThrow();
        assertEquals(1.0, count.min);
        assertEquals(64.0, count.max);
        ApiModel.Comp gadget = model.components.stream().filter(c -> c.id.equals("item:test:gadget")).findFirst().orElseThrow();
        assertEquals(2, gadget.windows.size());
        assertEquals(Integer.MIN_VALUE, gadget.windows.get(0).since());
        assertEquals(200, gadget.windows.get(0).until());
        assertEquals(200, gadget.windows.get(1).since());
    }

    @Test
    void aHandTransformOfAGoneComponentOrFieldFailsTheGeneration() {
        Inputs gone = inputs();
        Map<String, String> transforms = new java.util.TreeMap<>(gone.transforms());
        transforms.put("item:test:gone:", "x");
        transforms.put("item:test:widget:removed.field", "y");
        GenerationException e = assertThrows(GenerationException.class, () -> ComponentGenerator.generate(
            new Inputs(gone.components(), gone.fixtures(), gone.feedback(), gone.mappings(), transforms, gone.api(), gone.since(), gone.context(),
                gone.history(), gone.schema())));
        assertEquals("hand transforms that name no component or field of the model (renamed or removed in the docs?): "
            + "item:test:gone: (no such component); item:test:widget:removed.field (no such field)", e.getMessage());
    }

    @Test
    void handInputThatNamesNoComponentFailsTheGeneration() {
        Inputs in = inputs();
        in.fixtures().add("samples", json("{\"item:test:widget:label\": \"x\", \"item:test:gone:x\": 1}"));
        in.api().add("types", json("{\"block:test:renamed:field\": \"Field\"}"));
        GenerationException e = assertThrows(GenerationException.class, () -> ComponentGenerator.generate(in));
        assertTrue(e.getMessage().contains("fixtures.json samples: item:test:gone:x; api.json types: block:test:renamed:field"), e.getMessage());
        assertFalse(e.getMessage().contains("item:test:widget:label"), "an entry of a component of the model is no orphan: " + e.getMessage());
    }

    // ---- Links and annotations -----------------------------------------------------------------------------------

    @Test
    void aScaleOfOneOverNDivides() {
        // degrees -> quarter turns: 90 * 0.011111 would truncate to 0 in an int leaf, 90 / 90.0 does not
        Inputs in = inputs();
        window(in.mappings(), "item:test:widget").getAsJsonObject("fields").getAsJsonObject("speed")
            .getAsJsonArray("rules").get(0).getAsJsonObject().addProperty("scale", 0.011111);
        String source = Encoders.item(ComponentGenerator.generate(in));
        assertTrue(source.contains(".divide(90)"), source);
    }

    @Test
    void aMolangTypeIsTheHandWrittenMolangValue() {
        // api.json types "map<molang>": a map of Molang expressions with their optional version
        Inputs in = inputs();
        if (!in.api().has("types")) {
            in.api().add("types", new JsonObject());
        }
        in.api().getAsJsonObject("types").addProperty("item:test:widget:colors", "map<molang>");
        String source = ComponentGenerator.generate(in).get("dev/opencollab/paletter/item/component/Widget.java");
        assertTrue(source.contains("import dev.opencollab.paletter.Molang;"), source);
        assertTrue(source.contains("Map<String, Molang> colors()"), source);
    }

    @Test
    void anExternalEnumIsTheHandWrittenTypeAndNullWritesItsNullValue() {
        // api.json externalEnums: a hand-written enum instead of a value class; null writes what the value nullAs writes
        Inputs in = inputs();
        for (JsonElement field : in.components().getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonArray("fields")) {
            if (field.getAsJsonObject().get("path").getAsString().equals("mode")) {
                field.getAsJsonObject().remove("defaultValue");
            }
        }
        in.api().add("externalEnums", json("{\"item:test:widget:mode\": {\"class\": \"example.Speed\", \"accessor\": \"id\", \"nullAs\": \"slow\"}}"));
        Map<String, String> files = ComponentGenerator.generate(in);
        String widget = files.get("dev/opencollab/paletter/item/component/Widget.java");
        assertTrue(widget.contains("import example.Speed;"), widget);
        assertTrue(widget.contains("public @Nullable Speed mode()"), widget);
        assertTrue(widget.contains("Optional (null: {@code slow})"), widget);
        assertFalse(widget.contains("class Mode"), widget);
        String wire = Encoders.item(files);
        // the hand-written enum's add-on string is its accessor's
        assertTrue(wire.contains(").<Speed>comap(v -> v.id())"), wire);
        // null is written as slow: the table's 1
        assertTrue(wire.contains(".unset((byte) 1), c, Widget::mode, b::mode);"), wire);
    }

    @Test
    void aNumberWithoutAUsableDefaultIsNullableOnlyWhereOmittingItDiffersOnTheWire() {
        // BDS sends nothing for the leaf when the field is omitted: no value says that, so the field stays nullable
        Inputs in = inputs();
        speedMappings(in).forEach(m -> m.add("whenAbsent", json("{\"test:widget.ticks\": \"omitted\"}")));
        ApiModel.Field speed = ComponentGenerator.model(in).component("item:test:widget").root.fields.stream()
            .filter(f -> "speed".equals(f.json)).findFirst().orElseThrow();
        assertTrue(speed.nullable());
        // No docs default and nothing shows what BDS sends: the default is unknown, so the field is required
        in = inputs();
        speedMappings(in).forEach(m -> m.remove("whenAbsent"));
        for (JsonElement field : in.components().getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonArray("fields")) {
            if (field.getAsJsonObject().get("path").getAsString().equals("speed")) {
                field.getAsJsonObject().remove("defaultValue");
            }
        }
        speed = ComponentGenerator.model(in).component("item:test:widget").root.fields.stream()
            .filter(f -> "speed".equals(f.json)).findFirst().orElseThrow();
        assertTrue(speed.required);
    }

    /** The mapping of the widget's speed in every window. */
    private static List<JsonObject> speedMappings(Inputs in) {
        List<JsonObject> out = new ArrayList<>();
        for (JsonElement w : in.mappings().getAsJsonObject("components").getAsJsonObject("item:test:widget").getAsJsonArray("windows")) {
            JsonObject fields = w.getAsJsonObject().getAsJsonObject("fields");
            if (fields != null && fields.has("speed")) {
                out.add(fields.getAsJsonObject("speed"));
            }
        }
        return out;
    }

    @Test
    void aRoundedLineComputesAsBdsDoes() {
        // use_duration: the float product, truncated by the integral conversion (BDS sends 0.35 seconds as 7 ticks)
        Inputs in = inputs();
        JsonObject rule = window(in.mappings(), "item:test:widget").getAsJsonObject("fields").getAsJsonObject("speed")
            .getAsJsonArray("rules").get(0).getAsJsonObject();
        rule.addProperty("arithmetic", "float32");
        rule.addProperty("rounding", "truncate");
        String source = Encoders.item(ComponentGenerator.generate(in));
        assertTrue(source.contains("Codec.linear(\"int\").times(20).float32()"), source);
        // a rounding other than truncation has no runtime codec (today's data has none): the generation names a hand codec
        rule.addProperty("arithmetic", "double");
        rule.addProperty("rounding", "half-even");
        GenerationException e = assertThrows(GenerationException.class, () -> ComponentGenerator.generate(in));
        assertTrue(e.getMessage().contains("linear") && e.getMessage().contains("name a hand codec"), e.getMessage());
    }

    @Test
    void theConstructorChecksTheLimitsOfAValueForm() {
        // What BDS says about the component's value itself (path "") limits the field of its value form
        Inputs in = inputs();
        in.feedback().add("block:test:glow", json("{\"\": [\"max 15\"]}"));
        String glow = ComponentGenerator.generate(in).get("dev/opencollab/paletter/block/component/Glow.java");
        assertTrue(glow.contains("""
                private Glow(int value) {
                    Check.range("Glow.value", value, null, 15.0);
                    this.value = value;
                }
            """), glow);
        // Text the generator writes keeps its Javadoc tags
        assertTrue(glow.contains("(add-on JSON {@code \"test:glow\": <integer>})"), glow);
    }

    /**
     * A component whose object {@code geo} has an inferred {@code id} and a {@code bones} map only a hand transform compiles.
     * BDS of protocol 100 never varied the map (a constant), BDS of protocol 200 did; the variants of {@code bones} were
     * compared with the control, so its rules also name the sibling's leaf.
     */
    private static Inputs lamp() {
        Inputs in = inputs();
        in.components().getAsJsonArray("components").add(json("""
            {"id": "block:test:lamp", "kind": "block", "category": "component", "name": "test:lamp", "status": "active",
             "doc": "A lamp.", "page": "", "experiments": [], "forms": [{"type": "object"}], "notes": [],
             "fields": [
               {"path": "geo", "types": [{"type": "object", "ref": "Geo"}], "required": true, "enumValues": [], "examples": [], "doc": "The geometry."},
               {"path": "geo.id", "types": [{"type": "string"}], "required": false, "enumValues": [], "examples": [], "doc": "Its name."},
               {"path": "geo.bones", "types": [{"type": "map", "items": {"type": "string"}}], "defaultValue": {}, "required": false,
                "enumValues": [], "examples": [], "doc": "Its bones."}
             ]}"""));
        String id = """
            "geo.id": {"status": "inferred", "rules": [{"kind": "identity", "nbt": "string", "tags": [], "wire": "test:lamp.geo.id"}],
                       "whenAbsent": {"test:lamp.geo.id": "none (string)"}}""";
        in.mappings().getAsJsonObject("components").add("block:test:lamp", json("""
            {"windows": [{"status": "sent", "wire": ["test:lamp"], "protocols": [100],
             "constants": {"test:lamp.geo.bones": "{} (compound)", "test:lamp.geo.solid": "0 (byte)"},
             "fields": {"geo": {"status": "inferred", "rules": []}, %s, "geo.bones": {"status": "dropped"}}},
             {"status": "sent", "wire": ["test:lamp"], "protocols": [200],
               "constants": {"test:lamp.geo.solid": "0 (byte)"},
               "fields": {"geo": {"status": "inferred", "rules": []}, %s,
                 "geo.bones": {"status": "hand-rule", "transform": "iconTextures",
                   "rules": [{"kind": "empty-map", "nbt": "compound", "tags": [], "wire": "test:lamp.geo.bones"},
                             {"kind": "constant", "value": "1.000000", "mapEntry": true, "nbt": "string", "tags": [], "wire": "test:lamp.geo.bones.arm"},
                             {"kind": "constant", "value": "paletter", "nbt": "string", "tags": ["injected-default"], "wire": "test:lamp.geo.id"}],
                   "whenAbsent": {"test:lamp.geo.bones": "{} (compound)", "test:lamp.geo.id": "none (string)"}}}}]}""".formatted(id, id)));
        Map<String, String> transforms = new java.util.TreeMap<>(in.transforms());
        transforms.put("block:test:lamp:geo.bones", "iconTextures");
        return new Inputs(in.components(), in.fixtures(), in.feedback(), in.mappings(), transforms, in.api(), in.since());
    }

    @Test
    void aFieldTransformSitsBesideInferredSiblings() {
        String wire = Encoders.component(ComponentGenerator.generate(lamp()), "block/LampCodec.java");
        String lamp = wire.substring(wire.indexOf("public static @Nullable Lamp describe("));
        lamp = lamp.substring(0, lamp.indexOf("\n    }\n") + 1);
        // The sibling keeps its inferred rule and its absent value (its codec's unset), although the transformed field's
        // variants touched its leaf
        assertTrue(lamp.contains("o0.field(\"test:lamp.geo.id\", Codec.STRING.unset(\"none\"), x1, Lamp.Geo::id, b2::id);"), lamp);
        // The transform is called with the object that holds the field, after the generic rules
        assertTrue(lamp.indexOf("LookupCodecs.iconTextures(o0, x1, b2);") > lamp.indexOf("o0.field(\"test:lamp.geo.id\""), lamp);
        // What the transform writes is not written as a constant first; a constant nothing else writes still is
        assertFalse(lamp.contains("\"test:lamp.geo.bones\""), lamp);
        assertTrue(lamp.contains("ops.constant(\"test:lamp.geo.solid\", (byte) 0);"), lamp);
        // so the two windows encode alike and are one
        assertFalse(wire.contains("until200") || wire.contains("from200"), "the windows differ only in a constant the transform overwrites");
    }

    @Test
    void theRecordConstructorChecksAnOrderBdsDemands() {
        // bds-feedback.json: BDS refused a max below the min of the object
        Inputs in = lamp();
        in.components().getAsJsonArray("components").asList().stream().map(JsonElement::getAsJsonObject)
            .filter(c -> c.get("id").getAsString().equals("block:test:lamp")).findFirst().orElseThrow().getAsJsonArray("fields").addAll(json("""
                {"fields": [
                  {"path": "geo.span", "types": [{"type": "object", "ref": "Span"}], "required": false, "enumValues": [], "examples": [], "doc": ""},
                  {"path": "geo.span.min", "types": [{"type": "integer"}], "defaultValue": 0, "required": false, "enumValues": [], "examples": [], "doc": ""},
                  {"path": "geo.span.max", "types": [{"type": "integer"}], "required": false, "enumValues": [], "examples": [], "doc": ""}
                ]}""").getAsJsonArray("fields"));
        in.feedback().add("block:test:lamp", json("{\"geo.span\": [\"order min max\"]}"));
        // Optional by hand: nothing shows what BDS sends without max, which would make it required
        in.api().getAsJsonArray("optional").add("block:test:lamp:geo.span.max");
        String lamp = ComponentGenerator.generate(in).get("dev/opencollab/paletter/block/component/Lamp.java");
        // max is not required, so it can be unset: checked only when it is set
        assertTrue(lamp.contains("""
                        if (max != null) {
                            Check.order("Lamp.Span", "min", min, "max", max);
                        }
            """), lamp);
        assertTrue(lamp.contains("Not below {@code min} (Bedrock 9.9)"), lamp);
    }

    @Test
    void theRecordConstructorAllowsOneOfTwoFormsBdsRejectsTogether() {
        // bds-feedback.json: BDS refused an object with both forms ("origin"/"size" cannot be combined with "min"/"max")
        Inputs in = lamp();
        in.components().getAsJsonArray("components").asList().stream().map(JsonElement::getAsJsonObject)
            .filter(c -> c.get("id").getAsString().equals("block:test:lamp")).findFirst().orElseThrow().getAsJsonArray("fields").addAll(json("""
                {"fields": [
                  {"path": "geo.box", "types": [{"type": "object", "ref": "Box"}], "required": false, "enumValues": [], "examples": [], "doc": ""},
                  {"path": "geo.box.origin", "types": [{"type": "vec3"}], "defaultValue": [-8, 0, -8], "required": false, "enumValues": [], "examples": [], "doc": ""},
                  {"path": "geo.box.size", "types": [{"type": "vec3"}], "defaultValue": [16, 16, 16], "required": false, "enumValues": [], "examples": [], "doc": ""},
                  {"path": "geo.box.min", "types": [{"type": "vec3"}], "required": false, "enumValues": [], "examples": [], "doc": ""},
                  {"path": "geo.box.max", "types": [{"type": "vec3"}], "required": false, "enumValues": [], "examples": [], "doc": ""}
                ]}""").getAsJsonArray("fields"));
        in.feedback().add("block:test:lamp", json("{\"\": [\"constraint \\\"origin\\\"/\\\"size\\\" cannot be combined with \\\"min\\\"/\\\"max\\\"\"]}"));
        String lamp = ComponentGenerator.generate(in).get("dev/opencollab/paletter/block/component/Lamp.java");
        assertTrue(lamp.contains("Check.oneForm(\"Lamp.Box\", \"origin/size\", origin != null || size != null, \"min/max\", min != null || max != null);"), lamp);
        // the fields of a form are unset by default, so that the form is known
        assertFalse(lamp.contains("origin = Vector3f.from("), lamp);
        assertTrue(lamp.contains("Not together with {@code min} or {@code max}"), lamp);
    }

    @Test
    void theRecordConstructorChecksAValueBdsRefusesAMapWith() {
        // bds-feedback.json: BDS refused the entries of bones for the id the variants had
        Inputs in = lamp();
        in.feedback().add("block:test:lamp", json("{\"geo.bones\": [\"conflicts geo.id 'test:full'\"]}"));
        String lamp = ComponentGenerator.generate(in).get("dev/opencollab/paletter/block/component/Lamp.java");
        assertTrue(lamp.contains("Check.conflict(\"Lamp.Geo\", \"bones\", !bones.isEmpty(), \"id\", id, \"test:full\");"), lamp);
        assertTrue(lamp.contains("Empty while {@code id} is {@code"), lamp);
    }

    @Test
    void learnLinksFollowTheDocsPaths() {
        assertEquals("https://learn.microsoft.com/en-us/minecraft/creator/reference/content/itemreference/examples/itemcomponents/minecraft_render_offsets?view=minecraft-bedrock-stable",
            Docs.learnUrl("creator/Reference/Content/ItemReference/Examples/ItemComponents/minecraft_render_offsets.md"));
        assertEquals("https://learn.microsoft.com/en-us/minecraft/creator/reference/content/blockreference/examples/blockcomponents/minecraftblock_light_emission?view=minecraft-bedrock-stable",
            Docs.learnUrl("creator/Reference/Content/BlockReference/Examples/BlockComponents/minecraftBlock_light_emission.md"));
        assertEquals(null, Docs.learnUrl(""));
        assertEquals(null, Docs.learnUrl(null));
        assertEquals(null, Docs.learnUrl("not/below/creator.md"));
        assertEquals(null, Docs.learnUrl("creator/Reference/Content/Image.png"));
    }

    @Test
    void aComponentThatIsServerOnlyInOneWindowCarriesTheRange() {
        ApiModel model = ComponentGenerator.model(inputs());
        ApiModel.Comp glow = model.component("block:test:glow");
        assertEquals(Integer.MIN_VALUE, glow.serverOnly.since());
        assertEquals(200, glow.serverOnly.until());
        assertEquals(null, model.component("item:test:widget").serverOnly);
        assertEquals(null, model.component("item:test:gadget").serverOnly);
        Map<String, String> files = ComponentGenerator.generate(inputs());
        assertTrue(files.get("dev/opencollab/paletter/block/component/Glow.java").contains("@ServerOnly(\n        until = \"9.9\"\n)"));
        assertTrue(!files.get("dev/opencollab/paletter/item/component/Widget.java").contains("@ServerOnly"));
    }

    @Test
    void twoServerOnlyWindowsFail() {
        fails("block:test:glow is server only in 2 protocol windows; @ServerOnly states one range",
            in -> in.mappings().getAsJsonObject("components").getAsJsonObject("block:test:glow").getAsJsonArray("windows")
                .add(json("{\"protocols\": [300], \"status\": \"server-only\", \"fields\": {}}")));
    }

    @Test
    void capturesThatNumberCustomBlocksDifferentlyFail() {
        fails("the spec captures differ in firstCustomBlockId ([10000, 20000]): the code using it needs a protocol window",
            in -> in.mappings().getAsJsonArray("captures").get(1).getAsJsonObject().addProperty("firstCustomBlockId", 20000));
    }

    @Test
    void replacementsComeFromTheDataAndTheHandEntries() {
        ApiModel model = ComponentGenerator.model(inputs());
        assertEquals(List.of("item:test:widget"), model.replacements.get("item:test:gadget").by());
        assertEquals(List.of("item:test:widget"), model.replacements.get("item:test:old").by());
        assertEquals(List.of("item:test:widget"), model.replacements.get("item:test:former").by());
        assertEquals(List.of("item:test:widget"), model.replacements.get("item:test:count").by());
        assertTrue(model.replacements.get("item:test:ancient").hand());
        assertTrue(model.replacements.values().stream().filter(r -> !r.hand()).allMatch(r -> !r.evidence().isBlank()));
        assertEquals(null, model.replacements.get("item:test:widget"));
        assertEquals(List.of("item:test:widget"), model.component("item:test:gadget").replacement.by());
        String gadget = ComponentGenerator.generate(inputs()).get("dev/opencollab/paletter/item/component/Gadget.java");
        assertTrue(gadget.contains("@Deprecated\n@ReplacedBy(Widget.class)"), gadget);
    }

    @Test
    void handReplacementsNeedEvidenceAndKnownComponents() {
        fails("fixtures.json replacedBy item:test:ancient needs an evidence",
            in -> in.fixtures().getAsJsonObject("replacedBy").getAsJsonObject("item:test:ancient").addProperty("evidence", " "));
        fails("fixtures.json replacedBy: unknown component item:test:nothing", in -> in.fixtures().getAsJsonObject("replacedBy")
            .add("item:test:nothing", json("{\"by\": [\"item:test:widget\"], \"evidence\": \"x\"}")));
        fails("fixtures.json replacedBy item:test:ancient: unknown successor item:test:nothing", in -> in.fixtures().getAsJsonObject("replacedBy")
            .getAsJsonObject("item:test:ancient").add("by", json("{\"a\": [\"item:test:nothing\"]}").getAsJsonArray("a")));
        fails("fixtures.json replacedBy item:test:old is derived from the data already (BDS message (data/bds/9.9.9/spec): \"Use test:widget instead\"); remove it",
            in -> in.fixtures().getAsJsonObject("replacedBy")
                .add("item:test:old", json("{\"by\": [\"item:test:widget\"], \"evidence\": \"x\"}")));
    }

    // ---- Forms BDS accepts that the docs do not model ---------------------------------------------------------------

    @Test
    void anOpenEnumSendsWhatBdsSentForUndocumentedValues() {
        // The table has "odd -> common" from an undocumented sample: every string the docs do not list is "common"
        String wire = Encoders.item(ComponentGenerator.generate(inputs()));
        assertTrue(wire.contains("RARITY = Map.of(\"common\", \"common\", \"rare\", \"rare\");") && wire.contains("Codec.table(RARITY, \"common\")"), wire);
        assertTrue(!wire.contains("\"odd\", \"common\""), "the undocumented sample is the default, not an entry");
        String widget = ComponentGenerator.generate(inputs()).get("dev/opencollab/paletter/item/component/Widget.java");
        assertTrue(widget.contains("@Nullable String rarity"), widget);
        assertTrue(widget.contains("Documented values: {@code common}, {@code\n     * rare}; BDS takes other strings too."), widget);
        assertTrue(!widget.contains("enum Rarity"), "an open enum has no constants");
    }

    @Test
    void anOpenEnumWhoseUndocumentedSamplesDisagreeKeepsTheirCasesAndDropsTheRest() {
        Inputs in = inputs();
        window(in.mappings(), "item:test:widget").getAsJsonObject("fields").getAsJsonObject("rarity")
            .getAsJsonArray("rules").get(0).getAsJsonObject().getAsJsonObject("table").addProperty("odd_too", "rare");
        String wire = Encoders.item(ComponentGenerator.generate(in));
        assertTrue(wire.contains("\"odd\", \"common\"") && wire.contains("\"odd_too\", \"rare\""), wire);
        assertTrue(wire.contains("ops.unknown(\"rarity\", c, x -> x.rarity(), RARITY.keySet(), List.of(), List.of("), wire);
    }

    @Test
    void anOpenEnumWithoutUndocumentedSamplesDropsUnknownValues() {
        Inputs in = inputs();
        window(in.mappings(), "item:test:widget").getAsJsonObject("fields").getAsJsonObject("rarity")
            .getAsJsonArray("rules").get(0).getAsJsonObject().getAsJsonObject("table").remove("odd");
        assertTrue(Encoders.item(ComponentGenerator.generate(in)).contains("ops.unknown(\"rarity\", c, x -> x.rarity(), RARITY.keySet(), List.of(), List.of("));
    }

    private static JsonObject widgetField(Inputs in, String field) {
        return window(in.mappings(), "item:test:widget").getAsJsonObject("fields").getAsJsonObject(field);
    }

    private static int count(String text, String part) {
        return text.split(java.util.regex.Pattern.quote(part), -1).length - 1;
    }

    @Test
    void anUnknownValueThatDecidesSeveralLeavesWarnsOnce() {
        // Two tables of the same values: one warning per unknown value, from the first; the value itself is sent too
        Inputs in = inputs();
        widgetField(in, "mode").add("rules", JsonParser.parseString("""
            [{"kind": "table", "table": {"fast": "0", "slow": "1"}, "nbt": "byte", "tags": [], "wire": "test:widget.mode"},
             {"kind": "table", "table": {"fast": "2", "slow": "3"}, "nbt": "byte", "tags": [], "wire": "test:widget.mode_bits"},
             {"kind": "identity", "nbt": "string", "tags": [], "wire": "test:widget.mode_name"}]""").getAsJsonArray());
        String wire = Encoders.item(ComponentGenerator.generate(in));
        assertEquals(1, count(wire, "ops.unknown(\"mode\", c, x -> x.mode().value()"), wire);
        assertTrue(wire.contains("ops.unknown(\"mode\", c, x -> x.mode().value(), MODE.keySet(), List.of(\"test:widget.mode_name\"), "
            + "List.of(\"test:widget.mode\", \"test:widget.mode_bits\"));"), wire);
        // Without the leaf that sends the value, the value is left out: still one warning
        widgetField(in, "mode").getAsJsonArray("rules").remove(2);
        wire = Encoders.item(ComponentGenerator.generate(in));
        assertEquals(1, count(wire, "ops.unknown(\"mode\", c, x -> x.mode().value()"), wire);
        assertTrue(wire.contains("ops.unknown(\"mode\", c, x -> x.mode().value(), MODE.keySet(), List.of(), "
            + "List.of(\"test:widget.mode\", \"test:widget.mode_bits\"));"), wire);
    }

    @Test
    void whatBdsSendsForALeafUnsetIsItsCodecsUnset() {
        Inputs in = inputs();
        widgetField(in, "fuel").add("whenAbsent", json("{\"test:widget.fuel\": \"none (string)\"}"));
        String wire = Encoders.item(ComponentGenerator.generate(in));
        assertTrue(wire.contains("ops.field(\"test:widget.fuel\", Codec.STRING.unset(\"none\"), c, Widget::fuel, b::fuel);"), wire);
    }

    @Test
    void anUnsetLeafACodecCannotSayFailsTheGeneration() {
        // a default on a leaf the field does not write
        Inputs elsewhere = inputs();
        widgetField(elsewhere, "fuel").add("whenAbsent", json("{\"test:widget.elsewhere\": \"none (string)\"}"));
        String message = assertThrows(GenerationException.class, () -> ComponentGenerator.generate(elsewhere)).getMessage();
        assertTrue(message.contains("Codec.unset cannot say it"), message);
        // an object's default for a leaf that can be null and has none of its own: the encoder would write it for a null leaf too
        Inputs object = inputs();
        widgetField(object, "shape").add("whenAbsent", json("{\"test:widget.shape.id\": \"omitted\"}"));
        message = assertThrows(GenerationException.class, () -> ComponentGenerator.generate(object)).getMessage();
        assertTrue(message.contains("Codec.unset says one value"), message);
    }

    @Test
    void anUnknownValueOfBitFlagsWarnsOncePerValue() {
        Inputs in = inputs();
        widgetField(in, "tags").add("rules", JsonParser.parseString("""
            [{"kind": "bitset", "bits": {"a": 1, "b": 2}, "nbt": "int", "tags": [], "wire": "test:widget.low"},
             {"kind": "bitset", "bits": {"a": 4, "b": 8}, "nbt": "int", "tags": [], "wire": "test:widget.high"}]""").getAsJsonArray());
        String wire = Encoders.item(ComponentGenerator.generate(in));
        // the first bitset decodes (Codec.bits), the second encodes from the same value; one report for both
        assertTrue(wire.contains("ops.field(\"test:widget.low\", Codec.bits(\"int\", "), wire);
        assertTrue(wire.contains("ops.field(\"test:widget.high\", Codec.bits(\"int\", "), wire);
        assertEquals(1, count(wire, "ops.unknown(\"tags\", c, x -> x.tags()"), wire);
        assertTrue(wire.contains("LOW.keySet(), List.of(), List.of(\"test:widget.low\", \"test:widget.high\"));"), wire);
    }

    @Test
    void buildersRejectNullAtOnceAndTheirListVarargsTakeAtLeastOneValue() {
        String widget = ComponentGenerator.generate(inputs()).get("dev/opencollab/paletter/item/component/Widget.java");
        // A @NonNull field: the setter throws; a nullable one: null unsets it
        assertTrue(widget.contains("this.label = Objects.requireNonNull(label, \"Widget.label\");"), widget);
        assertTrue(widget.contains("this.speed = speed;"), widget);
        assertTrue(widget.contains("throw new IllegalStateException(\"Widget.label is required\");"), widget);
        // name(first, rest...): name(null) and name(List.of()) are the List overload, never ambiguous
        assertTrue(widget.contains("public @NonNull Builder tags(@NonNull String first, @NonNull String... rest)"), widget);
        assertTrue(widget.contains("public @NonNull Builder entries(@NonNull Entry first, @NonNull Entry... rest)"), widget);
        assertFalse(widget.contains("Builder tags(@NonNull String... tags)"), widget);
        assertTrue(widget.contains("public @NonNull Builder entries(@Nullable List<Entry> entries)"), widget);
    }

    @Test
    void anOptionalFieldIsNotRequiredWhateverTheDocsSay() {
        String widget = ComponentGenerator.generate(inputs()).get("dev/opencollab/paletter/item/component/Widget.java");
        assertTrue(widget.contains("reach != null ? reach : 3.0f"), widget);
        assertTrue(!widget.contains("Widget.reach is required"), widget);
        Inputs in = inputs();
        in.api().remove("optional");
        assertTrue(ComponentGenerator.generate(in).get("dev/opencollab/paletter/item/component/Widget.java").contains("Widget.reach is required"));
    }

    @Test
    void aFieldWithSeveralFormsIsASealedTypeSharedByFieldsOfTheSameShape() {
        Map<String, String> files = ComponentGenerator.generate(inputs());
        String stripes = files.get("dev/opencollab/paletter/item/component/Stripes.java");
        assertTrue(stripes.contains("public sealed interface Stripes permits Stripes.Names, Stripes.On"), stripes);
        assertTrue(stripes.contains("static @NonNull Stripes on(boolean value)"), stripes);
        assertTrue(stripes.contains("static @NonNull Stripes names(@NonNull List<String> value)"), stripes);
        assertTrue(stripes.contains("record On(boolean value) implements Stripes"), stripes);
        assertTrue(stripes.contains("record Names(@NonNull List<String> value) implements Stripes"), stripes);
        assertTrue(stripes.contains("value = List.copyOf(Objects.requireNonNull(value, \"Stripes.Names.value\"))"), stripes);
        assertTrue(stripes.contains("{@code item:test:widget:outline}, {@code item:test:widget:stripes}"), "both users are listed: " + stripes);
        String widget = files.get("dev/opencollab/paletter/item/component/Widget.java");
        assertTrue(widget.contains("@Nullable Stripes stripes"), widget);
        assertTrue(widget.contains("@Nullable Stripes outline"), widget);
        assertTrue(!widget.contains("stripesNames"), widget);
        // Each form has its builder overloads, a list also as varargs; the field is nullable, so no form gets an overload of
        // one reference parameter: stripes(null) unsets it unambiguously, the list goes through the factory
        assertTrue(widget.contains("public @NonNull Builder stripes(boolean stripes)"), widget);
        assertFalse(widget.contains("public @NonNull Builder stripes(@NonNull List<String> stripes)"), widget);
        assertTrue(widget.contains("public @NonNull Builder stripes(@NonNull String first, @NonNull String... rest)"), "a list of at least one: " + widget);
        assertTrue(widget.contains("return stripes(Stripes.names(values));"), widget);
        assertFalse(widget.contains("String... stripes"), widget);
        assertEquals(1, files.keySet().stream().filter(f -> f.endsWith("/Stripes.java")).count());
    }

    @Test
    void aFormListedInNoOverloadIsSetThroughTheFactoryOnly() {
        Inputs in = inputs();
        in.api().getAsJsonObject("unions").add("item:test:widget:stripes", json("{\"name\": \"Stripes\", \"variants\": "
            + "{\"array<string>\": \"Names\", \"string\": \"Pattern\"}, \"noOverload\": [\"Pattern\"]}"));
        in.api().getAsJsonObject("unions").add("item:test:widget:outline", in.api().getAsJsonObject("unions").get("item:test:widget:stripes"));
        in.components().getAsJsonArray("components").forEach(c -> c.getAsJsonObject().getAsJsonArray("fields").forEach(f -> {
            if (f.getAsJsonObject().get("path").getAsString().matches("stripes|outline")) {
                f.getAsJsonObject().add("types", json("{\"types\": [{\"type\": \"array\", \"items\": {\"type\": \"string\"}}, {\"type\": \"string\"}]}").get("types"));
            }
        }));
        Map<String, String> files = ComponentGenerator.generate(in);
        String widget = files.get("dev/opencollab/paletter/item/component/Widget.java");
        assertTrue(widget.contains("public @NonNull Builder stripes(@NonNull String first, @NonNull String... rest)"), widget);
        assertFalse(widget.contains("Builder stripes(@NonNull String stripes)"), "the pattern is no obvious value: " + widget);
        assertTrue(files.get("dev/opencollab/paletter/item/component/Stripes.java").contains("static @NonNull Stripes pattern(@NonNull String value)"));
    }

    @Test
    void aKeyedExtraMapRefusesTheKeysThatHaveAFieldOfTheirOwn() {
        String widget = ComponentGenerator.generate(inputs()).get("dev/opencollab/paletter/item/component/Widget.java");
        assertTrue(widget.contains("for (String key : List.of(\"nested\"))"), widget);
        assertTrue(widget.contains("Widget.moreNested has the key "), widget);
    }

    @Test
    void oneUnionNameCannotHaveTwoShapes() {
        Inputs in = inputs();
        in.api().getAsJsonObject("unions").add("item:test:widget:outline", json("{\"name\": \"Stripes\", \"variants\": "
            + "{\"boolean\": \"On\", \"array<string>\": \"Parts\"}}"));
        GenerationException e = assertThrows(GenerationException.class, () -> ComponentGenerator.generate(in));
        assertTrue(e.getMessage().contains("the union Stripes has the forms"), e.getMessage());
    }

    @Test
    void aUnionNamesAFormTheModelHas() {
        Inputs in = inputs();
        in.api().getAsJsonObject("unions").add("item:test:widget:outline", json("{\"name\": \"Other\", \"variants\": {\"integer\": \"Count\"}}"));
        GenerationException e = assertThrows(GenerationException.class, () -> ComponentGenerator.generate(in));
        assertTrue(e.getMessage().contains("has none of the forms it names"), e.getMessage());
    }

    void aUnionFieldNeedsAHandTransformUntilItsEncoderIsGenerated() {
        Inputs base = inputs();
        Inputs in = new Inputs(base.components(), base.fixtures(), base.feedback(), base.mappings(), Map.of("item:test:widget:colors", "iconTextures",
            "item:test:widget:stripes", "iconTextures", "block:test:slab:[]", "iconTextures"), base.api(), base.since());
        GenerationException e = assertThrows(GenerationException.class, () -> ComponentGenerator.generate(in));
        assertTrue(e.getMessage().contains("item:test:widget outline takes several forms; name a hand transform"), e.getMessage());
    }

    void anObjectFormThatIsOneEntryOfTheListIsAFactoryAndAnIndexEntry() {
        Map<String, String> files = ComponentGenerator.generate(inputs());
        String slab = files.get("dev/opencollab/paletter/block/component/Slab.java");
        assertTrue(slab.contains("public static @NonNull Slab of(@NonNull Entry entry)"), slab);
        assertTrue(slab.contains("return builder().parts(entry).build();"), slab);
        assertTrue(slab.contains("BDS rejects this form since Bedrock 9.9 (protocol 200); the list is accepted by every captured BDS."), slab);
        assertTrue(files.get("dev/opencollab/paletter/internal/component/ComponentIndex.java")
            .contains("FORMS.put(Slab.class, Map.of(\"array<object>\", \"parts\", \"object\", \"parts[]\"))"));
        // Without the declaration the object form is not offered
        Inputs in = inputs();
        in.api().getAsJsonObject("forms").remove("block:test:slab");
        assertTrue(!ComponentGenerator.generate(in).get("dev/opencollab/paletter/block/component/Slab.java").contains("of(@NonNull Entry entry)"));
    }

    @Test
    void anElementFormNeedsItsFormAndAListOfObjects() {
        fails("api.json forms: block:test:slab object is an entry of 'nothing', which is no list of objects",
            in -> in.api().getAsJsonObject("forms").getAsJsonObject("block:test:slab").getAsJsonObject("object").addProperty("listElementOf", "nothing"));
        fails("api.json forms: block:test:slab has no boolean value form for listElementOf", in -> {
            JsonObject forms = in.api().getAsJsonObject("forms").getAsJsonObject("block:test:slab");
            forms.add("boolean", forms.remove("object"));
        });
    }

    /**
     * The trait state table per protocol window: a value the same in every window has one case, one unsupported in the older
     * window adds no states there (null) and says why ({@code unsupported}), the newer window its own states.
     */
    @Test
    void traitStatesArePerProtocolWindowWithUnsupportedValues() {
        String table = ComponentGenerator.generate(inputs()).get("dev/opencollab/paletter/internal/component/TraitStateTable.java");
        assertTrue(table.contains("case \"test:turn test:facing\" -> List.of(\n"
            + "                    BlockProperty.strings(\"test:facing\", \"south\", \"north\"));"), table);
        assertTrue(table.contains("case \"test:turn test:spin\" -> protocol < 200 ? null : List.of(\n"
            + "                    BlockProperty.ints(\"test:spin\", 0, 1));"), table);
        assertTrue(table.contains("// protocols [100]: unsupported: BDS 8.8.8 lists test:spin as [a, a]"), table);
        assertTrue(table.contains("// evidence: BDS 8.8.8's Script API dump lists test:spin as [a, a]"), table);
        // Only the value with an unsupported window is a case of unsupported()
        String unsupported = table.substring(table.indexOf("String unsupported("));
        assertTrue(unsupported.contains("case \"test:turn test:spin\" -> protocol < 200 ? \"BDS 8.8.8 lists test:spin as [a, a]\" : null;"), unsupported);
        assertFalse(unsupported.contains("test:facing"), unsupported);
    }

    @Test
    void descriptorFieldsAreIndexedForTools() {
        assertTrue(ComponentGenerator.generate(inputs()).get("dev/opencollab/paletter/internal/component/ComponentIndex.java")
            .contains("DESCRIPTORS.put(Widget.class, Map.of(\"fuel\", \"item\"))"));
    }

    // ---- Builders, value forms and what each version takes ---------------------------------------------------------

    private static final String TOGGLE = "dev/opencollab/paletter/block/component/Toggle.java";

    /** A source with its Javadoc lines joined, so that a sentence is found wherever the generator wrapped it. */
    private static String unwrapped(String source) {
        return source.replaceAll("\\s*\n\\s*\\* ", " ");
    }

    @Test
    void buildersKeepUnsetFieldsNullAndToBuilderSetsWhatDiffersFromTheDefaults() {
        String widget = ComponentGenerator.generate(inputs()).get("dev/opencollab/paletter/item/component/Widget.java");
        assertTrue(widget.contains("private @Nullable Integer count;"), widget);
        assertTrue(widget.contains("count != null ? count : 1, "), widget);
        assertTrue(widget.contains("if (count != 1) {"), widget);
        assertTrue(widget.contains("if (Float.compare(speed, 1.5f) != 0) {"), widget);
        assertTrue(widget.contains("builder.label = label;"), "a field without a default is copied as it is: " + widget);
        assertTrue(widget.contains("Creates a builder with every field unset"), widget);
    }

    /**
     * A block component with a boolean value form (api.json field {@code enabled}) beside an object of one number,
     * {@code seconds}, of docs default 0; {@code window} is its one window, for protocols 100 and 200.
     */
    private static Inputs toggle(String window) {
        Inputs in = inputs();
        in.components().getAsJsonArray("components").add(json("""
            {"id": "block:test:toggle", "kind": "block", "category": "component", "name": "test:toggle", "status": "active",
             "doc": "A toggle.", "page": "", "experiments": [], "forms": [{"type": "object"}, {"type": "boolean"}], "notes": [],
             "fields": [{"path": "seconds", "types": [{"type": "number"}], "defaultValue": 0, "required": false, "enumValues": [],
                         "examples": [], "doc": "Seconds."}]}"""));
        in.api().getAsJsonObject("forms").add("block:test:toggle", json("{\"boolean\": {\"field\": \"enabled\"}}"));
        in.mappings().getAsJsonObject("components").add("block:test:toggle", oneWindow(json(window), 100, 200));
        return in;
    }

    /** destructible_by_mining: {@code false} and {@code true} write -1 and 0 onto the leaf seconds writes (a hand codec encodes both). */
    private static Inputs sharedLeafToggle() {
        Inputs in = toggle("""
            {"status": "sent", "wire": ["test:toggle"],
             "forms": {"boolean": {"status": "hand-rule", "rules": [{"kind": "table", "table": {"false": "-1.0", "true": "0.0"}, "nbt": "float",
                                    "tags": [], "wire": "test:toggle.value"}]}},
             "fields": {"seconds": {"status": "hand-rule", "rules": [{"kind": "identity", "nbt": "float", "tags": [], "wire": "test:toggle.value"}]}}}""");
        in.feedback().add("block:test:toggle", json("{\"seconds\": [\"min 0\"]}"));
        Map<String, String> transforms = new java.util.TreeMap<>(in.transforms());
        transforms.put("block:test:toggle:", "iconTextures");
        return new Inputs(in.components(), in.fixtures(), in.feedback(), in.mappings(), transforms, in.api(), in.since());
    }

    @Test
    void aBooleanFormOnItsOwnLeafHasTheDefaultTheOtherFormsSendAndMixes() {
        // selection_box: the object form sends enabled 1, so enabled defaults to true; no other field writes its leaf
        String window = """
            {"status": "sent", "wire": ["test:toggle"],
             "forms": {"boolean": {"status": "inferred", "rules": [{"kind": "identity", "nbt": "byte", "tags": [], "wire": "test:toggle.enabled"}]},
                       "object": {"status": "inferred", "rules": [{"kind": "constant", "value": "1", "nbt": "byte", "tags": [], "wire": "test:toggle.enabled"}]}},
             "fields": {"seconds": {"status": "inferred", "rules": [{"kind": "identity", "nbt": "float", "tags": [], "wire": "test:toggle.seconds"}]}}}""";
        String toggle = unwrapped(ComponentGenerator.generate(toggle(window)).get(TOGGLE));
        assertTrue(toggle.contains("public boolean enabled()"), toggle);
        assertTrue(toggle.contains("enabled != null ? enabled : true"), toggle);
        assertTrue(toggle.contains("Sent beside the other fields as set."), toggle);
        assertFalse(toggle.contains("Check.oneForm"), toggle);
        // api.json optional keeps it nullable (collision_box: the object form's 1 is not what true sends under voxel_shapes)
        Inputs optional = toggle(window);
        optional.api().getAsJsonArray("optional").add("block:test:toggle:<boolean>");
        String nullable = unwrapped(ComponentGenerator.generate(optional).get(TOGGLE));
        assertTrue(nullable.contains("public @Nullable Boolean enabled()"), nullable);
        assertTrue(nullable.contains("Optional (null: the other fields decide what is sent)."), nullable);
    }

    @Test
    void aBooleanFormOnAFieldsLeafExcludesTheFieldAndImpliesItsValue() {
        String toggle = ComponentGenerator.generate(sharedLeafToggle()).get(TOGGLE);
        String doc = unwrapped(toggle);
        // true sends 0, the default of seconds; false sends -1, which seconds reads while enabled is false
        assertTrue(toggle.contains("Check.oneForm(\"Toggle\", \"enabled\", enabled != null, seconds != null);"), toggle);
        assertTrue(toggle.contains("seconds != null ? seconds : Boolean.FALSE.equals(enabled) ? -1.0f : 0.0f, enabled != null ? enabled : true"), toggle);
        assertTrue(toggle.contains("if (Float.compare(seconds, Boolean.FALSE.equals(enabled) ? -1.0f : 0.0f) != 0) {"), toggle);
        assertTrue(toggle.contains("""
                    if (!Boolean.FALSE.equals(enabled)) {
                        Check.range("Toggle.seconds", seconds, 0.0, null);
                    }
            """), toggle);
        assertTrue(doc.contains("A value form of its own: set it or the other fields, not both."), doc);
        assertTrue(doc.contains("{@code false} also gives {@code seconds} <code>-1.0</code>, what BDS sends."), doc);
    }

    @Test
    void aServerOnlyValueFormExcludesTheOtherFieldsAndSetsNoneOfThem() {
        // flammable: add-on JSON has one value, and no version sends anything that would say what false is
        String toggle = unwrapped(ComponentGenerator.generate(toggle("{\"status\": \"server-only\", \"fields\": {}}")).get(TOGGLE));
        assertTrue(toggle.contains("Check.oneForm(\"Toggle\", \"enabled\", enabled != null, seconds != null);"), toggle);
        assertTrue(toggle.contains("public @Nullable Boolean enabled()"), toggle);
        assertTrue(toggle.contains("The {@code enabled} form does not set it."), toggle);
    }

    @Test
    void theBuilderTakesTheWidestRangeAndANarrowerVersionClamps() {
        // BDS 8.8.8 takes the glow up to 8, BDS 9.9.9 up to 15: the builder takes 15, the older window sends 8 for more
        Inputs in = inputs();
        JsonArray windows = in.mappings().getAsJsonObject("components").getAsJsonObject("block:test:glow").getAsJsonArray("windows");
        JsonObject older = windows.get(1).getAsJsonObject().deepCopy();
        older.add("protocols", windows.get(0).getAsJsonObject().get("protocols"));
        windows.set(0, older);
        String schema = "{\"bdsVersion\": \"%s\", \"formats\": {\"block\": [\"1.0.0\"]}, \"block\": {\"test:glow\": [{\"formats\": [\"1.0.0\"], "
            + "\"root\": {\"minimum\": 0, \"maximum\": %d}, \"fields\": {}}]}}";
        Map<String, String> files = ComponentGenerator.generate(in.withSchemas(Map.of(
            "8.8.8", dev.opencollab.paletter.tools.model.Schema.of(json(schema.formatted("8.8.8", 8))),
            "9.9.9", dev.opencollab.paletter.tools.model.Schema.of(json(schema.formatted("9.9.9", 15))))));
        String glow = files.get("dev/opencollab/paletter/block/component/Glow.java");
        assertTrue(glow.contains("Check.range(\"Glow.value\", value, 0.0, 15.0);"), glow);
        String doc = unwrapped(glow);
        assertTrue(doc.contains("At least 0 (every bundled version). At most 15 (Bedrock 9.9). Bedrock 8.8: [0, 8], a value outside is sent"
            + " as its bound, with a report entry."), doc);
        String wire = Encoders.component(files, "block/GlowCodec.java");
        assertTrue(wire.contains(".clamped(\"value\", 0.0, 8.0)"), wire);
        assertFalse(wire.contains("15.0"), "the newer window sends what the builder took: " + wire);
    }

    @Test
    void aDefaultNeedsEveryVersionToAgreeAndTheJavadocSaysWhatEachSends() {
        // gadget.value has no docs default: what BDS sends without it decides, unless the two windows send different things
        for (String older : List.of("0 (byte)", "omitted")) {
            Inputs in = inputs();
            JsonArray windows = in.mappings().getAsJsonObject("components").getAsJsonObject("item:test:gadget").getAsJsonArray("windows");
            windows.get(0).getAsJsonObject().getAsJsonObject("fields").getAsJsonObject("value").add("whenAbsent", json("{\"test:gadget.value\": \"" + older + "\"}"));
            windows.get(1).getAsJsonObject().getAsJsonObject("fields").getAsJsonObject("value").add("whenAbsent", json("{\"test:gadget.on\": \"1 (byte)\"}"));
            ApiModel.Field value = ComponentGenerator.model(in).component("item:test:gadget").root.fields.stream()
                .filter(f -> "value".equals(f.json)).findFirst().orElseThrow();
            assertTrue(value.nullable(), older);
            assertEquals("Left out: Bedrock 8.8 sends " + (older.equals("omitted") ? "nothing" : "the same as <code>false</code>")
                + "; Bedrock 9.9 sends the same as <code>true</code>.", value.leftOut);
        }
    }

    // ---- Determinism ---------------------------------------------------------------------------------------------

    @Test
    void generatingTwiceAndFromShuffledInputGivesTheSameBytes() {
        Map<String, String> first = ComponentGenerator.generate(inputs());
        assertEquals(first, ComponentGenerator.generate(inputs()));
        for (long seed = 1; seed <= 5; seed++) {
            Random random = new Random(seed);
            Inputs in = inputs();
            JsonArray list = in.components().getAsJsonArray("components");
            List<JsonElement> shuffled = new ArrayList<>(list.asList());
            Collections.shuffle(shuffled, random);
            JsonArray reordered = new JsonArray();
            shuffled.forEach(reordered::add);
            in.components().add("components", reordered);
            Inputs shuffledInputs = new Inputs(in.components(), in.fixtures(), shuffleKeys(in.feedback(), random),
                shuffleKeys(in.mappings(), random), in.transforms(), shuffleKeys(in.api(), random), in.since(), in.context(), in.history(), in.schema());
            assertEquals(first, ComponentGenerator.generate(shuffledInputs), "seed " + seed);
        }
    }

    /** The same object with the keys of every object in it in a random order (arrays keep their order). */
    private static JsonObject shuffleKeys(JsonObject o, Random random) {
        List<String> keys = new ArrayList<>(o.keySet());
        Collections.shuffle(keys, random);
        JsonObject out = new JsonObject();
        for (String key : keys) {
            JsonElement value = o.get(key);
            out.add(key, value.isJsonObject() ? shuffleKeys(value.getAsJsonObject(), random) : value);
        }
        return out;
    }

    // ---- Failures ------------------------------------------------------------------------------------------------

    private static void fails(String message, Consumer<Inputs> change) {
        Inputs in = inputs();
        change.accept(in);
        GenerationException e = assertThrows(GenerationException.class, () -> ComponentGenerator.generate(in));
        assertEquals(message, e.getMessage());
    }

    /** A component whose whole value is a list of strings (block:minecraft:tags in BDS's schema): a list field, as the item tags' list. */
    @Test
    void aComponentWhoseValueIsAListOfStringsHasAListField() {
        Inputs in = inputs();
        in.components().getAsJsonArray("components").add(json("""
            {"id": "block:test:labels", "kind": "block", "category": "component", "name": "test:labels", "status": "active",
             "doc": "Labels.", "page": "creator/Reference/Content/BlockReference/Examples/BlockComponents/minecraftBlock_labels.md",
             "experiments": [], "forms": [{"type": "array", "items": {"type": "string"}}], "fields": [], "notes": []}"""));
        in.mappings().getAsJsonObject("components").add("block:test:labels", json("""
            {"windows": [{"status": "sent", "wire": ["test:labels"], "protocols": [100, 200], "fields": {},
             "forms": {"array<string>": {"status": "inferred",
               "rules": [{"kind": "ordered-set", "nbt": "string", "tags": [], "wire": "test:labels[]"}]}}}]}"""));
        Map<String, String> files = ComponentGenerator.generate(in);
        String wire = Encoders.block(files);
        assertTrue(wire.contains("\"test:labels\""), "the list reaches the encoder: " + wire);
        String source = files.get("dev/opencollab/paletter/block/component/Labels.java");
        assertTrue(source.contains("public final class Labels implements BlockComponent"), source);
        assertTrue(source.contains("public @NonNull List<String> value()"), source);
        assertTrue(source.contains("The entries of the component"), source);
    }

    @Test
    void conflictingWindowsFail() {
        fails("conflicting windows: item:test:gadget has two mappings for protocol 100",
            in -> in.mappings().getAsJsonObject("components").getAsJsonObject("item:test:gadget").getAsJsonArray("windows")
                .add(json("{\"protocols\": [100], \"status\": \"sent\", \"fields\": {}}")));
    }

    @Test
    void aComponentWithoutWindowsOrAWindowWithoutProtocolsFails() {
        fails("item:test:gadget: a component of mappings.json without \"windows\": [status, fields]",
            in -> in.mappings().getAsJsonObject("components").add("item:test:gadget", json("{\"status\": \"sent\", \"fields\": {}}")));
        fails("item:test:gadget: a window of mappings.json lists no protocols: [status, fields]",
            in -> in.mappings().getAsJsonObject("components").add("item:test:gadget",
                json("{\"windows\": [{\"status\": \"sent\", \"fields\": {}}]}")));
    }

    @Test
    void nameCollisionsFail() {
        fails("name collision: item:test:gadget and item:test:widget are both dev.opencollab.paletter.item.component.Widget; set one in api.json classes",
            in -> in.api().add("classes", json("{\"item:test:gadget\": \"Widget\"}")));
        fails("name collision: item:test:widget would be Record, which shadows java.lang.Record; set a class name in api.json classes",
            in -> in.api().add("classes", json("{\"item:test:widget\": \"Record\"}")));
        fails("not a Java identifier: 'class' for item:test:widget count; rename it in api.json",
            in -> in.api().add("fields", json("{\"item:test:widget:count\": \"class\"}")));
    }

    @Test
    void twoFieldsDecidingOneLeafFail() {
        fails("conflicting rules: item:test:widget [count, label] all decide the wire leaf test:widget.count; name a transform for one of them in HandTransforms",
            in -> window(in.mappings(), "item:test:widget").getAsJsonObject("fields")
                .getAsJsonObject("label").getAsJsonArray("rules").get(0).getAsJsonObject().addProperty("wire", "test:widget.count"));
    }

    @Test
    void missingDataFails() {
        fails("item:test:widget nested is an object without documented fields; type it in api.json types", in -> {
            JsonArray fields = in.components().getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonArray("fields");
            fields.asList().removeIf(f -> f.getAsJsonObject().get("path").getAsString().startsWith("nested."));
        });
        fails("block:test:glow has the value forms [integer, boolean] but no object fields; name a field per form in api.json forms",
            in -> in.components().getAsJsonArray("components").get(4).getAsJsonObject().getAsJsonArray("forms").add(json("{\"type\": \"boolean\"}")));
        fails("ambiguous union: item:test:widget shape has a scalar form that fills no single field of Shape; settle it in api.json unions", in -> {
            JsonArray fields = in.components().getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonArray("fields");
            fields.asList().removeIf(f -> f.getAsJsonObject().get("path").getAsString().equals("shape.id"));
            window(in.mappings(), "item:test:widget").getAsJsonObject("fields").remove("shape");
        });
        fails("item:test:widget label: no codec for the identity rule onto test:widget.list[].label; name a hand codec for it in HandTransforms",
            in -> window(in.mappings(), "item:test:widget").getAsJsonObject("fields")
                .getAsJsonObject("label").getAsJsonArray("rules").get(0).getAsJsonObject().addProperty("wire", "test:widget.list[].label"));
    }
}
