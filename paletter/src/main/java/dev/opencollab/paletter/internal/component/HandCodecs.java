package dev.opencollab.paletter.internal.component;

import dev.opencollab.paletter.Molang;
import dev.opencollab.paletter.block.component.CollisionBox;
import dev.opencollab.paletter.block.component.DestructibleByMining;
import dev.opencollab.paletter.item.component.ItemsOrTags;
import dev.opencollab.paletter.item.component.RepairAmount;
import dev.opencollab.paletter.item.component.Repairable;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.nbt.NbtMap;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static dev.opencollab.paletter.internal.component.ComponentIndex.V26_40;
import static dev.opencollab.paletter.internal.component.ComponentIndex.V26_60;
import static dev.opencollab.paletter.internal.component.ComponentIndex.V26_70;
import static dev.opencollab.paletter.internal.component.Condition.experiment;
import static dev.opencollab.paletter.internal.component.Condition.since;
import static dev.opencollab.paletter.internal.component.Condition.until;

/**
 * The hand codecs: the fields no rule inferred from the BDS captures explains, whose logic is not per field, written both
 * ways in one method each ({@code name(Ops ops, C c, C.Builder b)}, called by the generated codecs by name, as the tools'
 * {@code HandTransforms.CODECS} names them, so a name the table gives and the class lacks does not compile). Each method's
 * Javadoc says why no inferred rule explains its field and what evidence its output rests on ({@link VisualCodecs} and
 * {@link LookupCodecs} hold the others). Versions and experiments are {@link Condition}s; what only one direction has is
 * marked: {@code !ops.decoding()} for a check that leaves the value out or a report, a {@code field} without a setter for a
 * leaf another leaf decodes.
 */
public final class HandCodecs {
    private HandCodecs() {
    }

    // ---- collision_box -----------------------------------------------------------------------------------------------

    /** The experiment toggle under which BDS takes {@code collision_box} in its 1.26.70 form ({@link #collisionBox}). */
    public static final String VOXEL_SHAPES = "voxel_shapes";
    /** The experiment toggle without which BDS 1.26.63.1 rejects boxes of {@code min} and {@code max} ({@link #collisionBox}). */
    public static final String UPCOMING_CREATOR_FEATURES = "upcoming_creator_features";
    /** The {@code origin} of a box of {@code origin} and {@code size} when it is not set: BDS's schema default, which every captured build sends. */
    public static final Vector3f BOX_ORIGIN = Vector3f.from(-8, 0, -8);
    /** The {@code size} of a box of {@code origin} and {@code size} when it is not set: BDS's schema default, which every captured build sends. */
    public static final Vector3f BOX_SIZE = Vector3f.from(16, 16, 16);
    /**
     * The {@code min} of a box of {@code min} and {@code max} when it is not set: BDS 1.26.63.1 (with
     * {@link #UPCOMING_CREATOR_FEATURES}) and 1.26.70.26 send (0, 0, 0) then.
     */
    public static final Vector3f BOX_MIN = Vector3f.ZERO;
    /**
     * The {@code max} of a box of {@code min} and {@code max} when it is not set: BDS 1.26.63.1 (with
     * {@link #UPCOMING_CREATOR_FEATURES}) and 1.26.70.26 send (16, 16, 16) then.
     */
    public static final Vector3f BOX_MAX = Vector3f.from(16, 16, 16);
    /**
     * The highest {@code min} and {@code max} per axis, x, y and z; the lowest is 0 on every axis. BDS 1.26.63.1 and 1.26.70.26
     * take (16, 24, 16) and reject 17, 25 and 17 on one axis, and -1 on each, for both ("Expected [x, y, z]"; {@code spec} and
     * {@code spec-experiments/upcoming_creator_features}); their schema says the same ("The area covered by all boxes must
     * be within Vec3(0,0,0) to Vec3(16,24,16)").
     */
    static final Vector3f BOX_LIMIT = Vector3f.from(16, 24, 16);
    /**
     * The voxel shape names BDS 1.26.70.26 takes, as its content log states it for a name it rejects
     * ({@code data/bds/1.26.70.26/spec}: "expected string to match the ... regex").
     */
    static final Pattern VOXEL_SHAPE_NAME = Pattern.compile("^(?:minecraft:empty|minecraft:unit_cube|(?!minecraft:)[a-z0-9].*[a-z0-9])$");

