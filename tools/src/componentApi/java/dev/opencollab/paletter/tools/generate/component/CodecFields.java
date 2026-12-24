package dev.opencollab.paletter.tools.generate.component;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeName;
import dev.opencollab.paletter.tools.generate.component.ApiModel.EnumRef;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Field;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ListOf;
import dev.opencollab.paletter.tools.generate.component.ApiModel.MapOf;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ObjRef;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ObjType;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Scalar;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ScalarKind;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Type;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Vec3;
import dev.opencollab.paletter.tools.generate.component.ComponentGenerator.GenerationException;
import dev.opencollab.paletter.tools.model.rule.Affix;
import dev.opencollab.paletter.tools.model.rule.Bitset;
import dev.opencollab.paletter.tools.model.rule.Constant;
import dev.opencollab.paletter.tools.model.rule.Count;
import dev.opencollab.paletter.tools.model.rule.Descriptor;
import dev.opencollab.paletter.tools.model.rule.EmptyMap;
import dev.opencollab.paletter.tools.model.rule.EnumTable;
import dev.opencollab.paletter.tools.model.rule.HashOrderedSet;
import dev.opencollab.paletter.tools.model.rule.Identity;
import dev.opencollab.paletter.tools.model.rule.Linear;
import dev.opencollab.paletter.tools.model.rule.Molang;
import dev.opencollab.paletter.tools.model.rule.OrderedSet;
import dev.opencollab.paletter.tools.model.rule.PackedBits;
import dev.opencollab.paletter.tools.model.rule.Rule;
import dev.opencollab.paletter.tools.model.rule.Table;

import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static dev.opencollab.paletter.tools.generate.component.WireValues.literal;

/**
 * The fields of a codec window ({@code describe}), from the rules of {@code mappings.json}:
 * <ul>
 *   <li>the rule a field decodes from as {@code ops.field} with the field's getter and its builder's setter (an object field
 *   by field with a builder of its own, a list of objects element by element);</li>
 *   <li>its other rules as {@code ops.field} without a setter, with their codec (a fan-out table, a second leaf, a number function, a
 *   constant its presence switches on);</li>
 *   <li>what BDS sends for it unset as its codec's {@code unset} ({@link Unsets}), a value the window cannot send as a guarded {@code ops.drop}, a
 *   value no table has a leaf for as {@code ops.unknown}, and a field nothing decodes as {@code ops.notDecoded}.</li>
 * </ul>
 * A rule no codec describes fails the generation: name a hand codec for it ({@link HandTransforms}).
 */
final class CodecFields {
    static final ClassName CODEC = ClassName.get(WireSource.PKG, "Codec");

    /** @return the class of a hand codec ({@link HandTransforms#CODECS}) */
    static ClassName handCodecs(String transform) {
        return ClassName.get(WireSource.PKG, HandTransforms.CODECS.get(transform));
    }

    private CodecFields() {
    }

    /**
     * Where a field is described: the ops variable, the record holding the field and its builder, the holder's class, and
     * the wire prefix of the node ({@code ""} for the component, {@code a.list[]} in an element of a list).
     */
    private record Scope(String ops, String value, String builder, ClassName holder, String prefix, List<Unsets> levels) {
        /** Whether this is the describe method's own scope: each statement may be a unit of its own. */
        boolean top() {
            return ops.equals("ops") && value.equals("c");
        }
    }

    static void fields(WindowWire w, ObjType root) {
        Scope top = new Scope("ops", "c", "b", ApiSource.className(w.component()), "", List.of());
        for (Field f : root.fields) {
            if (w.skipped(root, f)) {
                continue;
            }
            if (f.type instanceof ApiModel.UnionRef) {
                throw new GenerationException(w.id() + " " + f.path + " takes several forms; name a hand transform for it in HandTransforms");
            }
            Unsets own = own(w, f, top);
            boolean recoverable = describe(w, f, top, own);
            // an object's locals are the object unit's: its other statements stay in that unit
            if (!(f.type instanceof ObjRef)) {
                w.cut();
            }
            for (CodeBlock statement : rest(w, f, top, recoverable, own)) {
                w.code().add(statement);
                if (!(f.type instanceof ObjRef)) {
                    w.cut();
                }
            }
            w.cut();
        }
        holders(w, root, top);
    }

