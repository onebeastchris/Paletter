package dev.opencollab.paletter.internal.component;

import dev.opencollab.paletter.Paletter;
import dev.opencollab.paletter.block.component.BlockComponent;
import dev.opencollab.paletter.block.component.CollisionBox;
import dev.opencollab.paletter.internal.PaletteReportBuilder;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code minecraft:collision_box} in both forms ({@link HandCodecs#collisionBox}): the boxes of origin and size, the boxes of
 * min and max (Bedrock 26.60 with the experiment {@code upcoming_creator_features}, from 26.70 without), and from 26.70 a
 * voxel shape name, which take the form of the experiment {@code voxel_shapes}. The values are those BDS 1.26.63.1 and
 * 1.26.70.26 sent for the spec add-on without experiments and with them ({@code data/bds/<build>/spec},
 * {@code spec-experiments/upcoming_creator_features}, {@code spec-experiments/voxel_shapes}).
 */
class CollisionBoxTest {
    private static final Paletter PREVIEWS = Paletter.builder().previews(true).build();

    private final PaletteReportBuilder report = new PaletteReportBuilder();

    private WireContext context(int protocol, String... toggles) {
        return WireContext.of(PREVIEWS.vanillaData(PREVIEWS.version(protocol)), report, "test").subject("test:block")
            .experiments(Set.of(toggles));
    }

    private NbtMap encode(CollisionBox box, int protocol, String... toggles) {
        WireNode out = new WireNode();
        BlockWire.write(box, context(protocol, toggles), out);
        return out.build().getCompound("minecraft:collision_box");
    }

    /** Decodes what the box sends and checks that the decoded box sends the same. */
    private void roundTrips(CollisionBox box, int protocol, String... toggles) {
        NbtMap wire = encode(box, protocol, toggles);
        DecoderOps reader = new DecoderOps(context(protocol, toggles), NbtMap.builder().putCompound(CollisionBox.NAME, wire).build());
        BlockComponent read = BlockWire.read(CollisionBox.NAME, reader);
        assertNotNull(read, reader.unrecoverable().toString());
        assertEquals(wire, encode((CollisionBox) read, protocol, toggles), box + " decodes as " + read);
    }

    private static List<Float> box(NbtMap collision) {
        NbtMap b = collision.getList("boxes", NbtType.COMPOUND).getFirst();
        return List.of(b.getFloat("minX"), b.getFloat("minY"), b.getFloat("minZ"), b.getFloat("maxX"), b.getFloat("maxY"), b.getFloat("maxZ"));
    }

    @Test
    void originAndSizeAreTheOldFormAndTheNewFormWithTheToggle() {
        // origin (-8, 0, -8) and size (1, 2, 3): from 26.60 BDS mirrors x, minX = 8 - (-8) - 1 = 15
        CollisionBox old = CollisionBox.of(CollisionBox.Entry.builder().size(1, 2, 3).build());
        NbtMap without = encode(old, ComponentIndex.V26_70);
        assertEquals(List.of(15f, 0f, 0f, 16f, 2f, 3f), box(without));
        assertEquals("", without.getString("shape"));
        assertEquals((byte) 0, without.getByte("useVoxelShapes"));
        NbtMap with = encode(old, ComponentIndex.V26_70, "voxel_shapes");
        assertEquals(box(without), box(with));
        assertEquals((byte) 1, with.getByte("useVoxelShapes"));
        // before 26.70 neither leaf exists, and the toggle changes nothing
        NbtMap before = encode(old, ComponentIndex.V26_60, "voxel_shapes");
        assertEquals(box(without), box(before));
        assertFalse(before.containsKey("useVoxelShapes"));
    }

    @Test
    void minAndMaxAreSentOrderedPerAxisFrom26_60WithTheirExperiment() {
        CollisionBox minMax = CollisionBox.of(CollisionBox.Entry.builder().min(1, 2, 3).build());
        assertEquals(List.of(1f, 2f, 3f, 16f, 16f, 16f), box(encode(minMax, ComponentIndex.V26_70)));
        assertEquals((byte) 0, encode(minMax, ComponentIndex.V26_70).getByte("useVoxelShapes"));
        assertEquals((byte) 1, encode(minMax, ComponentIndex.V26_70, "voxel_shapes").getByte("useVoxelShapes"));
        assertEquals(List.of(0f, 0f, 0f, 1f, 2f, 3f), box(encode(CollisionBox.of(CollisionBox.Entry.builder().max(1, 2, 3).build()), ComponentIndex.V26_70)));
        // BDS 1.26.63.1 with upcoming_creator_features (variant 41: min [1, 2, 3]): the same leaves, without shape and useVoxelShapes
        NbtMap at26_60 = encode(minMax, ComponentIndex.V26_60, "upcoming_creator_features");
        assertEquals(List.of(1f, 2f, 3f, 16f, 16f, 16f), box(at26_60));
        assertFalse(at26_60.containsKey("useVoxelShapes"));
        // min [16, 24, 16] with the default max (16, 16, 16): BDS 1.26.63.1 sends y from 16 to 24 (variant 35)
        assertEquals(List.of(16f, 16f, 16f, 16f, 24f, 16f),
            box(encode(CollisionBox.of(CollisionBox.Entry.builder().min(16, 24, 16).build()), ComponentIndex.V26_60, "upcoming_creator_features")));

        assertTrue(encode(minMax, ComponentIndex.V26_60).isEmpty(), "BDS 1.26.63.1 rejects min and max without upcoming_creator_features");
        assertTrue(encode(minMax, ComponentIndex.V26_50, "upcoming_creator_features").isEmpty(), "BDS before 1.26.63.1 has no min and max");
        assertEquals(2, report.warnings().stream().filter(w -> w.message().contains("min and max")).count(), report.warnings().toString());
    }

    @Test
    void minAndMaxOutsideTheirBoundsAreLeftOut() {
        // BDS 1.26.63.1 and 1.26.70.26 take (16, 24, 16) and reject 17, 25 and 17 on one axis, and -1 on each
        assertFalse(encode(CollisionBox.of(CollisionBox.Entry.builder().max(16, 24, 16).build()), ComponentIndex.V26_70).isEmpty());
        for (CollisionBox.Entry entry : List.of(CollisionBox.Entry.builder().max(17, 24, 16).build(), CollisionBox.Entry.builder().max(16, 25, 16).build(),
            CollisionBox.Entry.builder().min(0, 0, 17).build(), CollisionBox.Entry.builder().min(-1, 0, 0).build(),
            CollisionBox.Entry.builder().max(-2, 1, 1).build())) {
            assertTrue(encode(CollisionBox.of(entry), ComponentIndex.V26_70).isEmpty(), entry.toString());
            assertTrue(encode(CollisionBox.of(entry), ComponentIndex.V26_60, "upcoming_creator_features").isEmpty(), entry.toString());
        }
        assertTrue(report.warnings().stream().allMatch(w -> w.message().contains("outside")), report.warnings().toString());
    }

    @Test
    void aBoxHasOneForm() {
        // BDS 1.26.63.1: "origin"/"size" cannot be combined with "min"/"max" (variant of role forms)
        assertThrows(IllegalArgumentException.class, () -> CollisionBox.Entry.builder().origin(-4, 0, -4).size(8, 8, 8).min(0, 0, 0).build());
        assertThrows(IllegalArgumentException.class, () -> CollisionBox.Entry.builder().size(8, 8, 8).max(16, 16, 16).build());
        // boxes of both forms in one list are each the leaves they are
        NbtMap both = encode(CollisionBox.builder().boxes(CollisionBox.Entry.builder().size(1, 2, 3).build(),
            CollisionBox.Entry.builder().min(1, 2, 3).build()).build(), ComponentIndex.V26_70);
        assertEquals(2, both.getList("boxes", NbtType.COMPOUND).size());
    }

    @Test
    void anEmptyListIsEnabledWithoutBoxesAndKeepsTheOlderFormWithTheToggle() {
        // every build takes [] at the add-on's format (variant 10); BDS 1.26.70.26 rejects it in the 1.26.70 form ("Expected
        // collision box to not be empty"), and sends it with voxel_shapes as without
        CollisionBox empty = CollisionBox.builder().build();
        for (NbtMap sent : List.of(encode(empty, ComponentIndex.V26_70), encode(empty, ComponentIndex.V26_70, "voxel_shapes"))) {
            assertEquals((byte) 1, sent.getByte("enabled"));
            assertTrue(sent.getList("boxes", NbtType.COMPOUND).isEmpty());
            assertEquals((byte) 0, sent.getByte("useVoxelShapes"));
        }
        assertTrue(encode(empty, ComponentIndex.V26_60).getList("boxes", NbtType.COMPOUND).isEmpty());
    }

    @Test
    void aVoxelShapeNameNeedsTheToggle() {
        CollisionBox shape = CollisionBox.of("minecraft:unit_cube");
        NbtMap with = encode(shape, ComponentIndex.V26_70, "voxel_shapes");
        assertEquals("minecraft:unit_cube", with.getString("shape"));
        assertEquals((byte) 1, with.getByte("useVoxelShapes"));
        assertEquals((byte) 1, with.getByte("enabled"));
        assertTrue(with.getList("boxes", NbtType.COMPOUND).isEmpty());

        assertTrue(encode(shape, ComponentIndex.V26_70).isEmpty(), "BDS rejects a voxel shape name without the toggle");
        assertTrue(encode(CollisionBox.of("minecraft:paletter_unknown"), ComponentIndex.V26_70, "voxel_shapes").isEmpty(),
            "BDS takes no other minecraft: name than empty and unit_cube");
        assertEquals("paletter_b", encode(CollisionBox.of("paletter_b"), ComponentIndex.V26_70, "voxel_shapes").getString("shape"));
    }

    @Test
    void theBooleanFormTakesTheToggleToo() {
        assertEquals((byte) 0, encode(CollisionBox.of(false), ComponentIndex.V26_70).getByte("useVoxelShapes"));
        NbtMap with = encode(CollisionBox.of(false), ComponentIndex.V26_70, "voxel_shapes");
        assertEquals((byte) 0, with.getByte("enabled"));
        assertEquals((byte) 1, with.getByte("useVoxelShapes"));
    }

    @Test
    void enabledFalseWithBoxesSendsBoth() {
        // each is its own leaf: the wire carries enabled 0 beside the boxes
        CollisionBox off = CollisionBox.builder().enabled(false).boxes(CollisionBox.Entry.builder().size(1, 2, 3).build()).build();
        NbtMap sent = encode(off, ComponentIndex.V26_60);
        assertEquals((byte) 0, sent.getByte("enabled"));
        assertEquals(List.of(15f, 0f, 0f, 16f, 2f, 3f), box(sent));
        roundTrips(off, ComponentIndex.V26_60);
    }

    @Test
    void aShapeWithBoxesSendsBothWithTheToggle() {
        CollisionBox both = CollisionBox.builder().shape("minecraft:unit_cube").boxes(CollisionBox.Entry.builder().min(1, 2, 3).build()).build();
        NbtMap sent = encode(both, ComponentIndex.V26_70, "voxel_shapes");
        assertEquals("minecraft:unit_cube", sent.getString("shape"));
        assertEquals(List.of(1f, 2f, 3f, 16f, 16f, 16f), box(sent));
        assertEquals((byte) 1, sent.getByte("enabled"));
        assertEquals((byte) 1, sent.getByte("useVoxelShapes"));
        roundTrips(both, ComponentIndex.V26_70, "voxel_shapes");
        // the box checks hold beside a shape too
        assertTrue(encode(CollisionBox.builder().shape("minecraft:unit_cube").boxes(CollisionBox.Entry.builder().max(17, 1, 1).build()).build(),
            ComponentIndex.V26_70, "voxel_shapes").isEmpty());
    }
}
