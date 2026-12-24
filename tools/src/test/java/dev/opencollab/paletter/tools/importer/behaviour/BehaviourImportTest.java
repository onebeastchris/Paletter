package dev.opencollab.paletter.tools.importer.behaviour;

import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;
import dev.opencollab.paletter.behaviour.BlockBehaviour;
import dev.opencollab.paletter.behaviour.BlockShape;
import dev.opencollab.paletter.behaviour.ItemBehaviour;
import dev.opencollab.paletter.internal.behaviour.Provenance;
import dev.opencollab.paletter.item.component.Rarity;
import dev.opencollab.paletter.data.DataVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BehaviourImportTest {
    private static final DataVersion V1 = DataVersion.of("1.0", 10);
    private static final DataVersion V2 = DataVersion.of("2.0", 20);
    private static final DataVersion V3 = DataVersion.of("3.0", 30);

    /** V1 has states 1-100, V2 adds 101, V3 has the same states as V2. */
    private static List<BehaviourImport.Bundled> bundled() {
        return List.of(version(V1, 100, Set.of("minecraft:sword")), version(V2, 101, Set.of("minecraft:sword")),
            version(V3, 101, Set.of("minecraft:sword", "minecraft:spear")));
    }

    private static BehaviourImport.Bundled version(DataVersion version, int states, Set<String> items) {
        Map<Integer, NbtMap> map = new LinkedHashMap<>();
        for (int i = 1; i <= states; i++) {
            map.put(i, NbtMap.builder().putString("name", "minecraft:b" + i).putCompound("states", NbtMap.EMPTY).build());
        }
        return new BehaviourImport.Bundled(version, map, items);
    }

    @Test
    void identifiesVersionsByTheirBlockStates() {
        BehaviourImport importer = new BehaviourImport(bundled());
        assertEquals(V1, importer.identify(ids(100)).version());
        assertEquals(1.0, importer.identify(ids(100)).similarity());
        assertEquals(V2, importer.identify(ids(101)).version(), "V2 and V3 have the same states: ties go to the oldest");
        Set<Integer> almost = ids(100);
        almost.add(1000);
        assertEquals(V1, importer.identify(almost).version(), "one state off in 101");
        assertNull(importer.identify(ids(50)), "not similar enough to any");
    }

    private static Set<Integer> ids(int count) {
        Set<Integer> ids = new java.util.TreeSet<>();
        for (int i = 1; i <= count; i++) {
            ids.add(i);
        }
        return ids;
    }

    @Test
    void aBundledPreviewIsAVersionOfItsOwn(@TempDir Path resources) throws IOException {
        // Else the captures of a preview build would be those of the newest release before it
        Path bundled = Path.of(System.getProperty("paletter.root", "..")).resolve("paletter/src/main/resources/paletter");
        // Synthetic: the two oldest bundled versions, the second marked a preview, so no preview need be bundled
        List<DataVersion> real = dev.opencollab.paletter.data.PaletteDataSource.directory(bundled).versions();
        Files.writeString(resources.resolve("versions.txt"), real.get(0).name() + " " + real.get(0).protocolVersion() + "\n"
            + real.get(1).name() + " " + real.get(1).protocolVersion() + " preview\n");
        for (DataVersion version : real.subList(0, 2)) {
            Files.copy(bundled.resolve(version.name() + ".nbt"), resources.resolve(version.name() + ".nbt"));
        }
        List<DataVersion> versions = BehaviourImport.bundled(resources).stream().map(BehaviourImport.Bundled::version).toList();
        assertEquals(dev.opencollab.paletter.data.PaletteDataSource.directory(resources).versions(), versions);
        assertTrue(versions.stream().anyMatch(DataVersion::isPreview), "a preview is bundled: " + versions);
    }

    /** A Script API key whose sources put the probe first: the probe decides, the Script API fills only what it lacks. */
    @Test
    void theProbeDecidesAKeyThatRanksItAboveTheScriptApi() {
        BehaviourImport importer = new BehaviourImport(bundled());
        Values<Integer> scriptApi = new Values<>();
        scriptApi.put(BlockBehaviour.CLIMBABLE, 1, true);
        scriptApi.put(BlockBehaviour.CLIMBABLE, 2, true);
        Values<Integer> probe = new Values<>();
        probe.put(BlockBehaviour.CLIMBABLE, 1, false);
        importer.captures().add(capture(Provenance.Source.SCRIPT_API, V1, scriptApi));
        importer.captures().add(capture(Provenance.Source.BDS_PROBE, V1, probe));
        BehaviourStore store = importer.build();
        assertEquals(false, store.block(BlockBehaviour.CLIMBABLE, 1, V1).value());
        assertEquals(Provenance.Source.BDS_PROBE, store.block(BlockBehaviour.CLIMBABLE, 1, V1).capture().source());
        assertEquals(true, store.block(BlockBehaviour.CLIMBABLE, 2, V1).value());
        assertEquals(Provenance.Source.SCRIPT_API, store.block(BlockBehaviour.CLIMBABLE, 2, V1).capture().source());
    }

    @Test
    void readsTheGitHistoryAndBuildsTheStore(@TempDir Path repository) throws IOException, InterruptedException {
        git(repository, "init", "-q");
        commit(repository, dump(100, 0.6f), "first");
        commit(repository, dump(100, 0.7f), "fix of the first");
        commit(repository, dump(101, 0.98f), "second");

        BehaviourImport importer = new BehaviourImport(bundled());
        importer.cloudburstData(new GitHistory(repository));
        assertEquals(List.of(V2, V1), importer.captures().stream().map(BehaviourImport.Capture::version).toList(),
            "newest commit per version");

        BehaviourStore store = importer.build();
        assertEquals(0.7f, store.block(BlockBehaviour.FRICTION, 1, V1).value(), "the fix");
        assertEquals(0.98f, store.block(BlockBehaviour.FRICTION, 1, V3).value(), "V3 inherits V2");
        assertEquals("2.0", store.block(BlockBehaviour.FRICTION, 1, V3).capture().version().name());
        assertNull(store.block(BlockBehaviour.FRICTION, 101, V1));

        String report = new BehaviourReport(bundled(), importer.captures(), store, importer.log, importer.customDefaults(), "").render();
        assertTrue(report.contains("inherited from 2.0 CLOUDBURST_DATA 101"), report);
        // keys no dump has, and what serves them instead: the component data if a wire rule reads the key
        assertTrue(report.contains("- `block:light_emission`: read at runtime from the component data (WIRE) of component based blocks"), report);
        assertTrue(report.contains("- `item:use_duration`: read at runtime from the component data (WIRE) of component based items"), report);
        assertFalse(report.contains("- `block:friction`:"), report);
    }

    private static BehaviourImport.Capture capture(Provenance.Source source, DataVersion version, Values<Integer> blocks) {
        return new BehaviourImport.Capture(source, source.name().toLowerCase(Locale.ROOT) + "@" + version.name(), "2026-01-01", version, "test", blocks, new Values<>());
    }

    private static Values<Integer> friction(float... values) {
        Values<Integer> blocks = new Values<>();
        for (int i = 0; i < values.length; i++) {
            blocks.put(BlockBehaviour.FRICTION, i + 1, values[i]);
        }
        return blocks;
    }

    /** V1: Data, and a direct source that decides state 2. V2: only Data, the same values. */
    private static BehaviourImport scenario() {
        BehaviourImport importer = new BehaviourImport(bundled());
        importer.captures().add(capture(Provenance.Source.CLOUDBURST_DATA, V1, friction(0.7f, 0.7f, 0.7f)));
        Values<Integer> direct = new Values<>();
        direct.put(BlockBehaviour.FRICTION, 2, 0.6f);
        importer.captures().add(capture(Provenance.Source.SCRIPT_API, V1, direct));
        importer.captures().add(capture(Provenance.Source.CLOUDBURST_DATA, V2, friction(0.7f, 0.7f, 0.7f)));
        return importer;
    }

    /** Retire 1.0 and drop its palette: the next import takes its captures over, so what 2.0 inherits stays. */
    @Test
    void anImportKeepsTheCapturesOfARetiredVersionWhosePaletteIsGone() {
        BehaviourStore before = scenario().build().retire("1.0");
        BehaviourImport next = new BehaviourImport(bundled().subList(1, 3));
        // The sources read again: only 2.0's dump, 1.0 matches no bundled palette any more
        next.captures().add(capture(Provenance.Source.CLOUDBURST_DATA, V2, friction(0.7f, 0.7f, 0.7f)));
        BehaviourStore after = next.build(before);
        assertEquals(List.of("1.0"), after.retired());
        assertEquals(List.of("2.0", "3.0"), after.generated());
        for (int id = 1; id <= 3; id++) {
            BehaviourStore.Resolved was = before.block(BlockBehaviour.FRICTION, id, V2);
            BehaviourStore.Resolved now = after.block(BlockBehaviour.FRICTION, id, V2);
            assertEquals(was == null ? null : was.value(), now == null ? null : now.value(), "state " + id);
            assertEquals(was == null ? null : was.capture().reference(), now == null ? null : now.capture().reference());
        }
        assertEquals(before.block(BlockBehaviour.FRICTION, 1, V1).value(), after.block(BlockBehaviour.FRICTION, 1, V1).value());
    }

    @Test
    void whatASourceSaysItPostProcessedIsMarkedAndCarried() {
        BehaviourImport importer = new BehaviourImport(bundled());
        Values<Integer> newer = friction(0.7f);
        newer.reportsPostProcessing.add(BlockBehaviour.FRICTION);
        newer.postProcessed(BlockBehaviour.FRICTION, 1, "shapeSource: corrected");
        importer.captures().add(capture(Provenance.Source.CLOUDBURST_DATA, V2, newer));
        importer.captures().add(capture(Provenance.Source.CLOUDBURST_DATA, V1, friction(0.7f, 0.8f)));
        BehaviourStore store = importer.build();
        assertEquals("shapeSource: corrected", store.block(BlockBehaviour.FRICTION, 1, V2).postProcessing());
        String carried = store.block(BlockBehaviour.FRICTION, 1, V1).postProcessing();
        assertTrue(carried.startsWith("shapeSource: corrected (carried from 2.0"), carried);
        assertNull(store.block(BlockBehaviour.FRICTION, 2, V1).postProcessing());
    }

    @Test
    void theOutputIsReproducibleAndSaysWhereItCameFrom() throws IOException {
        byte[] first = bytes(scenario().build());
        assertTrue(java.util.Arrays.equals(first, bytes(scenario().build())), "the same inputs give the same bytes");
        BehaviourStore read = BehaviourStore.read(new java.io.ByteArrayInputStream(first));
        NbtMap metadata = read.metadata();
        assertEquals(BehaviourImport.COMMAND, metadata.getString("command"));
        assertEquals(3, metadata.getList("sources", org.cloudburstmc.nbt.NbtType.COMPOUND).size());
        NbtMap source = metadata.getList("sources", org.cloudburstmc.nbt.NbtType.COMPOUND).stream()
            .filter(m -> m.getString("source").equals("CLOUDBURST_DATA")).findFirst().orElseThrow();
        assertEquals("third-party dump of BDS", source.getString("kind"));
        assertTrue(source.getString("what").contains("CloudburstMC/Data"));
        BehaviourImport importer = scenario();
        String report = new BehaviourReport(bundled(), importer.captures(), importer.build(), importer.log, importer.customDefaults(), "").render();
        assertTrue(report.startsWith("<!-- Generated by `import behaviour`"), report.substring(0, 60));
    }

    private static NbtMap door(String name, String direction, boolean open, boolean hinge, boolean upper) {
        return NbtMap.builder().putString("name", name).putCompound("states", NbtMap.builder()
            .putString("minecraft:cardinal_direction", direction).putByte("open_bit", (byte) (open ? 1 : 0))
            .putByte("door_hinge_bit", (byte) (hinge ? 1 : 0)).putByte("upper_block_bit", (byte) (upper ? 1 : 0)).build()).build();
    }

    private static final String PROBE_CAPTURE = """
        {"bds": {"version": "1.0.0.1", "build": "42"},
         "defaults": [{"key": "block:friction", "value": 0.6, "method": "slid"},
                      {"key": "block:light_dampening", "value": 15, "method": "tunnel"},
                      {"key": "block:collision_shape", "value": [[0, 0, 0, 1, 1, 1]], "method": "pushed"}],
         "doors": {"minecraft:door": [
           {"states": {"minecraft:cardinal_direction": "north", "open_bit": false, "door_hinge_bit": false, "upper_block_bit": false}, "axis": "x", "min": 0.8175, "max": 1.0},
           {"states": {"minecraft:cardinal_direction": "north", "open_bit": true, "door_hinge_bit": true, "upper_block_bit": true}, "axis": "z", "min": 0.0, "max": 0.1825},
           {"states": {"minecraft:cardinal_direction": "west", "open_bit": true, "door_hinge_bit": true, "upper_block_bit": true}, "axis": "z", "min": 0.0, "max": 0.1825}]}}
        """;

    /** V1 has two door states the probe measured, one it did not (hash 3) and a block that is no door (4). */
    private static BehaviourImport.Bundled withDoors() {
        Map<Integer, NbtMap> states = new LinkedHashMap<>();
        states.put(1, door("minecraft:door", "north", false, false, false));
        states.put(2, door("minecraft:door", "north", true, true, true));
        states.put(3, door("minecraft:door", "east", false, false, false));
        states.put(4, NbtMap.builder().putString("name", "minecraft:stone").putCompound("states", NbtMap.EMPTY).build());
        return new BehaviourImport.Bundled(V1, states, Set.of());
    }

    private static Path probeDirectory(Path bds) throws IOException {
        Path build = Files.createDirectories(bds.resolve("1.0.0.1").resolve("behaviour-probe"));
        Files.writeString(bds.resolve("1.0.0.1").resolve("experiments.json"), "{\"protocol\": 10}");
        Files.writeString(build.resolve("capture.json"), PROBE_CAPTURE);
        return build;
    }

    @Test
    void theProbeSettlesTheDoorDisputeForTheStatesItMeasured(@TempDir Path bds) throws IOException {
        probeDirectory(bds);
        BehaviourImport importer = new BehaviourImport(List.of(withDoors()));
        importer.probe(bds);
        assertEquals(1, importer.captures().size());
        BehaviourImport.Capture probe = importer.captures().getFirst();
        assertEquals(Provenance.Source.BDS_PROBE, probe.source());
        assertEquals("BDS 1.0.0.1, Build ID 42", probe.match());
        assertEquals(Set.of(1, 2), probe.blocks().ids, "the states of the capture, found in the palette by name and state values");

        // Data says 0.1875 (corrected); the probe decides where it measured
        Values<Integer> data = new Values<>();
        for (int hash = 1; hash <= 4; hash++) {
            data.put(BlockBehaviour.COLLISION_SHAPE, hash, BlockShape.of(0, 0, 0, 0.1875f, 1, 1));
        }
        importer.captures().add(capture(Provenance.Source.CLOUDBURST_DATA, V1, data));
        BehaviourStore store = importer.build();

        BehaviourStore.Resolved north = store.block(BlockBehaviour.COLLISION_SHAPE, 1, V1);
        assertEquals(BlockShape.of(0.8175f, 0, 0, 1, 1, 1), north.value());
        assertEquals(Provenance.Source.BDS_PROBE, north.capture().source());
        assertTrue(north.disputes().isEmpty(), "BDS settled it");
        assertTrue(north.postProcessing().startsWith("composed:"), north.postProcessing());
        assertEquals(BlockShape.of(0, 0, 0, 1, 1, 0.1825f), store.block(BlockBehaviour.COLLISION_SHAPE, 2, V1).value());

        BehaviourStore.Resolved unmeasured = store.block(BlockBehaviour.COLLISION_SHAPE, 3, V1);
        assertEquals(Provenance.Source.CLOUDBURST_DATA, unmeasured.capture().source());
        assertEquals(BlockShape.of(0, 0, 0, 0.1875f, 1, 1), unmeasured.value(), "a door state the probe did not measure keeps Data's value");
        assertNull(store.block(BlockBehaviour.OUTLINE_SHAPE, 1, V1), "the probe measured collision only");
    }

    @Test
    void aProbeOfAnotherBuildOnlyCountsForItsOwnVersion(@TempDir Path bds) throws IOException {
        probeDirectory(bds);
        BehaviourImport importer = new BehaviourImport(List.of(withDoors(), version(V2, 4, Set.of())));
        importer.probe(bds);
        assertEquals(List.of(V1), importer.captures().stream().map(BehaviourImport.Capture::version).toList(), "protocol 10 is V1's");
    }

    @Test
    void customDefaultsAreWhatTheProbeCaptureOfTheVersionMeasured(@TempDir Path bds) throws IOException {
        BehaviourImport none = new BehaviourImport(bundled());
        none.customDefaults(bds.resolve("missing"));
        assertNull(none.build().defaultOf("1.0", BlockBehaviour.FRICTION), "no capture: unknown");

        probeDirectory(bds);
        BehaviourImport importer = new BehaviourImport(bundled());
        importer.customDefaults(bds);
        BehaviourStore store = importer.build();
        assertEquals(0.6f, store.defaultOf("1.0", BlockBehaviour.FRICTION).value());
        assertEquals(15, store.defaultOf("1.0", BlockBehaviour.LIGHT_DAMPENING).value());
        assertEquals(BlockShape.FULL_CUBE, store.defaultOf("1.0", BlockBehaviour.COLLISION_SHAPE).value());
        assertEquals(Provenance.Source.BDS_PROBE, store.defaultOf("1.0", BlockBehaviour.FRICTION).source());
        assertEquals("data/bds/1.0.0.1/behaviour-probe/capture.json (BDS 1.0.0.1, Build ID 42)", store.defaultOf("1.0", BlockBehaviour.FRICTION).reference());
        assertNull(store.defaultOf("1.0", BlockBehaviour.FLAME_ODDS), "not measured: unknown");
        assertNull(store.defaultOf("2.0", BlockBehaviour.FRICTION), "the capture of protocol 10 is V1's only");
        BehaviourStore read = BehaviourStore.read(new java.io.ByteArrayInputStream(bytes(store)));
        assertEquals(BlockShape.FULL_CUBE, read.defaultOf("1.0", BlockBehaviour.COLLISION_SHAPE).value(), "shapes survive the file");
    }

    @Test
    void eachVersionKeepsItsOwnProbesDefaults(@TempDir Path bds) throws IOException {
        probeDirectory(bds);
        Path newer = Files.createDirectories(bds.resolve("1.0.0.2").resolve("behaviour-probe"));
        Files.writeString(bds.resolve("1.0.0.2").resolve("experiments.json"), "{\"protocol\": 20}");
        Files.writeString(newer.resolve("capture.json"), """
            {"bds": {"version": "1.0.0.2", "build": "43"},
             "defaults": [{"key": "block:light_dampening", "value": 14, "method": "m"}],
             "unverified_defaults": {"block:friction": "not decided"}}""");
        BehaviourImport importer = new BehaviourImport(bundled());
        importer.customDefaults(bds);
        BehaviourStore store = BehaviourStore.read(new java.io.ByteArrayInputStream(bytes(importer.build())));
        assertEquals(14, store.defaultOf("2.0", BlockBehaviour.LIGHT_DAMPENING).value(), "V2's own capture");
        assertEquals("data/bds/1.0.0.2/behaviour-probe/capture.json (BDS 1.0.0.2, Build ID 43)", store.defaultOf("2.0", BlockBehaviour.LIGHT_DAMPENING).reference());
        assertEquals(15, store.defaultOf("1.0", BlockBehaviour.LIGHT_DAMPENING).value(), "the newer capture leaves V1's value alone");
        assertEquals("data/bds/1.0.0.1/behaviour-probe/capture.json (BDS 1.0.0.1, Build ID 42)", store.defaultOf("1.0", BlockBehaviour.LIGHT_DAMPENING).reference());
        assertNull(store.defaultOf("2.0", BlockBehaviour.FRICTION), "undecided in V2's capture: none of V2's own (the runtime inherits V1's)");
        assertNull(store.defaultOf("3.0", BlockBehaviour.LIGHT_DAMPENING), "V3 has no capture");
        assertTrue(importer.log.stream().anyMatch(line -> line.contains("block:friction is unverified")), importer.log.toString());
    }

    @Test
    void rarityIsTheBinaryCaptureOfTheVersion(@TempDir Path bds) throws IOException {
        Path build = Files.createDirectories(bds.resolve("1.0.0.1"));
        Files.writeString(build.resolve("experiments.json"), "{\"protocol\": 10}");
        Files.writeString(build.resolve("rarity.json"), """
            {"_generated": "test", "bdsVersion": "1.0.0.1",
             "base": {"minecraft:sword": "rare", "minecraft:other": "epic"}, "unknown": ["minecraft:spear"],
             "enchanted": {"common": "rare", "uncommon": "rare", "rare": "epic"}, "enchantedExempt": ["minecraft:book"],
             "fixed": {"minecraft:head": "epic"}, "tagged": [{"item": "minecraft:banner", "tag": "Type", "int": 1, "rarity": "uncommon"}],
             "customDefault": "common"}""");
        // The Script API dump of the build does not list the sword: the rarity comes from the binary all the same
        try (var out = new java.util.zip.GZIPOutputStream(Files.newOutputStream(build.resolve("dump.json.gz")))) {
            out.write("{\"items\": {\"minecraft:spear\": {}}}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        BehaviourImport importer = new BehaviourImport(bundled());
        importer.rarity(bds);
        BehaviourStore store = BehaviourStore.read(new java.io.ByteArrayInputStream(bytes(importer.build())));
        assertEquals(Rarity.Value.RARE, store.item(ItemBehaviour.RARITY, "minecraft:sword", V1).value());
        assertEquals(Provenance.Source.BINARY, store.item(ItemBehaviour.RARITY, "minecraft:sword", V1).capture().source());
        assertNull(store.item(ItemBehaviour.RARITY, "minecraft:other", V1), "not an item of the version");
        assertEquals(Rarity.Value.COMMON, store.defaultOf("1.0", ItemBehaviour.RARITY).value());
        NbtMap rules = store.rarityOf("1.0").rules();
        assertEquals("epic", rules.getCompound("enchanted").getString("rare"));
        assertEquals(List.of("minecraft:book"), rules.getList("exempt", NbtType.STRING));
        assertEquals("epic", rules.getCompound("fixed").getString("minecraft:head"));
        assertEquals(1, rules.getList("tagged", NbtType.COMPOUND).getFirst().getInt("int"));
        assertNull(store.rarityOf("2.0"), "V2 has no capture");

        Files.writeString(build.resolve("rarity.json"), "{\"bdsVersion\": \"1.0.0.1\"}");
        assertThrows(IOException.class, () -> new BehaviourImport(bundled()).rarity(bds), "not generated");
    }

    private static byte[] bytes(BehaviourStore store) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        store.write(out);
        return out.toByteArray();
    }

    private static String dump(int states, float friction) {
        List<String> entries = new ArrayList<>();
        for (int i = 1; i <= states; i++) {
            entries.add("{\"name\": \"minecraft:b" + i + "\", \"blockStateHash\": " + i + ", \"friction\": " + friction + "}");
        }
        return "[" + String.join(",", entries) + "]";
    }

    private static void commit(Path repository, String blocks, String message) throws IOException, InterruptedException {
        Files.writeString(repository.resolve("blocks.json"), blocks);
        git(repository, "add", "blocks.json");
        git(repository, "-c", "user.name=test", "-c", "user.email=test@example.com", "commit", "-q", "-m", message);
    }

    private static void git(Path repository, String... arguments) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("git", "-C", repository.toString()));
        command.addAll(List.of(arguments));
        assertEquals(0, new ProcessBuilder(command).inheritIO().start().waitFor(), String.join(" ", command));
    }
}