    /** The transforms and holder descriptors of an object's fields, after its generic fields as BDS's own order has them. */
    private static void holders(WindowWire w, ObjType o, Scope s) {
        Set<String> called = new LinkedHashSet<>();
        for (Field f : o.fields) {
            if (f.transform != null && called.add(f.transform)) {
                transform(w, f.transform, f.path, s);
                if (s.top()) {
                    w.cut();
                }
            }
            for (CodeBlock statement : descriptors(w, f, s)) {
                w.code().add(statement);
                if (s.top()) {
                    w.cut();
                }
            }
        }
    }

    /** A hand transform: its codec ({@link HandTransforms#CODECS}); a transform without one fails the generation. */
    static void transform(WindowWire w, String transform, String path, Scope s) {
        if (!HandTransforms.CODECS.containsKey(transform)) {
            throw new GenerationException(w.id() + " " + (path.isEmpty() ? w.component().name : path) + ": the hand transform " + transform
                + " has no codec; name a hand codec for it in HandTransforms");
        }
        w.code().addStatement("$T.$N($N, $N, $N)", handCodecs(transform), transform, s.ops(), s.value(), s.builder());
    }

    /** A component-level transform. */
    static void transform(WindowWire w, String transform) {
        transform(w, transform, "", new Scope("ops", "c", "b", ApiSource.className(w.component()), "", List.of()));
    }

    /**
     * A block descriptor written from the record that holds the field ({@code descriptor} rules of blocks): its {@code name},
     * {@code states} (as ints, {@code Codec.BLOCK_STATES}) and {@code tags}, "" for what is not set. Encode only.
     */
    private static List<CodeBlock> descriptors(WindowWire w, Field f, Scope s) {
        List<CodeBlock> out = new ArrayList<>();
        for (Rule r : w.rules(f)) {
            if (r instanceof Descriptor d && d.writesHolder()) {
                String path = WindowWire.relative(w.strip(r.wire), s.prefix());
                String prefix = path.isEmpty() ? "" : path + ".";
                out.add(statement("$N.field($S, $T.STRING, $N, x -> $T.requireNonNullElse(x.name(), \"\"))", s.ops(), prefix + "name", CODEC,
                    s.value(), Objects.class));
                out.add(statement("$N.field($S, $T.BLOCK_STATES, $N, x -> x.states())", s.ops(), prefix + "states", CODEC, s.value()));
                out.add(statement("$N.field($S, $T.STRING, $N, x -> $T.requireNonNullElse(x.tags(), \"\"))", s.ops(), prefix + "tags", CODEC,
                    s.value(), Objects.class));
                out.add(statement("$N.notDecoded($S)", s.ops(), f.path));
            }
        }
        return out;
    }

    /**
     * The {@code ops} calls of a field that decode it: a value through the rule that decodes, an object field by field with
     * a builder of its own ({@code ops.object(c, C::object, b::object, (o, x) -> { ...; return o.build(x, xb::build); })}),
     * a list of objects element by element ({@code ops.list}).
     *
     * @return whether decoding gives the field back: a decoding rule, or no rule that writes the value
     */
    private static boolean describe(WindowWire w, Field f, Scope s, Unsets own) {
        if (f.type instanceof ObjRef r) {
            ClassName type = ApiSource.className(w.component()).nestedClass(r.type().name);
            String o = w.local("o");
            String x = w.local("x");
            String b = w.local("b");
            w.code().add("$N.object($N, $T::$N, $N::$N, ($N, $N) -> {\n$>", s.ops(), s.value(), s.holder(), f.java, s.builder(), f.java, o, x);
            w.code().addStatement("$T $N = $T.builder()", type.nestedClass("Builder"), b, type);
            // what BDS sends for the leaves of an object that is not set: each leaf's codec says it (an object that cannot be
            // null has none)
            List<Unsets> levels = new ArrayList<>(s.levels());
            if (ApiSource.nullable(f)) {
                levels.add(own);
            }
            Scope inner = new Scope(o, x, b, type, s.prefix(), levels);
            boolean all = true;
            for (Field child : r.wire().fields) {
                if (w.skipped(r.wire(), child)) {
                    all &= child.transform != null && HandTransforms.CODECS.containsKey(child.transform);
                    continue;
                }
                if (child.type instanceof ApiModel.UnionRef) {
                    throw new GenerationException(w.id() + " " + child.path + " takes several forms; name a hand transform for it in HandTransforms");
                }
                Unsets childOwn = own(w, child, inner);
                boolean recoverable = describe(w, child, inner, childOwn);
                all &= recoverable;
                rest(w, child, inner, recoverable, childOwn).forEach(w.code()::add);
            }
            holders(w, r.wire(), inner);
            w.code().addStatement("return $N.build($N, $N::build)", o, x, b);
            w.code().add("$<});\n");
            own.check(w);
            return all;
        }
        if (f.type instanceof ListOf l && l.element() instanceof ObjRef r) {
            return list(w, f, r, s);
        }
        List<Rule> rules = w.rules(f);
        // An identity decodes what was given as given; the other rules (distinct, ordered, namespaced) may lose some of it
        List<Rule> byPreference = new ArrayList<>(rules);
        byPreference.sort(Comparator.comparing(rule -> !(rule instanceof Identity)));
        for (Rule rule : byPreference) {
            Reader reader = rule.writesValue() || rule instanceof PackedBits ? reader(w, f, rule, s.prefix()) : null;
            if (reader != null) {
                w.code().addStatement("$N.field($S, $L, $N, $T::$N, $N::$N)", s.ops(), reader.path(), unset(w, f, s, own, reader.path(), reader.codec()),
                    s.value(), s.holder(), f.java, s.builder(), f.java);
                w.suppressed.add(rule.toString());
                return true;
            }
        }
        // Nothing decodes it: a value rule no codec inverts, or a map or vector whose leaves are encoded per entry or axis
        return rules.stream().noneMatch(Rule::writesValue) && (f.type instanceof Scalar || f.type instanceof EnumRef);
    }

