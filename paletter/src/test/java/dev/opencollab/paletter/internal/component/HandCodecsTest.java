package dev.opencollab.paletter.internal.component;

import org.cloudburstmc.nbt.NbtList;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;
import dev.opencollab.paletter.internal.PaletteReportBuilder;
import dev.opencollab.paletter.Molang;
import dev.opencollab.paletter.Paletter;
import dev.opencollab.paletter.block.CustomBlock;
import dev.opencollab.paletter.block.component.BlockComponent;
import dev.opencollab.paletter.block.component.CollisionBox;
import dev.opencollab.paletter.block.component.DestructibleByMining;
import dev.opencollab.paletter.block.component.EmbeddedVisual;
import dev.opencollab.paletter.block.component.Geometry;
import dev.opencollab.paletter.block.component.ItemVisual;
import dev.opencollab.paletter.block.component.LightEmission;
import dev.opencollab.paletter.block.component.MaterialInstances;
import dev.opencollab.paletter.block.component.PlacementFilter;
import dev.opencollab.paletter.block.component.SelectionBox;
import dev.opencollab.paletter.block.component.UvLock;
import dev.opencollab.paletter.internal.data.VanillaData;
import dev.opencollab.paletter.item.component.BlockPlacer;
import dev.opencollab.paletter.item.component.Dyeable;
import dev.opencollab.paletter.item.component.ItemComponent;
import dev.opencollab.paletter.item.component.ItemsOrTags;
import dev.opencollab.paletter.item.component.HoverTextColor;
import dev.opencollab.paletter.item.component.Icon;
import dev.opencollab.paletter.item.component.InteractButton;
import dev.opencollab.paletter.item.component.RepairAmount;
import dev.opencollab.paletter.item.component.Repairable;
import dev.opencollab.paletter.item.component.Shooter;
import dev.opencollab.paletter.item.component.UseAnimation;
import dev.opencollab.paletter.vanilla.BedrockBlocks;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every hand codec ({@link HandCodecs}, {@link VisualCodecs}, {@link LookupCodecs}), through the generated codec of its
 * component ({@link BlockWire#write}, {@link ItemWire#write}): what is particular to it, and what no captured variant shows
 * (protocol windows, report warnings, clamping, tables no accepted variant sends). Where the value decodes, the decoded
 * component writes the same wire ({@link #roundTrips}). The full wire forms of the variants BDS accepted are the
 * conformance suite's in the tools, which compares them with the captures; {@code HandTransformsTest} there checks that
 * every hand transform has such variants.
 */
class HandCodecsTest {
    private static final Paletter PALETTER = Paletter.bundled();
    private static final VanillaData DATA = PALETTER.vanillaData(PALETTER.newest());

    private final PaletteReportBuilder report = new PaletteReportBuilder();
    private final WireContext ctx = WireContext.of(DATA, report, "test").subject("test:thing");
    /** The data version of the capture of BDS 1.26.52.3 (26.50), before the shapes that changed in 1.26.63.1. */
    private final WireContext ctx26_50 = at(ComponentIndex.V26_50);
    /** The data version of the capture of BDS 1.26.36.1 (26.30). */
    private final WireContext ctx26_30 = at(ComponentIndex.V26_30);

    private WireContext at(int protocol) {
        return WireContext.of(PALETTER.vanillaData(PALETTER.version(protocol)), report, "test").subject("test:thing");
    }

    /** The block components compound the component writes. */
    private static NbtMap write(BlockComponent component, WireContext at) {
        WireNode out = new WireNode();
        BlockWire.write(component, at, out);
        return out.build();
    }

    /** The item components compound the component writes. */
    private static NbtMap write(ItemComponent component, WireContext at) {
        WireNode out = new WireNode();
        ItemWire.write(component, at, out);
        return out.build();
    }

    /** A context like {@code at} whose reports go nowhere: a round trip does not add to the warnings a test counts. */
    private static WireContext quiet(WireContext at) {
        return WireContext.of(at.version(), new PaletteReportBuilder(), "round trip", at.registry()).subject(at.subject());
    }

    /** Decodes what the component writes and checks that the decoded component writes the same. */
    private static void roundTrips(BlockComponent component, WireContext at) {
        WireContext q = quiet(at);
        NbtMap wire = write(component, q);
        DecoderOps reader = new DecoderOps(q, wire);
        BlockComponent read = BlockWire.read(component.name(), reader);
        assertNotNull(read, component + " does not decode: " + reader.unrecoverable());
        assertEquals(wire, write(read, q), component + " decodes as " + read);
    }

    private static void roundTrips(ItemComponent component, WireContext at) {
        WireContext q = quiet(at);
        NbtMap wire = write(component, q);
        DecoderOps reader = new DecoderOps(q, wire);
        ItemComponent read = ItemWire.read(component.name(), reader);
        assertNotNull(read, component + " does not decode: " + reader.unrecoverable());
        assertEquals(wire, write(read, q), component + " decodes as " + read);
    }

    @Test
    void collisionBox() {
        CollisionBox box = CollisionBox.builder().boxes(CollisionBox.Entry.builder().origin(1, 2, 3).size(1, 2, 3).build()).build();
        NbtMap wire = write(box, ctx).getCompound("minecraft:collision_box");
        assertEquals((byte) 1, wire.getByte("enabled"));
        NbtMap b = wire.getList("boxes", NbtType.COMPOUND).getFirst();
        // x mirrored: 8 - origin - size .. 8 - origin; y as is; z shifted by 8
        assertEquals(6f, b.getFloat("minX"));
        assertEquals(7f, b.getFloat("maxX"));
        assertEquals(2f, b.getFloat("minY"));
        assertEquals(4f, b.getFloat("maxY"));
        assertEquals(11f, b.getFloat("minZ"));
        assertEquals(14f, b.getFloat("maxZ"));
        roundTrips(box, ctx);
        // The boolean form: enabled, no boxes
        CollisionBox off = CollisionBox.builder().enabled(false).build();
        NbtMap bool = write(off, ctx).getCompound("minecraft:collision_box");
        assertEquals((byte) 0, bool.getByte("enabled"));
        assertTrue(bool.getList("boxes", NbtType.COMPOUND).isEmpty());
        roundTrips(off, ctx);
    }

    @Test
    void collisionBoxBefore26_60IsNotMirrored() {
        CollisionBox box = CollisionBox.builder().boxes(CollisionBox.Entry.builder().origin(1, 2, 3).size(1, 2, 3).build()).build();
        NbtMap wire = write(box, ctx26_50).getCompound("minecraft:collision_box");
        assertEquals((byte) 1, wire.getByte("enabled"));
        NbtMap b = wire.getList("boxes", NbtType.COMPOUND).getFirst();
        // x like z: 8 + origin .. + size; y as is
        assertEquals(9f, b.getFloat("minX"));
        assertEquals(10f, b.getFloat("maxX"));
        assertEquals(2f, b.getFloat("minY"));
        assertEquals(4f, b.getFloat("maxY"));
        assertEquals(11f, b.getFloat("minZ"));
        assertEquals(14f, b.getFloat("maxZ"));
        roundTrips(box, ctx26_50);
        CollisionBox off = CollisionBox.builder().enabled(false).build();
        NbtMap bool = write(off, ctx26_50).getCompound("minecraft:collision_box");
        assertEquals((byte) 0, bool.getByte("enabled"));
        assertTrue(bool.getList("boxes", NbtType.COMPOUND).isEmpty());
    }

    @Test
    void molangRepairAmountBefore26_40IsACompound() {
        Repairable repairable = Repairable.builder().repairItems(Repairable.RepairItems.builder().items(ItemsOrTags.items(List.of("minecraft:stick")))
            .repairAmount(RepairAmount.expression(Molang.of("q.max_durability * 0.25"))).build()).build();
        assertEquals("q.max_durability * 0.25", write(repairable, ctx).getCompound("minecraft:repairable").getList("repair_items", NbtType.COMPOUND)
            .getFirst().getString("repair_amount"));
        NbtMap amount = write(repairable, ctx26_30).getCompound("minecraft:repairable").getList("repair_items", NbtType.COMPOUND).getFirst()
            .getCompound("repair_amount");
        assertEquals("q.max_durability * 0.25", amount.getString("expression"));
        assertEquals((short) 0, amount.getShort("version"));
        roundTrips(repairable, ctx);
        roundTrips(repairable, ctx26_30);
    }

    private static Object repairAmount(WireContext at, Molang amount) {
        return write(Repairable.builder().repairItems(Repairable.RepairItems.builder().items("minecraft:stick")
            .repairAmount(RepairAmount.expression(amount)).build()).build(), at)
            .getCompound("minecraft:repairable").getList("repair_items", NbtType.COMPOUND).getFirst().get("repair_amount");
    }

    /** The version of a repair amount, as BDS 1.26.36.1 to 1.26.70.26 send {"expression": "paletter_a", "version": n}. */
    @Test
    void theVersionOfARepairAmount() {
        // -1 to 13 as written in 1.26.36.1's compound; later builds send the expression alone
        for (int version : new int[] {-1, 0, 1, 7, 13}) {
            assertEquals(NbtMap.builder().putString("expression", "paletter_a").putShort("version", (short) version).build(),
                repairAmount(ctx26_30, Molang.of("paletter_a", version)));
            assertEquals("paletter_a", repairAmount(ctx, Molang.of("paletter_a", version)));
        }
        // an empty expression is version -1 whatever its version
        assertEquals((short) -1, ((NbtMap) repairAmount(ctx26_30, Molang.of("", 1))).getShort("version"));
        assertTrue(report.entries().isEmpty(), report.entries().toString());
        // past the newest Molang version (13): the fixed amount 0.0, in every build
        for (int version : new int[] {14, 20, 100}) {
            assertEquals(0.0f, repairAmount(ctx26_30, Molang.of("paletter_a", version)));
            assertEquals(0.0f, repairAmount(ctx, Molang.of("paletter_a", version)));
        }
        assertEquals(6, report.warnings().size(), report.entries().toString());
    }

    @Test
    void aMolangVersionOutsideTheTriedRangeIsRefused() {
        assertEquals(Molang.of("a", -1).version(), -1);
        assertEquals(Molang.of("a", 100).version(), 100);
        assertNull(Molang.of("a").version());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> Molang.of("a", -2));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> Molang.of("a", 101));
    }

    /** bone_visibility {"expression": ..., "version": n} as BDS 1.26.36.1 to 1.26.70.26 send it. */
    @Test
    void theVersionOfABoneVisibility() {
        Map<String, Molang> bones = new java.util.LinkedHashMap<>();
        bones.put("arm", Molang.of("q.block_state('lit')", 7));
        bones.put("lid", Molang.of("q.block_state('lit')"));
        bones.put("base", Molang.of("1", 1));
        Geometry geometry = Geometry.builder().identifier("geometry.lamp").boneVisibility(bones).build();
        NbtMap sent = write(geometry, ctx26_30).getCompound("minecraft:geometry").getCompound("bone_visibility");
        // an expression keeps its version; one without and a number get the block's Molang version (13)
        assertEquals((short) 7, sent.getCompound("arm").getShort("version"));
        assertEquals((short) 13, sent.getCompound("lid").getShort("version"));
        assertEquals(NbtMap.builder().putString("expression", "1.000000").putShort("version", (short) 13).build(), sent.getCompound("base"));
        assertTrue(report.entries().isEmpty(), report.entries().toString());
        roundTrips(geometry, ctx26_30);
        // later builds send the expression alone
        assertEquals("q.block_state('lit')", write(geometry, ctx).getCompound("minecraft:geometry").getCompound("bone_visibility").getString("arm"));
        // BDS logs a bad expression for -1 and past 13, and sends it as written
        NbtMap bad = write(Geometry.builder().identifier("geometry.lamp")
            .boneVisibility(Map.of("arm", Molang.of("q.block_state('lit')", 14), "lid", Molang.of("q.block_state('lit')", -1))).build(), ctx26_30)
            .getCompound("minecraft:geometry").getCompound("bone_visibility");
        assertEquals((short) 14, bad.getCompound("arm").getShort("version"));
        assertEquals((short) -1, bad.getCompound("lid").getShort("version"));
        assertEquals(2, report.warnings().size(), report.entries().toString());
    }

    /** A map of Molang expressions without versions. */
    private static Map<String, Molang> molang(Map<String, String> texts) {
        Map<String, Molang> out = new java.util.LinkedHashMap<>();
        texts.forEach((bone, text) -> out.put(bone, Molang.of(text)));
        return out;
    }

    @Test
    void embeddedGeometryBefore26_60HasNoRotation() {
        EmbeddedVisual visual = EmbeddedVisual.builder()
            .geometry(EmbeddedVisual.VisualGeometry.builder().identifier("minecraft:geometry.cross")
                .nWayVisualRotation(EmbeddedVisual.NWayVisualRotation.builder().x("a").build()).build())
            .materialInstances(MaterialInstances.builder().build()).build();
        NbtMap rotation = write(visual, ctx).getCompound("minecraft:embedded_visual").getCompound("geometry").getCompound("n_way_visual_rotation");
        assertEquals(Map.of("x", "a", "y", "", "z", ""), rotation, "an axis that is not set is sent empty");
        assertFalse(write(visual, ctx26_50).getCompound("minecraft:embedded_visual").getCompound("geometry").containsKey("n_way_visual_rotation"));
        roundTrips(visual, ctx);
        roundTrips(visual, ctx26_50);
    }

    @Test
    void blockNameIsEmptyForAVanillaBlockTheVersionLacks() {
        BlockPlacer vanilla = BlockPlacer.builder().block("minecraft:stone").build();
        assertEquals("minecraft:stone", write(vanilla, ctx).getCompound("minecraft:block_placer").getString("block"));
        assertTrue(report.entries().isEmpty());
        roundTrips(vanilla, ctx);

        NbtMap missing = write(BlockPlacer.builder().block("minecraft:no_such_block").build(), ctx);
        assertEquals("", missing.getCompound("minecraft:block_placer").getString("block"));
        assertEquals(1, report.warnings().size());

        BlockPlacer custom = BlockPlacer.builder().block("test:lamp").build();
        assertEquals("test:lamp", write(custom, ctx).getCompound("minecraft:block_placer").getString("block"), "a custom block may be registered later");
        roundTrips(custom, ctx);
    }

    @Test
    void boneVisibilityIsMolangTextInEveryGeometry() {
        Map<String, Molang> bones = molang(Map.of("shade", "true", "bulb", "false", "arm", "q.block_state('lit')", "base", "1.0"));
        Map<String, String> sent = Map.of("shade", "1.000000", "bulb", "0.000000", "arm", "q.block_state('lit')", "base", "1.000000");
        ItemVisual visual = ItemVisual.builder()
            .geometry(ItemVisual.VisualGeometry.builder().identifier("geometry.lamp").boneVisibility(bones).build())
            .materialInstances(MaterialInstances.builder().build()).build();
        NbtMap description = write(visual, ctx).getCompound("minecraft:item_visual").getCompound("geometryDescription");
        assertEquals(sent, description.getCompound("bone_visibility"));
        roundTrips(visual, ctx);

        Geometry geometry = Geometry.builder().identifier("geometry.lamp").boneVisibility(bones).build();
        assertEquals(sent, write(geometry, ctx).getCompound("minecraft:geometry").getCompound("bone_visibility"));
        NbtMap embedded = write(EmbeddedVisual.builder()
            .geometry(EmbeddedVisual.VisualGeometry.builder().identifier("geometry.lamp").boneVisibility(bones).build())
            .materialInstances(MaterialInstances.builder().build()).build(), ctx);
        assertEquals(sent, embedded.getCompound("minecraft:embedded_visual").getCompound("geometry").getCompound("bone_visibility"));
        assertTrue(report.entries().isEmpty());
    }

    @Test
    void boneVisibilityIsTheSameInEveryBuildAndACompoundBefore26_40() {
        Map<String, Molang> bones = molang(Map.of("shade", "true", "bulb", "false", "arm", "q.block_state('lit')", "base", "1.0"));
        Map<String, String> sent = Map.of("shade", "1.000000", "bulb", "0.000000", "arm", "q.block_state('lit')", "base", "1.000000");
        // BDS 1.26.45.1 and 1.26.52.3 refuse the JSON boolean and take the text for it, which is what the map holds
        assertEquals(sent, write(Geometry.builder().identifier("geometry.lamp").boneVisibility(bones).build(), ctx26_50)
            .getCompound("minecraft:geometry").getCompound("bone_visibility"));

        // BDS 1.26.36.1 sends each expression with the Molang version of the block
        ItemVisual visual = ItemVisual.builder()
            .geometry(ItemVisual.VisualGeometry.builder().identifier("geometry.lamp").boneVisibility(bones).build())
            .materialInstances(MaterialInstances.builder().build()).build();
        NbtMap visibility = write(visual, ctx26_30).getCompound("minecraft:item_visual").getCompound("geometryDescription").getCompound("bone_visibility");
        WireNode envelope = new WireNode();
        BlockWire.envelope(ctx26_30, envelope);
        short version = (short) envelope.build().getInt("molangVersion");
        assertEquals(13, version);
        Map<String, Object> compounds = new java.util.HashMap<>();
        sent.forEach((bone, expression) -> compounds.put(bone, Map.of("expression", expression, "version", version)));
        assertEquals(compounds, visibility);
        assertTrue(report.entries().isEmpty());
        roundTrips(visual, ctx26_30);
    }

    @Test
    void anExpressionWithoutAQueryIsSentAsWrittenWithAWarning() {
        Map<String, String> bones = Map.of("arm", "+1", "lid", "!query.block_state('lit')", "base", "math.pi");
        NbtMap out = write(Geometry.builder().identifier("geometry.lamp").boneVisibility(molang(bones)).build(), ctx);
        assertEquals(bones, out.getCompound("minecraft:geometry").getCompound("bone_visibility"));
        // BDS sends "+1" as written too (a bad expression, says its log); what it can compute it sends as a number
        assertEquals(2, report.warnings().size(), report.entries().toString());
        assertTrue(report.warnings().stream().noneMatch(w -> w.message().contains("lid")), "an expression with a query is sent as written by BDS");
    }

    @Test
    void replaceBlockItemOnlyForTheBlockOfTheItemsIdentifier() {
        BlockPlacer own = BlockPlacer.builder().block("test:lamp").replaceBlockItem(true).build();
        assertEquals(1, write(own, ctx.subject("test:lamp")).getCompound("minecraft:block_placer").getByte("replaceBlockItem"));
        assertTrue(report.entries().isEmpty());
        roundTrips(own, ctx.subject("test:lamp"));

        assertEquals(0, write(own, ctx.subject("test:lamp_item")).getCompound("minecraft:block_placer").getByte("replaceBlockItem"),
            "BDS ignores it for another block");
        assertEquals(1, report.warnings().size());

        BlockPlacer off = BlockPlacer.builder().block("test:lamp").build();
        assertEquals(0, write(off, ctx.subject("test:lamp")).getCompound("minecraft:block_placer").getByte("replaceBlockItem"));
        assertEquals(1, report.warnings().size(), "false is no warning");
    }

    @Test
    void geometry() {
        Geometry geometry = Geometry.builder().identifier("geometry.lamp")
            .boneVisibility(molang(Map.of("lid", "false", "door", "q.block_property('open') == 'true'", "base", "true"))).uvLock(true).build();
        NbtMap g = write(geometry, ctx).getCompound("minecraft:geometry");
        assertEquals("geometry.lamp", g.getString("identifier"));
        assertEquals("0.000000", g.getCompound("bone_visibility").getString("lid"));
        assertEquals("1.000000", g.getCompound("bone_visibility").getString("base"));
        assertEquals("q.block_property('open') == 'true'", g.getCompound("bone_visibility").getString("door"), "Molang is kept as a string");
        roundTrips(geometry, ctx);

        NbtMap e = write(EmbeddedVisual.builder()
            .geometry(EmbeddedVisual.VisualGeometry.builder().identifier("minecraft:geometry.cross").build())
            .materialInstances(MaterialInstances.builder().build()).build(), ctx).getCompound("minecraft:embedded_visual").getCompound("geometry");
        assertEquals("minecraft:geometry.cross", e.getString("identifier"));
        assertFalse(e.containsKey("isV1Fullblock"));
    }

    @Test
    void materialInstancesPackedInlineAndAliases() {
        MaterialInstances materials = MaterialInstances.builder()
            .all(MaterialInstances.InstanceOrAlias.define(MaterialInstances.Instance.builder().texture("stone").faceDimming(false).isotropic(true).build()))
            .up(MaterialInstances.InstanceOrAlias.alias("*"))
            .build();
        NbtMap m = write(materials, ctx).getCompound("minecraft:material_instances");
        NbtMap all = m.getCompound("materials").getCompound("*");
        assertEquals((byte) 6, all.getByte("packed_bools"), "bit 2 always, bit 1 isotropic, no face dimming");
        assertEquals("*", m.getCompound("mappings").getCompound("up").getString("value"));
        roundTrips(materials, ctx);

        ItemVisual visual = ItemVisual.builder().geometry(ItemVisual.VisualGeometry.of("minecraft:geometry.full_block")).materialInstances(materials).build();
        assertEquals(m, write(visual, ctx).getCompound("minecraft:item_visual").getCompound("materialInstancesDescription"));
        roundTrips(visual, ctx);

        EmbeddedVisual inline = EmbeddedVisual.builder()
            .geometry(EmbeddedVisual.VisualGeometry.builder().identifier("minecraft:geometry.full_block").build()).materialInstances(materials).build();
        NbtMap face = write(inline, ctx).getCompound("minecraft:embedded_visual").getCompound("material_instances").getCompound("*");
        assertEquals((byte) 0, face.getByte("face_dimming"));
        assertEquals((byte) 1, face.getByte("isotropic"));
    }

    @Test
    void anEmbeddedAlphaMaskedTintIsSentAsZeroAndReported() {
        NbtMap inline = write(EmbeddedVisual.builder()
            .geometry(EmbeddedVisual.VisualGeometry.builder().identifier("minecraft:geometry.full_block").build())
            .materialInstances(MaterialInstances.builder().all(MaterialInstances.InstanceOrAlias.define(
                MaterialInstances.Instance.builder().texture("stone").alphaMaskedTint(true).build())).build()).build(), ctx);
        assertEquals((byte) 0, inline.getCompound("minecraft:embedded_visual").getCompound("material_instances").getCompound("*").getByte("alpha_masked_tint"));
        assertEquals(1, report.warnings().size());
        assertTrue(report.warnings().getFirst().message().contains("alpha_masked_tint"));
    }

    @Test
    void aColorOtherThanSixHexDigitsOrThreeChannelsIsDropped() {
        for (Dyeable bad : List.of(Dyeable.builder().defaultColor("#f00").build(), Dyeable.builder().defaultColor("#ffff0000").build(),
            Dyeable.builder().defaultColor("-ff").build(), Dyeable.builder().defaultColor(List.of(3, 7)).build(),
            Dyeable.builder().defaultColor(List.of()).build())) {
            assertFalse(write(bad, ctx).getCompound("minecraft:dyeable").containsKey("default_color"), bad.toString());
        }
        assertEquals(5, report.warnings().size());
    }

    @Test
    void materialInstancesWithCustomNames() {
        MaterialInstances materials = MaterialInstances.builder()
            .all(MaterialInstances.InstanceOrAlias.define(MaterialInstances.Instance.builder().texture("stone").build()))
            .instances(Map.of("glass", MaterialInstances.InstanceOrAlias.define(
                MaterialInstances.Instance.builder().texture("glass").renderMethod(MaterialInstances.RenderMethod.BLEND).build()),
                "pane", MaterialInstances.InstanceOrAlias.alias("glass")))
            .build();
        NbtMap m = write(materials, ctx).getCompound("minecraft:material_instances");
        assertEquals("glass", m.getCompound("materials").getCompound("glass").getString("texture"));
        assertEquals("blend", m.getCompound("materials").getCompound("glass").getString("render_method"));
        assertEquals("stone", m.getCompound("materials").getCompound("*").getString("texture"));
        assertEquals("glass", m.getCompound("mappings").getCompound("pane").getString("value"));
        roundTrips(materials, ctx);

        NbtMap inline = write(EmbeddedVisual.builder()
            .geometry(EmbeddedVisual.VisualGeometry.builder().identifier("minecraft:geometry.full_block").build()).materialInstances(materials).build(), ctx);
        assertEquals("glass", inline.getCompound("minecraft:embedded_visual").getCompound("material_instances").getCompound("glass").getString("texture"));
    }

    /** The states of the first block filter of a placement filter of one condition. */
    private NbtMap filterEntry(PlacementFilter.BlockFilter filter) {
        PlacementFilter component = PlacementFilter.builder().conditions(PlacementFilter.Conditions.builder().blockFilter(filter).build()).build();
        roundTrips(component, ctx);
        return write(component, ctx).getCompound("minecraft:placement_filter").getList("conditions", NbtType.COMPOUND).getFirst()
            .getList("block_filter", NbtType.COMPOUND).getFirst();
    }

    @Test
    void blockDescriptorsAreTheFullTriple() {
        BlockPlacer placer = BlockPlacer.builder().block("minecraft:stone").useOn(BlockPlacer.UseOn.of(BedrockBlocks.WHITE_CANDLE.defaultState()),
            BlockPlacer.UseOn.builder().tags("q.any_tag('stone')").build()).build();
        List<NbtMap> useOn = write(placer, ctx).getCompound("minecraft:block_placer").getList("use_on", NbtType.COMPOUND);
        assertEquals("minecraft:white_candle", useOn.get(0).getString("name"));
        assertEquals("", useOn.get(0).getString("tags"), "item descriptors are always the full triple");
        assertEquals(NbtMap.builder().putInt("candles", 0).putInt("lit", 0).build(), useOn.get(0).getCompound("states"));
        assertEquals("", useOn.get(1).getString("name"));
        assertEquals("q.any_tag('stone')", useOn.get(1).getString("tags"));
        assertEquals(NbtMap.EMPTY, useOn.get(1).getCompound("states"));

        NbtMap entry = filterEntry(PlacementFilter.BlockFilter.builder().name("minecraft:dirt").states(Map.of("x", 1)).build())
            .getList("states", NbtType.COMPOUND).getFirst();
        assertEquals("x", entry.getString("state"));
        assertEquals(2, entry.getInt("type"));
        assertEquals(1, entry.getInt("value"));
        // BDS 1.26.36.1 to 1.26.70.26: a boolean is an int (type 2), a string type 1 with the string
        NbtMap bool = filterEntry(PlacementFilter.BlockFilter.builder().name("minecraft:lever")
            .states(new java.util.LinkedHashMap<>(Map.of("open_bit", true))).build()).getList("states", NbtType.COMPOUND).getFirst();
        assertEquals(2, bool.getInt("type"));
        assertEquals(1, bool.get("value"));
        NbtMap string = filterEntry(PlacementFilter.BlockFilter.builder().name("minecraft:oak_log").states(Map.of("pillar_axis", "x")).build())
            .getList("states", NbtType.COMPOUND).getFirst();
        assertEquals(1, string.getInt("type"));
        assertEquals("x", string.getString("value"));
        assertFalse(filterEntry(PlacementFilter.BlockFilter.builder().name("minecraft:dirt").build()).containsKey("states"),
            "placement filters send no states when there are none");
    }

    @Test
    void itemDescriptors() {
        Repairable repairable = Repairable.builder().repairItems(
            Repairable.RepairItems.builder().items("minecraft:stick").repairAmount(1.5f).build(),
            Repairable.RepairItems.builder().items(ItemsOrTags.items(List.of())).repairAmount(RepairAmount.expression(Molang.of("q.max_durability * 0.25"))).build(),
            Repairable.RepairItems.builder().items(ItemsOrTags.tagQuery("1")).repairAmount(1f).build()).build();
        NbtList<NbtMap> entries = (NbtList<NbtMap>) write(repairable, ctx).getCompound("minecraft:repairable").getList("repair_items", NbtType.COMPOUND);
        assertEquals("minecraft:stick", entries.get(0).getList("items", NbtType.COMPOUND).getFirst().getString("name"));
        assertEquals(1.5f, entries.get(0).getFloat("repair_amount"));
        assertEquals("q.max_durability * 0.25", entries.get(1).getString("repair_amount"));
        assertTrue(entries.get(1).getList("items", NbtType.COMPOUND).isEmpty());
        List<NbtMap> tagged = entries.get(2).getList("items", NbtType.COMPOUND);
        assertEquals(1, tagged.size());
        assertEquals("1", tagged.getFirst().getString("tags"), "a tag query descriptor is {tags}");
        assertFalse(tagged.getFirst().containsKey("name"));
        roundTrips(repairable, ctx);
    }

    @Test
    void formattingCode() {
        HoverTextColor purple = HoverTextColor.builder().value("dark_purple").build();
        NbtMap out = write(purple, ctx);
        assertEquals("dark_purple", out.getCompound("minecraft:hover_text_color").getString("value"));
        assertEquals("§5", out.getCompound("item_properties").getString("hover_text_color"));
        roundTrips(purple, ctx);
        assertFalse(write(HoverTextColor.builder().value("ultraviolet").build(), ctx).containsKey("item_properties"));
    }

    @Test
    void permutationComponents() {
        WireNode block = new WireNode();
        BlockCompiler.permutationComponents(ctx, block, CustomBlock.Permutation.of("q.block_state('a')", List.of(LightEmission.of(15))));
        BlockCompiler.permutationComponents(ctx, block, CustomBlock.Permutation.of("q.block_state('b')", List.of()));
        NbtList<NbtMap> permutations = (NbtList<NbtMap>) block.build().getList("permutations", NbtType.COMPOUND);
        assertEquals(1, permutations.size(), "a permutation without components is not sent");
        assertEquals((byte) 15, permutations.getFirst().getCompound("components").getCompound("minecraft:light_emission").getByte("emission"));
        assertEquals("q.block_state('a')", permutations.getFirst().getString("condition"));
    }

    @Test
    void iconColorDestructionSelectionAndAnimation() {
        Icon ruby = Icon.of("ruby");
        assertEquals("ruby", write(ruby, ctx).getCompound("item_properties").getCompound("minecraft:icon").getCompound("textures").getString("default"));
        roundTrips(ruby, ctx);

        Dyeable pink = Dyeable.builder().defaultColor("#ff0080").build();
        assertEquals(List.of(255, 0, 128), write(pink, ctx).getCompound("minecraft:dyeable").getList("default_color", NbtType.INT));
        roundTrips(pink, ctx);
        assertEquals(List.of(10, 20, 255), write(Dyeable.builder().defaultColor(10, 20, 270).build(), ctx)
            .getCompound("minecraft:dyeable").getList("default_color", NbtType.INT));
        assertEquals(List.of(255, 255, 255), write(Dyeable.builder().build(), ctx).getCompound("minecraft:dyeable").getList("default_color", NbtType.INT));

        DestructibleByMining mining = DestructibleByMining.builder().secondsToDestroy(2.5f).build();
        NbtMap minable = write(mining, ctx).getCompound("minecraft:destructible_by_mining");
        assertEquals(2.5f, minable.getFloat("value"));
        assertFalse(minable.containsKey("item_specific_speeds"));
        roundTrips(mining, ctx);
        DestructibleByMining indestructible = DestructibleByMining.of(false);
        assertEquals(-1f, indestructible.secondsToDestroy(), "the accessor reads what BDS sends");
        assertEquals(-1f, write(indestructible, ctx).getCompound("minecraft:destructible_by_mining").getFloat("value"));
        roundTrips(indestructible, ctx);

        SelectionBox noSelection = SelectionBox.of(false);
        assertEquals((byte) 0, write(noSelection, ctx).getCompound("minecraft:selection_box").getByte("enabled"));
        roundTrips(noSelection, ctx);
        // enabled is its own leaf beside the box: both are sent as set
        SelectionBox offWithBox = SelectionBox.builder().enabled(false).origin(-4, 0, -4).size(8, 8, 8).build();
        NbtMap selection = write(offWithBox, ctx).getCompound("minecraft:selection_box");
        assertEquals((byte) 0, selection.getByte("enabled"));
        assertEquals(List.of(-4f, 0f, -4f), selection.getList("origin", NbtType.FLOAT));
        assertEquals(List.of(8f, 8f, 8f), selection.getList("size", NbtType.FLOAT));
        roundTrips(offWithBox, ctx);

        InteractButton offWithText = InteractButton.builder().enabled(false).text("x").build();
        NbtMap button = write(offWithText, ctx).getCompound("minecraft:interact_button");
        assertEquals((byte) 0, button.getByte("requires_interact"));
        assertEquals("x", button.getString("interact_text"));
        roundTrips(offWithText, ctx);

        UseAnimation spear = UseAnimation.of(UseAnimation.Value.of("spear"));
        NbtMap animation = write(spear, ctx);
        assertEquals(6, animation.getCompound("item_properties").getInt("use_animation"));
        assertEquals("spear", animation.getCompound("minecraft:use_animation").getString("value"));
        roundTrips(spear, ctx);
        assertEquals(0, write(UseAnimation.builder().build(), ctx).getCompound("item_properties").getInt("use_animation"));
    }

    @Test
    void uvLockAsAListOfBonesNamesEachBoneOnce() {
        Geometry geometry = Geometry.builder().identifier("geometry.lamp").uvLock("lid", "base", "lid").build();
        assertEquals(List.of("base", "lid"), write(geometry, ctx).getCompound("minecraft:geometry").getList("uv_lock", NbtType.STRING));
        roundTrips(geometry, ctx);

        NbtMap empty = write(Geometry.builder().identifier("geometry.lamp").uvLock(UvLock.bones(List.of())).build(), ctx);
        assertEquals(Wire.EMPTY_LIST, empty.getCompound("minecraft:geometry").get("uv_lock"), "BDS sends [] without element type");
        assertTrue(report.entries().isEmpty());
    }

    @Test
    void itemVisualUvLockIsTheOneOfGeometry() {
        // what BDS 1.26.63.1 sent for item_visual: true as 1, ["bone_a", "paletter_b"] as [paletter_b, bone_a]
        ItemVisual all = visual(ItemVisual.VisualGeometry.builder().identifier("geometry.lamp").uvLock(true).build());
        assertEquals((byte) 1, write(all, ctx).getCompound("minecraft:item_visual").getCompound("geometryDescription").getByte("uv_lock"));
        roundTrips(all, ctx);

        ItemVisual bones = visual(ItemVisual.VisualGeometry.builder().identifier("geometry.lamp").uvLock("bone_a", "paletter_b", "bone_a").build());
        assertEquals(List.of("paletter_b", "bone_a"),
            write(bones, ctx).getCompound("minecraft:item_visual").getCompound("geometryDescription").getList("uv_lock", NbtType.STRING));
        roundTrips(bones, ctx);

        ItemVisual unset = visual(ItemVisual.VisualGeometry.of("geometry.lamp"));
        assertEquals((byte) 0, write(unset, ctx).getCompound("minecraft:item_visual").getCompound("geometryDescription").getByte("uv_lock"));
        assertTrue(report.entries().isEmpty());
    }

    private static ItemVisual visual(ItemVisual.VisualGeometry geometry) {
        return ItemVisual.builder().geometry(geometry).materialInstances(MaterialInstances.builder().build()).build();
    }

    @Test
    void geometryRotationSendsEveryAxisFrom26_60() {
        Geometry geometry = Geometry.builder().identifier("geometry.lamp")
            .nWayVisualRotation(Geometry.NWayVisualRotation.builder().y("minecraft:cardinal_direction").build()).build();
        NbtMap rotation = write(geometry, ctx).getCompound("minecraft:geometry").getCompound("n_way_visual_rotation");
        assertEquals(Map.of("x", "", "y", "minecraft:cardinal_direction", "z", ""), rotation);
        roundTrips(geometry, ctx);
        assertFalse(write(geometry, ctx26_50).getCompound("minecraft:geometry").containsKey("n_way_visual_rotation"));
    }

    @Test
    void anItemSpecificSpeedThatNamesNoItemKeepsTheListAndSendsNoEntry() {
        NbtMap wire = write(DestructibleByMining.builder().itemSpecificSpeeds(
            DestructibleByMining.ItemSpecificSpeeds.builder().destroySpeed(1.5f).item("").build()).build(), ctx).getCompound("minecraft:destructible_by_mining");
        assertTrue(wire.containsKey("item_specific_speeds"));
        assertTrue(wire.getList("item_specific_speeds", NbtType.COMPOUND).isEmpty());

        List<NbtMap> speeds = write(DestructibleByMining.builder().itemSpecificSpeeds(
            DestructibleByMining.ItemSpecificSpeeds.builder().destroySpeed(1.5f).item("minecraft:stick").build(),
            DestructibleByMining.ItemSpecificSpeeds.builder().destroySpeed(2f).item("").build()).build(), ctx)
            .getCompound("minecraft:destructible_by_mining").getList("item_specific_speeds", NbtType.COMPOUND);
        assertEquals(1, speeds.size());
        assertEquals("minecraft:stick", speeds.getFirst().getCompound("item").getString("Name"));
    }

    /** The item descriptor of the only ammunition entry. */
    private static NbtMap ammunitionItem(NbtMap wire) {
        return wire.getCompound("minecraft:shooter").getList("ammunition", NbtType.COMPOUND).getFirst();
    }

    @Test
    void anAmmunitionItemIsADescriptorThatIsEmptyWhenItNamesNoKnownItem() {
        // An entry always names an item: BDS's schema requires it (Shooter.Ammunition.item is required)
        Shooter known = Shooter.builder().ammunition(Shooter.Ammunition.builder().item("minecraft:stick").build()).build();
        assertEquals("minecraft:stick", ammunitionItem(write(known, ctx)).getCompound("item").getString("name"));
        assertTrue(report.entries().isEmpty());
        roundTrips(known, ctx);

        NbtMap unknown = ammunitionItem(write(Shooter.builder().ammunition(Shooter.Ammunition.builder().item("minecraft:no_such_item").build()).build(), ctx));
        assertTrue(unknown.getCompound("item").isEmpty());
        assertTrue(unknown.containsKey("item"), "{} is sent, not left out");
        assertEquals(1, report.warnings().size());
    }
}
