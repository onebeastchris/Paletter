package dev.opencollab.paletter.internal.component;

import dev.opencollab.paletter.Molang;
import dev.opencollab.paletter.block.component.EmbeddedVisual;
import dev.opencollab.paletter.block.component.Geometry;
import dev.opencollab.paletter.block.component.ItemVisual;
import dev.opencollab.paletter.block.component.MaterialInstances;
import dev.opencollab.paletter.block.component.UvLock;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtMapBuilder;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static dev.opencollab.paletter.internal.component.ComponentIndex.V26_40;
import static dev.opencollab.paletter.internal.component.ComponentIndex.V26_60;
import static dev.opencollab.paletter.internal.component.Condition.since;

/**
 * The hand codecs of geometry and material instances ({@code minecraft:geometry}, {@code material_instances},
 * {@code embedded_visual}, {@code item_visual}), both ways. Each method's Javadoc says why no inferred rule explains its
 * field, what evidence its output rests on, and what decoding gives back. Not API.
 */
public final class VisualCodecs {
    private VisualCodecs() {
    }

    private static final String DEFAULT_CULLING_LAYER = "minecraft:culling_layer.undefined";
    private static final String DEFAULT_CULLING_SHAPE = "minecraft:empty";
    /** BDS sends {@code n_way_visual_rotation} from 1.26.63.1 on. */
    private static final Condition ROTATION = since(V26_60);
    /** The four flags {@code minecraft:geometry} sends as 0 for the current format. */
    private static final List<String> GEOMETRY_FLAGS = List.of("ignoreGeometryForIsSolid", "isV1Fullblock", "needsLegacyTopRotation",
        "useBlockTypeLightAbsorption");

    // ---- geometry ----------------------------------------------------------------------------------------------------

    /**
     * {@code minecraft:geometry}, in the shape every BDS 1.26.63.1 capture shows: the description fields plus four flags
     * BDS always sends as 0 ({@code ignoreGeometryForIsSolid}, {@code isV1Fullblock}, {@code needsLegacyTopRotation},
     * {@code useBlockTypeLightAbsorption}), unset fields as BDS sends them ({@code culling} "", {@code culling_layer}
     * undefined), and the bone visibility of {@link #boneVisibility}.
     * <p>
     * BDS sends {@code n_way_visual_rotation} from 1.26.63.1 on, every axis, "" for an axis not set. The captures of
     * BDS 1.26.36.1 to 1.26.52.3 rejected the base of the component, so their shape is this one without it.
     */
    public static void geometry(@NonNull Ops ops, @Nullable Geometry c, Geometry.@NonNull Builder b) {
        String g = "minecraft:geometry.";
        ops.field(g + "identifier", Codec.STRING, c, Geometry::identifier, b::identifier);
        ops.field(g + "bone_visibility", boneVisibility(Geometry.NAME), c, x -> orEmpty(x.boneVisibility()), v -> b.boneVisibility(v.isEmpty() ? null : v));
        ops.field(g + "culling", Codec.STRING, c, x -> x.culling() == null ? "" : x.culling(), v -> b.culling(v.isEmpty() ? null : v));
        ops.field(g + "culling_layer", Codec.STRING, c, Geometry::cullingLayer, b::cullingLayer);
        ops.field(g + "culling_shape", Codec.STRING, c, x -> cullingShape(x.cullingShape()), v -> b.cullingShape(v.isEmpty() ? DEFAULT_CULLING_SHAPE : v));
        GEOMETRY_FLAGS.forEach(flag -> ops.constant(g + flag, (byte) 0));
        ops.field(g + "uv_lock", uvLock(Geometry.NAME), c, x -> x.uvLock() == null ? new UvLock.Flag(false) : x.uvLock(), b::uvLock);
        ops.when(ROTATION, () -> ops.field(g + "n_way_visual_rotation", ROTATION_CODEC, c,
            x -> x.nWayVisualRotation() == null ? null : new String[] {x.nWayVisualRotation().x(), x.nWayVisualRotation().y(), x.nWayVisualRotation().z()},
            v -> b.nWayVisualRotation(Geometry.NWayVisualRotation.builder().x(v[0]).y(v[1]).z(v[2]).build())));
    }