    /**
     * What BDS sends for leaves that are not set ({@code whenAbsent}; for null, what {@code nullAs} stands for), of a field or
     * of all the leaves of an object ({@code what}): leaf -> literal ({@code Codec.REMOVE} to leave it out), and the leaves
     * whose codec took it as its {@code unset}.
     */
    private record Unsets(String what, Map<String, CodeBlock> leaves, Set<String> used) {
        /** Fails where a default is on no leaf that the field, or a field of the object, writes through its own getter. */
        void check(WindowWire w) {
            Set<String> left = new TreeSet<>(leaves.keySet());
            left.removeAll(used);
            if (!left.isEmpty()) {
                throw new GenerationException(w.id() + " " + what + ": what BDS sends unset for " + left + " is on no leaf its own field"
                    + " writes; Codec.unset cannot say it");
            }
        }
    }

    /** The defaults of a field where it is not set ({@link Unsets}); none for a field that cannot be null. */
    private static Unsets own(WindowWire w, Field f, Scope s) {
        Map<String, CodeBlock> leaves = new LinkedHashMap<>();
        if (ApiSource.nullable(f) && f.nullAs != null) {
            // for null, what the documented value null stands for writes
            for (Rule r : w.rules(f)) {
                if (!r.writesValue()) {
                    continue;
                }
                String value = r.evaluate(new JsonPrimitive(f.nullAs));
                if (value == null) {
                    throw new GenerationException(w.id() + " " + f.path + ": the " + r.kind() + " rule writes nothing for " + f.nullAs);
                }
                String wire = w.strip(r.wire);
                if (WindowWire.placeable(wire, s.prefix())) {
                    leaves.put(WindowWire.relative(wire, s.prefix()), literal(value));
                }
            }
        } else if (ApiSource.nullable(f)) {
            w.absentLeaves(f, s.prefix()).forEach((leaf, value) -> leaves.put(leaf, value == null ? CodeBlock.of("$T.REMOVE", CODEC) : value));
        }
        return new Unsets(f.path, leaves, new HashSet<>());
    }

    /**
     * A codec with what BDS sends for its leaf where the value is not set ({@code .unset(nbt)}). The encoder writes it where
     * the field is null or an enclosing object is, so the data must say the same: the field's own default (none for a field
     * that cannot be null) and that of every enclosing object that can be null are one value; else the generation fails.
     */
    private static CodeBlock unset(WindowWire w, Field f, Scope s, Unsets own, String path, CodeBlock codec) {
        List<Unsets> sources = new ArrayList<>(s.levels());
        if (ApiSource.nullable(f)) {
            sources.add(own);
        }
        if (sources.stream().noneMatch(u -> u.leaves().containsKey(path))) {
            return codec;
        }
        CodeBlock value = null;
        for (Unsets u : sources) {
            CodeBlock v = u.leaves().get(path);
            if (v == null || value != null && !v.toString().equals(value.toString())) {
                throw new GenerationException(w.id() + " " + f.path + ": " + path + " is " + (v == null ? "sent as it was" : v) + " where "
                    + u.what() + " is not set, and " + (value == null ? "set otherwise" : value) + " elsewhere; Codec.unset says one value");
            }
            u.used().add(path);
            value = v;
        }
        return CodeBlock.of("$L.unset($L)", codec, value);
    }

