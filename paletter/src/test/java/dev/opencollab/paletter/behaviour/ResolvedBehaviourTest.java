package dev.opencollab.paletter.behaviour;

import dev.opencollab.paletter.Fallbacks;
import dev.opencollab.paletter.Palette;
import dev.opencollab.paletter.PaletteLayer;
import dev.opencollab.paletter.Paletter;
import dev.opencollab.paletter.block.BlockFallback;
import dev.opencollab.paletter.block.CustomBlock;
import dev.opencollab.paletter.block.RegisteredBlockState;
import dev.opencollab.paletter.block.ResolvedBlock;
import dev.opencollab.paletter.block.component.Friction;
import dev.opencollab.paletter.internal.CanonicalBlocks;
import dev.opencollab.paletter.internal.block.BlockResolution;
import dev.opencollab.paletter.item.CustomItem;
import dev.opencollab.paletter.item.ItemFallback;
import dev.opencollab.paletter.item.RegisteredItem;
import dev.opencollab.paletter.item.ResolvedItem;
import dev.opencollab.paletter.item.component.MaxStackSize;
import dev.opencollab.paletter.vanilla.BedrockBlockState;
import dev.opencollab.paletter.vanilla.BedrockBlocks;
import dev.opencollab.paletter.vanilla.BedrockItems;
import org.junit.jupiter.api.Test;

import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Behaviour is reached through what a palette resolved: the definition sent, whether it is a fallback, and its values. */
class ResolvedBehaviourTest {
    private static final Paletter PALETTER = Paletter.builder().build();
    private static final Paletter FORCED = Paletter.builder().fallbacks(Fallbacks.builder()
        .block(BedrockBlocks.DIRT, BlockFallback.of(BedrockBlocks.ICE).forced())
        .itemType(BedrockItems.ENDER_PEARL, ItemFallback.of(BedrockItems.DIAMOND_SWORD.base()).forced())
        .build()).build();

    private static Palette latest() {
        return PALETTER.vanilla(PALETTER.newest());
    }

    @Test
    void aResolvedBlockHasTheDefinitionAndTheValuesOfThePalette() {
        Palette palette = latest();
        for (BedrockBlockState state : new BedrockBlockState[] {BedrockBlocks.ICE.defaultState(), BedrockBlocks.STONE.defaultState(),
            BedrockBlocks.OAK_STAIRS.defaultState(), BedrockBlocks.AIR.defaultState()}) {
            ResolvedBlock resolved = palette.resolve(state);
            RegisteredBlockState definition = palette.blockDefinition(state);
            assertSame(definition, resolved.definition());
            assertFalse(resolved.fallback(), state.toString());
            // The values the removed blockBehaviour gave: the position of the block in the palette's values
            assertEquals(palette.behaviour().block(palette.blocks().indexOf(definition)), resolved.behaviour());
            assertSame(definition, resolved.behaviour().state());
            assertEquals(resolved.behaviour(), palette.resolveBlock(definition.getRuntimeId()).behaviour());
        }
        assertEquals(0.98f, palette.resolve(BedrockBlocks.ICE.defaultState()).behaviour().getOrThrow(BlockBehaviour.FRICTION));
        assertEquals(BlockShape.FULL_CUBE, palette.resolve(BedrockBlocks.STONE.defaultState()).behaviour().getOrThrow(BlockBehaviour.COLLISION_SHAPE));
    }

    @Test
    void aRuntimeIdIsTheBlockAsSent() {
        Palette palette = latest();
        int id = palette.runtimeId(BedrockBlocks.ICE.defaultState());
        ResolvedBlock resolved = Objects.requireNonNull(palette.resolveBlock(id));
        assertSame(palette.blockDefinition(id), resolved.definition());
        assertFalse(resolved.fallback());
        assertEquals(palette.resolve(BedrockBlocks.ICE.defaultState()), resolved);
        assertNull(palette.resolveBlock(0x7eadbeef));
    }

    @Test
    void aFallbackStateHasTheValuesOfTheBlockSentForIt() {
        Palette palette = FORCED.vanilla(FORCED.newest());
        ResolvedBlock dirt = palette.resolve(BedrockBlocks.DIRT.defaultState());
        assertTrue(dirt.fallback());
        assertSame(palette.blockDefinition(BedrockBlocks.ICE.defaultState()), dirt.definition());
        assertEquals(0.98f, dirt.behaviour().getOrThrow(BlockBehaviour.FRICTION), "dirt is sent as ice, so it behaves like ice");
        assertEquals(0.6f, latest().resolve(BedrockBlocks.DIRT.defaultState()).behaviour().getOrThrow(BlockBehaviour.FRICTION));
        assertFalse(palette.resolve(BedrockBlocks.ICE.defaultState()).fallback());
        // By runtime id it is the block as sent, never a fallback
        assertFalse(Objects.requireNonNull(palette.resolveBlock(dirt.definition().getRuntimeId())).fallback());
    }