    /**
     * The geometry of {@code minecraft:embedded_visual}: the shape of {@link #geometry} without its four flags, inline,
     * with {@code n_way_visual_rotation} from BDS 1.26.63.1 on, the {@code uv_lock} of {@link #uvLock} and the bone
     * visibility of {@link #boneVisibility}. The captures of BDS 1.26.36.1 to 1.26.70.26 bear it out.
     */
    public static void embeddedGeometry(@NonNull Ops ops, @Nullable EmbeddedVisual c, EmbeddedVisual.@NonNull Builder b) {
        String g = "minecraft:embedded_visual.geometry.";
        ops.object(c, EmbeddedVisual::geometry, b::geometry, (o, geometry) -> {
            EmbeddedVisual.VisualGeometry.Builder gb = EmbeddedVisual.VisualGeometry.builder();
            o.field(g + "identifier", Codec.STRING, geometry, EmbeddedVisual.VisualGeometry::identifier, gb::identifier);
            o.field(g + "bone_visibility", boneVisibility(EmbeddedVisual.NAME), geometry, x -> orEmpty(x.boneVisibility()), gb::boneVisibility);
            o.field(g + "culling", Codec.STRING, geometry, x -> x.culling() == null ? "" : x.culling(), v -> gb.culling(v.isEmpty() ? null : v));
            o.field(g + "culling_layer", Codec.STRING, geometry, x -> x.cullingLayer() == null ? DEFAULT_CULLING_LAYER : x.cullingLayer(), gb::cullingLayer);
            o.field(g + "culling_shape", Codec.STRING, geometry, x -> cullingShape(x.cullingShape()), v -> gb.cullingShape(v.isEmpty() ? null : v));
            o.field(g + "uv_lock", uvLock(EmbeddedVisual.NAME), geometry, x -> x.uvLock() == null ? new UvLock.Flag(false) : x.uvLock(), gb::uvLock);
            o.when(ROTATION, () -> o.field(g + "n_way_visual_rotation", ROTATION_CODEC, geometry,
                x -> x.nWayVisualRotation() == null ? null : new String[] {x.nWayVisualRotation().x(), x.nWayVisualRotation().y(), x.nWayVisualRotation().z()},
                v -> gb.nWayVisualRotation(EmbeddedVisual.NWayVisualRotation.builder().x(v[0]).y(v[1]).z(v[2]).build())));
            return o.build(geometry, gb::build);
        });
    }

    /**
     * {@code item_visual.geometry.bone_visibility}: the bone visibility every geometry sends ({@link #boneVisibility}), which
     * no rule over the JSON value fits (BDS parses the expression); the other geometry fields of {@code item_visual} have
     * inferred rules.
     */
    public static void itemVisualBoneVisibility(@NonNull Ops ops, ItemVisual.@Nullable VisualGeometry c, ItemVisual.VisualGeometry.@NonNull Builder b) {
        ops.field("minecraft:item_visual.geometryDescription.bone_visibility", boneVisibility(ItemVisual.NAME), c, x -> orEmpty(x.boneVisibility()),
            b::boneVisibility);
    }

    /**
     * {@code geometry.uv_lock} of {@code minecraft:item_visual}: the value {@code minecraft:geometry} sends for its
     * {@code uv_lock}. The bones are sent in the order of {@link Wire#byNameHash}, which depends on the hash of each name: a
     * rule fitted to the captured names would only order those. The captures of BDS 1.26.36.1 to 1.26.70.26 send
     * {@code true} as 1, a list as its bones, and take both for the full block geometry too.
     */
    public static void itemVisualUvLock(@NonNull Ops ops, ItemVisual.@Nullable VisualGeometry c, ItemVisual.VisualGeometry.@NonNull Builder b) {
        ops.field("minecraft:item_visual.geometryDescription.uv_lock", uvLock(ItemVisual.NAME), c, x -> x.uvLock() == null ? new UvLock.Flag(false) : x.uvLock(), b::uvLock);
    }