    /**
     * A list of objects: {@code ops.list(path, c, C::list, b::list, (e, x) -> { ...; return e.build(x, bx::build); })}, each
     * element's fields described against the element's compound.
     */
    private static boolean list(WindowWire w, Field f, ObjRef r, Scope s) {
        String list = w.listPath(r.wire(), s.prefix());
        if (list == null || !s.prefix().isEmpty() && !list.startsWith(s.prefix() + ".")) {
            return false;
        }
        ClassName type = ApiSource.className(w.component()).nestedClass(r.type().name);
        String e = w.local("e");
        String x = w.local("x");
        String b = w.local("b");
        String elementPrefix = list + "[]";
        w.code().add("$N.list($S, $N, $T::$N, $N::$N, ($N, $N) -> {\n$>", s.ops(), WindowWire.relative(list, s.prefix()), s.value(), s.holder(),
            f.java, s.builder(), f.java, e, x);
        w.code().addStatement("$T $N = $T.builder()", type.nestedClass("Builder"), b, type);
        for (Map.Entry<String, String> constant : w.window().constants().entrySet()) {
            String path = w.strip(constant.getKey());
            if (path.startsWith(elementPrefix + ".") && !path.substring(elementPrefix.length() + 1).contains("[]")) {
                w.code().addStatement("$N.constant($S, $L)", e, path.substring(elementPrefix.length() + 1), literal(constant.getValue()));
            }
        }
        Scope element = new Scope(e, x, b, type, elementPrefix, List.of());
        for (Field child : r.wire().fields) {
            if (w.skipped(r.wire(), child)) {
                continue;
            }
            if (child.type instanceof ApiModel.UnionRef) {
                throw new GenerationException(w.id() + " " + child.path + " takes several forms; name a hand transform for it in HandTransforms");
            }
            Unsets own = own(w, child, element);
            boolean recoverable = describe(w, child, element, own);
            rest(w, child, element, recoverable, own).forEach(w.code()::add);
        }
        holders(w, r.wire(), element);
        w.code().addStatement("return $N.build($N, $N::build)", e, x, b);
        w.code().add("$<});\n");
        w.listed.add(f.path);
        // The list's own leaf is the ops.list's
        for (Rule rule : w.rules(f)) {
            if (rule.wire != null && w.strip(rule.wire).equals(list)) {
                w.suppressed.add(rule.toString());
            }
        }
        return true;
    }

    /**
     * The statements of a field besides those that decode it ({@link #describe}): its other rules (each with what BDS sends for its leaf
     * unset), the report of a value the window cannot send or a table has no leaf for.
     */
    private static List<CodeBlock> rest(WindowWire w, Field f, Scope s, boolean recoverable, Unsets own) {
        List<CodeBlock> out = new ArrayList<>();
        CodeBlock get = CodeBlock.of("$T::$N", s.holder(), f.java);
        boolean values = false;
        if (!(f.type instanceof ObjRef) && !(f.type instanceof ListOf l && l.element() instanceof ObjRef && w.listed.contains(f.path))) {
            for (Rule r : w.rules(f)) {
                if (w.suppressed.contains(r.toString()) || r instanceof Descriptor d && d.writesHolder()) {
                    continue;
                }
                String wire = r.wire == null ? null : w.strip(r.wire);
                if (r instanceof Constant constant) {
                    if (wire == null || !w.presenceConstant(f, wire, s.prefix()) || r.nbt == null && !constant.value.equals(Rule.NOT_SENT)) {
                        continue;
                    }
                    CodeBlock nbt = constant.value.equals(Rule.NOT_SENT) ? CodeBlock.of("$T.REMOVE", CODEC) : literal(constant.value + " (" + r.nbt + ")");
                    String path = WindowWire.relative(wire, s.prefix());
                    out.add(encoded(s, path, unset(w, f, s, own, path, CodeBlock.of("$T.constant($L)", CODEC, nbt)), get));
                    continue;
                }
                if (!r.writesValue() && !(r instanceof PackedBits)) {
                    continue;
                }
                Leaf leaf = leaf(w, f, r, s);
                if (leaf == null) {
                    throw new GenerationException(w.id() + " " + f.path + ": no codec for the " + r.kind() + " rule onto " + r.wire
                        + "; name a hand codec for it in HandTransforms");
                }
                out.add(encoded(s, leaf.path(), leaf.get() == null ? unset(w, f, s, own, leaf.path(), leaf.codec()) : leaf.codec(),
                    leaf.get() == null ? get : leaf.get()));
                values = true;
            }
            out.addAll(unknowns(w, f, s));
        }
        // what BDS sends for it unset is on its leaves' codecs (Codec.unset)
        own.check(w);
        CodeBlock unmapped = w.unmappedWhen(f);
        if (unmapped != null) {
            out.add(statement("$N.drop($S, $N, $L)", s.ops(), w.unmappedMessage(f), s.value(), unmapped));
        }
        if (values && !recoverable) {
            out.add(statement("$N.notDecoded($S)", s.ops(), f.path));
        }
        return out;
    }