    private static final String BOX = "minecraft:collision_box.";
    private static final String[] BOUNDS = {"minX", "maxX", "minY", "maxY", "minZ", "maxZ"};
    /** BDS mirrors the boxes of origin and size on x from 26.60 on. */
    private static final Condition MIRRORED_X = since(V26_60);
    /** The 1.26.70 form: {@code shape} and {@code useVoxelShapes}. */
    private static final Condition VOXEL_FORM = since(V26_70);
    private static final Condition WITH_VOXEL_SHAPES = VOXEL_FORM.and(experiment(VOXEL_SHAPES));

    /**
     * {@code minecraft:collision_box}, every form: no inferred rule fits, as each box leaf depends on two fields of a box (and
     * BDS orders min and max per axis), and the forms follow experiments rather than values.
     * <ul>
     *   <li>Boolean: {@code enabled}, 1 unless it is false.</li>
     *   <li>Boxes of {@code origin} and {@code size}: y is {@code origin.y} to {@code origin.y + size.y}, z {@code 8 + origin.z}
     *   to that plus {@code size.z}. x runs like z in the captures of BDS 1.26.36.1 to 1.26.52.3; from 1.26.63.1 BDS mirrors
     *   it: {@code minX = 8 - origin.x - size.x}, {@code maxX = 8 - origin.x}. Unset, origin is {@link #BOX_ORIGIN} and size
     *   {@link #BOX_SIZE}. An empty list is {@code enabled} 1 without boxes (every captured build takes it).</li>
     *   <li>Boxes of {@code min} and {@code max}: BDS sends them on the same leaves, the lower of the two per axis as the
     *   minimum, with the defaults {@link #BOX_MIN} and {@link #BOX_MAX}, each inside 0 to {@link #BOX_LIMIT} (a palette leaves
     *   the component out past it). BDS 1.26.36.1 to 1.26.52.3 have no such keys at any format; 1.26.63.1 takes them at format
     *   1.26.60 only with {@link #UPCOMING_CREATOR_FEATURES} ("Upcoming Creator Features experiment is required to use
     *   "min"/"max""; {@code data/bds/1.26.63.1/spec-experiments/upcoming_creator_features}); 1.26.70.26 at format 1.26.70
     *   without experiments. A palette without them leaves the component out. One box has one of the two forms (BDS
     *   1.26.63.1: "origin"/"size" cannot be combined with "min"/"max"; the generated Entry checks it); boxes of both forms in
     *   one list are each written as the leaves they are.</li>
     *   <li>A voxel shape name (format 1.26.70): {@code shape} is the name. BDS 1.26.70.26 rejects it
     *   without the experiment ("Voxel Shapes experiment is required to use voxel shape identifiers"), and a name its regex
     *   does not match ({@link #VOXEL_SHAPE_NAME}); the component is left out then.</li>
     * </ul>
     * From 1.26.70 BDS also sends {@code shape} ("" without a name) and {@code useVoxelShapes}: 0 without the experiment; with
     * it, 1 for every value written in the 1.26.70 form ({@code data/bds/1.26.70.26/spec-experiments/voxel_shapes}), and 0 for
     * the older form of the add-on's own format. A palette that enables {@code voxel_shapes} gets the 1.26.70 form for every
     * value the form can write: a box of origin and size is the same leaves there, as the capture of both forms shows. An
     * empty list it cannot (BDS 1.26.70.26: "Expected collision box to not be empty"), so that one keeps the older form, as
     * BDS sends it with the experiment.
     * <p>
     * The boxes are six bounds each, an affine map of origin and size that BDS mirrors on x from 26.60 on ({@link #bounds});
     * reading gives origin and size back, which a box of min and max writes alike from 26.60 on.
     * <p>
     * {@code enabled}, the boxes and the shape are each their own leaf, so they may be combined and each is sent as set
     * ({@code enabled(false)} with boxes sends enabled 0 and the boxes). {@code enabled} stays nullable (api.json
     * {@code optional}): unset (the empty list) and {@code true} send the same leaves, except {@code useVoxelShapes} under
     * {@link #VOXEL_SHAPES}, which {@code mappings.json} does not show. Reading gives the shape and the boxes the wire has,
     * and {@code enabled} where it is 0 or nothing else tells it from the empty list.
     */
    public static void collisionBox(@NonNull Ops ops, @Nullable CollisionBox c, CollisionBox.@NonNull Builder b) {
        boolean voxelShapes = WITH_VOXEL_SHAPES.test(ops);
        boolean mirrorX = MIRRORED_X.test(ops);
        if (!ops.decoding() && !sendable(ops.ctx(), c, VOXEL_FORM.test(ops), voxelShapes)) {
            return;
        }
        // Decoding collects the wire and picks the fields at the end
        Boolean[] enabled = {null};
        List<CollisionBox.Entry> boxes = new ArrayList<>();
        String[] shape = {null};
        Boolean[] useVoxelShapes = {null};
        ops.list(BOX + "boxes", c, CollisionBox::boxes, boxes::addAll, (e, box) -> box(e, box, mirrorX));
        ops.field(BOX + "enabled", Codec.BOOL, c, x -> x.enabled() == null || x.enabled(), v -> enabled[0] = v);
        ops.when(VOXEL_FORM, () -> ops.field(BOX + "shape", Codec.STRING, c, x -> x.shape() == null ? "" : x.shape(), v -> shape[0] = v));
        ops.when(VOXEL_FORM, () -> ops.field(BOX + "useVoxelShapes", Codec.BOOL, c, x -> x.shape() != null || voxelShapes && !(x.enabled() == null && x.boxes().isEmpty()),
            v -> useVoxelShapes[0] = v));
        if (ops.decoding()) {
            boolean shaped = shape[0] != null && !shape[0].isEmpty();
            if (shaped) {
                b.shape(shape[0]);
            }
            if (!boxes.isEmpty()) {
                b.boxes(boxes);
            }
            // the empty list writes enabled 1 without boxes too, and only it keeps useVoxelShapes 0 under the experiment
            boolean emptyList = Boolean.TRUE.equals(enabled[0]) && voxelShapes && Boolean.FALSE.equals(useVoxelShapes[0]);
            if (Boolean.FALSE.equals(enabled[0]) || !shaped && boxes.isEmpty() && !emptyList) {
                b.enabled(enabled[0]);
            }
        }
    }