    private static <V> Map<String, V> orEmpty(@Nullable Map<String, V> map) {
        return map == null ? Map.of() : map;
    }

    /** BDS sends the default culling shape as an empty string. */
    private static String cullingShape(@Nullable String shape) {
        return shape == null || shape.equals(DEFAULT_CULLING_SHAPE) ? "" : shape;
    }

    /** {@code n_way_visual_rotation}: every axis, "" for an axis not set. */
    private static final Codec<String[]> ROTATION_CODEC = Codec.of(
        v -> NbtMap.builder().putString("x", v[0] == null ? "" : v[0]).putString("y", v[1] == null ? "" : v[1]).putString("z", v[2] == null ? "" : v[2]).build(),
        nbt -> nbt instanceof NbtMap m ? new String[] {axis(m, "x"), axis(m, "y"), axis(m, "z")} : null);

    private static @Nullable String axis(NbtMap m, String key) {
        String value = m.getString(key, "");
        return value.isEmpty() ? null : value;
    }

    /**
     * The most {@code uv_lock} bones of a geometry: the BDS of Bedrock 26.60 rejects the whole block above it, counting
     * duplicates. Only that build was tried, so the limit is a palette's, not the component's: a palette leaves a longer list
     * out ({@code uv_lock} unset) with a report warning, instead of the block refusing to build.
     */
    static final int MAX_UV_LOCK_BONES = 64;

    /**
     * {@code uv_lock} as BDS sends it for every geometry ({@code minecraft:geometry} and the geometry of {@code item_visual}
     * and {@code embedded_visual}, BDS 1.26.36.1 to 1.26.70.26): a byte for the boolean form, 0 when it is not set; for the
     * list form the bones as strings in {@link Wire#byNameHash BDS's order}, an empty list without element type. Decoding
     * gives the flag or the bones in that order. A list past {@link #MAX_UV_LOCK_BONES} is left out with a report, as unset.
     */
    private static Codec<UvLock> uvLock(String component) {
        return Codec.resolved(ops -> Codec.of(v -> uvLockValue(limitBones(ops.ctx(), component, v)), nbt -> switch (nbt) {
            case Number n -> new UvLock.Flag(n.byteValue() != 0);
            case List<?> l when l.stream().allMatch(String.class::isInstance) -> new UvLock.Bones(l.stream().map(String.class::cast).toList());
            default -> null;
        }));
    }

    /** The {@code uv_lock} a palette sends: a bone list longer than {@link #MAX_UV_LOCK_BONES} is left out and reported. */
    private static @Nullable UvLock limitBones(@NonNull WireContext ctx, @NonNull String component, @Nullable UvLock uvLock) {
        if (uvLock instanceof UvLock.Bones bones && bones.value().size() > MAX_UV_LOCK_BONES) {
            ctx.drop(component, "uv_lock lists " + bones.value().size() + " bones, more than the " + MAX_UV_LOCK_BONES
                + " BDS 26.60 allows (it rejects the block)");
            return null;
        }
        return uvLock;
    }

    private static @NonNull Object uvLockValue(@Nullable UvLock uvLock) {
        return switch (uvLock) {
            case null -> Wire.bool(false);
            case UvLock.Flag flag -> Wire.bool(flag.value());
            case UvLock.Bones bones -> Wire.strings(Wire.byNameHash(bones.value()));
            default -> throw new IllegalArgumentException(uvLock.toString());
        };
    }