    /** A leaf encoded from the field that another leaf decodes (or nothing): {@code ops.field} without a setter. */
    private static CodeBlock encoded(Scope s, String path, CodeBlock codec, CodeBlock get) {
        return statement("$N.field($S, $L, $N, $L)", s.ops(), path, codec, s.value(), get);
    }

    static CodeBlock statement(String format, Object... args) {
        return CodeBlock.builder().addStatement(format, args).build();
    }

    /**
     * The reports of values the field's tables have no leaf for: one per set of known values, sent as the leaves of the
     * field's other rules ({@code changed}) or not at all ({@code drop}).
     */
    private static List<CodeBlock> unknowns(WindowWire w, Field f, Scope s) {
        List<Rule> all = w.rules(f).stream().filter(Rule::writesValue).filter(r -> r.element == null).toList();
        List<String> sent = all.stream().filter(r -> r.knownValues(f.documentedValues) == null).map(r -> w.strip(r.wire)).distinct().toList();
        Map<Set<String>, List<String>> groups = new LinkedHashMap<>();
        for (Rule r : all) {
            Set<String> known = r.knownValues(f.documentedValues);
            if (known != null) {
                groups.computeIfAbsent(known, k -> new ArrayList<>()).add(w.strip(r.wire));
            }
        }
        if (groups.isEmpty()) {
            return List.of();
        }
        Type t = f.type instanceof ListOf l ? l.element() : f.type;
        CodeBlock each = t instanceof EnumRef e ? CodeBlock.of("v.$N()", e.type().accessor) : CodeBlock.of("$T.valueOf(v)", String.class);
        boolean nullable = ApiSource.nullable(f);
        CodeBlock key = f.type instanceof ListOf
            ? nullable ? CodeBlock.of("x -> x.$N() == null ? null : x.$N().stream().map(v -> $L).toList()", f.java, f.java, each)
                : CodeBlock.of("x -> x.$N().stream().map(v -> $L).toList()", f.java, each)
            : t instanceof EnumRef e ? nullable ? CodeBlock.of("x -> x.$N() == null ? null : x.$N().$N()", f.java, f.java, e.type().accessor)
                : CodeBlock.of("x -> x.$N().$N()", f.java, e.type().accessor)
            : CodeBlock.of("x -> x.$N()", f.java);
        List<CodeBlock> out = new ArrayList<>();
        groups.forEach((known, leaves) -> {
            out.add(statement("$N.unknown($S, $N, $L, $L, $L, $L)", s.ops(), f.path, s.value(), key, w.constants.values(f.path, known), listOf(sent),
                listOf(leaves.stream().distinct().toList())));
        });
        return out;
    }

    /** {@code List.of("a", "b")}. */
    private static CodeBlock listOf(List<String> values) {
        return CodeBlock.of("$T.of($L)", List.class, CodeBlock.join(values.stream().map(v -> CodeBlock.of("$S", v)).toList(), ", "));
    }

    /** Where a rule writes, relative to the node, its codec, and the getter of what it encodes (null: the field's own). */
    private record Leaf(String path, CodeBlock codec, CodeBlock get) {
    }