    @Test
    void aStateTheOldestVersionLacksIsAFallbackThere() {
        Palette oldest = PALETTER.vanilla(PALETTER.versions().getFirst());
        CanonicalBlocks canonical = oldest.blocks().canonical();
        int found = 0;
        for (int id = 0; id < canonical.size() && found < 50; id++) {
            if (!oldest.blocks().isMissing(id)) {
                continue;
            }
            found++;
            BedrockBlockState state = Objects.requireNonNull(canonical.handle(id));
            ResolvedBlock resolved = oldest.resolve(state);
            assertTrue(resolved.fallback(), state.toString());
            assertSame(oldest.blockDefinition(state), resolved.definition());
            // The values of the stand-in that is sent
            assertSame(resolved.definition(), resolved.behaviour().state());
        }
        assertTrue(found > 0, "the oldest version lacks states of the newest");
    }

    @Test
    void aStateOnlyAdaptedToTheVersionIsNotAFallback() {
        Palette oldest = PALETTER.vanilla(PALETTER.versions().getFirst());
        CanonicalBlocks canonical = oldest.blocks().canonical();
        int found = 0;
        for (int id = 0; id < canonical.size() && found < 50; id++) {
            if (oldest.blocks().resolve(canonical.state(id)).kind() != BlockResolution.Kind.ADAPTED) {
                continue;
            }
            found++;
            ResolvedBlock resolved = oldest.resolve(Objects.requireNonNull(canonical.handle(id)));
            assertFalse(resolved.fallback(), canonical.handle(id).toString());
        }
        assertTrue(found > 0, "the oldest version adapts states of the newest, e.g. stairs");
    }

    @Test
    void theOrElseAndNullPathsOfAStateThePaletteLacks() {
        Palette base = latest();
        BedrockBlockState lamp = CustomBlock.builder("resolve:lamp").build().type().defaultState();
        assertThrows(IllegalArgumentException.class, () -> base.resolve(lamp));
        assertNull(base.resolve(lamp, null));
        ResolvedBlock air = base.resolve(BedrockBlocks.AIR.defaultState());
        assertSame(air, base.resolve(lamp, air));
        // A state it has ignores orElse
        assertEquals(base.resolve(BedrockBlocks.ICE.defaultState()), base.resolve(BedrockBlocks.ICE.defaultState(), air));
    }

    @Test
    void anExtendedPaletteResolvesWithItsOwnValuesAndSharesTheBases() {
        Palette base = latest();
        CustomBlock block = CustomBlock.builder("resolve:block").component(Friction.of(0.1f)).build();
        CustomItem item = CustomItem.builder("resolve:item").component(MaxStackSize.of(16)).build();
        Palette session = base.extend(PaletteLayer.builder("session").block(block).item(item)
            .overrideItem(BedrockItems.APPLE, apple -> apple.replaceComponents(MaxStackSize.of(3))).build());

        // A shared state has the parent's values; a custom one the session's, and the parent does not have it
        assertEquals(base.resolve(BedrockBlocks.STONE.defaultState()), session.resolve(BedrockBlocks.STONE.defaultState()));
        ResolvedBlock custom = session.resolve(block.type().defaultState());
        assertEquals(0.9f, custom.behaviour().getOrThrow(BlockBehaviour.FRICTION), 1e-6f);
        assertNull(base.resolve(block.type().defaultState(), null));
        assertNull(base.resolveBlock(custom.definition().getRuntimeId()));
        assertEquals(custom, session.resolveBlock(custom.definition().getRuntimeId()));

        // Items: each palette's own values, also for an override of a vanilla item
        assertEquals(3, session.resolve(BedrockItems.APPLE.base()).behaviour().getOrThrow(ItemBehaviour.MAX_STACK_SIZE));
        assertEquals(64, base.resolve(BedrockItems.APPLE.base()).behaviour().getOrThrow(ItemBehaviour.MAX_STACK_SIZE));
        assertEquals(16, session.resolve(item.type().base()).behaviour().getOrThrow(ItemBehaviour.MAX_STACK_SIZE));
        ItemValues pearl = session.resolve(BedrockItems.ENDER_PEARL.base()).behaviour();
        assertEquals(base.resolve(BedrockItems.ENDER_PEARL.base()).behaviour().getOrThrow(ItemBehaviour.MAX_STACK_SIZE), pearl.getOrThrow(ItemBehaviour.MAX_STACK_SIZE));
        assertSame(session.itemDefinition(BedrockItems.ENDER_PEARL.identifier()), pearl.item());
    }