    /**
     * {@code bone_visibility} as BDS sends it for the geometry of {@code minecraft:geometry}, {@code embedded_visual} and
     * {@code item_visual} alike: per bone a Molang expression, which BDS parses. The map of the API holds text: the
     * expression as the add-on JSON has it, {@code "true"} or {@code "false"} for a JSON boolean. The captures of BDS
     * 1.26.36.1 to 1.26.70.26, with a geometry other than {@code minecraft:geometry.full_block} (BDS refuses an entry
     * for that one, and so does the API; a bone the geometry does not have is taken), show the same in every build:
     * <ul>
     *     <li>A number is sent as the float it is, in six decimals: {@code "1"}, {@code "1.0"}, {@code " 1 "} and
     *     {@code "1."} as {@code "1.000000"}, {@code ".5"} as {@code "0.500000"}, {@code "1e3"} as {@code "1000.000000"},
     *     {@code "16777217"} as {@code "16777216.000000"}, {@code "0.0078125"} as {@code "0.007812"}, {@code "-0"} as
     *     {@code "-0.000000"} ({@link Wire#molangNumber}).</li>
     *     <li>{@code "true"} is {@code "1.000000"} and {@code "false"} is {@code "0.000000"}. That is what BDS sends for
     *     the text in every build and for the JSON boolean from 1.26.63.1 on; the older builds refuse the JSON boolean
     *     ("expected an object"), so there the text is what an add-on can write.</li>
     *     <li>An expression with a query is sent as written ({@code "q.block_state('a:b')"},
     *     {@code "!q.block_state('a:b')"}, {@code "query.block_state('a:b')"}).</li>
     *     <li>Any other expression BDS computes where it can ({@code "1 + 1"} is {@code "2.000000"}: a capture that is
     *     not kept, see {@code mapValues} of {@code fixtures.json}) and sends as written where it cannot ({@code "+1"},
     *     with an error in its log). Paletter does not compute Molang: it sends the text as written, with a warning.</li>
     * </ul>
     * BDS 1.26.36.1 sends each entry as a compound {@code {expression, version}}; 1.26.45.1 and later send the expression as
     * a string. The version of the compound is the {@code molangVersion} BDS sends for every block, for an expression
     * without a version and for a number or a boolean (the captures have those with version 1 only); another expression
     * with a version (the JSON object {@code {expression, version}}, {@link Molang#of(String, int)}) keeps it. BDS logs "Bad expression" for a version
     * below 0 or past the newest Molang version ({@code -1} and 14 to 100 in every captured build, where 13 is the newest)
     * and sends it all the same; so does Paletter, with a warning.
     * <p>
     * Decoding gives a constant as its normalised number ({@code "1.000000"}, which encodes alike), and an expression with the
     * block's version as one without a version.
     */
    private static Codec<Map<String, Molang>> boneVisibility(String component) {
        return Codec.resolved(ops -> {
            WireContext ctx = ops.ctx();
            boolean compound = Condition.until(V26_40).test(ops);
            short blockVersion = 0;
            if (compound) {
                WireNode envelope = new WireNode();
                BlockWire.envelope(ctx, envelope);
                blockVersion = (short) envelope.build().getInt("molangVersion");
            }
            short block = blockVersion;
            return Codec.of(bones -> encodeBones(ops, component, bones, compound, block), nbt -> {
                if (!(nbt instanceof NbtMap map)) {
                    return null;
                }
                Map<String, Molang> bones = new LinkedHashMap<>();
                map.forEach((bone, value) -> {
                    if (value instanceof String s) {
                        bones.put(bone, Molang.of(s));
                    } else if (value instanceof NbtMap m) {
                        short version = m.getShort("version");
                        bones.put(bone, version == block ? Molang.of(m.getString("expression")) : Molang.of(m.getString("expression"), version));
                    }
                });
                return bones.size() == map.size() ? bones : null;
            });
        });
    }

    /** A query in a Molang expression: BDS sends an expression that has one as written. */
    static final Pattern MOLANG_QUERY = Pattern.compile("(?<![A-Za-z0-9_.])(q|query)\\.[a-z_]");

