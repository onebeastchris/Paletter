package dev.opencollab.paletter;

import dev.opencollab.paletter.data.DataVersion;
import dev.opencollab.paletter.data.ExperimentStatuses;
import dev.opencollab.paletter.data.PaletteDataSource;
import dev.opencollab.paletter.internal.data.DataLoader;
import dev.opencollab.paletter.internal.data.ExperimentStatusFile;
import dev.opencollab.paletter.internal.data.Renames;
import dev.opencollab.paletter.internal.data.VanillaData;
import dev.opencollab.paletter.internal.shape.VoxelShapeStore;
import dev.opencollab.paletter.vanilla.BedrockExperiments;
import org.cloudburstmc.protocol.bedrock.data.ExperimentData;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePackStackPacket;
import org.cloudburstmc.protocol.bedrock.packet.StartGamePacket;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The experiment statuses of each data version ({@code experiments.txt}, from {@code data/bds/<build>/experiments.json}) and
 * the experiments a palette sends: the ones always on, and the enabled ones current in its version.
 */
class ExperimentStatusesTest {
    private static final String ALWAYS_ON = "data_driven_vanilla_blocks_and_items";
    private static final Paletter PREVIEWS = Paletter.builder().previews(true).build();

    private static DataVersion version(String name) {
        return PREVIEWS.versions().stream().filter(v -> v.name().equals(name)).findFirst().orElseThrow();
    }

    /** The bundled data with the experiment statuses {@code statuses} gives each version (null: none recorded). */
    private static PaletteDataSource bundledWith(Function<DataVersion, ExperimentStatuses> statuses) {
        DataLoader bundled = PaletteDataSource.loader(PaletteDataSource.bundled());
        return PaletteDataSource.of(new DataLoader() {
            @Override
            public List<DataVersion> versions() {
                return bundled.versions();
            }

            @Override
            public ExperimentStatuses experimentStatuses(DataVersion version) {
                return statuses.apply(version);
            }

            @Override
            public VanillaData load(DataVersion version) throws IOException {
                return bundled.load(version);
            }

            @Override
            public Renames renames() {
                return bundled.renames();
            }

            @Override
            public VoxelShapeStore voxelShapes() {
                return bundled.voxelShapes();
            }
        });
    }

    @Test
    void everyBundledVersionHasItsStatuses() {
        for (DataVersion version : PaletteDataSource.bundled().versions()) {
            ExperimentStatuses statuses = PREVIEWS.experimentStatuses(version);
            assertNotNull(statuses, version.toString());
            assertFalse(statuses.current().isEmpty(), version.toString());
        }
    }

    /**
     * data/bds/1.26.63.1/experiments.json: none always on. 26.70: what every 26.70 build captured so far (1.26.70.3,
     * 1.26.70.26) has; only the preview 1.26.70.26 had a toggle always on and deferred_technical_preview.
     */
    @Test
    void theStatusesAreThoseOfTheCapture() {
        ExperimentStatuses newest = PREVIEWS.experimentStatuses(version("26.70"));
        assertNotNull(newest);
        assertTrue(newest.current().containsAll(List.of("offhand_parity", BedrockExperiments.UPCOMING_CREATOR_FEATURES,
            BedrockExperiments.VOXEL_SHAPES)), newest.toString());
        assertTrue(newest.retired().containsAll(List.of("data_driven_items", "experimental_molang_features", "y_2026_drop_4")), newest.toString());
        assertTrue(newest.exists("offhand_parity"));
        assertFalse(newest.exists("data_driven_items"), "retired");
        assertFalse(newest.exists("no_such_toggle"));

        ExperimentStatuses release = PREVIEWS.experimentStatuses(version("26.60"));
        assertNotNull(release);
        assertEquals(List.of(), release.alwaysOn());
        assertTrue(release.exists(BedrockExperiments.Y_2026_DROP_4));
        assertFalse(release.exists("offhand_parity"));
        assertEquals(release, PREVIEWS.palette(version("26.60").protocolVersion()).experimentStatuses());
    }

    /**
     * What Geyser asked for so far: upcoming_creator_features with two toggles every bundled version has retired. Each
     * palette sends what is always on in its version and the enabled toggles current there; the retired ones are dropped
     * with a report line. 26.60 gets the toggle the 1.26.70 preview had always on, as no bundled release has one.
     */
    @Test
    void aPaletteSendsTheAlwaysOnAndTheEnabledCurrentToggles() {
        ExperimentStatuses captured = PREVIEWS.experimentStatuses(version("26.60"));
        ExperimentStatuses withAlwaysOn = ExperimentStatuses.of(List.of(ALWAYS_ON), captured.current(), captured.retired());
        assertTrue(withAlwaysOn.exists(ALWAYS_ON));
        PaletteDataSource data = bundledWith(v -> v.name().equals("26.60") ? withAlwaysOn : PREVIEWS.experimentStatuses(v));
        Paletter paletter = Paletter.builder().data(data)
            .experiments(BedrockExperiments.UPCOMING_CREATOR_FEATURES, "data_driven_items", "experimental_molang_features").build();
        Palette alwaysOn = paletter.palette(version("26.60").protocolVersion());
        assertEquals(List.of(ALWAYS_ON, BedrockExperiments.UPCOMING_CREATOR_FEATURES), alwaysOn.sentExperiments());
        Palette release = paletter.palette(version("26.30").protocolVersion());
        assertEquals(List.of(BedrockExperiments.UPCOMING_CREATOR_FEATURES), release.sentExperiments());
        assertTrue(release.report().entries().stream().anyMatch(e -> e.message().equals(
            "26.30: the experiment `data_driven_items` is retired in this version: not sent")), release.report().entries().toString());

        StartGamePacket start = new StartGamePacket();
        alwaysOn.applyTo(start);
        alwaysOn.applyTo(start);
        assertEquals(List.of(new ExperimentData(ALWAYS_ON, true), new ExperimentData(BedrockExperiments.UPCOMING_CREATOR_FEATURES, true)),
            start.getExperiments());
        ResourcePackStackPacket stack = new ResourcePackStackPacket();
        alwaysOn.applyTo(stack);
        assertEquals(start.getExperiments(), stack.getExperiments());

        // Without any toggle enabled: only what is always on
        assertEquals(List.of(ALWAYS_ON), Paletter.builder().data(data).build().palette(version("26.60").protocolVersion()).sentExperiments());
        assertEquals(List.of(), PREVIEWS.palette(version("26.60").protocolVersion()).sentExperiments());
    }