    @Test
    void anExtensionThatOnlyAddsBlocksKeepsItsItemResolutions() {
        Palette base = latest();
        Palette session = base.extend(PaletteLayer.builder("blocks")
            .block(CustomBlock.builder("resolve:only").component(Friction.of(0.3f)).build()).build());
        ResolvedItem resolved = Objects.requireNonNull(session.resolve(BedrockItems.APPLE.base()));
        assertSame(base.resolve(BedrockItems.APPLE.base()).definition(), resolved.definition());
        assertFalse(resolved.fallback());
        RegisteredItem apple = Objects.requireNonNull(session.itemDefinition(BedrockItems.APPLE.identifier()));
        assertSame(apple, resolved.behaviour().item());
        assertEquals(session.behaviour().item(apple).getOrThrow(ItemBehaviour.MAX_STACK_SIZE), resolved.behaviour().getOrThrow(ItemBehaviour.MAX_STACK_SIZE));
    }

    @Test
    void oneItemHasOneHandleWhicheverVariantResolvedToIt() {
        Palette base = latest();
        Palette session = base.extend(PaletteLayer.builder("handles")
            .block(CustomBlock.builder("resolve:handles").component(Friction.of(0.3f)).build()).build());
        for (Palette palette : new Palette[] {base, session}) {
            ItemValues canonical = palette.resolve(BedrockItems.APPLE.base()).behaviour();
            ItemValues other = palette.resolve(BedrockItems.APPLE.variant(5)).behaviour();
            assertEquals(canonical, other, "a variant that is not canonical resolves to the same item");
            assertEquals(canonical.hashCode(), other.hashCode());
        }
        // An extension that did not change the item has the handle of its base
        assertEquals(base.resolve(BedrockItems.APPLE.base()).behaviour(), session.resolve(BedrockItems.APPLE.variant(5)).behaviour());
        assertEquals(base.resolve(BedrockItems.APPLE.base()).behaviour(), session.resolve(BedrockItems.APPLE.base()).behaviour());
    }

    @Test
    void anItemResolvedAsAFallbackHasTheFallbacksValues() {
        Palette palette = FORCED.vanilla(FORCED.newest());
        ResolvedItem pearl = Objects.requireNonNull(palette.resolve(BedrockItems.ENDER_PEARL.base()));
        assertTrue(pearl.fallback());
        ItemValues values = pearl.behaviour();
        assertSame(palette.itemDefinition(BedrockItems.DIAMOND_SWORD.identifier()), values.item());
        assertEquals(1561, values.getOrThrow(ItemBehaviour.MAX_DURABILITY));
        assertEquals(16, latest().resolve(BedrockItems.ENDER_PEARL.base()).behaviour().getOrThrow(ItemBehaviour.MAX_STACK_SIZE));
        ResolvedItem direct = Objects.requireNonNull(palette.resolve(BedrockItems.DIAMOND_SWORD.base()));
        assertFalse(direct.fallback());
        assertEquals(direct.behaviour().item(), values.item());
    }

    @Test
    void getOrElseAndGetOrThrowAgreeWithGet() {
        BlockValues stone = Paletter.bundled().palette(Paletter.bundled().newest()).resolve(BedrockBlocks.STONE.defaultState()).behaviour();
        assertEquals(stone.get(BlockBehaviour.FRICTION), stone.getOrThrow(BlockBehaviour.FRICTION));
        assertEquals(stone.getOrThrow(BlockBehaviour.FRICTION), stone.getOrElse(BlockBehaviour.FRICTION, -1f));
        ItemValues bow = latest().resolve(BedrockItems.BOW.base()).behaviour();
        assertNull(bow.get(ItemBehaviour.USE_DURATION));
        assertEquals(-1, bow.getOrElse(ItemBehaviour.USE_DURATION, -1));
        assertThrows(IllegalStateException.class, () -> bow.getOrThrow(ItemBehaviour.USE_DURATION));
    }
}