    /** The leaf a rule encodes, its codec and the getter of its value: a whole list, an axis or element, a map's entries, a scalar. */
    private static Leaf leaf(WindowWire w, Field f, Rule r, Scope s) {
        String wire = r.wire == null ? null : w.strip(r.wire);
        if (wire == null || !s.prefix().isEmpty() && !wire.startsWith(s.prefix() + ".")) {
            return null;
        }
        String rel = WindowWire.relative(wire, s.prefix());
        Type t = f.type;
        // a rule of every element of a list onto a list leaf: the list itself
        if (rel.endsWith("[]") && !rel.substring(0, rel.length() - 2).contains("[]") && (r.element == null || r.wholeList())) {
            CodeBlock codec = wholeList(w, t, r);
            return codec == null ? null : new Leaf(rel.substring(0, rel.length() - 2), codec, null);
        }
        // a list of scalars sent as compounds holding each value under one key ([{name}])
        int at = rel.lastIndexOf("[].");
        if (at > 0 && r instanceof Identity && t instanceof ListOf l && !(l.element() instanceof ObjRef)
            && !rel.substring(0, at).contains("[]") && !rel.substring(at + 3).contains(".")) {
            CodeBlock codec = strings(w, t, CodeBlock.of("$T.keyed($S)", CODEC, rel.substring(at + 3)));
            return codec == null ? null : new Leaf(rel.substring(0, at), codec, null);
        }
        // a map whose keys reach the wire: no generic codec (today's maps all have hand codecs)
        if (rel.endsWith("{}") && t instanceof MapOf && r.mapValue() && !rel.substring(0, rel.length() - 2).contains("[]")) {
            throw handCodec(w, f, r);
        }
        if (rel.isEmpty() || rel.contains("[]") || rel.contains("{}") || r.mapEntry) {
            return null;
        }
        // an axis of a vector, an element of a list
        CodeBlock get = null;
        if (r.element != null) {
            int k = r.element;
            if (t instanceof Vec3) {
                get = CodeBlock.of("x -> x.$N() == null ? null : x.$N().$N()", f.java, f.java, List.of("getX", "getY", "getZ").get(k));
                t = new Scalar(ScalarKind.FLOAT);
            } else if (t instanceof ListOf l) {
                get = CodeBlock.of("x -> x.$N() != null && x.$N().size() > $L ? x.$N().get($L) : null", f.java, f.java, k, f.java, k);
                t = l.element();
            } else {
                return null;
            }
        }
        if (r instanceof Count) {
            get = CodeBlock.of("x -> x.$N() == null ? null : x.$N().size()", f.java, f.java);
            t = new Scalar(ScalarKind.INT);
        }
        CodeBlock codec = scalar(w, f, t, r, rel);
        return codec == null ? null : new Leaf(rel, codec, get);
    }

    /** The codec of a rule of every element onto a list leaf. */
    private static CodeBlock wholeList(WindowWire w, Type t, Rule r) {
        return switch (r) {
            case Identity i -> t instanceof Vec3 ? CodeBlock.of("$T.VEC3", CODEC) : list(w, t);
            case OrderedSet o -> strings(w, t, o.order == null ? CodeBlock.of("$T.orderedSet(null)", CODEC)
                : CodeBlock.of("$T.orderedSet($T.of($L))", CODEC, List.class, CodeBlock.join(o.order.stream().map(v -> CodeBlock.of("$S", v)).toList(), ", ")));
            case HashOrderedSet h -> throw handCodec(w, null, r);
            default -> null;
        };
    }

    /** The leaf a rule decodes from, and its path relative to the node. */
    private record Reader(String path, CodeBlock codec) {
    }

    private static Reader reader(WindowWire w, Field f, Rule r, String prefix) {
        String wire = r.wire == null ? null : w.strip(r.wire);
        if (wire == null || r.mapEntry || wire.contains("{}") || !prefix.isEmpty() && !wire.startsWith(prefix + ".")) {
            return null;
        }
        wire = WindowWire.relative(wire, prefix);
        if (prefix.isEmpty()) {
            String owner = w.sharedOwner(wire.endsWith("[]") ? wire.substring(0, wire.length() - 2) : wire);
            if (owner != null && !owner.equals(w.id())) {
                return null; // another component's leaf: this one only encodes into it
            }
        }
        if (wire.endsWith("[]") && !wire.substring(0, wire.length() - 2).contains("[]") && (r.element == null || r.wholeList())) {
            CodeBlock list = wholeList(w, f.type, r);
            return list == null ? null : new Reader(wire.substring(0, wire.length() - 2), list);
        }
        if (r.nbt == null || r.element != null || wire.contains("[]") || wire.isEmpty() || r instanceof Linear || r instanceof Count) {
            return null;
        }
        CodeBlock codec = scalar(w, f, f.type, r, wire);
        // a table decodes only where no two keys share a leaf
        if (codec != null && (r instanceof Table || r instanceof EnumTable)) {
            Map<String, String> table = r instanceof EnumTable e ? e.table : ((Table) r).table;
            if (r instanceof Table && f.documentedValues != null || table.containsValue(Rule.NOT_SENT)
                || new HashSet<>(table.values()).size() != table.size()) {
                return null;
            }
        }
        return codec == null ? null : new Reader(wire, codec);
    }

