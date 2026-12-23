package dev.opencollab.paletter.tools.verify.whitebox;

import com.google.gson.JsonObject;
import dev.opencollab.paletter.tools.Layout;
import dev.opencollab.paletter.tools.acquire.BdsDistribution;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The rarities read from the Windows server binaries of two builds in the BDS cache (extracted servers), with the items of
 * the nearest committed dump. Like {@link WhiteboxBinaryTest}: {@code ./gradlew :tools:whiteboxRegression}, skipped
 * without the binary, never downloads.
 */
@Tag("binary")
class RarityBinaryTest {
    private static final Path ROOT = Path.of(System.getProperty("paletter.root", ".."));

    private static Path binary(String server) {
        return BdsDistribution.defaultCache().resolve("servers").resolve(server).resolve("bedrock_server.exe");
    }

    private static JsonObject read(String server, String build, String itemsOf) throws IOException {
        Path binary = binary(server);
        assumeTrue(Files.isRegularFile(binary), binary + " is not cached");
        Path items = ROOT.resolve(Layout.BDS).resolve(itemsOf);
        // The counts are of that dump's items: once its build is replaced (1.26.70.26 by 1.26.71.1), there is nothing to read them against
        assumeTrue(Files.isDirectory(items), items + " is no longer committed");
        return Rarity.read(Image.load(binary), Rarity.items(items), build);
    }

    private static Map<String, Integer> counts(JsonObject rarity) {
        Map<String, Integer> counts = new TreeMap<>();
        rarity.getAsJsonObject("base").entrySet().forEach(e -> counts.merge(e.getValue().getAsString(), 1, Integer::sum));
        return counts;
    }

    @Test
    void release() throws IOException {
        JsonObject rarity = read("win-1.26.66.1", "1.26.66.1", "1.26.63.1");
        Map<String, Integer> counts = counts(rarity);
        assertEquals(75, counts.get("uncommon"));
        assertEquals(14, counts.get("rare"));
        assertEquals(5, counts.get("epic"));
        common(rarity);
    }

    @Test
    void preview() throws IOException {
        JsonObject rarity = read("win-preview-1.26.70.24", "1.26.70.24", "1.26.70.26");
        Map<String, Integer> counts = counts(rarity);
        assertEquals(95, counts.get("uncommon") + counts.get("rare") + counts.get("epic"));
        assertEquals("uncommon", rarity.getAsJsonObject("base").get("minecraft:music_disc_flurry").getAsString());
        common(rarity);
    }


    /** Changed code or data the reader relies on: it fails, it never falls back. */
    @Test
    void mutationsFail() throws IOException {
        Path binary = binary("win-1.26.66.1");
        assumeTrue(Files.isRegularFile(binary), binary + " is not cached");
        byte[] original = Files.readAllBytes(binary);
        Image image = new Image(original);
        Set<String> items = Rarity.items(ROOT.resolve(Layout.BDS).resolve("1.26.63.1"));

        // registerItems stores a rarity that is none: mov dword [rax+0x1bc], 2 -> 7
        byte[] store = original.clone();
        patch(image, store, 0x141ea7782L, "c780bc01000002000000", "c780bc01000007000000");
        assertThrows(Rarity.Unexpected.class, () -> Rarity.read(new Image(store), items, "1.26.66.1"));

        // getBaseRarity reads another field: mov eax, [rcx+0x1bc] -> [rcx+0x1c0]
        byte[] getter = original.clone();
        patch(image, getter, image.u64(0x14aedb3a0L + 0x158), "8b81bc010000c3", "8b81c0010000c3");
        assertThrows(Rarity.Unexpected.class, () -> Rarity.read(new Image(getter), items, "1.26.66.1"));

        // No "ench" literal: getRarity is not found
        byte[] ench = original.clone();
        for (long literal : image.literals("ench")) {
            patch(image, ench, literal, "656e6368", "786e6368");
        }
        assertThrows(Rarity.Unexpected.class, () -> Rarity.read(new Image(ench), items, "1.26.66.1"));
    }

    private static void patch(Image image, byte[] bytes, long va, String expected, String replacement) {
        Image.Section section = image.sectionOf(va);
        int at = (int) (section.offset() + va - section.address());
        byte[] was = HexFormat.of().parseHex(expected);
        assertEquals(HexFormat.of().formatHex(was),
            HexFormat.of().formatHex(Arrays.copyOfRange(bytes, at, at + was.length)), String.format("%#x", va));
        byte[] now = HexFormat.of().parseHex(replacement);
        System.arraycopy(now, 0, bytes, at, now.length);
    }

    private static void common(JsonObject rarity) {
        JsonObject base = rarity.getAsJsonObject("base");
        assertEquals("epic", base.get("minecraft:elytra").getAsString());
        assertEquals("rare", base.get("minecraft:nether_star").getAsString());
        assertEquals("uncommon", base.get("minecraft:totem_of_undying").getAsString());
        assertEquals("common", base.get("minecraft:stone").getAsString());
        assertEquals("{\"common\":\"rare\",\"uncommon\":\"rare\",\"rare\":\"epic\"}", rarity.get("enchanted").toString());
        assertEquals("[\"minecraft:enchanted_book\"]", rarity.get("enchantedExempt").toString());
        assertEquals("{\"minecraft:creeper_head\":\"uncommon\",\"minecraft:dragon_head\":\"epic\",\"minecraft:piglin_head\":\"uncommon\","
            + "\"minecraft:player_head\":\"uncommon\",\"minecraft:skeleton_skull\":\"uncommon\",\"minecraft:wither_skeleton_skull\":\"rare\","
            + "\"minecraft:zombie_head\":\"uncommon\"}", rarity.get("fixed").toString());
        assertEquals("[{\"item\":\"minecraft:banner\",\"tag\":\"Type\",\"int\":1,\"rarity\":\"uncommon\"}]", rarity.get("tagged").toString());
        assertEquals("common", rarity.get("customDefault").getAsString());
        System.out.println(rarity.get("bdsVersion") + ": " + base.size() + " items, " + rarity.getAsJsonArray("unknown").size() + " unknown, "
            + rarity.get("anchors"));
    }
}
