package dev.opencollab.paletter.tools.generate.component;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.palantir.javapoet.CodeBlock;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Comp;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Field;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Kind;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ListOf;
import dev.opencollab.paletter.tools.generate.component.ApiModel.MapOf;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ObjRef;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ObjType;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Scalar;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ScalarKind;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Type;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Vec3;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Window;
import dev.opencollab.paletter.tools.generate.component.ComponentGenerator.GenerationException;
import dev.opencollab.paletter.tools.model.rule.Constant;
import dev.opencollab.paletter.tools.model.rule.Descriptor;
import dev.opencollab.paletter.tools.model.rule.EmptyMap;
import dev.opencollab.paletter.tools.model.rule.Identity;
import dev.opencollab.paletter.tools.model.rule.Molang;
import dev.opencollab.paletter.tools.model.rule.Rule;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static dev.opencollab.paletter.tools.generate.component.WireSource.NBT_MAP;
import static dev.opencollab.paletter.tools.generate.component.WireSource.WIRE;
import static dev.opencollab.paletter.tools.generate.component.WireSource.WIRE_NODE;
import static dev.opencollab.paletter.tools.generate.component.WireValues.literal;

/**
 * The body of one protocol window of a component's encoder: the window's constants, then per field its value rules or
 * its absent leaves, then the hand transforms (see {@link WireSource} for the semantics). The window, the leaves fields
 * own in it and the owner of each are fixed when it is made; only the code being written grows.
 */
final class WindowWire {
    private final Comp c;
    /** The window, or null for a component without a mapping. */
    private final Window window;
    /** Whether the encoder is called from outside (a standalone type of the definition core): it handles a null value. */
    private final boolean exposed;
    /** The leaves a transformed field writes in any window of the component ({@link ComponentWire#transformedLeaves}). */
    private final Set<String> transformed;
    /** Value leaves of the window (owned leaves), and the field owning each. */
    private final Set<String> owned = new TreeSet<>();
    private final Map<String, Field> ownerOf = new LinkedHashMap<>();
    /** The owning component of each leaf several components of the kind write ({@link SharedLeaves}). */
    private final Map<String, String> sharedOwners;
    /** The tables and value sets of the codec class, as constants ({@link CodecConstants}). */
    final CodecConstants constants;

    /** The rules (as JSON) a codec writes through {@code ops.field}: the write-only code leaves them out. */
    final Set<String> suppressed = new java.util.HashSet<>();
    /** The list fields a codec describes through {@code ops.list}: the write-only code leaves their elements out. */
    final Set<String> listed = new java.util.HashSet<>();

    private CodeBlock.Builder b = CodeBlock.builder();
    private int vars;

    /**
     * A top-level piece of a codec window: a field, a constant, a write-only block. The windows of a component are merged unit
     * by unit ({@link ComponentWire}).
     */
    record Unit(CodeBlock code) {
    }

    /** The units of a codec window, cut by {@link #cut}. */
    final List<Unit> units = new ArrayList<>();

    /** Ends a unit of a codec window; local names start again in each unit, so equal units of two windows are equal text. */
    void cut() {
        CodeBlock unit = b.build();
        if (!unit.isEmpty()) {
            units.add(new Unit(unit));
        }
        b = CodeBlock.builder();
        vars = 0;
    }

    WindowWire(Comp c, Window window, boolean exposed, Set<String> transformed, Map<String, String> sharedOwners, CodecConstants constants) {
        this.constants = constants;
        this.c = c;
        this.window = window;
        this.exposed = exposed;
        this.transformed = transformed;
        this.sharedOwners = sharedOwners;
        if (window != null && window.sent()) {
            collectOwned(c.root, false);
            collectOwned(c.root, true);
        }
    }

    /** @return the code of the window's codec; its {@link #units} too */
    CodeBlock body() {
        bodyCode();
        cut();
        return CodeBlock.join(units.stream().map(Unit::code).toList(), "");
    }

