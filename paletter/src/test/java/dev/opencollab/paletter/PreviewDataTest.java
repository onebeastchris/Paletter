package dev.opencollab.paletter;

import dev.opencollab.paletter.annotation.SincePreview;
import dev.opencollab.paletter.behaviour.BlockBehaviour;
import dev.opencollab.paletter.data.DataVersion;
import dev.opencollab.paletter.data.ExperimentStatuses;
import dev.opencollab.paletter.data.PaletteDataSource;
import dev.opencollab.paletter.internal.data.DataLoader;
import dev.opencollab.paletter.internal.data.Renames;
import dev.opencollab.paletter.internal.data.VanillaData;
import dev.opencollab.paletter.internal.shape.VoxelShapeStore;
import dev.opencollab.paletter.vanilla.BedrockBlockType;
import dev.opencollab.paletter.vanilla.BedrockBlocks;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * A preview ({@code <name> <protocol> preview} in {@code versions.txt}) is served only by a Paletter built with
 * {@code previews(true)}: then its protocol gets the preview's palette, else the newest release's. It is a setting of
 * the instance, so Paletters with different settings coexist. The same holds for the preview's behaviour values. The
 * preview is the newest bundled release marked one ({@link #newestAsPreview}), so no preview need be bundled.
 */
class PreviewDataTest {
    private static final PaletteDataSource SOURCE = newestAsPreview(UnaryOperator.identity());
    private static final DataVersion PREVIEW = SOURCE.versions().getLast();
    /** The release before the preview: what the preview's protocol gets without previews. */
    private static final DataVersion RELEASE = SOURCE.versions().get(SOURCE.versions().size() - 2);
    private final Paletter releases = served(Paletter.builder());
    private final Paletter withPreviews = served(Paletter.builder().previews(true));

    /**
     * The bundled releases with the newest one a preview, {@code edit} applied to its data: a bundled preview without one
     * bundled. Equal by name and protocol to the release it is, it has that release's behaviour values, experiment
     * statuses and voxel shapes.
     */
    static PaletteDataSource newestAsPreview(UnaryOperator<VanillaData> edit) {
        DataLoader bundled = PaletteDataSource.loader(PaletteDataSource.bundled());
        List<DataVersion> index = new ArrayList<>(bundled.versions().stream().filter(version -> !version.isPreview()).toList());
        DataVersion newest = index.removeLast();
        DataVersion preview = DataVersion.preview(newest.name(), newest.protocolVersion());
        index.add(preview);
        List<DataVersion> versions = List.copyOf(index);
        return PaletteDataSource.of(new DataLoader() {
            @Override
            public List<DataVersion> versions() {
                return versions;
            }

            @Override
            public ExperimentStatuses experimentStatuses(DataVersion version) {
                return bundled.experimentStatuses(version);
            }

            @Override
            public VanillaData load(DataVersion version) throws IOException {
                VanillaData data = bundled.load(version);
                return version.equals(preview) ? edit.apply(data) : data;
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

    /** A Paletter of {@link #SOURCE} that serves the preview's protocol and the release before it. */
    private static Paletter served(Paletter.Builder builder) {
        return builder.data(SOURCE).versions(version -> version.compareTo(RELEASE) >= 0).build();
    }

    /** The map colour of stone in a palette and where it comes from: it names the capture and version of the values. */
    private static String mapColour(Palette palette) {
        return palette.resolve(BedrockBlocks.STONE.defaultState()).behaviour().explain(BlockBehaviour.MAP_COLOR);
    }

    @Test
    void previewsAreOffByDefault() {
        assertFalse(releases.versions().contains(PREVIEW));
        assertTrue(releases.versions().stream().noneMatch(DataVersion::isPreview));
        assertTrue(releases.palette(PREVIEW.protocolVersion()).version().protocolVersion() < PREVIEW.protocolVersion());
    }

    @Test
    void previewsAreServedOnRequest() {
        assertEquals(PREVIEW, withPreviews.newest());
        assertEquals(PREVIEW, withPreviews.palette(PREVIEW.protocolVersion()).version());
        assertEquals(releases.versions(), withPreviews.versions().stream().filter(version -> !version.isPreview()).toList());
    }

    @Test
    void instancesWithDifferentSettingsCoexist() {
        // Interleaved: neither the other instance nor the order of use changes what an instance serves
        Paletter first = served(Paletter.builder().previews(true));
        Paletter second = served(Paletter.builder().previews(false));
        assertEquals(PREVIEW, first.palette(PREVIEW.protocolVersion()).version());
        assertNotEquals(PREVIEW, second.palette(PREVIEW.protocolVersion()).version());
        assertEquals(PREVIEW, first.newest());
        assertNotEquals(PREVIEW, second.newest());
    }

    @Test
    void previewBehaviourReachesOnlyPalettesThatServePreviews() {
        // The preview's values are those of the release whose data it is (by name); the release before has values of its own
        Paletter bundled = Paletter.builder().versions(version -> version.equals(PREVIEW) || version.equals(RELEASE)).build();
        String preview = mapColour(bundled.vanilla(bundled.newest()));
        String release = mapColour(bundled.vanilla(RELEASE));
        assertNotEquals(release, preview);
        assertEquals(preview, mapColour(withPreviews.palette(PREVIEW.protocolVersion())));
        assertEquals(release, mapColour(releases.palette(PREVIEW.protocolVersion())), "the preview's protocol without previews: the release's palette and values");
        assertEquals(release, mapColour(withPreviews.vanilla(RELEASE)), "the release in a Paletter that serves previews too");
    }

    @Test
    void previewConstantsResolveThroughFallbacks() throws IllegalAccessException {
        // The constants are linked to the newest release, which lacks the blocks only the bundled preview has (@SincePreview)
        List<BedrockBlockType> constants = new ArrayList<>();
        for (Field field : BedrockBlocks.class.getFields()) {
            if (field.isAnnotationPresent(SincePreview.class)) {
                constants.add((BedrockBlockType) field.get(null));
            }
        }
        assumeFalse(constants.isEmpty(), "no preview is bundled, so no constant is @SincePreview");
        for (BedrockBlockType constant : constants) {
            assertFalse(constant.isAvailable(), constant.identifier());
            assertNotEquals(constant, constant.resolved(), constant.identifier());
        }
    }
}
