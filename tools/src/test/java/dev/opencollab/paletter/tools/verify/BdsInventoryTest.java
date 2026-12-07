package dev.opencollab.paletter.tools.verify;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BdsInventoryTest {
    private static final String CLASSES = "\"classes\": [{\"name\": \"Block\", \"constants\": [{\"name\": \"MAX\"}], "
        + "\"properties\": [{\"name\": \"isAir\"}], \"functions\": [{\"name\": \"getState\", \"is_constructor\": false, \"is_static\": false, "
        + "\"arguments\": [{\"name\": \"s\", \"type\": {\"name\": \"string\"}}]}%s]}]";

    private static void module(Path dir, String file, String name, String body) throws IOException {
        Path path = dir.resolve("script_modules/@minecraft").resolve(file);
        Files.createDirectories(path.getParent());
        Files.writeString(path, "{\"name\": \"" + name + "\", " + body + "}");
    }

    @Test
    void readsModulesAndMembersAcrossVersions(@TempDir Path docs) throws IOException {
        // the wrapper module has no members; the bindings of 1.0.0 have one class, those of 2.0.0 one more member and an interface
        module(docs, "server_1.0.0.json", "@minecraft/server", "\"classes\": [], \"interfaces\": []");
        module(docs, "server-bindings_1.0.0.json", "@minecraft/server-bindings", String.format(CLASSES, ""));
        module(docs, "server-bindings_2.0.0.json", "@minecraft/server-bindings", String.format(CLASSES,
            ", {\"name\": \"above\", \"is_constructor\": false, \"is_static\": true, \"arguments\": []}")
            + ", \"interfaces\": [{\"name\": \"AABB\", \"properties\": [{\"name\": \"center\"}]}]");
        JsonObject api = BdsInventory.scriptApi(docs.resolve("script_modules"));
        JsonObject server = api.getAsJsonObject("@minecraft/server");
        assertEquals("[\"1.0.0\",\"2.0.0\"]", server.getAsJsonArray("versions").toString());
        JsonObject block = server.getAsJsonObject("classes").getAsJsonObject("Block");
        assertEquals("1.0.0..2.0.0", block.get("isAir").getAsString());
        assertEquals("1.0.0..2.0.0", block.get("getState(string)").getAsString());
        assertEquals("2.0.0", block.get("static above()").getAsString());
        assertEquals("1.0.0..2.0.0", block.get("const MAX").getAsString());
        assertEquals("2.0.0", server.getAsJsonObject("interfaces").getAsJsonObject("AABB").get("center").getAsString());
    }

    @Test
    void diffNamesWhatIsNewOrGone() {
        JsonObject before = inventory("minecraft:friction", "[\"value\"]", "\"Block\": {\"isAir\": \"1.0.0\"}", "[\"1.0.0\"]");
        JsonObject after = inventory("minecraft:friction", "[\"value\",\"extra\"]",
            "\"Block\": {\"isAir\": \"1.0.0..2.0.0\", \"isSolid\": \"2.0.0\"}", "[\"1.0.0\",\"2.0.0\"]");
        List<String> diff = BdsInventory.diff(before, after);
        assertEquals(List.of("+ block component minecraft:friction field extra", "+ Script API @minecraft/server Block.isSolid since 2.0.0",
            "+ Script API @minecraft/server version 2.0.0").stream().sorted().toList(), diff.stream().sorted().toList());
        assertEquals("Block.isSolid", InventoryStage.behaviourGetter(diff.stream().filter(l -> l.contains("isSolid")).findFirst().get()));
        List<String> table = InventoryStage.table(diff);
        assertTrue(table.contains("| Block component fields | 1 | 0 | `block component minecraft:friction field extra` |"), table.toString());
        assertEquals(5, table.size(), table.toString());
    }

    private static JsonObject inventory(String component, String fields, String members, String versions) {
        return com.google.gson.JsonParser.parseString("{\"blockComponents\": {\"" + component + "\": " + fields + "}, \"itemComponents\": {}, "
            + "\"scriptApi\": {\"@minecraft/server\": {\"versions\": " + versions + ", \"classes\": {" + members + "}, \"interfaces\": {}}}}")
            .getAsJsonObject();
    }
}