    /** One box: its six bounds, both ways. */
    private static CollisionBox.Entry box(Ops ops, CollisionBox.@Nullable Entry box, boolean mirrorX) {
        float[] bounds = box == null ? new float[6] : bounds(box, mirrorX);
        for (int i = 0; i < BOUNDS.length; i++) {
            int k = i;
            ops.field(BOUNDS[i], Codec.FLOAT, bounds, a -> a[k], v -> bounds[k] = v);
        }
        return ops.build(box, () -> fromBounds(bounds, mirrorX));
    }

    /**
     * The bounds of a box: min and max as they are; origin and size as {@code y = origin.y .. origin.y + size.y},
     * {@code z = 8 + origin.z .. + size.z}, and x like z before 26.60 ({@code minX = 8 + origin.x}) and mirrored from 26.60 on
     * ({@code minX = 8 - origin.x - size.x}, {@code maxX = 8 - origin.x}). Each axis lower bound first.
     */
    static float[] bounds(CollisionBox.@NonNull Entry box, boolean mirrorX) {
        float x1, x2, y1, y2, z1, z2;
        if (box.min() != null || box.max() != null) {
            Vector3f min = box.min() == null ? BOX_MIN : box.min();
            Vector3f max = box.max() == null ? BOX_MAX : box.max();
            x1 = min.getX();
            x2 = max.getX();
            y1 = min.getY();
            y2 = max.getY();
            z1 = min.getZ();
            z2 = max.getZ();
        } else {
            Vector3f origin = box.origin() == null ? BOX_ORIGIN : box.origin();
            Vector3f size = box.size() == null ? BOX_SIZE : box.size();
            x1 = mirrorX ? 8f - origin.getX() - size.getX() : 8f + origin.getX();
            x2 = x1 + size.getX();
            y1 = origin.getY();
            y2 = origin.getY() + size.getY();
            z1 = 8f + origin.getZ();
            z2 = z1 + size.getZ();
        }
        return new float[] {Math.min(x1, x2), Math.max(x1, x2), Math.min(y1, y2), Math.max(y1, y2), Math.min(z1, z2), Math.max(z1, z2)};
    }

