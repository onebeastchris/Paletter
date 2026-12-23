package dev.opencollab.paletter;

import org.cloudburstmc.nbt.NbtMap;
import dev.opencollab.paletter.annotation.SincePreview;
import dev.opencollab.paletter.block.ResolvedBlock;
import dev.opencollab.paletter.creative.CreativeCategory;
import dev.opencollab.paletter.data.DataVersion;
import dev.opencollab.paletter.data.PaletteDataSource;
import dev.opencollab.paletter.internal.CanonicalBlocks;
import dev.opencollab.paletter.internal.creative.RawLayout;
import dev.opencollab.paletter.internal.creative.RawNode;
import dev.opencollab.paletter.internal.creative.RawStack;
import dev.opencollab.paletter.internal.data.VanillaData;
import dev.opencollab.paletter.internal.data.VanillaItem;
import dev.opencollab.paletter.item.ResolvedItem;
import dev.opencollab.paletter.vanilla.BedrockBlockState;
import dev.opencollab.paletter.vanilla.BedrockBlockType;
import dev.opencollab.paletter.vanilla.BedrockBlocks;
import dev.opencollab.paletter.vanilla.BedrockItemType;
import dev.opencollab.paletter.vanilla.BedrockItemVariant;
import dev.opencollab.paletter.vanilla.BedrockItems;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * In a Paletter with previews, content only the preview has is reached by the public lookups like any other. The preview
 * is the newest bundled release with content the release lacks ({@link #withPreviewContent}), so no preview need be
 * bundled. The generated {@code @SincePreview} constants are of the bundled preview: their tests run while one is bundled.
 */
class PreviewHandlesTest {
    private static final String WHEAT = "minecraft:wheat";
    /** A block only the preview has: the states of wheat under a name of its own, with an item and a creative stack. */
    private static final String CROP = "minecraft:paletter_test_crop";
    private static final Paletter PALETTER = Paletter.builder().data(PreviewDataTest.newestAsPreview(PreviewHandlesTest::withPreviewContent))
        .previews(true).versions(DataVersion::isPreview).behaviour(false).build();
    private final Palette palette = PALETTER.vanilla(PALETTER.newest());
    private final VanillaData data = PALETTER.vanillaData(PALETTER.newest());

    /**
     * The data of the newest release with what a preview brings: a block it lacks ({@link #CROP}, with its default state,
     * item and creative stack) and a state of a block it has (wheat grown one step further), so wheat changed.
     */
    private static VanillaData withPreviewContent(VanillaData release) {
        List<NbtMap> states = new ArrayList<>(release.blockStates());
        List<NbtMap> wheat = states.stream().filter(state -> state.getString("name").equals(WHEAT)).toList();
        NbtMap last = wheat.getLast();
        // A growth the release lacks (it has 0 to 7), next to the other states of wheat
        states.add(states.indexOf(last) + 1, last.toBuilder().putCompound("states", last.getCompound("states").toBuilder().putInt("growth", 8).build()).build());
        wheat.forEach(state -> states.add(state.toBuilder().putString("name", CROP).build()));

        Map<String, NbtMap> defaults = new HashMap<>(release.blockDefaults());
        NbtMap cropDefault = defaults.getOrDefault(WHEAT, wheat.getFirst()).toBuilder().putString("name", CROP).build();
        defaults.put(CROP, cropDefault);
        VanillaItem stone = release.items().stream().filter(item -> item.identifier().equals("minecraft:stone")).findFirst().orElseThrow();
        List<VanillaItem> items = new ArrayList<>(release.items());
        items.add(new VanillaItem(CROP, release.items().stream().mapToInt(VanillaItem::runtimeId).max().orElseThrow() + 1, stone.version(),
            stone.componentBased(), stone.componentData()));
        Map<String, String> blockItems = new HashMap<>(release.blockItems());
        blockItems.put(CROP, CROP);
        Map<CreativeCategory, List<RawNode>> creative = new EnumMap<>(CreativeCategory.class);
        for (CreativeCategory category : CreativeCategory.values()) {
            creative.put(category, new ArrayList<>(release.creative().nodes(category)));
        }
        creative.get(CreativeCategory.NATURE).add(RawStack.of(CROP).withBlockState(cropDefault));
        return new VanillaData(release.version(), states, items, release.dataDrivenBlocks(), RawLayout.of(creative), release.itemTags(),
            release.fallbacks(), defaults, release.experiments(), blockItems);
    }

    /** A Paletter of the bundled preview, whose content the {@code @SincePreview} constants are; none is bundled once its release is. */
    private static Paletter bundledPreview() {
        assumeTrue(PaletteDataSource.bundled().versions().stream().anyMatch(DataVersion::isPreview), "no preview is bundled");
        return Paletter.builder().previews(true).build();
    }

    /** The {@code @SincePreview} constants of a constants class: those of the bundled preview, none without one. */
    private static <T> List<T> sincePreview(Class<?> constants, Class<T> type) throws IllegalAccessException {
        List<T> found = new ArrayList<>();
        for (Field field : constants.getFields()) {
            if (field.isAnnotationPresent(SincePreview.class)) {
                found.add(type.cast(field.get(null)));
            }
        }
        assumeFalse(found.isEmpty(), "no preview is bundled, so no constant of " + constants.getSimpleName() + " is @SincePreview");
        return found;
    }

    @Test
    void everyBlockStateOfThePreviewHasAHandle() {
        for (NbtMap state : data.blockStates()) {
            BedrockBlockState handle = palette.blockState(state, Lookup.EXACT);
            assertNotNull(handle, state.toString());
            assertEquals(state.getString("name"), handle.type().identifier());
            assertEquals(handle, palette.blockState(handle.type().identifier(), handle.values(), Lookup.EXACT));
            assertSame(handle, palette.blockState(state, Lookup.EXACT));
        }
    }

    @Test
    void previewOnlyStatesRoundTrip() {
        NbtMap state = data.blockStates().stream().filter(s -> s.getString("name").equals(CROP)).findFirst().orElseThrow();
        BedrockBlockState handle = palette.blockState(state, Lookup.EXACT);
        assertNotNull(handle);
        CanonicalBlocks canonical = palette.blocks().canonical();
        assertEquals(canonical.index(state), handle.canonicalIn(canonical));
        assertEquals(canonical.index(state), canonical.index(handle.toNbt()));
    }

    /** The preview's items a palette without experiments has: an item behind a toggle (frostbite_spawn_egg in 26.60) is not. */
    private List<VanillaItem> itemsWithoutExperiments() {
        Set<String> gated = new HashSet<>();
        data.experiments().values().forEach(content -> gated.addAll(content.items()));
        return data.items().stream().filter(item -> !gated.contains(item.identifier())).toList();
    }

    @Test
    void everyItemOfThePreviewHasAHandle() {
        for (VanillaItem item : itemsWithoutExperiments()) {
            BedrockItemVariant variant = palette.itemVariant(item.identifier(), 0, Lookup.EXACT);
            assertNotNull(variant, item.toString());
            assertEquals(item.identifier(), variant.type().identifier());
            BedrockItemType type = palette.itemType(item.identifier(), Lookup.EXACT);
            assertNotNull(type, item.toString());
        }
    }

    /** The handles of the preview's items send the item itself, not the fallback of its constant (minecraft:unknown). */
    @Test
    void everyItemOfThePreviewResolvesToItself() {
        for (VanillaItem item : itemsWithoutExperiments()) {
            BedrockItemVariant variant = palette.itemVariant(item.identifier(), 0, Lookup.EXACT);
            assertEquals(item.identifier(), palette.items().resolve(variant).definition().getIdentifier(), item.toString());
        }
    }

    /**
     * Every item of the bundled preview has a generated constant, and its keys are that constant: the handle of its canonical id,
     * the key of its definition, the type of its identifier. One object, so it is a map key whichever way it was
     * obtained, and each way sends the item itself.
     */
    @Test
    void theKeysOfAPreviewItemAreItsConstant() {
        Paletter previews = bundledPreview();
        Palette palette = previews.vanilla(previews.newest());
        VanillaData data = previews.vanillaData(previews.newest());
        Map<BedrockItemType, String> byKey = new HashMap<>();
        for (VanillaItem item : data.items()) {
            BedrockItemType constant = BedrockItemType.byIdentifier(item.identifier());
            assertNotNull(constant, item.identifier() + " has no constant");
            assertFalse(constant.isCustom(), item.identifier());
            BedrockItemType key = palette.items().getDefinition(item.identifier()).type();
            assertSame(constant, key, item.identifier());
            assertSame(constant, palette.itemVariant(item.identifier(), 0, Lookup.EXACT).type(), item.identifier());
            assertEquals(item.identifier(), palette.items().resolve(key.base()).definition().getIdentifier(), item.identifier());
            byKey.put(key, item.identifier());
        }
        for (VanillaItem item : data.items()) {
            BedrockItemType handle = palette.itemVariant(item.identifier(), 0, Lookup.EXACT).type();
            assertEquals(item.identifier(), byKey.get(handle), item.identifier());
        }
    }

    /** The item of every block of the preview sends the item itself, also for the blocks only the preview has. */
    @Test
    void theItemOfAPreviewBlockResolvesToItself() {
        assertEquals(CROP, data.blockItems().get(CROP));
        data.blockItems().forEach((block, item) -> {
            BedrockBlockType type = palette.blockType(block, Lookup.EXACT);
            assertNotNull(type, block);
            BedrockItemType itemType = palette.itemOf(type);
            assertNotNull(itemType, block);
            assertEquals(item, palette.items().resolve(itemType.base()).definition().getIdentifier(), block);
        });
    }

    /**
     * Without previews the @SincePreview item constants have no item of their own: they send their fallback. With
     * previews the same constants send the item itself.
     */
    @Test
    void previewItemConstantsResolvePerPalette() throws IllegalAccessException {
        List<BedrockItemType> constants = sincePreview(BedrockItems.class, BedrockItemType.class);
        Paletter previews = bundledPreview();
        Palette palette = previews.vanilla(previews.newest());
        Paletter releases = Paletter.builder().build();
        Palette release = releases.vanilla(releases.newest());
        for (BedrockItemType constant : constants) {
            assertFalse(constant.isAvailable(), constant.identifier());
            assertEquals("minecraft:unknown", release.items().resolve(constant.base()).definition().getIdentifier(), constant.identifier());
            assertEquals(constant.identifier(), palette.items().resolve(constant.base()).definition().getIdentifier(), constant.identifier());
        }
    }

    /** Without previews, a preview item constant resolves through the fallback policy like any item a version lacks. */
    @Test
    void aReleasePaletteSendsThePolicyFallbackOfAPreviewItem() throws IllegalAccessException {
        BedrockItemType preview = sincePreview(BedrockItems.class, BedrockItemType.class).getFirst();
        Paletter withEntry = Paletter.builder().fallbacks(Fallbacks.builder().itemType(preview, BedrockItems.ICE).build()).build();
        ResolvedItem ice = withEntry.vanilla(withEntry.newest()).items().resolve(preview.base());
        assertEquals("minecraft:ice", ice.definition().getIdentifier());
        assertTrue(ice.fallback());

        Paletter withoutEntry = Paletter.builder().build();
        ResolvedItem unknown = withoutEntry.vanilla(withoutEntry.newest()).items().resolve(preview.base());
        assertEquals("minecraft:unknown", unknown.definition().getIdentifier());
        assertTrue(unknown.fallback());

        Paletter none = Paletter.builder().fallbacks(Fallbacks.NONE).build();
        assertNull(none.vanilla(none.newest()).items().resolve(preview.base()));
    }

    /** With previews, a release that lacks a preview item sends what the fallback policy gives for it. */
    @Test
    void anOlderVersionSendsThePolicyFallbackOfAPreviewItem() throws IllegalAccessException {
        BedrockItemType preview = sincePreview(BedrockItems.class, BedrockItemType.class).getFirst();
        Paletter previews = Paletter.builder().previews(true)
            .fallbacks(Fallbacks.builder().itemType(preview, BedrockItems.ICE).build()).build();
        Palette newestRelease = previews.vanilla(Paletter.builder().build().newest());
        assertEquals("minecraft:ice", newestRelease.items().resolve(preview.base()).definition().getIdentifier());
        assertEquals(preview.identifier(), previews.vanilla(previews.newest()).items().resolve(preview.base()).definition().getIdentifier());
    }

    /** The {@code @SincePreview} block constants: one for each block of the bundled preview that the newest release lacks. */
    private static List<BedrockBlockType> previewBlockConstants(Paletter previews) throws IllegalAccessException {
        List<BedrockBlockType> constants = sincePreview(BedrockBlocks.class, BedrockBlockType.class);
        Paletter releases = Paletter.builder().build();
        Set<String> release = new HashSet<>();
        releases.vanillaData(releases.newest()).blockStates().forEach(state -> release.add(state.getString("name")));
        Set<String> previewOnly = new TreeSet<>();
        previews.vanillaData(previews.newest()).blockStates().forEach(state -> previewOnly.add(state.getString("name")));
        previewOnly.removeAll(release);
        assertEquals(previewOnly, new TreeSet<>(constants.stream().map(BedrockBlockType::identifier).toList()));
        return constants;
    }

    /**
     * A block only the bundled preview has is its constant: the constant has the preview's states, in the preview's order, and
     * every one of them is the palette's handle of that state and sends the preview's block itself. One block and one
     * set of values is one state object, so constant and palette type are the same.
     */
    @Test
    void everyStateOfAPreviewBlockIsItsConstantsState() throws IllegalAccessException {
        Paletter previews = bundledPreview();
        Palette palette = previews.vanilla(previews.newest());
        VanillaData data = previews.vanillaData(previews.newest());
        CanonicalBlocks canonical = palette.blocks().canonical();
        int checked = 0;
        for (BedrockBlockType constant : previewBlockConstants(previews)) {
            assertFalse(constant.isAvailable(), constant.identifier());
            assertSame(constant, palette.blockType(constant.identifier(), Lookup.EXACT), constant.identifier());
            List<NbtMap> expected = data.blockStates().stream().filter(s -> s.getString("name").equals(constant.identifier())).toList();
            List<BedrockBlockState> states = constant.states();
            assertEquals(expected.size(), states.size(), constant.identifier());
            for (int i = 0; i < states.size(); i++) {
                BedrockBlockState state = states.get(i);
                NbtMap nbt = expected.get(i);
                assertEquals(canonical.index(nbt), canonical.index(state.toNbt()), state.toString());
                assertSame(state, palette.blockState(nbt, Lookup.EXACT), state.toString());
                assertSame(state, palette.blockState(constant.identifier(), state.values(), Lookup.EXACT), state.toString());
                assertEquals(canonical.index(nbt), state.canonicalIn(canonical), state.toString());
                ResolvedBlock resolved = palette.resolve(state);
                assertFalse(resolved.fallback(), state.toString());
                assertEquals(canonical.index(nbt), canonical.index(resolved.definition().getState()), state.toString());
                assertEquals(resolved.definition().getRuntimeId(), palette.runtimeId(state), state.toString());
                assertEquals(state, palette.blockState(resolved.definition()), state.toString());
                checked++;
            }
            NbtMap defaultState = data.blockDefaults().get(constant.identifier());
            if (defaultState != null) {
                assertSame(constant.defaultState(), palette.blockState(defaultState, Lookup.EXACT), constant.identifier());
            }
        }
        assertTrue(checked > 0);
    }

    /**
     * Without previews, every state of every preview block resolves through the fallback policy: the block's entry, else
     * the default fallback, else air. Each is resolved once per palette.
     */
    @Test
    void aReleasePaletteSendsThePolicyFallbackOfEveryPreviewBlockState() throws IllegalAccessException {
        List<BedrockBlockType> constants = previewBlockConstants(bundledPreview());
        BedrockBlockType withFallback = constants.getFirst();
        Paletter withEntry = Paletter.builder().fallbacks(Fallbacks.builder().block(withFallback, BedrockBlocks.ICE).build()).build();
        Palette entry = withEntry.vanilla(withEntry.newest());
        Palette unknown = Paletter.builder().build().vanilla(withEntry.newest());
        Paletter none = Paletter.builder().fallbacks(Fallbacks.NONE).build();
        Palette air = none.vanilla(none.newest());
        int checked = 0;
        for (BedrockBlockType constant : constants) {
            String expected = constant == withFallback ? "minecraft:ice" : "minecraft:unknown";
            for (BedrockBlockState state : constant.states()) {
                assertEquals(-1, state.canonicalIn(entry.blocks().canonical()), state.toString());
                ResolvedBlock resolved = entry.resolve(state);
                assertTrue(resolved.fallback(), state.toString());
                assertEquals(expected, resolved.definition().getState().getString("name"), state.toString());
                assertSame(resolved, entry.resolve(state), "resolved once: " + state);
                assertSame(resolved.definition(), entry.blockDefinition(state), state.toString());
                assertEquals(resolved.definition().getRuntimeId(), entry.runtimeId(state), state.toString());
                assertSame(resolved, entry.resolve(state, null), state.toString());

                assertEquals("minecraft:unknown", unknown.resolve(state).definition().getState().getString("name"), state.toString());
                assertTrue(unknown.resolve(state).fallback(), state.toString());
                assertEquals("minecraft:air", air.resolve(state).definition().getState().getString("name"), state.toString());
                checked++;
            }
        }
        assertTrue(checked > 0);
    }

    /** With previews, a release that lacks a preview block sends what the fallback policy gives for it. */
    @Test
    void anOlderVersionSendsThePolicyFallbackOfAPreviewBlock() throws IllegalAccessException {
        BedrockBlockType preview = sincePreview(BedrockBlocks.class, BedrockBlockType.class).getFirst();
        Paletter previews = Paletter.builder().previews(true)
            .fallbacks(Fallbacks.builder().block(preview, BedrockBlocks.ICE).build()).build();
        Palette newestRelease = previews.vanilla(Paletter.builder().build().newest());
        BedrockBlockState state = preview.defaultState();
        assertEquals("minecraft:ice", newestRelease.resolve(state).definition().getState().getString("name"));
        assertTrue(newestRelease.resolve(state).fallback());
        assertEquals(preview.identifier(), previews.vanilla(previews.newest()).resolve(state).definition().getState().getString("name"));
    }

    /** The resolution of a preview item constant a palette lacks is made once per palette, like those of its own items. */
    @Test
    void aReleasePaletteResolvesAPreviewItemOnce() throws IllegalAccessException {
        BedrockItemType preview = sincePreview(BedrockItems.class, BedrockItemType.class).getFirst();
        Paletter withEntry = Paletter.builder().fallbacks(Fallbacks.builder().itemType(preview, BedrockItems.ICE).build()).build();
        Palette release = withEntry.vanilla(withEntry.newest());
        ResolvedItem first = release.items().resolve(preview.base());
        assertSame(first, release.items().resolve(preview.base()));
        assertSame(first, release.items().resolve(preview.base()));
    }

    /** The creative inventory sends what the preview's data lists, also the items only the preview has ({@link #CROP}). */
    @Test
    void creativeInventorySendsThePreviewItems() {
        List<String> sent = palette.creative().items().stream().map(item -> item.getItem().getDefinition().getIdentifier()).toList();
        assertFalse(sent.contains("minecraft:unknown"), "the creative inventory sends minecraft:unknown");
        assertTrue(sent.contains(CROP));
    }

    @Test
    void defaultStatesAreBdsDefaults() {
        data.blockDefaults().forEach((name, state) -> {
            BedrockBlockState handle = palette.blockState(state, Lookup.EXACT);
            assertNotNull(handle, name);
            assertEquals(handle, handle.type().defaultState(), name);
        });
    }

    @Test
    void keysEqualTheReleaseConstantsByValue() {
        for (NbtMap state : data.blockStates()) {
            BedrockBlockState handle = palette.blockState(state, Lookup.EXACT);
            BedrockBlockType release = BedrockBlockType.vanillaType(handle.type().identifier());
            if (release != null) {
                // Equality does not depend on previews: the type is its identifier, a state its values
                assertEquals(release, handle.type(), handle.toString());
                assertEquals(release.hashCode(), handle.type().hashCode(), handle.toString());
                BedrockBlockState same = release.stateOf(handle.values());
                if (same != null) {
                    assertEquals(same, handle, handle.toString());
                    assertEquals(same.hashCode(), handle.hashCode(), handle.toString());
                } else {
                    assertFalse(release.states().contains(handle), handle.toString());
                }
            }
        }
        // Wheat changed in the preview: a type of its own, equal to the constant
        BedrockBlockState wheat = palette.blockState(
            data.blockStates().stream().filter(s -> s.getString("name").equals(WHEAT)).findFirst().orElseThrow(), Lookup.EXACT);
        assertNotSame(BedrockBlocks.WHEAT, wheat.type());
        assertEquals(BedrockBlocks.WHEAT, wheat.type());
    }

    @Test
    void aBlockHasOneTypePerIdentifier() {
        Map<String, BedrockBlockType> types = new HashMap<>();
        for (NbtMap state : data.blockStates()) {
            BedrockBlockType type = palette.blockState(state, Lookup.EXACT).type();
            assertSame(type, types.computeIfAbsent(type.identifier(), name -> type), type.identifier());
        }
    }
}