    /** A codec of a list of strings for a list field of strings or of an enum's values. */
    private static CodeBlock strings(WindowWire w, Type t, CodeBlock codec) {
        if (t instanceof ListOf l && l.element() instanceof Scalar s && s.kind() == ScalarKind.STRING) {
            return codec;
        }
        if (t instanceof ListOf l && l.element() instanceof EnumRef e && e.type().external == null) {
            ClassName type = enumClass(w, e);
            return CodeBlock.of("$L.xmapEach($T::of, $T::value)", codec, type, type);
        }
        return null;
    }

    private static CodeBlock list(WindowWire w, Type t) {
        if (t instanceof ListOf l && l.element() instanceof Scalar s) {
            return switch (s.kind()) {
                case STRING -> CodeBlock.of("$T.STRINGS", CODEC);
                case INT -> CodeBlock.of("$T.INTS", CODEC);
                case FLOAT -> throw handCodec(w, null, null);
                case BOOL -> null;
            };
        }
        return strings(w, t, CodeBlock.of("$T.STRINGS", CODEC));
    }

    /**
     * The codec of a rule onto one leaf for a value of type {@code t}: identity, value table (with the fallback of an open
     * enum), affix, Molang, bitset, packed bit, linear number, item descriptor; null if none.
     */
    private static CodeBlock scalar(WindowWire w, Field f, Type t, Rule r, String wire) {
        CodeBlock codec = rule(w, f, t, r);
        ApiModel.WindowLimit limit = codec == null || w.window() == null ? null : f.windowLimits.get(w.window().since());
        // This version's BDS takes less than the builder checks: the bound is sent, with a report entry
        return limit == null ? codec : CodeBlock.of("$L.clamped($S, $L, $L)", codec, f.json != null ? f.path : f.java,
            ValueClassSource.bound(limit.min()), ValueClassSource.bound(limit.max()));
    }

    private static CodeBlock rule(WindowWire w, Field f, Type t, Rule r) {
        return switch (r) {
            case Identity i -> identity(w, t, r.nbt);
            case Affix a when "string".equals(r.nbt) -> {
                CodeBlock affix = CodeBlock.of("$T.affix($S, $S)", CODEC, a.prefix, a.suffix);
                yield t instanceof Scalar s && s.kind() == ScalarKind.STRING ? affix
                    : t instanceof EnumRef e && e.type().external == null ? CodeBlock.of("$L.xmap($T::of, $T::value)", affix, enumClass(w, e), enumClass(w, e)) : null;
            }
            case Molang m -> throw handCodec(w, f, r);
            case Bitset bitset -> {
                Map<String, CodeBlock> bits = new LinkedHashMap<>();
                new TreeMap<>(bitset.bits).forEach((k, v) -> bits.put(k, CodeBlock.of("$LL", v)));
                yield strings(w, t, CodeBlock.of("$T.bits($S, $N)", CODEC, r.nbt, w.constants.map(w.strip(r.wire), CodecConstants.BITS, bits)));
            }
            case PackedBits p -> throw handCodec(w, f, r);
            // Codec.linear("int").divide(90).wrap(4): the rule's data; a boolean or a rounding other than truncation has none
            case Linear linear when t instanceof Scalar s && s.kind() != ScalarKind.BOOL && s.kind() != ScalarKind.STRING
                && (linear.rounding == null || linear.rounding.mode.equals("truncate")) -> linear.code(CODEC, r.nbt);
            case Linear linear -> throw handCodec(w, f, r);
            case Count c -> identity(w, t, r.nbt);
            case Descriptor d when !d.writesHolder() -> throw handCodec(w, f, r);
            case Table x -> table(w, f, t, r, x.table, f.documentedValues);
            case EnumTable x -> table(w, f, t, r, x.table, null);
            default -> null;
        };
    }