    /** The inverse of {@link #bounds} for origin and size. */
    static CollisionBox.Entry fromBounds(float[] b, boolean mirrorX) {
        float originX = mirrorX ? 8f - b[1] : b[0] - 8f;
        return CollisionBox.Entry.builder()
            .origin(originX, b[2], b[4] - 8f)
            .size(b[1] - b[0], b[3] - b[2], b[5] - b[4])
            .build();
    }

    /** The checks of a value BDS rejects in this version: a write-only report, the component left out. */
    private static boolean sendable(WireContext ctx, CollisionBox c, boolean newer, boolean voxelShapes) {
        if (c.shape() != null) {
            if (!voxelShapes) {
                ctx.drop(CollisionBox.NAME, "shape " + c.shape() + " needs the experiment " + VOXEL_SHAPES + " and Bedrock 26.70 (BDS rejects a voxel shape name without them)");
                return false;
            }
            if (!VOXEL_SHAPE_NAME.matcher(c.shape()).matches()) {
                ctx.drop(CollisionBox.NAME, "shape " + c.shape() + " is no voxel shape name BDS takes (" + VOXEL_SHAPE_NAME.pattern() + ")");
                return false;
            }
        }
        List<CollisionBox.Entry> corners = c.boxes().stream().filter(box -> box.min() != null || box.max() != null).toList();
        if (corners.isEmpty()) {
            return true;
        }
        if (ctx.protocol() < ComponentIndex.V26_60) {
            ctx.drop(CollisionBox.NAME, "boxes of min and max need Bedrock 26.60 (give origin and size)");
            return false;
        }
        if (!newer && !ctx.experiment(UPCOMING_CREATOR_FEATURES)) {
            ctx.drop(CollisionBox.NAME, "boxes of min and max need the experiment " + UPCOMING_CREATOR_FEATURES + " in Bedrock 26.60 (BDS rejects them without it)");
            return false;
        }
        for (CollisionBox.Entry box : corners) {
            for (Vector3f corner : new Vector3f[] {box.min(), box.max()}) {
                if (corner != null && !(corner.getX() >= 0 && corner.getY() >= 0 && corner.getZ() >= 0 && corner.getX() <= BOX_LIMIT.getX()
                    && corner.getY() <= BOX_LIMIT.getY() && corner.getZ() <= BOX_LIMIT.getZ())) {
                    ctx.drop(CollisionBox.NAME, "box corner " + corner + " is outside (0, 0, 0) to " + BOX_LIMIT + " (BDS rejects it)");
                    return false;
                }
            }
        }
        return true;
    }

    // ---- destructible_by_mining --------------------------------------------------------------------------------------

