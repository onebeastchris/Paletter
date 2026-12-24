package dev.opencollab.paletter.internal.behaviour;

import dev.opencollab.paletter.Palette;
import dev.opencollab.paletter.PaletteLayer;
import dev.opencollab.paletter.Paletter;
import dev.opencollab.paletter.behaviour.BehaviourKey;
import dev.opencollab.paletter.behaviour.BlockBehaviour;
import dev.opencollab.paletter.behaviour.BlockValues;
import dev.opencollab.paletter.behaviour.ItemBehaviour;
import dev.opencollab.paletter.behaviour.ItemValues;
import dev.opencollab.paletter.block.CustomBlock;
import dev.opencollab.paletter.block.component.Friction;
import dev.opencollab.paletter.data.DataVersion;
import dev.opencollab.paletter.item.CustomItem;
import dev.opencollab.paletter.vanilla.BedrockBlockState;
import dev.opencollab.paletter.vanilla.BedrockBlocks;
import dev.opencollab.paletter.vanilla.BedrockItemVariant;
import dev.opencollab.paletter.vanilla.BedrockItems;
import org.junit.jupiter.api.Test;
import org.openjdk.jol.info.GraphLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Once its columns are built, a palette holds no vanilla values of its own: a provenance reads the values the Paletters
 * of the same versions share, held softly, and reads them again after the garbage collector cleared them. An extension
 * holds no vanilla values or columns either: what it did not add is its parent's.
 */
class HeldVanillaBehaviourTest {
    private static final Set<Class<?>> VANILLA = Set.of(VanillaBehaviour.class, VanillaVersion.class, VanillaVersion.BlockEntry.class);

    private static Paletter newest() {
        DataVersion newest = Paletter.bundledVersions().getLast();
        return Paletter.builder().versions(newest::equals).build();
    }

    private static List<String> explanations(Palette palette) {
        List<String> lines = new ArrayList<>();
        for (BedrockBlockState state : List.of(BedrockBlocks.STONE.defaultState(), BedrockBlocks.ICE.defaultState(),
            BedrockBlocks.OAK_STAIRS.defaultState(), BedrockBlocks.WATER.defaultState(), BedrockBlocks.LADDER.defaultState())) {
            BlockValues values = palette.resolve(state).behaviour();
            for (BehaviourKey<?> key : BlockBehaviour.keys()) {
                lines.add(state + " " + key + ": " + values.explain(key));
            }
        }
        for (BedrockItemVariant item : List.of(BedrockItems.APPLE.base(), BedrockItems.DIAMOND_SWORD.base(), BedrockItems.ENDER_PEARL.base())) {
            ItemValues values = palette.resolve(item).behaviour();
            for (BehaviourKey<?> key : ItemBehaviour.keys()) {
                lines.add(item + " " + key + ": " + values.explain(key));
            }
        }
        return lines;
    }

    @Test
    void explainReadsTheSharedValuesAgainOnceTheyWereCleared() {
        Paletter paletter = newest();
        Palette palette = paletter.palette(paletter.newest().protocolVersion());
        List<String> before = explanations(palette);
        VanillaBehaviour shared = VanillaBehaviour.bundled(paletter.versions()).get();

        VanillaBehaviour.clear();
        assertEquals(before, explanations(palette));
        assertNotSame(shared, VanillaBehaviour.bundled(paletter.versions()).get(), "read again, not kept by the palette");
    }

    @Test
    void neitherAPaletteNorItsExtensionHoldsVanillaValues() {
        Paletter paletter = newest();
        Palette base = paletter.palette(paletter.newest().protocolVersion());
        Palette extended = base.extend(PaletteLayer.builder("session")
            .block(CustomBlock.builder("held:slippery").component(Friction.of(0.1f)).build()).build());

        for (Palette palette : List.of(base, extended)) {
            Set<Class<?>> classes = GraphLayout.parseInstance(palette).getClasses();
            assertTrue(classes.stream().noneMatch(VANILLA::contains), "no vanilla values reachable from " + palette);
        }
        // The extension's vanilla states and items are its parent's: the same behaviour instance and position
        BlockValues stone = extended.resolve(BedrockBlocks.STONE.defaultState()).behaviour();
        assertEquals(base.resolve(BedrockBlocks.STONE.defaultState()).behaviour(), stone);
        assertEquals(base.behaviour().block(0), extended.behaviour().block(0));
        assertEquals(base.resolve(BedrockItems.APPLE).behaviour(), extended.resolve(BedrockItems.APPLE).behaviour());
        // and its own column holds only the states it added
        long own = GraphLayout.parseInstance(extended.behaviour().blockColumn(BlockBehaviour.FRICTION)).totalSize();
        long vanilla = GraphLayout.parseInstance(base.behaviour().blockColumn(BlockBehaviour.FRICTION)).totalSize();
        assertTrue(own < 1_000 && vanilla > 10_000, own + " / " + vanilla);
    }

    @Test
    void readsAndCustomExtensionsNeverReadTheVanillaValues() {
        Paletter paletter = newest();
        Palette base = paletter.palette(paletter.newest().protocolVersion());
        VanillaBehaviour.clear();

        base.resolve(BedrockItems.DIAMOND_SWORD.base()).behaviour().rarity(true, null);
        base.resolve(BedrockBlocks.STONE.defaultState()).behaviour().getOrThrow(BlockBehaviour.FRICTION);
        // Custom content only: a layer that overrides a vanilla item reads the vanilla values of that item
        CustomItem gem = CustomItem.builder("held:gem").build();
        Palette extended = base.extend(PaletteLayer.builder("session").block(CustomBlock.builder("held:plain").build()).item(gem).build());
        int plain = extended.blocks().block("held:plain").defaultState().getRuntimeId();
        assertEquals(0.6f, extended.resolveBlock(plain).behaviour().getOrThrow(BlockBehaviour.FRICTION), 1e-6f, "the BDS default");
        extended.resolve(gem.type().base()).behaviour().rarity(false, null);
        synchronized (VanillaBehaviour.RETAINED) {
            assertTrue(VanillaBehaviour.RETAINED.isEmpty(), "loaded again: " + VanillaBehaviour.RETAINED.keySet());
        }
    }
}
