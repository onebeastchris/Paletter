package dev.opencollab.paletter.tools.generate.component;

import com.google.gson.JsonObject;
import dev.opencollab.paletter.tools.generate.component.ComponentGenerator.Context;
import dev.opencollab.paletter.tools.generate.component.ComponentGenerator.GenerationException;
import dev.opencollab.paletter.tools.generate.component.ComponentGenerator.Inputs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Simple names are unique across the public API (the collision set is computed, never listed) and experiment toggles come
 * from the experiment runs of the captures, never from the creator docs.
 */
class ComponentNamingTest {
    private static final String ITEM_PKG = "dev/opencollab/paletter/item/component/";
    private static final String BLOCK_PKG = "dev/opencollab/paletter/block/component/";

    /** The synthetic model plus a block that is also called {@code widget}. */
    static Inputs withBlockWidget(Context context) {
        Inputs base = ComponentGeneratorTest.inputs();
        JsonObject components = base.components();
        components.getAsJsonArray("components").add(ComponentGeneratorTest.json("""
            {"id": "block:test:widget", "kind": "block", "category": "component", "name": "test:widget", "status": "active",
             "doc": "A block widget.", "page": "", "experiments": [], "forms": [{"type": "object"}],
             "fields": [{"path": "size", "types": [{"type": "integer"}], "defaultValue": 1, "required": false, "enumValues": [], "examples": [],
                         "doc": "The size."}],
             "notes": []}"""));
        JsonObject mappings = base.mappings();
        mappings.getAsJsonObject("components").add("block:test:widget", ComponentGeneratorTest.json("""
            {"windows": [{"status": "sent", "wire": ["test:block_widget"], "protocols": [100, 200],
             "fields": {"size": {"status": "inferred", "rules": [{"kind": "identity", "nbt": "int", "tags": [], "wire": "test:block_widget.size"}],
                                 "whenAbsent": {"test:block_widget.size": "1 (int)"}}}}]}"""));
        return new Inputs(components, base.fixtures(), base.feedback(), mappings, base.transforms(), base.api(), base.since()).withContext(context);
    }

    /** The synthetic model with the docs naming {@code names} for the gadget. */
    private static Inputs withExperiments(Inputs base, String... names) {
        for (var component : base.components().getAsJsonArray("components")) {
            if (component.getAsJsonObject().get("id").getAsString().equals("item:test:gadget")) {
                var experiments = component.getAsJsonObject().getAsJsonArray("experiments");
                while (!experiments.isEmpty()) {
                    experiments.remove(0);
                }
                for (String name : names) {
                    experiments.add(name);
                }
            }
        }
        return base;
    }

    /**
     * The synthetic model with the gadget's windows gated by the toggles (null: as captured): BDS rejects it without
     * experiments and the window's experiment run with the toggle sends it as the window did.
     */
    private static Inputs gated(String toggle100, String toggle200) {
        Inputs base = ComponentGeneratorTest.inputs();
        var windows = base.mappings().getAsJsonObject("components").getAsJsonObject("item:test:gadget").getAsJsonArray("windows");
        String[] toggles = {toggle100, toggle200};
        for (int i = 0; i < toggles.length; i++) {
            if (toggles[i] != null) {
                JsonObject window = windows.get(i).getAsJsonObject();
                JsonObject overlay = window.deepCopy();
                overlay.remove("protocols");
                JsonObject experiments = new JsonObject();
                experiments.add(toggles[i], overlay);
                window.addProperty("status", "rejected");
                window.add("experiments", experiments);
            }
        }
        return base;
    }

    @Test
    void aNameBothAnItemAndABlockHaveGetsAPrefixEachAndOnlyThose() {
        Map<String, String> files = ComponentGenerator.generate(withBlockWidget(Context.NONE));
        assertTrue(files.containsKey(ITEM_PKG + "ItemWidget.java"), files.keySet().toString());
        assertTrue(files.containsKey(BLOCK_PKG + "BlockWidget.java"), files.keySet().toString());
        assertFalse(files.containsKey(ITEM_PKG + "Widget.java"));
        assertFalse(files.containsKey(BLOCK_PKG + "Widget.java"));
        assertTrue(files.containsKey(ITEM_PKG + "Gadget.java"), "a name only one has stays as it is");
        assertTrue(files.containsKey(BLOCK_PKG + "Slab.java"));
    }