    /**
     * {@code minecraft:destructible_by_mining}: {@code value} is seconds_to_destroy (0 by default; the false form's is -1,
     * as BDS sends it); item specific speeds in the legacy {@code {Name, Aux}} item descriptor shape, only when the list is
     * not empty (a list of entries that name no item BDS knows is sent empty, as BDS does for {@code "item": []} and
     * {@code ""}). The captures rejected the base, and fitting one field at a time gave conflicting count and table rules
     * for {@code value}.
     * <p>
     * The add-on key is {@code seconds_to_destroy} at format 1.26.60 and
     * {@code base_time_to_destroy} at 1.26.70 (api.json {@code newerFormatKeys}): both are the API's field, the wire does
     * not see the rename. Writing leaves out an entry without an item BDS knows, so reading gives the kept entries; -1
     * reads as the false form.
     */
    public static void destructibleByMining(@NonNull Ops ops, @Nullable DestructibleByMining c, DestructibleByMining.@NonNull Builder b) {
        ops.field("minecraft:destructible_by_mining.value", Codec.FLOAT, c, DestructibleByMining::secondsToDestroy,
            v -> {
                if (v == -1f) {
                    b.enabled(false);
                } else {
                    b.secondsToDestroy(v);
                }
            });
        if (ops.decoding() || c.itemSpecificSpeeds() != null && !c.itemSpecificSpeeds().isEmpty()) {
            ops.list("minecraft:destructible_by_mining.item_specific_speeds", c, x -> knownItems(ops.ctx(), x.itemSpecificSpeeds()),
                b::itemSpecificSpeeds, HandCodecs::itemSpecificSpeed);
        }
    }

    /**
     * BDS keeps the list but drops an entry that names no item ({@code ""} is {@code minecraft:}) or a vanilla item it does not
     * have; a custom item may come later.
     */
    private static List<DestructibleByMining.ItemSpecificSpeeds> knownItems(WireContext ctx, List<DestructibleByMining.ItemSpecificSpeeds> speeds) {
        return speeds.stream().filter(s -> !(Wire.namespaced(s.item()).startsWith("minecraft:") && !ctx.registry().itemExists(s.item()))).toList();
    }

    private static DestructibleByMining.ItemSpecificSpeeds itemSpecificSpeed(Ops ops, DestructibleByMining.@Nullable ItemSpecificSpeeds s) {
        DestructibleByMining.ItemSpecificSpeeds.Builder b = DestructibleByMining.ItemSpecificSpeeds.builder();
        ops.field("destroy_speed", Codec.FLOAT, s, DestructibleByMining.ItemSpecificSpeeds::destroySpeed, b::destroySpeed);
        ops.field("item.Name", Codec.STRING, s, x -> Wire.namespaced(x.item()), b::item);
        ops.constant("item.Aux", (short) 32767);
        return ops.build(s, b::build);
    }

    // ---- repairable (item descriptor list) ---------------------------------------------------------------------------

    /** One descriptor of {@code items}: {@code {name}} or {@code {tags}}. */
    private record Descriptor(@Nullable String name, @Nullable String tags) {
    }

    /**
     * {@code minecraft:repairable} {@code repair_items}: items as {@code [{name}]} (names as written, not namespaced; or one
     * {@code {tags}} Molang query). The repair amount is a float for a number and Molang for a string: the two JSON types
     * land on the same leaf with different NBT types, which no single rule fits. BDS 1.26.36.1 sends the Molang as a compound
     * {@code {expression, version}}, 1.26.45.1 and later as a string ({@link #repairAmount}). The version is 0 for an
     * expression without one (the JSON string), the expression's own ({@link Molang#of(String, int)}, the JSON object)
     * otherwise, and {@code -1} for an empty expression whatever its version. An expression whose version is past the newest
     * Molang version ({@link ComponentIndex#molangVersion} of the newest engine: 13; tried with 14 to 100) is sent as the
     * fixed amount 0.0 in every captured build (1.26.36.1 to 1.26.70.26), without a log line; so does Paletter, with a
     * warning ({@link #tooNew}). Unknown items are reported and sent, as BDS does.
     */
    public static void itemDescriptorList(@NonNull Ops ops, @Nullable Repairable c, Repairable.@NonNull Builder b) {
        if (!ops.decoding()) {
            for (Repairable.RepairItems entry : c.repairItems()) {
                if (entry.items() instanceof ItemsOrTags.Items items) {
                    items.value().stream().filter(item -> !ops.ctx().registry().itemExists(item)).forEach(item -> ops.ctx().changed(Repairable.NAME,
                        "repair item " + item + " is not an item of this version; sent anyway, as BDS does"));
                }
            }
        }
        ops.list("minecraft:repairable.repair_items", c, Repairable::repairItems, b::repairItems, HandCodecs::repairItem);
    }

