package dev.opencollab.paletter.tools.capture;

import com.google.gson.JsonObject;
import dev.opencollab.paletter.tools.model.Fixtures;
import dev.opencollab.paletter.tools.model.Model;
import dev.opencollab.paletter.tools.capture.addon.AddonGenerator;
import dev.opencollab.paletter.tools.model.rule.Leaf;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The format sweep: the versions it asks at (BDS's vanilla packs), the first load (every base at every version, a rejected
 * component beside controls) and the search of each field over the versions.
 */
class FormatSweepTest {
    private static String component(String name, String minFormat, String fields) {
        return "{\"id\": \"block:minecraft:" + name + "\", \"kind\": \"block\", \"category\": \"component\", \"name\": \"minecraft:" + name
            + "\", \"status\": \"active\", \"doc\": \"\", \"page\": \"\", " + (minFormat == null ? "" : "\"minFormatVersion\": \"" + minFormat + "\", ")
            + "\"experiments\": [], \"notes\": [], \"forms\": [{\"type\": \"" + (fields.isEmpty() ? "string" : "object") + "\"}], \"fields\": [" + fields + "]}";
    }

    private static final String MODEL = "{\"source\": \"t\", \"commit\": \"t\", \"license\": \"t\", \"formatNotes\": [], \"components\": ["
        + component("breathability", null, "") + ", " + component("kept", "1.19.0", "{\"path\": \"n\", \"types\": [{\"type\": \"integer\"}], "
        + "\"required\": false, \"defaultValue\": 1, \"enumValues\": [], \"examples\": [], \"doc\": \"\"}") + ", " + component("custom_components", null, "") + "]}";
    private static final String FIXTURES = "{\"formatVersion\": \"1.26.60\", \"filler\": {}, \"errata\": [], \"samples\": {}, \"mapKeys\": {\"default\": \"k\"},"
        + " \"context\": {}, \"skip\": {}, \"requires\": {}, \"sweepValues\": {\"block:minecraft:breathability\": [\"solid\", \"air\"]}}";
    private static final String FEEDBACK = "{\"block:minecraft:breathability\": {\"\": [\"deprecated\"]}, \"block:minecraft:custom_components\": {\"\": [\"unknown\"]}}";
    private static final List<String> VERSIONS = List.of("1.14.0", "1.16.0", "1.19.0", "1.20.50", "1.26.60");

    private static AddonGenerator generator(Path root, Fixtures[] fixtures) throws IOException {
        return generator(root, fixtures, FIXTURES);
    }

    private static AddonGenerator generator(Path root, Fixtures[] fixtures, String fixturesJson) throws IOException {
        Path model = Files.createDirectories(root.resolve("model"));
        Files.writeString(model.resolve("components.json"), MODEL);
        Files.writeString(model.resolve("fixtures.json"), fixturesJson);
        Files.writeString(model.resolve("bds-feedback.json"), FEEDBACK);
        fixtures[0] = Fixtures.read(model);
        return AddonGenerator.empty(Model.read(model.resolve("components.json")), fixtures[0], "1.26.60");
    }

    @Test
    void theVersionsAreTheVanillaPacksOfTheServerUpToTheReference(@TempDir Path root) throws IOException {
        Path packs = root.resolve("behavior_packs");
        for (String name : List.of("vanilla_1.14", "vanilla_1.21.70", "vanilla_1.16.100", "vanilla", "chemistry_1.20.60", "experimental_1.21.0",
            "paletter_spec", "vanilla_1.26.66")) {
            Files.createDirectories(packs.resolve(name));
        }
        Files.writeString(packs.resolve("vanilla_1.18.0"), "a file, not a pack");

        List<String> found = FormatSweep.packVersions(packs);

        assertEquals(List.of("1.14.0", "1.16.100", "1.21.70", "1.26.66"), found, "three numbers, oldest first, vanilla packs only");
        assertEquals(List.of("1.14.0", "1.16.100", "1.21.70", "1.26.60"), FormatSweep.versions(found, "1.26.60"),
            "none newer than the reference, and the reference itself");
    }

