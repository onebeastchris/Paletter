package dev.opencollab.paletter.tools.capture;

import dev.opencollab.paletter.tools.Layout;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AddonRecordTest {
    private static final Path ROOT = Path.of("..");

    @Test
    void theHashIsOfPathsAndContentWhateverTheLineEndings() {
        String a = AddonRecord.sha256(Map.of("manifest.json", "{}\n".getBytes(StandardCharsets.UTF_8), "scripts/main.js", "x\n".getBytes(StandardCharsets.UTF_8)));
        assertEquals(a, AddonRecord.sha256(Map.of("scripts/main.js", "x\r\n".getBytes(StandardCharsets.UTF_8), "manifest.json", "{}\r\n".getBytes(StandardCharsets.UTF_8))));
        assertNotEquals(a, AddonRecord.sha256(Map.of("manifest.json", "{}\n".getBytes(StandardCharsets.UTF_8), "scripts/other.js", "x\n".getBytes(StandardCharsets.UTF_8))));
    }

    @Test
    void aCaptureWithoutARecordOrOfAnotherAddonIsStale(@TempDir Path root) throws Exception {
        Path addon = root.resolve(Layout.DUMP_ADDON);
        Files.createDirectories(addon);
        Files.writeString(addon.resolve("manifest.json"), "{}\n");
        Path build = root.resolve(Layout.BDS).resolve("1.26.63.1");
        Files.createDirectories(build);
        Instant started = Instant.now().minusSeconds(1);
        Files.writeString(build.resolve("dump.json.gz"), "dump");

        assertEquals(List.of(new AddonRecord.Stale("1.26.63.1", List.of("dump.json.gz"), List.of())), AddonRecord.stale(root));
        assertEquals("no add-on record (dump.json.gz): recapture", AddonRecord.stale(root).getFirst().reason());

        assertEquals(List.of(AddonRecord.Kind.SCRIPT_DUMP), AddonRecord.written(build, started, List.of()));
        AddonRecord.recordWritten(root, "1.26.63.1", started);
        assertEquals(List.of(), AddonRecord.stale(root));
        assertTrue(AddonRecord.read(build).containsKey("dump.json.gz"));

        // The tools changed the add-on since
        Files.writeString(addon.resolve("manifest.json"), "{\"changed\": true}\n");
        assertEquals("captured with an older add-on (dump.json.gz): recapture", AddonRecord.stale(root).getFirst().reason());
    }

    @Test
    void aStagedCaptureThatCameOutTheSameIsWrittenByTheRun(@TempDir Path build) throws Exception {
        Files.createDirectories(build.resolve("spec"));
        Files.writeString(build.resolve("spec/capture.json"), "{}");
        Instant later = Instant.now().plusSeconds(60);
        assertEquals(List.of(), AddonRecord.written(build, later, List.of()));
        assertEquals(List.of(AddonRecord.Kind.SPEC), AddonRecord.written(build, later, List.of(build.resolve("spec/capture.json"))));
        assertEquals(AddonRecord.Kind.SPEC_FORMAT, AddonRecord.ofOutput(build, build.resolve("spec-format")));
        assertNull(AddonRecord.ofOutput(build, build.resolve("other")));
    }

    @Test
    void everyAddonIsGeneratedTheSameTwice() throws Exception {
        Map<AddonRecord.Kind, String> hashes = new java.util.EnumMap<>(AddonRecord.Kind.class);
        for (AddonRecord.Kind kind : AddonRecord.Kind.values()) {
            Map<String, byte[]> addon = kind.addon(ROOT, "1.26.63.1");
            assertFalse(addon.isEmpty(), kind.path);
            hashes.put(kind, AddonRecord.sha256(addon));
        }
        // The experiment runs use the spec add-on, generated a second time here
        assertEquals(hashes.get(AddonRecord.Kind.SPEC), hashes.get(AddonRecord.Kind.SPEC_EXPERIMENTS));
        assertEquals(hashes.get(AddonRecord.Kind.VOXEL_SHAPES), AddonRecord.sha256(AddonRecord.Kind.VOXEL_SHAPES.addon(ROOT, "1.26.63.1")));
        assertEquals(hashes.get(AddonRecord.Kind.BEHAVIOUR_PROBE), AddonRecord.sha256(AddonRecord.Kind.BEHAVIOUR_PROBE.addon(ROOT, "1.26.63.1")));
        // The format version of the build is part of the add-on
        assertNotEquals(hashes.get(AddonRecord.Kind.VOXEL_SHAPES), AddonRecord.sha256(AddonRecord.Kind.VOXEL_SHAPES.addon(ROOT, "1.26.36.1")));
        assertNotEquals(hashes.get(AddonRecord.Kind.CREATIVE_PROBE), AddonRecord.sha256(AddonRecord.Kind.CREATIVE_PROBE.addon(ROOT, "1.26.36.1")));
        // A hand-written probe is its packs, without the README beside them
        assertFalse(AddonRecord.Kind.OVERRIDE.addon(ROOT, "1.26.63.1").keySet().stream().anyMatch(path -> !path.startsWith("behavior_pack/")));
    }

    /** A probe pinned to a data version that left data/bds would go unnoticed: the recapture captures only committed builds. */
    @Test
    void everyPinnedProbeIsOfACommittedBuild() throws Exception {
        Set<PinnedProbes.Probe> committed = new HashSet<>();
        try (Stream<Path> builds = Files.list(ROOT.resolve(Layout.BDS))) {
            for (Path build : builds.filter(dir -> Files.isRegularFile(dir.resolve("spec/capture.json"))).toList()) {
                committed.addAll(PinnedProbes.of(ROOT, build.getFileName().toString()));
            }
        }
        for (PinnedProbes.Probe probe : PinnedProbes.ALL) {
            assertTrue(committed.contains(probe),
                probe.directory() + " is pinned to " + probe.version() + ", which no build with captures is of: pin it to another data version (PinnedProbes)");
        }
    }

    /** The release of a preview takes over its probes; a hotfix that a history check kept is not the build of its data version. */
    @Test
    void aPinnedProbeGoesWithTheBuildOfItsDataVersion(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve(Layout.BDS));
        Files.writeString(root.resolve(Layout.BDS).resolve("builds.json"), """
            {"builds": {"1.26.72.1": {"protocol": 2259, "keptBy": "history check"}}}
            """);
        PinnedProbes.Probe tags = PinnedProbes.ALL.stream().filter(probe -> probe.kind() == AddonRecord.Kind.PERMUTATION_TAGS).findFirst().orElseThrow();
        assertTrue(PinnedProbes.of(root, "1.26.70.26").contains(tags), "the preview");
        assertTrue(PinnedProbes.of(root, "1.26.71.1").contains(tags), "its release");
        assertFalse(PinnedProbes.of(root, "1.26.72.1").contains(tags), "a hotfix kept by a history check");
        assertFalse(PinnedProbes.of(root, "1.26.80.20").contains(tags), "a build of another data version");
    }

    @Test
    void staleBuilds() throws Exception {
        // The builds of data/bds to recapture because of their add-on, as the update report lists them
        List<AddonRecord.Stale> stale = AddonRecord.stale(ROOT);
        stale.forEach(s -> System.out.println(s.build() + ": " + s.reason()));
        for (AddonRecord.Stale s : stale) {
            assertFalse(s.noRecord().isEmpty() && s.olderAddon().isEmpty(), s.build());
        }
    }
}
