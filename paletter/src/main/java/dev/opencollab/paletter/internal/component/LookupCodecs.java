package dev.opencollab.paletter.internal.component;

import dev.opencollab.paletter.block.component.PlacementFilter;
import dev.opencollab.paletter.block.component.SelectionBox;
import dev.opencollab.paletter.item.component.BlockPlacer;
import dev.opencollab.paletter.item.component.ColorValue;
import dev.opencollab.paletter.item.component.Dyeable;
import dev.opencollab.paletter.item.component.Food;
import dev.opencollab.paletter.item.component.HoverTextColor;
import dev.opencollab.paletter.item.component.Icon;
import dev.opencollab.paletter.item.component.Shooter;
import dev.opencollab.paletter.item.component.UseAnimation;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtMapBuilder;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The small hand codecs: a lookup or a default per field that no rule inferred from the captures explains, both ways.
 * Each method's Javadoc says why no inferred rule explains its field, what evidence its output rests on, and what
 * decoding gives back. Not API.
 */
public final class LookupCodecs {
    private LookupCodecs() {
    }

    /**
     * Animation name -> {@code item_properties.use_animation}, hand-entered; every entry is captured (HandTransformsTest holds it
     * to the inference's table).
     */
    static final Map<String, Integer> USE_ANIMATIONS = Map.of("none", 0, "eat", 1, "drink", 2, "block", 3, "bow", 4,
        "camera", 5, "spear", 6, "crossbow", 9, "spyglass", 10, "brush", 12);

    /**
     * {@code minecraft:use_animation}: the component keeps the name, {@code item_properties.use_animation} numbers it
     * ({@link #USE_ANIMATIONS}: every name of BDS's schema enum is captured, from 1.26.36.1 to 1.26.70.26); unknown names are 0.
     * Decoding gives the name, which gives the number back.
     */
    public static void useAnimationId(@NonNull Ops ops, @Nullable UseAnimation c, UseAnimation.@NonNull Builder b) {
        ops.field("minecraft:use_animation.value", Codec.STRING, c, x -> java.util.Objects.toString(x.value(), "none"),
            v -> b.value(UseAnimation.Value.of(v)));
        ops.field("item_properties.use_animation", Codec.<String>of(v -> USE_ANIMATIONS.getOrDefault(v, 0), n -> null), c,
            x -> java.util.Objects.toString(x.value(), "none"));
    }

    /**
     * Color name -> formatting code of {@code item_properties.hover_text_color}: Bedrock's color table, hand-entered. The
     * captures have only the names of the accepted {@code hover_text_color} variants; HandTransformsTest lists every other
     * entry as unverified.
     */
    static final Map<String, Character> FORMATTING = new LinkedHashMap<>();

    static {
        String[] names = {"black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple", "gold", "gray", "dark_gray",
            "blue", "green", "aqua", "red", "light_purple", "yellow", "white", "minecoin_gold", "material_quartz", "material_iron",
            "material_netherite", "material_redstone", "material_copper", "material_gold", "material_emerald", "material_diamond",
            "material_lapis", "material_amethyst", "material_resin"};
        String codes = "0123456789abcdefghijmnpqstuv";
        for (int i = 0; i < names.length; i++) {
            FORMATTING.put(names[i], codes.charAt(i));
        }
    }

    /**
     * {@code minecraft:hover_text_color}: the component keeps the color name, {@code item_properties.hover_text_color}
     * gets its formatting code ({@code red} -> {@code §c}); unknown names only in the component, and with no value BDS
     * sends the component with an empty value. The docs give no enum for the field, so the captured names make no table
     * that covers the others: the codes are Bedrock's text color table ({@link #FORMATTING}). Decoding gives the name,
     * which gives the code back.
     */
    public static void formattingCode(@NonNull Ops ops, @Nullable HoverTextColor c, HoverTextColor.@NonNull Builder b) {
        ops.field("minecraft:hover_text_color.value", Codec.STRING, c, x -> x.value() == null ? "" : x.value(), v -> b.value(v.isEmpty() ? null : v));
        ops.field("item_properties.hover_text_color", FORMATTING_CODE, c, HoverTextColor::value);
    }

    /** A color's formatting code ({@code §} and its character); a color without one has no leaf. Encode only. */
    private static final Codec<String> FORMATTING_CODE = Codec.of(value -> {
        Character code = FORMATTING.get(value.toLowerCase(java.util.Locale.ROOT));
        return code == null ? null : "§" + code;
    }, n -> null);

    /**
     * {@code minecraft:icon}: only {@code item_properties.minecraft:icon} as {@code {textures: {default: <texture>}}}; the
     * string form is the default texture. The captures vary the textures map only as {@code {}}, and the documented
     * {@code texture} field is unknown to BDS, so only the string form has an inferred rule. Decoding gives the textures
     * map, the string form included as {@code default}.
     */
    public static void iconTextures(@NonNull Ops ops, @Nullable Icon c, Icon.@NonNull Builder b) {
        ops.field("item_properties.minecraft:icon.textures", TEXTURES, c, x -> {
            Map<String, String> textures = new LinkedHashMap<>(x.textures() == null ? Map.of() : x.textures());
            if (x.texture() != null) {
                textures.put("default", x.texture());
            }
            return textures;
        }, b::textures);
    }

