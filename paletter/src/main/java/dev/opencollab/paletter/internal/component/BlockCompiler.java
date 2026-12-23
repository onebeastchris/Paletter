package dev.opencollab.paletter.internal.component;

import org.checkerframework.checker.nullness.qual.NonNull;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;
import dev.opencollab.paletter.block.BlockProperty;
import dev.opencollab.paletter.block.CustomBlock;
import dev.opencollab.paletter.block.component.BlockComponent;
import dev.opencollab.paletter.block.component.BlockTrait;
import dev.opencollab.paletter.internal.component.block.BlockMenuCategoryCodec;

/**
 * Compiles a custom block to the block property data of one protocol, in the shape BDS sends:
 * {@code {components, menu_category, molangVersion, vanilla_block_data, properties, traits, permutations, blockTags}}:
 * what BDS sends for every custom block ({@link BlockWire#envelope}), the description's menu category
 * ({@link BlockMenuCategoryCodec}), the components through their generated encoders, the states and permutations.
 */
public final class BlockCompiler {
    private BlockCompiler() {
    }

    /**
     * @param blockId the numeric block id, unique among the custom blocks of a palette
     */
    public static @NonNull NbtMap propertyData(@NonNull CustomBlock block, int blockId, @NonNull WireContext context) {
        WireContext ctx = context.subject(block.identifier());
        WireNode out = new WireNode();
        WireNode components = new WireNode();
        // minecraft:tags is no component on the wire: BDS 1.26.36.1 to 1.26.70.26 send its tags as the block's top level
        // blockTags, as written (duplicates kept), and nothing for an empty list
        java.util.List<String> tags = new java.util.ArrayList<>();
        for (BlockComponent component : WireOnlyWire.rawLast(block.components())) {
            if (component instanceof dev.opencollab.paletter.block.component.BlockTags blockTags) {
                tags.addAll(blockTags.tags());
                continue;
            }
            BlockWire.write(component, ctx, components);
        }
        if (!components.isEmpty()) {
            out.put("components", components.build());
        }
        BlockWire.envelope(ctx, out);
        BlockMenuCategoryCodec.describe(new EncoderOps(ctx, out, dev.opencollab.paletter.block.component.BlockMenuCategory.NAME), block.menuCategory());
        out.put("vanilla_block_data.block_id", blockId);
        if (!block.properties().isEmpty()) {
            out.list("properties");
            for (BlockProperty<?> property : block.properties()) {
                out.element("properties").put("name", property.name()).put("enum", values(property));
            }
        }
        // Without the enabled_states this version's client adds no well-defined states for (reported): the palette's states of
        // the block leave them out too (TraitStates)
        java.util.List<BlockTrait> traits = new java.util.ArrayList<>();
        for (BlockTrait trait : block.traits()) {
            BlockTrait sent = TraitStates.supported(trait, ctx);
            if (sent != null) {
                traits.add(sent);
            }
        }
        if (!traits.isEmpty()) {
            out.list("traits");
            for (BlockTrait trait : traits) {
                TraitWire.write(trait, ctx, out.element("traits"));
            }
        }
        for (CustomBlock.Permutation permutation : block.permutations()) {
            permutationComponents(ctx, out, permutation);
        }
        if (!tags.isEmpty()) {
            out.put("blockTags", Wire.strings(tags));
        }
        return out.build();
    }

    /**
     * One entry of {@code permutations}: its components compiled with each component's own rules; a permutation without
     * components is not sent at all, which takes its condition leaf with it. The condition is sent as BDS sends it
     * ({@link Wire#molang}): {@code true} and a number constant as a Molang number with six decimals, anything else as
     * written. BDS 1.26.36.1 to 1.26.70.26 send {@code "true"} and {@code "1"} as {@code "1.000000"}, {@code "0"} as
     * {@code "0.000000"}; {@code "false"} and the other number shapes are unverified as conditions.
     * <p>
     * {@code minecraft:tags} is the entry's own {@code blockTags}, as at the top level, and an entry with only tags has no
     * {@code components} (BDS 26.70, the probe data/addons/permutation-tags). Tags next to other components were not
     * captured: both keys are written.
     *
     * @param out the block property data
     */
    static void permutationComponents(@NonNull WireContext ctx, @NonNull WireNode out, CustomBlock.@NonNull Permutation p) {
        if (p.components().isEmpty()) {
            return;
        }
        WireNode components = new WireNode();
        java.util.List<String> tags = new java.util.ArrayList<>();
        for (BlockComponent component : WireOnlyWire.rawLast(p.components())) {
            if (component instanceof dev.opencollab.paletter.block.component.BlockTags blockTags) {
                tags.addAll(blockTags.tags());
                continue;
            }
            BlockWire.write(component, ctx, components);
        }
        WireNode entry = out.element("permutations");
        if (!components.isEmpty() || tags.isEmpty()) {
            entry.put("components", components.build());
        }
        if (!tags.isEmpty()) {
            entry.put("blockTags", Wire.strings(tags));
        }
        entry.put("condition", Wire.molang(p.condition()));
    }

    private static Object values(BlockProperty<?> property) {
        return switch (property.type()) {
            // Booleans are a byte list on the wire
            case BOOLEAN -> new org.cloudburstmc.nbt.NbtList<>(NbtType.BYTE, property.values().stream().map(v -> (Byte) dev.opencollab.paletter.internal.block.BlockStates.nbtValue(v)).toList());
            case INTEGER -> new org.cloudburstmc.nbt.NbtList<>(NbtType.INT, property.values().stream().map(Integer.class::cast).toList());
            case STRING -> new org.cloudburstmc.nbt.NbtList<>(NbtType.STRING, property.values().stream().map(String.class::cast).toList());
        };
    }
}