    private static NbtMap encodeBones(Ops ops, String component, Map<String, Molang> bones, boolean compound, short blockVersion) {
        WireContext ctx = ops.ctx();
        NbtMapBuilder visibility = NbtMap.builder();
        for (Map.Entry<String, Molang> bone : bones.entrySet()) {
            String value = bone.getValue().expression();
            Integer written = bone.getValue().version();
            if (!ops.decoding() && written != null && (written < 0 || written > ComponentIndex.molangVersion(null))) {
                ctx.changed(component, "bone_visibility " + bone.getKey() + ": version " + written + " is outside 0 to "
                    + ComponentIndex.molangVersion(null) + ", for which BDS logs a bad expression; sent as written, as BDS does");
            }
            String constant = value.equals("true") ? "1.000000" : value.equals("false") ? "0.000000" : Wire.molangNumber(value);
            String expression = constant;
            if (expression == null) {
                expression = value;
                if (!ops.decoding() && !MOLANG_QUERY.matcher(value).find()) {
                    ctx.changed(component, "bone_visibility " + bone.getKey() + ": " + value + " is sent as written; BDS computes an "
                        + "expression without a query where it can, which Paletter does not");
                }
            }
            if (compound) {
                short version = constant != null || written == null ? blockVersion : written.shortValue();
                visibility.putCompound(bone.getKey(), NbtMap.builder().putString("expression", expression).putShort("version", version).build());
            } else {
                visibility.putString(bone.getKey(), expression);
            }
        }
        return visibility.build();
    }

    // ---- material_instances ------------------------------------------------------------------------------------------

    // The bits of a material instance's packed_bools, in the order of Mojang's BlockMaterialInstancePackedBools
    // (names from LeviLamina's headers; BDS 1.26.63.1 reads and writes the low five bits).

    /** {@code mFaceDimming}: JSON {@code face_dimming}, set by default. */
    static final int FACE_DIMMING_BIT = 1;
    /** {@code mRandomizeUVRotation}: JSON {@code isotropic}. */
    static final int RANDOMIZE_UV_ROTATION_BIT = 1 << 1;
    /**
     * {@code mSupportsTextureVariations}. BDS sets it on every material instance of a block whose JSON
     * {@code format_version} is 1.21.110 or newer, and clears it below. The BDS 1.26.63.1 binary does this in
     * {@code handleVersionBasedInitialization} of {@code BlockMaterialInstancesDescription}, {@code BlockItemVisualDescription}
     * and {@code BlockEmbeddedVisualDescription}, by comparing the format version with a static 1.21.110. The captures of
     * BDS 1.26.36.1 to 1.26.63.1 agree, and there the bit does not depend on the texture, the render method or the face.
     * Paletter models current-format blocks, so it is always set.
     */
    static final int SUPPORTS_TEXTURE_VARIATIONS_BIT = 1 << 2;
    /** {@code mAlphaMaskedTint}: JSON {@code alpha_masked_tint}. */
    static final int ALPHA_MASKED_TINT_BIT = 1 << 3;
    /** {@code mDithering}: BDS never sends it (it rejects or ignores JSON {@code dithering}), so Paletter does not either. */
    static final int DITHERING_BIT = 1 << 4;

    /**
     * {@code minecraft:material_instances}: face aliases to {@code mappings}, faces to {@code materials}, face dimming,
     * isotropic and alpha_masked_tint packed into {@code packed_bools} (bits 0, 1 and 3; bit 2,
     * {@link #SUPPORTS_TEXTURE_VARIATIONS_BIT}, always set), defaults as BDS sends them. The flags share one byte, so each
     * field's value table only fits with the others at their default, and the faces and aliases of one JSON object split
     * into two compounds: the rules inferred per field describe neither.
     */
    public static void materialInstances(@NonNull Ops ops, @Nullable MaterialInstances c, MaterialInstances.@NonNull Builder b) {
        ops.field("minecraft:material_instances", MATERIALS, c, x -> x, m -> copy(m, b));
    }

    /**
     * {@code minecraft:item_visual}'s material instances, sent as {@code materialInstancesDescription} in the
     * {@code minecraft:material_instances} shape (see {@link #materialInstances}).
     */
    public static void materialInstancesPacked(@NonNull Ops ops, @Nullable ItemVisual c, ItemVisual.@NonNull Builder b) {
        ops.field("minecraft:item_visual.materialInstancesDescription", MATERIALS, c, ItemVisual::materialInstances, b::materialInstances);
    }