    private static final Codec<Map<String, String>> TEXTURES = Codec.of(textures -> {
        NbtMapBuilder map = NbtMap.builder();
        textures.forEach(map::putString);
        return map.build();
    }, nbt -> {
        if (!(nbt instanceof NbtMap map) || !map.values().stream().allMatch(String.class::isInstance)) {
            return null;
        }
        Map<String, String> textures = new LinkedHashMap<>();
        map.forEach((k, v) -> textures.put(k, (String) v));
        return textures;
    });

    /**
     * {@code minecraft:dyeable} default_color: six hex digits or exactly [r, g, b] to a list of three ints, white by
     * default. BDS 1.26.x rejects the whole item for any other form ("a hex value with 6 characters"; the captured
     * {@code []}, {@code [3]} and {@code [3, 7]}), so those are reported and the field is left out rather than sent as a
     * derived color. Channels outside 0-255 are clamped, as captured ({@code [-90, 450, 720]}). Three or eight hex digits
     * are uncaptured; they are treated as rejected, like BDS's message says. Decoding gives the channels (a hex color
     * encodes as the same channels).
     */
    public static void rgbColor(@NonNull Ops ops, @Nullable Dyeable c, Dyeable.@NonNull Builder b) {
        ops.field("minecraft:dyeable.default_color", Codec.INTS, c, x -> channels(ops.ctx(), x.defaultColor()), v -> b.defaultColor(new ColorValue.Channels(v)));
    }

    private static @Nullable List<Integer> channels(WireContext ctx, @Nullable ColorValue color) {
        return switch (color) {
            case null -> List.of(255, 255, 255);
            case ColorValue.Hex hex -> {
                String digits = hex.value().startsWith("#") ? hex.value().substring(1) : hex.value();
                if (!digits.matches("[0-9a-fA-F]{6}")) {
                    ctx.drop(Dyeable.NAME, "default_color " + hex.value() + " is not a hex color of 6 digits");
                    yield null;
                }
                int value = Integer.parseInt(digits, 16);
                yield List.of((value >> 16) & 0xff, (value >> 8) & 0xff, value & 0xff);
            }
            case ColorValue.Channels channels -> {
                if (channels.value().size() != 3) {
                    ctx.drop(Dyeable.NAME, "default_color " + channels.value() + " does not have exactly 3 channels");
                    yield null;
                }
                yield channels.value().stream().map(v -> Math.max(0, Math.min(255, v))).toList();
            }
            default -> throw new IllegalArgumentException(color.toString());
        };
    }

    /**
     * {@code food.using_converts_to}: {@code {name}} with the name as written (BDS 1.26.36.1 to 1.26.70.26 neither namespace it
     * nor check it against the registry: {@code "bowl"} and {@code "minecraft:paletter_unknown"} are sent as given), {@code {}}
     * for an empty name or none. The add-on JSON's object form {@code {"name": X}} is the same value X.
     */
    public static void usingConvertsTo(@NonNull Ops ops, @Nullable Food c, Food.@NonNull Builder b) {
        ops.field("minecraft:food.using_converts_to", NAME_OR_EMPTY, c, x -> x.usingConvertsTo() == null ? "" : x.usingConvertsTo(),
            v -> b.usingConvertsTo(v.isEmpty() ? null : v));
    }

    /** {@code {name}}, or {@code {}} for an empty name. */
    private static final Codec<String> NAME_OR_EMPTY = Codec.of(
        name -> name.isEmpty() ? NbtMap.EMPTY : NbtMap.builder().putString("name", name).build(),
        nbt -> nbt instanceof NbtMap m ? m.getString("name", "") : null);

    /**
     * {@code shooter.ammunition[].item}: an item descriptor: {@code {name}} for an item the registry knows, {@code {}} for any
     * other descriptor (the captures send {@code "item": {}} and objects without a {@code name} as {@code {}}, where the
     * inferred identity of {@code item.name} would leave the compound out). BDS's schema requires the item, so every entry
     * has one. {@code {}} does not decode (the item is gone).
     */
    public static void ammunitionItemDescriptor(@NonNull Ops ops, Shooter.@Nullable Ammunition c, Shooter.Ammunition.@NonNull Builder b) {
        ops.field("item", NAME_OR_EMPTY, c, x -> {
            if (!ops.ctx().registry().itemExists(x.item())) {
                ops.ctx().drop(Shooter.NAME, "ammunition[].item " + x.item() + " is not an item");
                return "";
            }
            return Wire.namespaced(x.item());
        }, v -> {
            if (!v.isEmpty()) {
                b.item(v);
            }
        });
    }