    /** A value table, with the fallback of an open enum's undocumented values where they agree; {@code <not sent>} removes the leaf. */
    private static CodeBlock table(WindowWire w, Field f, Type t, Rule r, Map<String, String> table, List<String> documented) {
        String fallback = null;
        if (documented != null) {
            Set<String> outputs = new TreeSet<>();
            table.forEach((k, v) -> {
                if (!documented.contains(k)) {
                    outputs.add(v);
                }
            });
            fallback = outputs.size() == 1 ? outputs.iterator().next() : null;
        }
        Map<String, CodeBlock> entries = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : new TreeMap<>(table).entrySet()) {
            if (fallback != null && !documented.contains(e.getKey()) && e.getValue().equals(fallback)) {
                continue;
            }
            entries.put(e.getKey(), e.getValue().equals(Rule.NOT_SENT) ? CodeBlock.of("$T.REMOVE", CODEC) : literal(e.getValue() + " (" + r.nbt + ")"));
        }
        // the table is a constant of the class, named after its leaf
        String map = w.constants.map(w.strip(r.wire), CodecConstants.TABLE, entries);
        CodeBlock tail = fallback == null ? CodeBlock.of("$N", map) : CodeBlock.of("$N, $L", map, fallback.equals(Rule.NOT_SENT) ? CodeBlock.of("$T.REMOVE", CODEC)
            : literal(fallback + " (" + r.nbt + ")"));
        CodeBlock codec = CodeBlock.of("$T.table($L)", CODEC, tail);
        if (t instanceof EnumRef e && e.type().external == null) {
            ClassName type = enumClass(w, e);
            return CodeBlock.of("$L.xmap($T::of, $T::value)", codec, type, type);
        }
        if (t instanceof EnumRef e) {
            TypeName type = ApiSource.typeName(w.component(), t, true);
            return CodeBlock.of("$L.<$T>comap(v -> v.$N())", codec, type, e.type().accessor);
        }
        if (t instanceof Scalar s && s.kind() == ScalarKind.BOOL) {
            return CodeBlock.of("$L.xmap($T::valueOf, $T::valueOf)", codec, Boolean.class, String.class);
        }
        if (t instanceof Scalar s && s.kind() == ScalarKind.STRING) {
            return codec;
        }
        if (t instanceof Scalar s) {
            // a number's key is the number as add-on JSON writes it
            TypeName type = ApiSource.typeName(w.component(), t, true);
            return CodeBlock.of("$L.<$T>comap(v -> $T.key(v))", codec, type, WireSource.WIRE);
        }
        return null;
    }

    private static CodeBlock identity(WindowWire w, Type t, String nbt) {
        if (nbt == null) {
            return null;
        }
        List<String> numeric = List.of("byte", "short", "int", "long", "float", "double");
        if (t instanceof EnumRef e && nbt.equals("string")) {
            if (e.type().external != null) {
                return CodeBlock.of("$T.STRING.<$T>comap(v -> v.$N())", CODEC, ApiSource.typeName(w.component(), t, true), e.type().accessor);
            }
            ClassName type = enumClass(w, e);
            return CodeBlock.of("$T.STRING.xmap($T::of, $T::value)", CODEC, type, type);
        }
        if (t instanceof Scalar s) {
            return switch (s.kind()) {
                case BOOL -> nbt.equals("byte") ? CodeBlock.of("$T.BOOL", CODEC) : numeric.contains(nbt) || nbt.equals("string") ? boolAs(w, nbt) : null;
                case STRING -> nbt.equals("string") ? CodeBlock.of("$T.STRING", CODEC) : null;
                case INT -> List.of("byte", "short", "int").contains(nbt) ? CodeBlock.of("$T.$N", CODEC, nbt.toUpperCase(java.util.Locale.ROOT))
                    : numeric.contains(nbt) ? noCodec(w) : nbt.equals("string") ? CodeBlock.of("$T.STRING.xmap($T::valueOf, $T::valueOf)", CODEC, Integer.class, String.class) : null;
                case FLOAT -> nbt.equals("float") ? CodeBlock.of("$T.FLOAT", CODEC) : numeric.contains(nbt) ? noCodec(w)
                    : nbt.equals("string") ? CodeBlock.of("$T.STRING.xmap($T::valueOf, $T::valueOf)", CODEC, Float.class, String.class) : null;
            };
        }
        return null;
    }

    /** A boolean as its text. Encode only. A boolean as a number other than a byte has no generic codec. */
    private static CodeBlock boolAs(WindowWire w, String nbt) {
        if (!nbt.equals("string")) {
            throw handCodec(w, null, null);
        }
        return CodeBlock.of("$T.table($T.of(\"true\", \"true\", \"false\", \"false\")).xmap($T::valueOf, $T::valueOf)", CODEC, Map.class,
            Boolean.class, String.class);
    }

    /** A rule no generic codec describes (none of today's fields needs one: their hand codecs cover them). */
    private static GenerationException handCodec(WindowWire w, Field f, Rule r) {
        return new GenerationException(w.id() + (f == null ? "" : " " + f.path) + ": no generic codec for "
            + (r == null ? "this number or list type" : "the " + r.kind() + " rule onto " + r.wire) + "; name a hand codec for it in HandTransforms");
    }

    /** A number type other than byte, short and int for an int, float for a float: {@link #handCodec}. */
    private static CodeBlock noCodec(WindowWire w) {
        throw handCodec(w, null, null);
    }

    private static ClassName enumClass(WindowWire w, EnumRef e) {
        return (ClassName) ApiSource.typeName(w.component(), e, true);
    }
}
