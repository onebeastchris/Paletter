package dev.opencollab.paletter.vanilla;

import dev.opencollab.paletter.annotation.SincePreview;
import dev.opencollab.paletter.item.BedrockItemStack;
import dev.opencollab.paletter.item.ResolvedItem;
import dev.opencollab.paletter.Ids;
import org.cloudburstmc.nbt.NbtMap;
import dev.opencollab.paletter.Fallbacks;
import dev.opencollab.paletter.Lookup;
import dev.opencollab.paletter.Palette;
import dev.opencollab.paletter.Palettes;
import dev.opencollab.paletter.PaletteLayer;
import dev.opencollab.paletter.Paletter;
import dev.opencollab.paletter.block.BlockProperty;
import dev.opencollab.paletter.internal.block.BlockStates;
import dev.opencollab.paletter.internal.CanonicalBlocks;
import dev.opencollab.paletter.block.CustomBlock;
import dev.opencollab.paletter.creative.CreativeCategory;
import dev.opencollab.paletter.creative.CreativePlacement;
import dev.opencollab.paletter.creative.ItemMatcher;
import dev.opencollab.paletter.item.CustomItem;
import dev.opencollab.paletter.internal.item.ItemVariant;
import dev.opencollab.paletter.vanilla.state.CardinalDirection;
import dev.opencollab.paletter.vanilla.state.PillarAxis;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VanillaConstantsTest {
    private static final Paletter PALETTER = Paletter.bundled();

    @Test
    void everyStateRoundTrips() {
        CanonicalBlocks canonical = Ids.canonicalBlocks(PALETTER);
        Palette palette = PALETTER.palette(PALETTER.newest().protocolVersion());
        for (int id = 0; id < canonical.vanillaSize(); id++) {
            NbtMap nbt = canonical.state(id);
            BedrockBlockType type = PALETTER.vanilla(PALETTER.newest()).blockState(nbt, Lookup.EXACT).type();
            assertNotNull(type, nbt.toString());
            // Build it from the default state with typed values
            BedrockBlockType.StateBuilder builder = type.state();
            for (BedrockState<?> property : type.properties()) {
                set(builder, property, BlockStates.states(nbt).get(property.name()));
            }
            BedrockBlockState state = builder.build();
            assertEquals(id, Ids.block(PALETTER, state), nbt.toString());
            assertEquals(nbt, state.toNbt());
            assertSame(state, Ids.canonicalBlocks(PALETTER).handle(id));
            assertSame(state, PALETTER.vanilla(PALETTER.newest()).blockState(nbt, Lookup.EXACT));
            assertEquals(id, Ids.block(palette, state));
            assertEquals(Ids.runtimeId(palette, id), palette.runtimeId(state));
            assertEquals(nbt, BlockStates.normalize(palette.blockDefinition(state).getState()));
        }
    }

    private static <T> void set(BedrockBlockType.StateBuilder builder, BedrockState<T> property, Object nbt) {
        builder.with(property, property.fromNbt(nbt));
    }

    @Test
    void randomWithEqualsPaletteLookup() {
        CanonicalBlocks canonical = Ids.canonicalBlocks(PALETTER);
        Random random = new Random(42);
        List<BedrockBlockType> types = BedrockBlockType.vanillaTypes().stream().filter(t -> !t.properties().isEmpty()).toList();
        for (int i = 0; i < 200_000; i++) {
            BedrockBlockType type = types.get(random.nextInt(types.size()));
            List<BedrockBlockState> states = type.states();
            BedrockBlockState state = states.get(random.nextInt(states.size()));
            for (int changes = random.nextInt(3) + 1; changes > 0; changes--) {
                BedrockState<?> property = type.properties().get(random.nextInt(type.properties().size()));
                Object nbt = randomValue(type, property, random);
                BedrockBlockState changed = with(state, property, nbt);
                NbtMap expected = BlockStates.with(state.toNbt(), property.name(), nbt);
                assertEquals(canonical.index(expected), Ids.block(PALETTER, changed), expected.toString());
                assertSame(changed, Ids.canonicalBlocks(PALETTER).handle(Ids.block(PALETTER, changed)));
                state = changed;
            }
        }
    }

    private static <T> Object randomValue(BedrockBlockType type, BedrockState<T> property, Random random) {
        List<T> values = type.values(property);
        return property.toNbt(values.get(random.nextInt(values.size())));
    }

    private static <T> BedrockBlockState with(BedrockBlockState state, BedrockState<T> property, Object nbt) {
        return state.with(property, property.fromNbt(nbt));
    }

    @Test
    void typedConstants() {
        BedrockBlockState door = BedrockBlocks.WOODEN_DOOR.state()
            .with(BedrockStates.CARDINAL_DIRECTION, CardinalDirection.NORTH)
            .with(BedrockStates.OPEN_BIT, true)
            .build();
        NbtMap states = BlockStates.states(door.toNbt());
        assertEquals("north", states.getString("minecraft:cardinal_direction"));
        assertEquals((byte) 1, states.getByte("open_bit"));
        assertEquals(CardinalDirection.NORTH, door.get(BedrockStates.CARDINAL_DIRECTION));
        assertTrue(door.get(BedrockStates.OPEN_BIT));
        assertSame(door, door.with(BedrockStates.OPEN_BIT, false).with(BedrockStates.OPEN_BIT, true));
        assertEquals(Ids.block(PALETTER, door.toNbt()), Ids.block(PALETTER, door));

        BedrockBlockState log = BedrockBlocks.OAK_LOG.defaultState().with(BedrockStates.PILLAR_AXIS, PillarAxis.X);
        assertEquals(PillarAxis.X, log.get(BedrockStates.PILLAR_AXIS));
        assertEquals(List.of(0, 1, 2, 3, 4, 5), BedrockStates.FACING_DIRECTION.values());
        assertSame(BedrockStates.AGE, BedrockStates.byName("age"));
        assertTrue(BedrockBlocks.STONE.isAvailable());
        assertSame(BedrockBlocks.STONE, PALETTER.vanilla(PALETTER.newest()).blockState(BlockStates.of("minecraft:stone"), Lookup.EXACT).type());
        assertSame(BedrockBlocks.STONE, BedrockBlocks.STONE.defaultState().type());
    }

    @Test
    void invalidValuesAreRejected() {
        BedrockBlockState stone = BedrockBlocks.STONE.defaultState();
        assertThrows(IllegalArgumentException.class, () -> stone.with(BedrockStates.OPEN_BIT, true));
        assertThrows(IllegalArgumentException.class, () -> stone.get(BedrockStates.OPEN_BIT));
        // A block accepts only its own values of a shared state
        BedrockBlockType wheat = BedrockBlocks.WHEAT;
        assertEquals(List.of(0, 1, 2, 3, 4, 5, 6, 7), wheat.values(BedrockStates.GROWTH));
        assertThrows(IllegalArgumentException.class, () -> wheat.defaultState().with(BedrockStates.GROWTH, 8));
        assertThrows(IllegalArgumentException.class, () -> wheat.defaultState().with(BedrockStates.AGE, 1));
    }

    @Test
    void withDoesNotAllocate() {
        var bean = ManagementFactory.getThreadMXBean();
        if (!(bean instanceof com.sun.management.ThreadMXBean threads) || !threads.isThreadAllocatedMemorySupported()) {
            return;
        }
        BedrockBlockState door = BedrockBlocks.WOODEN_DOOR.defaultState();
        BedrockBlockState state = door;
        for (int i = 0; i < 100_000; i++) {
            state = state.with(BedrockStates.OPEN_BIT, (i & 1) == 0).with(BedrockStates.CARDINAL_DIRECTION, CardinalDirection.EAST)
                .with(BedrockStates.UPPER_BLOCK_BIT, true);
        }
        long before = threads.getCurrentThreadAllocatedBytes();
        int sum = 0;
        for (int i = 0; i < 1_000_000; i++) {
            state = state.with(BedrockStates.OPEN_BIT, (i & 1) == 0).with(BedrockStates.CARDINAL_DIRECTION, CardinalDirection.EAST)
                .with(BedrockStates.UPPER_BLOCK_BIT, (i & 2) == 0);
            sum += Ids.block(PALETTER, state);
        }
        long allocated = threads.getCurrentThreadAllocatedBytes() - before;
        assertTrue(sum != 0);
        assertTrue(allocated < 100_000, "3M with() calls allocated " + allocated + " bytes");
    }

    @Test
    void items() {
        assertEquals(Ids.item(PALETTER, ItemVariant.of("minecraft:apple")), Ids.item(PALETTER, BedrockItems.APPLE));
        assertEquals(Ids.item(PALETTER, ItemVariant.of("minecraft:potion", 5)), Ids.item(PALETTER, BedrockItems.POTION.variant(5)));
        assertSame(BedrockItems.POTION.variant(5), BedrockItems.POTION.variant(5));
        assertEquals(9999, BedrockItems.POTION.variant(9999).aux(), "never null: an aux the data does not name is a plain variant");
        assertTrue(BedrockItems.POTION.hasVariant(5));
        assertFalse(BedrockItems.POTION.hasVariant(9999));
        assertEquals(-1, Ids.item(PALETTER, BedrockItems.POTION.variant(9999)));
        assertTrue(BedrockItems.POTION.variants().size() > 40);
        assertSame(BedrockItems.APPLE, PALETTER.vanilla(PALETTER.newest()).itemType("minecraft:apple", Lookup.EXACT));

        Palette palette = PALETTER.palette(PALETTER.newest().protocolVersion());
        assertEquals("minecraft:apple", palette.itemDefinition(BedrockItems.APPLE.identifier()).getIdentifier());
        assertEquals(5, palette.encode(BedrockItemStack.of(BedrockItems.POTION.variant(5))).getDamage());
        // Any aux value encodes; only variants with an id are recognized when decoding
        assertEquals(9999, palette.encode(BedrockItemStack.of(BedrockItems.POTION.variant(9999))).getDamage());
        Palette withVariant = palette.extend(PaletteLayer.builder("variant").variant(BedrockItems.POTION.variant(9999)).build());
        assertEquals(9999, withVariant.decode(withVariant.encode(BedrockItemStack.of(BedrockItems.POTION.variant(9999)))).variant().aux());
        assertTrue(ItemMatcher.of(BedrockItems.POTION.variant(5)).matches(BedrockItemStack.of(BedrockItems.POTION.variant(5))));
        assertFalse(ItemMatcher.of(BedrockItems.POTION.variant(5)).matches(BedrockItemStack.of(BedrockItems.POTION.variant(6))));
    }

    @Test
    void constantNames() {
        assertEquals("STONE", BedrockBlocks.STONE.constantName());
        assertEquals("APPLE", BedrockItems.APPLE.constantName());
        assertNull(BedrockItemType.fromIdentifier("example:ruby").constantName());
        assertNull(BedrockBlockType.fromIdentifier("example:lamp").constantName());
        for (BedrockBlockType type : BedrockBlockType.vanillaTypes()) {
            assertNotNull(type.constantName(), type.identifier());
        }
        for (BedrockItemType type : BedrockItemType.vanillaTypes()) {
            assertNotNull(type.constantName(), type.identifier());
        }
    }

    @Test
    void everyBlockAndItemHasOneConstant() throws IllegalAccessException {
        Map<String, String> blocks = constants(BedrockBlocks.class);
        for (BedrockBlockType type : BedrockBlockType.vanillaTypes()) {
            assertTrue(blocks.containsKey(type.identifier()), type.identifier());
        }
        assertEquals(BedrockBlockType.vanillaTypes().size(), blocks.size());
        Map<String, String> items = constants(BedrockItems.class);
        for (BedrockItemType type : BedrockItemType.vanillaTypes()) {
            assertTrue(items.containsKey(type.identifier()), type.identifier());
        }
        assertEquals(BedrockItemType.vanillaTypes().size(), items.size());
        // Every state name of the data has a constant, and every block uses the constants
        for (BedrockBlockType type : BedrockBlockType.vanillaTypes()) {
            for (BedrockState<?> state : type.properties()) {
                assertSame(BedrockStates.byName(state.name()), state, type + " " + state);
            }
        }
        assertTrue(VanillaIndex.get().tableBlocks.isEmpty(), "blocks needing a lookup table: " + VanillaIndex.get().tableBlocks);
    }

    /** Identifier to constant name of the non deprecated constants; fails on two constants for one identifier. */
    private static Map<String, String> constants(Class<?> type) throws IllegalAccessException {
        Map<String, String> constants = new HashMap<>();
        for (Field field : type.getFields()) {
            // Deprecated constants are not in the data; preview constants are not in the data of a release
            if (!Modifier.isStatic(field.getModifiers()) || field.isAnnotationPresent(Deprecated.class)
                || field.isAnnotationPresent(SincePreview.class)) {
                continue;
            }
            Object value = field.get(null);
            String identifier = value instanceof BedrockBlockType block ? block.identifier() : ((BedrockItemType) value).identifier();
            String existing = constants.put(identifier, field.getName());
            assertNull(existing, identifier + " has two constants: " + existing + " and " + field.getName());
        }
        return constants;
    }

    @Test
    void absentConstantsResolveViaFallback() {
        // What a deprecated constant of a removed block or item is: registered by identifier, not in the data
        BedrockBlockType removed = VanillaTypes.block("PALETTER_TEST_REMOVED_BLOCK", "minecraft:paletter_test_removed_block");
        assertFalse(removed.isAvailable());
        assertEquals("minecraft:paletter_test_removed_block", removed.identifier());
        assertSame(BedrockBlocks.UNKNOWN, removed.resolved());
        // States of its own, like an item: one state without properties (no data has them), not those of its fallback
        BedrockBlockState own = removed.defaultState();
        assertSame(removed, own.type());
        assertEquals(List.of(own), removed.states());
        assertEquals(List.of(), removed.properties());
        assertFalse(own.equals(BedrockBlocks.UNKNOWN.defaultState()));
        // No canonical id of its own: the palette resolves it by identifier, to the default fallback
        Palette palette = PALETTER.vanilla(PALETTER.newest());
        assertEquals(-1, own.canonicalIn(palette.blocks().canonical()));
        assertTrue(palette.resolve(own).fallback());
        assertEquals("minecraft:unknown", palette.blockDefinition(own).getState().getString("name"));
        Paletter withEntry = Paletter.builder().fallbacks(Fallbacks.builder().block(removed, BedrockBlocks.STONE).build()).build();
        assertEquals("minecraft:stone", withEntry.vanilla(withEntry.newest()).blockDefinition(own).getState().getString("name"));

        // A preview block constant has the preview's properties, generated into it, and states of its own; made as the generator
        // makes one (BRITTLE_ICE of the 26.70 preview), as the bundled data need not have a preview
        BedrockBlockType preview = VanillaTypes.blockWithStates("PALETTER_TEST_PREVIEW_BLOCK", "minecraft:paletter_test_preview_block", 0,
            VanillaTypes.property("age", 0, 1, 2, 3));
        assertFalse(preview.isAvailable());
        assertEquals(List.of(BedrockStates.AGE), preview.properties());
        assertEquals(4, preview.stateCount());
        assertSame(preview, preview.defaultState().type());
        assertSame(preview.defaultState(), preview.state().with(BedrockStates.AGE, preview.defaultState().get(BedrockStates.AGE)).build());

        BedrockItemType removedItem = VanillaTypes.item("PALETTER_TEST_REMOVED_ITEM", "minecraft:paletter_test_removed_item");
        assertFalse(removedItem.isAvailable());
        // No canonical id of its own: the palette resolves it by identifier, to the default fallback
        assertEquals(-1, Ids.item(PALETTER, removedItem));
        ResolvedItem resolved = PALETTER.vanilla(PALETTER.newest()).items().resolve(removedItem.base());
        assertTrue(resolved.fallback());
        assertEquals("minecraft:unknown", resolved.definition().getIdentifier());
    }

    @Test
    void customBlocksAndItemsWorkLikeVanilla() {
        CustomBlock lamp = CustomBlock.builder("example:lamp")
            .property(BlockProperty.bool("example:lit"))
            .property(BlockProperty.range("example:level", 0, 3))
            .property(BlockProperty.strings("minecraft:cardinal_direction", "north", "south", "east", "west"))
            .defaultState("example:level", 2)
            .build();
        CustomItem ruby = CustomItem.builder("example:ruby").menuCategory(CreativeCategory.ITEMS)
            .creativePlacement(CreativePlacement.afterAnyVariantOf(BedrockItems.DIAMOND)).build();
        PaletteLayer layer = PaletteLayer.builder("custom").block(lamp).item(ruby)
            .overrideItem(BedrockItems.CAKE, item -> { })
            .build();
        Palette palette = Palettes.palette(PALETTER.newest().protocolVersion(), layer);

        BedrockBlockType type = lamp.type();
        assertTrue(type.isCustom());
        assertEquals(lamp.states().size(), type.stateCount());
        assertEquals(2, type.defaultState().get(IntState.range("example:level", 0, 3)));
        for (BedrockBlockState state : type.states()) {
            assertEquals(-1, Ids.block(PALETTER, state));
            int canonical = Ids.block(palette, state.toNbt());
            assertTrue(canonical >= Ids.canonicalBlocks(palette).vanillaSize());
            assertEquals(canonical, Ids.block(palette, state));
            assertEquals(Ids.runtimeId(palette, canonical), palette.runtimeId(state));
        }
        // The vanilla enum state works on a custom property of the same name
        BedrockBlockState east = type.defaultState().with(BedrockStates.CARDINAL_DIRECTION, CardinalDirection.EAST)
            .with(BoolState.of("example:lit"), true);
        assertEquals("east", BlockStates.states(east.toNbt()).getString("minecraft:cardinal_direction"));
        assertEquals(CardinalDirection.EAST, east.get(BedrockStates.CARDINAL_DIRECTION));
        assertEquals(lamp.type(), type);

        // Not in a palette without the layer
        Palette vanilla = PALETTER.palette(PALETTER.newest().protocolVersion());
        assertEquals(-1, Ids.block(vanilla, east));
        assertThrows(IllegalArgumentException.class, () -> vanilla.runtimeId(east));

        assertEquals(Ids.item(palette, ItemVariant.of("example:ruby")), Ids.item(palette, ruby.type()));
        assertEquals("example:ruby", palette.itemDefinition(ruby.type().identifier()).getIdentifier());
        assertEquals(Ids.item(palette, ItemVariant.of("example:lamp")), Ids.item(palette, lamp.itemType()));
    }

    /** Constants are accepted wherever an identifier is. */
    @Test
    void constantsWhereIdentifiersAreAccepted() {
        PaletteLayer layer = PaletteLayer.builder("server")
            .overrideItem(BedrockItems.CAKE, item -> item.modifyComponents(dev.opencollab.paletter.item.component.MaxStackSize.of(1)))
            .item(CustomItem.builder("example:ruby")
                .component(dev.opencollab.paletter.item.component.Repairable.builder()
                    .repairItems(dev.opencollab.paletter.item.component.Repairable.RepairItems.builder().items(BedrockItems.DIAMOND).build())
                    .build())
                .component(dev.opencollab.paletter.item.component.Digger.builder()
                    .destroySpeeds(dev.opencollab.paletter.item.component.Digger.DestroySpeeds.builder()
                        .block(dev.opencollab.paletter.item.component.Digger.Block.of(BedrockBlocks.STONE)).speed(4).build())
                    .build())
                .menuCategory(CreativeCategory.ITEMS)
                .creativePlacement(CreativePlacement.afterAnyVariantOf(BedrockItems.DIAMOND))
                .build())
            .creative(editor -> editor.remove(ItemMatcher.of(BedrockItems.EMPTY_MAP.variant(2))))
            .build();
        Paletter server = Paletter.builder().fallbacks(Fallbacks.builder().block(BedrockBlocks.ICICLE, BedrockBlocks.STONE).build())
            .layer(layer).build();
        Palette palette = server.palette(PALETTER.versions().getFirst().protocolVersion());
        assertNotNull(palette.itemDefinition(BedrockItems.CAKE.identifier()));
        boolean[] emptyMap2 = new boolean[1];
        palette.creativeLayout().forEachStack(stack -> emptyMap2[0] |= ItemMatcher.of(BedrockItems.EMPTY_MAP.variant(2)).matches(stack));
        assertFalse(emptyMap2[0]);
        boolean[] ruby = new boolean[1];
        palette.creativeLayout().forEachStack(stack -> ruby[0] |= stack.type().identifier().equals("example:ruby"));
        assertTrue(ruby[0]);
        assertEquals(Ids.block(PALETTER, PALETTER.vanilla(PALETTER.newest()).blockState(BlockStates.of("minecraft:stone"), Lookup.EXACT)), Ids.block(PALETTER, BlockStates.of("minecraft:stone")));
    }
}