    private void bodyCode() {
        Window w = window;
        if (w != null && !w.sent()) {
            // BDS of these protocols does not send the component (server only, or it rejects it): leave it out, say so.
            // Server only in every protocol, it is no error to use: nothing to report
            if (w.absent()) {
                b.addStatement("ops.drop($S)", "does not exist in this Bedrock version");
            } else if (c.serverOnly != null && !c.serverOnly.bounded()) {
                b.add("// server only: BDS sends nothing to clients\n");
            } else {
                b.addStatement("ops.drop($S)", "is not sent to clients (BDS: " + w.status() + ")");
            }
            return;
        }
        if (exposed && w != null) {
            absentObject(w);
            cut();
        }
        if (w != null) {
            for (Map.Entry<String, String> e : w.constants().entrySet()) {
                String path = strip(e.getKey());
                if (!path.contains("[]") && transformed.stream().noneMatch(leaf -> path.equals(leaf) || path.startsWith(leaf + "."))) {
                    b.addStatement("ops.constant($S, $L)", path, literal(e.getValue()));
                    cut();
                }
            }
        }
        if (c.transform != null) {
            CodecFields.transform(this, c.transform);
            return;
        }
        if (w == null) {
            b.addStatement("ops.drop($S)", "has no known wire mapping");
            return;
        }
        CodecFields.fields(this, c.root);
    }

    /**
     * For a standalone type: without it ({@code c} null) the definition gets what BDS sent when its object was left out,
     * the absent values of the object and of each of its fields.
     */
    private void absentObject(Window w) {
        Map<String, String> absent = new TreeMap<>();
        JsonObject fields = w.mapping().has("fields") ? w.mapping().getAsJsonObject("fields") : new JsonObject();
        for (Map.Entry<String, JsonElement> e : fields.entrySet()) {
            JsonObject field = e.getValue().getAsJsonObject();
            if ((e.getKey().equals(c.standalonePath) || e.getKey().startsWith(c.standalonePath + ".")) && field.has("whenAbsent")) {
                field.getAsJsonObject("whenAbsent").entrySet().forEach(a -> {
                    String before = absent.putIfAbsent(a.getKey(), a.getValue().getAsString());
                    if (before != null && !before.equals(a.getValue().getAsString())) {
                        throw new GenerationException(c.id + ": " + a.getKey() + " is " + before + " and " + a.getValue().getAsString()
                            + " without " + c.standalonePath);
                    }
                });
            }
        }
        // encoding a definition without it: what BDS sent then, and nothing more
        b.beginControlFlow("if (!ops.decoding() && c == null)");
        absent.forEach((path, value) -> b.addStatement("ops.constant($S, $L)", path,
            value.equals("omitted") ? CodeBlock.of("$T.REMOVE", CodecFields.CODEC) : literal(value)));
        b.addStatement("return null");
        b.endControlFlow();
    }

    /** What a report entry names: the {@code NAME} of the component, or of a standalone type ({@code menu_category}). */
    CodeBlock name() {
        return CodeBlock.of("$T.NAME", ApiSource.className(c));
    }

    Window window() {
        return window;
    }

    /** The code of the generic fields of the root's holder rules and transforms, as the write-only encoder has it. */
    CodeBlock code(java.util.function.Consumer<CodeBlock.Builder> body) {
        CodeBlock.Builder all = b;
        b = CodeBlock.builder();
        body.accept(b);
        CodeBlock code = b.build();
        b = all;
        return code;
    }

    /** Whether the generic encoding skips the field at this level (a transform, a holder descriptor, or held leaves). */
    boolean skipped(ObjType o, Field f) {
        Set<String> held = new TreeSet<>();
        for (Field x : o.fields) {
            for (Rule r : rules(x)) {
                if (r instanceof Descriptor d && d.writesHolder()) {
                    d.leaves().forEach(leaf -> held.add(strip(leaf)));
                }
            }
        }
        return f.transform != null || WireRules.writesHolder(window, f) || writesOnly(f, held);
    }

    /**
     * Whether the write-only code writes a constant rule of the field: what its presence switches on, where no field owns the
     * leaf, or a value form's where the owner may be unset. An owner with a default always writes the leaf: the form's
     * constant is that default (interact_button's string form's {@code requires_interact} 1), and would overwrite a value set.
     */
    boolean presenceConstant(Field f, String wire, String prefix) {
        return (!owned.contains(wire) || f.form != null && ownerOf.get(wire).nullable()) && placeable(wire, prefix);
    }

    /**
     * The leaves BDS sends for a field that is not set, relative to the prefix: the literal, or null to leave it out. An
     * object's are its own and its fields'; a leaf another field owns is that field's business.
     */
    Map<String, CodeBlock> absentLeaves(Field f, String prefix) {
        Map<String, CodeBlock> leaves = new LinkedHashMap<>();
        absentLeaves(f, f, prefix, leaves);
        return leaves;
    }