    @Test
    void thePrefixFollowsIntoTheInterfaceTheEncodersAndTheirMethods() {
        Map<String, String> files = ComponentGenerator.generate(withBlockWidget(Context.NONE));
        String block = Encoders.block(files);
        assertTrue(block.contains("BlockWidget"), block);
        assertTrue(block.contains("case BlockWidget c -> BlockWidgetCodec.describe(new EncoderOps(ctx, out, BlockWidget.NAME), c);"), "the dispatch case carries the prefixed type name");
        assertTrue(Encoders.component(files, "block/BlockWidgetCodec.java").contains("ops.field(\"test:block_widget.size\""), block);
        String item = Encoders.item(files);
        assertTrue(item.contains("ItemWidget"), item);
        assertTrue(files.get(ITEM_PKG + "ItemWidget.java").contains("public final class ItemWidget implements ItemComponent"));
    }

    @Test
    void aNameOfAPublicTypeThatIsNotGeneratedHereGetsAPrefixToo() {
        Map<String, String> files = ComponentGenerator.generate(ComponentGeneratorTest.inputs().withContext(new Context(Set.of("Gadget"))));
        assertTrue(files.containsKey(ITEM_PKG + "ItemGadget.java"), files.keySet().toString());
        assertFalse(files.containsKey(ITEM_PKG + "Gadget.java"));
        assertTrue(files.containsKey(ITEM_PKG + "Widget.java"));
    }

    @Test
    void aNestedTypeThatShadowsAPublicTypeIsAnError() {
        // Widget has a nested Entry record
        Inputs in = ComponentGeneratorTest.inputs().withContext(new Context(Set.of("Entry")));
        GenerationException e = assertThrows(GenerationException.class, () -> ComponentGenerator.generate(in));
        assertTrue(e.getMessage().contains("nested type Entry") && e.getMessage().contains("typeNames"), e.getMessage());
    }

    @Test
    void aNewComponentNamedLikeANestedTypeTakesThePrefix() {
        // Widget has a nested Entry record; a new item component test:entry arrives: it is ItemEntry, Widget.Entry stays
        Inputs base = ComponentGeneratorTest.inputs();
        base.components().getAsJsonArray("components").add(ComponentGeneratorTest.json("""
            {"id": "item:test:entry", "kind": "item", "category": "component", "name": "test:entry", "status": "active",
             "doc": "An entry.", "page": "", "experiments": [], "forms": [{"type": "object"}],
             "fields": [{"path": "size", "types": [{"type": "integer"}], "defaultValue": 1, "required": false, "enumValues": [], "examples": [],
                         "doc": "The size."}],
             "notes": []}"""));
        base.mappings().getAsJsonObject("components").add("item:test:entry", ComponentGeneratorTest.json("""
            {"windows": [{"status": "sent", "wire": ["test:entry"], "protocols": [100, 200],
             "fields": {"size": {"status": "inferred", "rules": [{"kind": "identity", "nbt": "int", "tags": [], "wire": "test:entry.size"}],
                                 "whenAbsent": {"test:entry.size": "1 (int)"}}}}]}"""));
        Map<String, String> files = ComponentGenerator.generate(base);
        assertTrue(files.containsKey(ITEM_PKG + "ItemEntry.java"), files.keySet().toString());
        assertFalse(files.containsKey(ITEM_PKG + "Entry.java"));
        assertTrue(files.get(ITEM_PKG + "Widget.java").contains("public static final class Entry"));
    }

