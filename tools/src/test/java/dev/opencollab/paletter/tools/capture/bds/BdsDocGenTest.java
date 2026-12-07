package dev.opencollab.paletter.tools.capture.bds;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The protocol of a build from the stamps of its docgen protocol schemas, on small synthetic trees. */
class BdsDocGenTest {
    private static void schema(Path docs, String name, String json) throws IOException {
        Path dir = Files.createDirectories(docs.resolve("json_schemas/protocol"));
        Files.writeString(dir.resolve(name + ".json"), json);
    }

    private static String stamped(int protocol, String version) {
        return "{\"title\": \"x\", \"x-minecraft-version\": \"" + version + "\", \"x-protocol-version\": " + protocol + "}";
    }

    @Test
    void everyFileStampsTheSameProtocol(@TempDir Path docs) throws IOException {
        schema(docs, "StartGamePacket", stamped(2259, "1.26.70-beta.26"));
        schema(docs, "Achievement", stamped(2259, "1.26.70-beta.26"));
        assertEquals(new BdsDocGen.Stamp(2259, "1.26.70-beta.26"), BdsDocGen.stamp(docs));
    }

    @Test
    void filesThatDisagreeFail(@TempDir Path docs) throws IOException {
        schema(docs, "A", stamped(2225, "1.26.63"));
        schema(docs, "B", stamped(2225, "1.26.66"));
        IOException e = assertThrows(IOException.class, () -> BdsDocGen.stamp(docs));
        assertTrue(e.getMessage().contains("disagree"), e.getMessage());
    }

    @Test
    void aMissingStampOrTreeFails(@TempDir Path docs) throws IOException {
        assertThrows(IOException.class, () -> BdsDocGen.stamp(docs), "no protocol directory");
        Files.createDirectories(docs.resolve("json_schemas/protocol"));
        assertThrows(IOException.class, () -> BdsDocGen.stamp(docs), "no file");
        schema(docs, "A", "{\"x-protocol-version\": 1}");
        assertThrows(IOException.class, () -> BdsDocGen.stamp(docs), "no game version");
    }

    @Test
    void keepingTheKeptTreeLeavesIt(@TempDir Path cache) throws IOException {
        Path kept = BdsDocGen.kept(cache, "1.2.3.4");
        schema(kept, "A", stamped(1, "1.2.3"));
        assertEquals(kept, BdsDocGen.keep(kept, cache, "1.2.3.4"));
        assertEquals(1, BdsDocGen.stamp(kept).protocol());
    }
}