    @Test
    void theFirstLoadHasEveryBaseAtEveryVersionAndARejectedComponentBesideControls(@TempDir Path root) throws IOException {
        Fixtures[] fixtures = new Fixtures[1];
        AddonGenerator generator = generator(root, fixtures);

        List<FormatSweep.Search> searches = FormatSweep.plan(generator, fixtures[0], VERSIONS);

        for (String format : VERSIONS) {
            List<AddonGenerator.Variant> at = generator.variants().stream().filter(v -> v.componentId().equals("block:minecraft:breathability")
                && format.equals(v.format())).toList();
            assertEquals(List.of("format", "control", "format", "format"), at.stream().map(AddonGenerator.Variant::role).toList(), format);
            assertEquals(List.of("solid", "air"), at.stream().filter(v -> v.value() != null).map(v -> v.value().getAsString()).toList(),
                "the fixtures' values, whole, at " + format);
            assertTrue(generator.variants().stream().anyMatch(v -> v.componentId().equals("block:minecraft:kept") && v.path().isEmpty()
                && format.equals(v.format())), "every base at every version, also before the docs' 1.19.0: " + format);
        }
        assertTrue(generator.variants().stream().noneMatch(v -> v.componentId().equals("block:minecraft:kept") && v.role().equals("control")));
        // custom_components: the base is the component's value under its name, not a map of components
        AddonGenerator.Variant custom = generator.variants().stream().filter(v -> v.componentId().equals("block:minecraft:custom_components")
            && v.role().equals("format")).findFirst().orElseThrow();
        JsonObject components = custom.definition().getAsJsonObject("minecraft:block").getAsJsonObject("components");
        assertEquals(custom.component(), components.get("minecraft:custom_components"));
        // the field: asked at both ends first
        assertEquals(1, searches.size());
        assertEquals(List.of("1.14.0", "1.26.60"), generator.variants().stream().filter(v -> v.path().equals("n")).map(AddonGenerator.Variant::format).toList());
    }

    @Test
    void whatTheFixturesSkipIsNotSwept(@TempDir Path root) throws IOException {
        Fixtures[] fixtures = new Fixtures[1];
        AddonGenerator generator = generator(root, fixtures, FIXTURES.replace("\"skip\": {}",
            "\"skip\": {\"block:minecraft:kept:n\": \"the identifier of every variant\", \"block:minecraft:custom_components\": \"t\"}"));

        List<FormatSweep.Search> searches = FormatSweep.plan(generator, fixtures[0], VERSIONS);

        assertTrue(searches.isEmpty(), "no search for a skipped field");
        assertTrue(generator.variants().stream().noneMatch(v -> v.componentId().equals("block:minecraft:custom_components")), "nor a skipped component");
        assertTrue(generator.variants().stream().anyMatch(v -> v.componentId().equals("block:minecraft:kept")), "the component itself is still swept");
    }

    @Test
    void theRoundsOfALoadAskTheFieldUntilItsBoundaryIsKnown(@TempDir Path root) throws IOException {
        Fixtures[] fixtures = new Fixtures[1];
        AddonGenerator generator = generator(root, fixtures);
        List<FormatSweep.Search> searches = FormatSweep.plan(generator, fixtures[0], VERSIONS);
        int loads = 1;
        // BDS: the field is rejected before 1.19.0
        while (true) {
            Map<String, Map<String, Leaf>> leaves = new HashMap<>();
            Map<String, List<String>> log = new HashMap<>();
            for (AddonGenerator.Variant v : generator.variants()) {
                if (v.path().equals("n") && AddonGenerator.compare(v.format(), "1.19.0") < 0) {
                    log.put(v.identifier(), List.of("ERROR [Blocks] x | y | " + v.file() + " |  -> components -> minecraft:kept -> n: member unknown"));
                } else {
                    leaves.put(v.kind() + " " + v.identifier(), Map.of("components.x", new Leaf("int", 1)));
                }
            }
            FormatSweep.observe(searches, leaves, log, generator);
            if (FormatSweep.ask(generator, searches) == 0) {
                break;
            }
            loads++;
        }

        assertEquals(List.of("1.19.0"), searches.getFirst().transitions());
        assertFalse(searches.getFirst().full);
        assertEquals(List.of("1.14.0", "1.26.60", "1.19.0", "1.16.0"),
            generator.variants().stream().filter(v -> v.path().equals("n")).map(AddonGenerator.Variant::format).toList(), "not every version");
        assertEquals(3, loads);
    }