    /**
     * {@code minecraft:embedded_visual}'s material instances: a whole {@code minecraft:material_instances} object, inline
     * per face with its flags as bytes, aliases not sent. Setting it also fills in the sibling geometry's defaults, so
     * correlating one field at a time cannot separate the two. The captures of BDS 1.26.36.1 to 1.26.70.26 bear out three
     * accepted variants, none of which sets {@code alpha_masked_tint}: it is sent as 0, and a caller who sets it is told
     * (unverified until a capture shows what BDS sends).
     */
    public static void materialInstancesInline(@NonNull Ops ops, @Nullable EmbeddedVisual c, EmbeddedVisual.@NonNull Builder b) {
        if (!ops.decoding()) {
            faces(c.materialInstances()).forEach((face, instance) -> {
                if (instance.alphaMaskedTint()) {
                    ops.ctx().changed(EmbeddedVisual.NAME, "material instance " + face + " alpha_masked_tint is sent as 0; no capture shows BDS sending it");
                }
            });
        }
        ops.field("minecraft:embedded_visual.material_instances", INLINE, c, EmbeddedVisual::materialInstances, b::materialInstances);
    }

    private static void copy(MaterialInstances m, MaterialInstances.Builder b) {
        b.all(m.all()).down(m.down()).east(m.east()).north(m.north()).south(m.south()).up(m.up()).west(m.west()).instances(m.instances());
    }

    /** The faces of the fixed names, as {@link #entries} names them. */
    private static final List<String> FACES = List.of("*", "down", "east", "north", "south", "up", "west");

    private static Map<String, MaterialInstances.InstanceOrAlias> entries(MaterialInstances c) {
        Map<String, MaterialInstances.InstanceOrAlias> entries = new LinkedHashMap<>();
        MaterialInstances.InstanceOrAlias[] fixed = {c.all(), c.down(), c.east(), c.north(), c.south(), c.up(), c.west()};
        for (int i = 0; i < FACES.size(); i++) {
            if (fixed[i] != null) {
                entries.put(FACES.get(i), fixed[i]);
            }
        }
        entries.putAll(c.instances());
        return entries;
    }

    private static Map<String, MaterialInstances.Instance> faces(MaterialInstances c) {
        Map<String, MaterialInstances.Instance> faces = new LinkedHashMap<>();
        entries(c).forEach((face, value) -> {
            if (value instanceof MaterialInstances.InstanceOrAlias.Define define) {
                faces.put(face, define.value());
            }
        });
        return faces;
    }

    /** The material instances of the entries, the fixed faces through their builder fields. */
    private static MaterialInstances of(Map<String, MaterialInstances.InstanceOrAlias> entries) {
        MaterialInstances.Builder b = MaterialInstances.builder();
        Map<String, MaterialInstances.InstanceOrAlias> others = new LinkedHashMap<>();
        entries.forEach((face, value) -> {
            switch (face) {
                case "*" -> b.all(value);
                case "down" -> b.down(value);
                case "east" -> b.east(value);
                case "north" -> b.north(value);
                case "south" -> b.south(value);
                case "up" -> b.up(value);
                case "west" -> b.west(value);
                default -> others.put(face, value);
            }
        });
        return b.instances(others).build();
    }