    @Test
    void aCurrentToggleThatGatesNothingIsSentAndOneTheVersionLacksIsNot() {
        DataVersion release = version("26.60");
        Paletter paletter = Paletter.builder().experiments(BedrockExperiments.GAMETEST).experiments(release, "no_such_toggle").build();
        Palette palette = paletter.palette(release.protocolVersion());
        assertFalse(palette.experiments().contains(BedrockExperiments.GAMETEST), "gates nothing in 26.60");
        assertEquals(List.of(BedrockExperiments.GAMETEST), palette.sentExperiments());
        assertTrue(palette.report().entries().stream().anyMatch(e -> e.message().equals(
            "26.60: the experiment `no_such_toggle` is not an experiment in this version: not sent")), palette.report().entries().toString());
    }

    @Test
    void allExperimentsSendsTheTogglesThatGateContentOnly() {
        Palette palette = Paletter.builder().allExperiments().build().palette(version("26.40").protocolVersion());
        assertTrue(palette.sentExperiments().contains(BedrockExperiments.Y_2026_DROP_3));
        assertFalse(palette.sentExperiments().contains(BedrockExperiments.GAMETEST));
        assertEquals(palette.experiments(), palette.sentExperiments());
    }

    /** A data source that records no statuses: nothing is guessed, the palette cannot tell what to send. */
    @Test
    void withoutStatusesThePaletteCannotTellWhatToSend() {
        Paletter paletter = Paletter.builder().data(bundledWith(v -> null)).build();
        Palette palette = paletter.palette(paletter.newest().protocolVersion());
        assertNull(paletter.experimentStatuses(palette.version()));
        assertNull(palette.experimentStatuses());
        assertThrows(IllegalStateException.class, palette::sentExperiments);
        assertThrows(IllegalStateException.class, () -> palette.applyTo(new StartGamePacket()));
    }

    @Test
    void theFileRoundTripsAndRejectsWhatItDoesNotKnow() throws IOException {
        Map<String, ExperimentStatuses> statuses = Map.of(
            "1.0", ExperimentStatuses.of(List.of(), List.of("b", "a"), List.of("old")),
            "2.0", ExperimentStatuses.of(List.of("on"), List.of("a"), List.of("b", "old")));
        String file = ExperimentStatusFile.write(statuses, List.of("1.0", "2.0"));
        assertTrue(file.startsWith("# ") && file.contains("Generated by"), file);
        assertTrue(file.endsWith("1.0 current a\n1.0 current b\n1.0 retired old\n2.0 always-on on\n2.0 current a\n2.0 retired b\n2.0 retired old\n"), file);
        assertEquals(statuses, ExperimentStatusFile.read(new ByteArrayInputStream(file.getBytes(StandardCharsets.UTF_8))));
        assertThrows(IllegalStateException.class, () -> ExperimentStatusFile.read(new ByteArrayInputStream("1.0 maybe a\n".getBytes(StandardCharsets.UTF_8))));
        assertThrows(IllegalStateException.class, () -> ExperimentStatusFile.read(new ByteArrayInputStream("1.0 current\n".getBytes(StandardCharsets.UTF_8))));
        assertThrows(IllegalArgumentException.class, () -> ExperimentStatuses.of(List.of(), List.of("a"), List.of("a")));
    }

    @Test
    void aVersionWithoutTogglesReadsBackAsEmptyStatusesAndARepeatedLineFails() throws IOException {
        ExperimentStatuses empty = ExperimentStatuses.of(List.of(), List.of(), List.of());
        Map<String, ExperimentStatuses> statuses = Map.of("1.0", empty, "2.0", ExperimentStatuses.of(List.of(), List.of("a"), List.of()));
        String file = ExperimentStatusFile.write(statuses, List.of("1.0", "2.0"));
        assertTrue(file.endsWith("1.0 none\n2.0 current a\n"), file);
        assertEquals(statuses, ExperimentStatusFile.read(new ByteArrayInputStream(file.getBytes(StandardCharsets.UTF_8))));
        for (String bad : List.of("1.0 current a\n1.0 current a\n", "1.0 current a\n1.0 retired a\n", "1.0 none\n1.0 none\n",
            "1.0 none\n1.0 current a\n", "1.0 current a\n1.0 none\n")) {
            assertThrows(IllegalStateException.class, () -> ExperimentStatusFile.read(new ByteArrayInputStream(bad.getBytes(StandardCharsets.UTF_8))), bad);
        }
    }
}