    /** Runs a search to its end against answers by version index. */
    private static FormatSweep.Search search(int size, IntFunction<String> answer) {
        List<String> domain = new java.util.ArrayList<>();
        for (int i = 0; i < size; i++) {
            domain.add("1." + i + ".0");
        }
        FormatSweep.Search search = new FormatSweep.Search("c", "p", domain);
        for (List<String> next = search.next(); !next.isEmpty(); next = search.next()) {
            next.forEach(v -> search.seen(v, answer.apply(domain.indexOf(v))));
        }
        return search;
    }

    @Test
    void aSearchFindsEveryChangeOfAnswersThatEachCoverOneRun() {
        FormatSweep.Search one = search(55, i -> i < 30 ? "rejected []" : "sent {}");
        assertEquals(List.of("1.30.0"), one.transitions());
        assertTrue(one.seen.size() <= 9, "about log2 of the versions: " + one.seen.size());

        FormatSweep.Search three = search(55, i -> i < 10 ? "rejected []" : i < 20 ? "sent {a}" : i < 41 ? "sent {b}" : "sent {c}");
        assertEquals(List.of("1.10.0", "1.20.0", "1.41.0"), three.transitions());
        assertFalse(three.full);

        FormatSweep.Search none = search(55, i -> "sent {}");
        assertEquals(List.of(), none.transitions());
        assertEquals(2, none.seen.size(), "both ends agree: nothing between them is asked");
    }

    @Test
    void anAnswerThatComesBackOrARejectionAfterAnAcceptanceAsksEveryVersion() {
        FormatSweep.Search rejectedLater = search(20, i -> i < 5 ? "rejected []" : i < 12 ? "sent {}" : "rejected [gone]");
        assertTrue(rejectedLater.full);
        assertEquals(20, rejectedLater.seen.size());
        assertEquals(List.of("1.5.0", "1.12.0"), rejectedLater.transitions());

        FormatSweep.Search back = search(20, i -> i < 4 ? "sent {a}" : i < 10 ? "sent {b}" : i < 16 ? "sent {a}" : "sent {c}");
        assertTrue(back.full, "a then b then a");
        assertEquals(List.of("1.4.0", "1.10.0", "1.16.0"), back.transitions());
    }

    /** The assumption the search rests on: a change and its undoing between two asked versions that agree is not seen. */
    @Test
    void anAnswerBetweenTwoThatAgreeIsNotSeen() {
        FormatSweep.Search hidden = search(20, i -> i >= 5 && i < 8 ? "sent {b}" : "sent {a}");
        assertEquals(List.of(), hidden.transitions());
        assertFalse(hidden.full);
    }

    @Test
    void theSignatureIgnoresWhichVariantAndFileItWas() {
        String a = FormatSweep.signature(null, List.of("ERROR [Blocks] x | y | blocks/b_kept_3.json |  -> components -> paletter:b_kept_3 -> n: bad"));
        String b = FormatSweep.signature(null, List.of("ERROR [Blocks] x | y | blocks/b_kept_9.json |  -> components -> paletter:b_kept_9 -> n: bad"));
        assertEquals(a, b);
        assertTrue(a.startsWith(FormatSweep.Search.REJECTED));
        assertTrue(FormatSweep.signature(Map.of("k", new Leaf("int", 1)), List.of("WARN something")).startsWith("sent "), "warnings are no rejection");
    }
}