    private void absentLeaves(Field subject, Field f, String prefix, Map<String, CodeBlock> leaves) {
        for (Map.Entry<String, String> e : WireRules.whenAbsent(window, f).entrySet()) {
            String wire = strip(e.getKey());
            Field owner = ownerOf.get(wire);
            if (owner != null && !within(owner, subject) || !placeable(wire, prefix) || leaves.containsKey(relative(wire, prefix))) {
                continue;
            }
            leaves.put(relative(wire, prefix), e.getValue().equals("omitted") ? null : literal(e.getValue()));
        }
        if (f.type instanceof ObjRef r) {
            for (Field child : r.wire().fields) {
                if (child.transform == null && !WireRules.writesHolder(window, child)) {
                    absentLeaves(subject, child, prefix, leaves);
                }
            }
        }
    }

    /**
     * When a set field has no leaf in this window, which is reported ({@code ops.drop}): a value other than its default, a
     * non-empty list, or any value; null where the field writes something (a value rule, a constant it switches on, an
     * object's fields, a list's elements) or BDS drops it without a word.
     */
    CodeBlock unmappedWhen(Field f) {
        List<Rule> rules = rules(f);
        boolean mapped = rules.stream().anyMatch(Rule::writesValue);
        if (f.type instanceof ObjRef) {
            return null;
        }
        if (f.type instanceof ListOf l && l.element() instanceof ObjRef r) {
            return mapped || listed.contains(f.path) || listPath(r.wire(), "") != null ? null
                : CodeBlock.of("x -> x.$N() != null && !x.$N().isEmpty()", f.java, f.java);
        }
        if (mapped || rules.stream().anyMatch(x -> x instanceof Constant)) {
            return null;
        }
        JsonObject m = WireRules.mappingOf(window, f);
        if (m != null && m.get("status").getAsString().equals("dropped")) {
            return null;
        }
        boolean nullable = ApiSource.nullable(f);
        if (f.defaultValue != null) {
            CodeBlock literal = ApiSource.literal(c, f.type, f.defaultValue);
            CodeBlock differs = ApiSource.primitive(f) ? CodeBlock.of("x.$N() != $L", f.java, literal)
                : CodeBlock.of("!$T.equals(x.$N(), $L)", Objects.class, f.java, literal);
            return nullable ? CodeBlock.of("x -> x.$N() != null && $L", f.java, differs) : CodeBlock.of("x -> $L", differs);
        }
        return nullable ? CodeBlock.of("x -> x.$N() != null", f.java) : CodeBlock.of("x -> true");
    }

    /** The report of {@link #unmappedWhen}: {@code does not exist in this Bedrock version} or {@code has no known wire mapping}. */
    String unmappedMessage(Field f) {
        JsonObject mapping = WireRules.mappingOf(window, f);
        String json = f.json == null ? f.java : f.path;
        boolean unknown = mapping != null && "rejected".equals(mapping.get("status").getAsString()) && mapping.has("unknownToBds")
            && mapping.get("unknownToBds").getAsBoolean();
        return json + (unknown ? " does not exist in this Bedrock version" : " has no known wire mapping");
    }

    /** @return the owner of a leaf several components write, or null */
    String sharedOwner(String path) {
        return shared("out", path);
    }

    /**
     * Who writes each leaf: the field whose value rule targets it, else the transformed field whose observations touch it.
     * A value rule comes first (the pass with {@code transformed} false): the variants of a transformed field can move a
     * sibling's leaf (they are compared with the control when BDS rejected the base), and the sibling's own rule still
     * writes that leaf.
     */
    private void collectOwned(ObjType o, boolean transformed) {
        for (Field f : o.fields) {
            if (transformed && (f.transform != null || WireRules.writesHolder(window, f))) {
                for (Rule r : Rule.all(WireRules.mappingOf(window, f))) {
                    String wire = strip(r.wire);
                    owned.add(wire);
                    ownerOf.putIfAbsent(wire, f);
                }
                for (String wire : WireRules.whenAbsent(window, f).keySet()) {
                    owned.add(strip(wire));
                    ownerOf.putIfAbsent(strip(wire), f);
                }
            }
            ObjType child = WireRules.objectOf(f.type);
            if (!transformed) {
                for (Rule r : rules(f)) {
                    if (r.writesValue()) {
                        owned.add(strip(r.wire));
                        ownerOf.putIfAbsent(strip(r.wire), f);
                        if (r instanceof Descriptor d) {
                            d.leaves().forEach(leaf -> {
                                owned.add(strip(leaf));
                                ownerOf.putIfAbsent(strip(leaf), f);
                            });
                        }
                    }
                }
                if (child != null && f.type instanceof ListOf) {
                    String list = listPath(child, "");
                    if (list != null) {
                        ownerOf.putIfAbsent(list, f);
                    }
                }
            }
            if (child != null) {
                collectOwned(child, transformed);
            }
        }
    }