    /**
     * {@code block_placer.block}: the block's name (a name without namespace gets {@code minecraft:}, as BDS 1.26.x sends
     * {@code "dirt"}), or an empty string for a vanilla block this version does not have, which does not decode.
     * BDS resolves the name against its block registry: the captures of 1.26.45.1 and 1.26.52.3 send
     * {@code minecraft:ice_crystal} and {@code minecraft:icicle} as {@code ""}, that of 1.26.63.1 as named, so the leaf
     * depends on the version's blocks, not on the JSON value. A name of another namespace is a custom block, which may be
     * registered after the item, so it is sent as it is.
     */
    public static void blockName(@NonNull Ops ops, @Nullable BlockPlacer c, BlockPlacer.@NonNull Builder b) {
        ops.field("minecraft:block_placer.block", Codec.STRING, c, x -> {
            String block = x.block();
            boolean vanilla = block.indexOf(':') < 0 || block.startsWith("minecraft:");
            if (vanilla && ops.ctx().registry().blockStates(block) == null) {
                ops.ctx().changed(BlockPlacer.NAME, "block " + block + " is not a block of this version; sent as an empty name, like BDS");
                return "";
            }
            return vanilla ? Wire.namespaced(block) : block;
        }, v -> {
            if (!v.isEmpty()) {
                b.block(v);
            }
        });
    }

    /**
     * {@code block_placer.replace_block_item}: BDS takes it only for the block that has the item's own identifier. For
     * any other block it logs "Item identifier ... does not match the block identifier ... Cannot replace the block item"
     * and sends {@code replaceBlockItem} 0, so the leaf follows two fields and the item's identifier, which no rule over
     * the field's value fits. The captures of BDS 1.26.36.1 to 1.26.70.26 send 1 for {@code true} with a block of the
     * item's identifier and 0 for {@code true} with {@code minecraft:dirt}. Decoding gives what was sent.
     */
    public static void replaceBlockItem(@NonNull Ops ops, @Nullable BlockPlacer c, BlockPlacer.@NonNull Builder b) {
        ops.field("minecraft:block_placer.replaceBlockItem", Codec.BOOL, c, x -> {
            boolean ownBlock = x.block() != null && Wire.namespaced(x.block()).equals(ops.ctx().subject());
            if (x.replaceBlockItem() && !ownBlock) {
                ops.ctx().changed(BlockPlacer.NAME, "replace_block_item needs the block to have the item's identifier, not " + x.block()
                    + "; sent as false, like BDS");
            }
            return x.replaceBlockItem() && ownBlock;
        }, b::replaceBlockItem);
    }

    /**
     * {@code minecraft:selection_box}: {@code enabled} and the box as origin/size in JSON units, always all three, each from
     * its field (the false form keeps the full cube; {@code enabled(false)} with a box sends both). BDS validates the box
     * against the block bounds and rejected every origin variant of the captures, so {@code origin} has no inferred rule.
     * Decoding gives each field back.
     */
    public static void selectionBox(@NonNull Ops ops, @Nullable SelectionBox c, SelectionBox.@NonNull Builder b) {
        ops.field("minecraft:selection_box.enabled", Codec.BOOL, c, SelectionBox::enabled, b::enabled);
        ops.field("minecraft:selection_box.origin", Codec.VEC3, c, SelectionBox::origin, b::origin);
        ops.field("minecraft:selection_box.size", Codec.VEC3, c, SelectionBox::size, b::size);
    }

    /**
     * Placement filter descriptors send their states as a list of {@code {state, type, value}}, only when there are any, in
     * the order given. BDS 1.26.36.1 to 1.26.70.26 send a string as type 1 with the string ({@code pillar_axis "x"},
     * {@code open_bit "true"}), and an int as type 2 with the int; a boolean is an int too (type 2, 1 or 0), whatever the
     * named block's states are. Decoding gives a boolean back as its int, which encodes alike.
     */
    public static void blockDescriptorStates(@NonNull Ops ops, PlacementFilter.@Nullable BlockFilter c, PlacementFilter.BlockFilter.@NonNull Builder b) {
        Map<String, Object> states = new LinkedHashMap<>();
        if (ops.decoding() || !c.states().isEmpty()) {
            ops.list("states", c, x -> x.states().entrySet().stream().toList(), entries -> b.states(states), (e, entry) -> {
                String[] state = {null};
                Object[] value = {null};
                e.field("state", Codec.STRING, entry, Map.Entry::getKey, v -> state[0] = v);
                e.field("type", Codec.INT, entry, x -> x.getValue() instanceof String ? 1 : 2, v -> { });
                e.field("value", STATE_VALUE, entry, Map.Entry::getValue, v -> value[0] = v);
                if (e.decoding() && state[0] != null && value[0] != null) {
                    states.put(state[0], value[0]);
                }
                return e.build(entry, () -> Map.entry(state[0], value[0]));
            });
        }
    }

    /** A state value: a string as itself, an int as itself, a boolean as 1 or 0. */
    private static final Codec<Object> STATE_VALUE = Codec.of(
        v -> v instanceof String s ? s : v instanceof Boolean flag ? (flag ? 1 : 0) : v,
        nbt -> nbt instanceof String || nbt instanceof Integer ? nbt : null);
}