    @Test
    void aToggleWhoseRunAloneSendsTheComponentBecomesBedrockExperimentNotExperimental() {
        // The docs name no experiment (as for jukebox_playlist_source): the runs decide
        Map<String, String> files = ComponentGenerator.generate(withExperiments(gated("test_toggle", null)));
        String gadget = files.get(ITEM_PKG + "Gadget.java");
        assertTrue(gadget.contains("@BedrockExperiment(\"test_toggle\")"), gadget);
        assertFalse(gadget.contains("@Experimental"), "Experimental means the API is unstable, nothing else");
        assertTrue(gadget.contains("BDS sends it only with the experiment toggle {@code test_toggle} on in Bedrock 8.8."), gadget);
        assertFalse(gadget.contains("creator docs name the experiment"), gadget);
        assertTrue(files.get("dev/opencollab/paletter/internal/component/ComponentIndex.java")
            .contains("GATED.put(Gadget.class, Map.of(100, \"test_toggle\"));"));
    }

    @Test
    void anExperimentOnlyTheDocsNameIsJavadocText() {
        String gadget = ComponentGenerator.generate(withExperiments(ComponentGeneratorTest.inputs(), "Holiday Creator Features")).get(ITEM_PKG + "Gadget.java");
        assertFalse(gadget.contains("@BedrockExperiment"), gadget);
        assertTrue(gadget.contains("The creator docs name the experiment Holiday Creator Features for it (in some format versions)."), gadget);
        assertFalse(gadget.contains("requires"), "the docs are not claimed to be enforced");
    }

    @Test
    void theRunsDecideWhenTheDocsNameAnotherExperiment() {
        String gadget = ComponentGenerator.generate(withExperiments(gated(null, "test_toggle"), "Holiday Creator Features")).get(ITEM_PKG + "Gadget.java");
        assertTrue(gadget.contains("@BedrockExperiment(\"test_toggle\")"), gadget);
        assertTrue(gadget.contains("The creator docs name the experiment Holiday Creator Features"), gadget);
        assertTrue(gadget.contains("on in Bedrock 9.9."), gadget);
    }

    @Test
    void windowsGatedBySeveralTogglesFailInsteadOfDroppingOne() {
        GenerationException e = assertThrows(GenerationException.class, () -> ComponentGenerator.generate(gated("toggle_a", "toggle_b")));
        assertTrue(e.getMessage().contains("toggle_a") && e.getMessage().contains("toggle_b"), e.getMessage());
    }

    @Test
    void reservedNamesAreTheTypesThatAreNotGeneratedByTheComponentGenerator(@TempDir Path root) throws IOException {
        Path palette = root.resolve("paletter/src/main/java/dev/opencollab/paletter/Palette.java");
        Files.createDirectories(palette.getParent());
        Files.writeString(palette, "package x;\npublic final class Palette {\n    public static class Nested {}\n}\nfinal class Helper {}\n"
            + "public sealed interface Shape permits Circle {}\npublic @interface Marker {}\n");
        write(root.resolve("paletter/src/main/java/dev/opencollab/paletter/internal/Hidden.java"));
        write(root.resolve("paletter/src/main/java/dev/opencollab/paletter/item/component/WireOnlyItemComponent.java"));
        write(root.resolve("paletter/src/generated/java/dev/opencollab/paletter/vanilla/BedrockBlocks.java"));
        Path generated = root.resolve("paletter/src/generated/java/dev/opencollab/paletter/item/component/Generated.java");
        Files.createDirectories(generated.getParent());
        Files.writeString(generated, "// " + Main.GENERATOR + " from data/model." + System.lineSeparator() + "package x;");
        write(root.resolve("paletter/src/generated/java/dev/opencollab/paletter/internal/component/ItemWire.java"));
        Set<String> reserved = Main.context(root).reserved();
        assertEquals(Set.of("Palette", "Shape", "Marker", "WireOnlyItemComponent", "BedrockBlocks"), reserved);
    }

    private static void write(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        String name = file.getFileName().toString().replace(".java", "");
        Files.writeString(file, "package x;\npublic final class " + name + " {}\n");
    }

    private static void capture(Path dir, String json) throws IOException {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("experiments.json"), json);
    }
}