    /** Wire paths of traits are relative to their element of {@code traits}. */
    String strip(String wire) {
        return strip(c, wire);
    }

    static String strip(Comp c, String wire) {
        if (c.kind == Kind.TRAIT && wire.startsWith("traits[].")) {
            return wire.substring("traits[].".length());
        }
        return wire;
    }

    /** The value rules of a field in the window; for a vector also those of its x/y/z object form. */
    List<Rule> rules(Field f) {
        List<Rule> rules = new ArrayList<>(WireRules.rulesOf(window, f));
        if (f.type instanceof Vec3) {
            // The x/y/z children of the object form write the same leaves as the elements of the array form
            for (String axis : List.of("x", "y", "z")) {
                for (Rule r : Rule.all(window.field(f.path + "." + axis))) {
                    if (r.writesValue()) {
                        r.element = List.of("x", "y", "z").indexOf(axis);
                        rules.add(r);
                    }
                }
            }
            Map<String, Rule> byLeaf = new LinkedHashMap<>();
            for (Rule r : rules) {
                byLeaf.putIfAbsent(r.wire + " " + r.kind(), r);
            }
            rules = new ArrayList<>(byLeaf.values());
        }
        return rules;
    }

    Comp component() {
        return c;
    }

    String id() {
        return c.id;
    }

    /** The code being written. */
    CodeBlock.Builder code() {
        return b;
    }

    /** A fresh local variable name. */
    String local(String prefix) {
        return prefix + (vars++);
    }

    // ---- Fields ------------------------------------------------------------------------------------------------------

    /** Whether the field's value rules write nothing but the leaves. */
    private boolean writesOnly(Field f, Set<String> leaves) {
        List<Rule> written = rules(f).stream().filter(Rule::writesValue).toList();
        return !written.isEmpty() && written.stream().allMatch(r -> leaves.contains(strip(r.wire)));
    }

    /** The wire list a list field's elements go to: the list part of any rule of a field inside the element. */
    String listPath(ObjType element, String prefix) {
        int depth = prefix.isEmpty() ? 0 : prefix.split("\\[]", -1).length - 1;
        for (String wire : allWires(element)) {
            if (!prefix.isEmpty() && !wire.startsWith(prefix + ".")) {
                continue;
            }
            int at = -1;
            int from = 0;
            for (int i = 0; i <= depth; i++) {
                at = wire.indexOf("[]", from);
                if (at < 0) {
                    break;
                }
                from = at + 2;
            }
            if (at > 0) {
                return wire.substring(0, at);
            }
        }
        return null;
    }

    private List<String> allWires(ObjType o) {
        List<String> wires = new ArrayList<>();
        for (Field f : o.fields) {
            for (Rule r : WireRules.rulesOf(window, f)) {
                wires.add(strip(r.wire));
            }
            ObjType child = WireRules.objectOf(f.type);
            if (child != null) {
                wires.addAll(allWires(child));
            }
        }
        return wires;
    }

    static boolean placeable(String wire, String prefix) {
        if (!prefix.isEmpty() && !wire.startsWith(prefix + ".")) {
            return false;
        }
        String rel = prefix.isEmpty() ? wire : wire.substring(prefix.length() + 1);
        return !rel.contains("[]");
    }

    static String relative(String wire, String prefix) {
        return prefix.isEmpty() ? wire : wire.equals(prefix) ? "" : wire.substring(prefix.length() + 1);
    }

    // ---- Absent fields -----------------------------------------------------------------------------------------------

    /** Whether a field is the subject or inside it. */
    private static boolean within(Field field, Field subject) {
        if (field == subject) {
            return true;
        }
        ObjType child = WireRules.objectOf(subject.type);
        if (child == null) {
            return false;
        }
        for (Field f : child.fields) {
            if (within(field, f)) {
                return true;
            }
        }
        return false;
    }

    /** @return the owner of a leaf several components write, or null; leaves are shared only at the component's top node */
    private String shared(String node, String path) {
        return node.equals("out") ? sharedOwners.get(path) : null;
    }
}