    private static Repairable.RepairItems repairItem(Ops ops, Repairable.@Nullable RepairItems entry) {
        Repairable.RepairItems.Builder b = Repairable.RepairItems.builder();
        ops.list("items", entry, x -> descriptors(x.items()), list -> b.items(itemsOf(list)), HandCodecs::descriptor);
        ops.field("repair_amount", REPAIR_AMOUNT, entry, x -> tooNew(ops, x.repairAmount()), b::repairAmount);
        return ops.build(entry, b::build);
    }

    private static Descriptor descriptor(Ops ops, @Nullable Descriptor d) {
        String[] read = {null, null};
        ops.field("name", Codec.STRING, d, Descriptor::name, v -> read[0] = v);
        ops.field("tags", Codec.STRING, d, Descriptor::tags, v -> read[1] = v);
        return ops.build(d, () -> new Descriptor(read[0], read[1]));
    }

    private static List<Descriptor> descriptors(ItemsOrTags items) {
        return switch (items) {
            case ItemsOrTags.Items list -> list.value().stream().map(name -> new Descriptor(name, null)).toList();
            case ItemsOrTags.TagQuery tags -> List.of(new Descriptor(null, tags.value()));
            default -> throw new IllegalArgumentException(items.toString());
        };
    }

    private static ItemsOrTags itemsOf(List<Descriptor> descriptors) {
        if (descriptors.size() == 1 && descriptors.getFirst().tags() != null) {
            return new ItemsOrTags.TagQuery(descriptors.getFirst().tags());
        }
        return new ItemsOrTags.Items(descriptors.stream().map(Descriptor::name).toList());
    }

    /**
     * An expression whose version is past the newest Molang version is sent as the fixed amount 0.0 (every captured build):
     * one way, reading gives the fixed amount.
     */
    private static @Nullable RepairAmount tooNew(Ops ops, @Nullable RepairAmount amount) {
        if (amount instanceof RepairAmount.Expression e && e.value().version() != null && e.value().version() > ComponentIndex.molangVersion(null)) {
            ops.ctx().changed(Repairable.NAME, "repair_amount " + e.value().expression() + ": version " + e.value().version()
                + " is past the newest Molang version " + ComponentIndex.molangVersion(null) + ", which BDS sends as the amount 0.0");
            return new RepairAmount.Fixed(0f);
        }
        return amount;
    }

    /**
     * The repair amount: a float for a number; for Molang a string, or before 26.40 a compound {@code {expression, version}}
     * with version 0 for an expression without one and -1 for an empty expression.
     */
    static final Codec<RepairAmount> REPAIR_AMOUNT = Codec.versioned(until(V26_40), repairAmount(true), repairAmount(false));

    private static Codec<RepairAmount> repairAmount(boolean compound) {
        return new Codec<>() {
            @Override
            public Object encode(@NonNull RepairAmount amount) {
                return switch (amount) {
                    case RepairAmount.Fixed fixed -> fixed.value();
                    case RepairAmount.Expression e when compound -> {
                        Molang molang = e.value();
                        int version = molang.expression().isEmpty() ? -1 : molang.version() == null ? 0 : molang.version();
                        yield NbtMap.builder().putString("expression", molang.expression()).putShort("version", (short) version).build();
                    }
                    case RepairAmount.Expression e -> e.value().expression();
                    default -> throw new IllegalArgumentException(amount.toString());
                };
            }

            @Override
            public RepairAmount decode(@NonNull Object nbt) {
                return switch (nbt) {
                    case Float f -> new RepairAmount.Fixed(f);
                    case String s -> new RepairAmount.Expression(Molang.of(s));
                    case NbtMap m -> {
                        String expression = m.getString("expression");
                        short version = m.getShort("version");
                        // 0 is an expression without a version; any other version is its own (repairable_60 of BDS 1.26.36.1 keeps -1)
                        yield new RepairAmount.Expression(version == 0 || expression.isEmpty() ? Molang.of(expression) : Molang.of(expression, version));
                    }
                    default -> null;
                };
            }
        };
    }
}