    /** {@code {mappings: {face: {value}}, materials: {face: {..., packed_bools}}}} with the {@code packed_bools} bits above. */
    static final Codec<MaterialInstances> MATERIALS = Codec.of(c -> {
        NbtMapBuilder mappings = NbtMap.builder();
        NbtMapBuilder materials = NbtMap.builder();
        entries(c).forEach((face, value) -> {
            switch (value) {
                case MaterialInstances.InstanceOrAlias.Alias alias -> mappings.putCompound(face, NbtMap.builder().putString("value", alias.value()).build());
                case MaterialInstances.InstanceOrAlias.Define define -> {
                    MaterialInstances.Instance instance = define.value();
                    int packed = SUPPORTS_TEXTURE_VARIATIONS_BIT
                        | (instance.faceDimming() == null || instance.faceDimming() ? FACE_DIMMING_BIT : 0)
                        | (instance.isotropic() ? RANDOMIZE_UV_ROTATION_BIT : 0)
                        | (instance.alphaMaskedTint() ? ALPHA_MASKED_TINT_BIT : 0);
                    materials.putCompound(face, NbtMap.builder()
                        .putFloat("ambient_occlusion", instance.ambientOcclusion() == null ? 1f : instance.ambientOcclusion())
                        .putByte("packed_bools", (byte) packed)
                        .putString("render_method", instance.renderMethod() == null ? "opaque" : instance.renderMethod().value())
                        .putString("texture", instance.texture() == null ? "" : instance.texture())
                        .putString("tint_method", instance.tintMethod() == null ? "none" : instance.tintMethod())
                        .build());
                }
                default -> throw new IllegalArgumentException(value.toString());
            }
        });
        return NbtMap.builder().putCompound("mappings", mappings.build()).putCompound("materials", materials.build()).build();
    }, nbt -> {
        if (!(nbt instanceof NbtMap m)) {
            return null;
        }
        Map<String, MaterialInstances.InstanceOrAlias> entries = new LinkedHashMap<>();
        m.getCompound("mappings").forEach((face, value) -> entries.put(face,
            new MaterialInstances.InstanceOrAlias.Alias(((NbtMap) value).getString("value"))));
        m.getCompound("materials").forEach((face, value) -> {
            NbtMap material = (NbtMap) value;
            int packed = material.getByte("packed_bools");
            entries.put(face, new MaterialInstances.InstanceOrAlias.Define(instance(material,
                (packed & FACE_DIMMING_BIT) != 0, (packed & RANDOMIZE_UV_ROTATION_BIT) != 0,
                (packed & ALPHA_MASKED_TINT_BIT) != 0)));
        });
        return of(entries);
    });

    /** Inline per face, flags as bytes ({@link #materialInstancesInline}). */
    static final Codec<MaterialInstances> INLINE = Codec.of(c -> {
        NbtMapBuilder faces = NbtMap.builder();
        faces(c).forEach((face, instance) -> faces.putCompound(face, NbtMap.builder()
            .putString("texture", instance.texture() == null ? "" : instance.texture())
            .putString("render_method", instance.renderMethod() == null ? "opaque" : instance.renderMethod().value())
            .putString("tint_method", instance.tintMethod() == null ? "none" : instance.tintMethod())
            .putFloat("ambient_occlusion", instance.ambientOcclusion() == null ? 1f : instance.ambientOcclusion())
            .putByte("face_dimming", Wire.bool(instance.faceDimming() == null || instance.faceDimming()))
            .putByte("isotropic", Wire.bool(instance.isotropic()))
            .putByte("alpha_masked_tint", (byte) 0)
            .build()));
        return faces.build();
    }, nbt -> {
        if (!(nbt instanceof NbtMap m)) {
            return null;
        }
        Map<String, MaterialInstances.InstanceOrAlias> entries = new LinkedHashMap<>();
        m.forEach((face, value) -> {
            NbtMap material = (NbtMap) value;
            entries.put(face, new MaterialInstances.InstanceOrAlias.Define(instance(material, material.getByte("face_dimming") != 0,
                material.getByte("isotropic") != 0, false)));
        });
        return of(entries);
    });

    private static MaterialInstances.Instance instance(NbtMap material, boolean faceDimming, boolean isotropic, boolean alphaMaskedTint) {
        return MaterialInstances.Instance.builder()
            .ambientOcclusion(material.getFloat("ambient_occlusion"))
            .faceDimming(faceDimming)
            .isotropic(isotropic)
            .alphaMaskedTint(alphaMaskedTint)
            .renderMethod(MaterialInstances.RenderMethod.of(material.getString("render_method")))
            .texture(material.getString("texture"))
            .tintMethod(material.getString("tint_method"))
            .build();
    }
}
