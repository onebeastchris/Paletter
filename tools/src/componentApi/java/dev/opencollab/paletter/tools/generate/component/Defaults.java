package dev.opencollab.paletter.tools.generate.component;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Comp;
import dev.opencollab.paletter.tools.generate.component.ApiModel.EnumRef;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Field;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ListOf;
import dev.opencollab.paletter.tools.generate.component.ApiModel.MapOf;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ObjRef;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ObjType;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Scalar;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ScalarKind;
import dev.opencollab.paletter.tools.generate.component.ApiModel.States;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Type;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Vec3;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Window;
import dev.opencollab.paletter.tools.model.rule.Constant;
import dev.opencollab.paletter.tools.model.rule.Linear;
import dev.opencollab.paletter.tools.model.rule.Rule;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The default of a field: the docs' default unless BDS of some bundled version sends something else when the field is
 * omitted. A field is primitive with a default only where leaving it out means the same in every version.
 */
final class Defaults {
    private final Hand hand;
    private final ApiModel model;

    Defaults(Hand hand, ApiModel model) {
        this.hand = hand;
        this.model = model;
    }

    /**
     * Applies the docs default unless BDS sends something else when the field is omitted, then settles the shape of every
     * boolean and number field without one ({@link #settle}), and says what each version sends for a nullable one left out.
     */
    void apply(Comp c, ObjType o) {
        docsDefaults(c, o);
        for (Field f : o.fields) {
            settle(c, o, f);
            if (f.nullable() && f.form == null) {
                f.leftOut = leftOut(c, f);
            }
        }
    }

    /**
     * The windows that send the component and have a result for the field (the newest sending window if none has one):
     * each decides the field's default.
     */
    private static List<Window> deciding(Comp c, Field f) {
        List<Window> out = new ArrayList<>();
        for (Window w : c.windows) {
            JsonObject m = w.sent() ? WireRules.mappingOf(w, f) : null;
            if (m != null && !(m.has("status") && Windows.NOT_GENERATED.equals(m.get("status").getAsString()))) {
                out.add(w);
            }
        }
        Window evidence = c.evidence(f.mappingKey);
        return !out.isEmpty() || evidence == null ? out : List.of(evidence);
    }

    /**
     * Applies the docs default unless BDS sends something else when the field is omitted; then the field stays unset
     * and {@link #settle} decides.
     */
    private void docsDefaults(Comp c, ObjType o) {
        for (Field f : o.fields) {
            ObjType child = WireRules.objectOf(f.type);
            if (child != null) {
                apply(c, child);
            }
            if (f.required || f.form != null && f.docsDefault == null) {
                if (f.form != null && f.type instanceof ListOf) {
                    f.defaultValue = new JsonArray();
                }
                continue;
            }
            JsonElement d = f.docsDefault;
            if (d == null || d.isJsonNull()) {
                continue;
            }
            if (hand.listed("noDefaults", c.id + ":" + f.path)) {
                f.defaultNote = "The docs give the default " + render(d) + ", which is not filled in: the field stays unset (see api.json noDefaults).";
                continue;
            }
            if (f.otherForm != null) {
                // a field of one of two forms (Limits#forms): unset tells the forms apart; the encoder applies the default
                f.defaultNote = "Unset by default, so that the form is known; unset in a box of this form, it is " + render(d) + ".";
                continue;
            }
            if (!fits(f.type, d)) {
                f.defaultNote = "The docs give the default " + d + ", which is not a value of this type; unset, BDS's behaviour applies.";
                continue;
            }
            String mismatch = null;
            if (f.transform == null && c.transform == null) {
                for (Window w : deciding(c, f)) {
                    if (mismatch == null && !WireRules.writesHolder(w, f)) {
                        mismatch = defaultMismatch(w, f, d);
                    }
                }
            }
            if (mismatch != null) {
                f.defaultNote = "The docs give the default " + render(d) + ", but " + mismatch + "; so it is unset by default, and the "
                    + "encoder sends what BDS sends then.";
                continue;
            }
            f.defaultValue = d;
        }
    }

    /**
     * A boolean or number field the docs give no usable default, or the one value of a component, is not nullable unless
     * leaving it out differs on the wire:
     * <ul>
     *     <li>nullable where BDS sends nothing for it when it is omitted, which no value can say, or where it writes
     *     nothing at all;</li>
     *     <li>else defaulting to the value whose encoding is what BDS sends when it is omitted (captured, data/model), where
     *     every version that shows it sends the same;</li>
     *     <li>nullable where versions differ, required where the newest that shows it is unknown. A default is never guessed.</li>
     * </ul>
     * Fields api.json lists as {@code optional}, value forms and hand-encoded fields keep their shape.
     */
    private void settle(Comp c, ObjType o, Field f) {
        boolean only = o == c.root && o.fields.stream().filter(x -> x.form == null).count() == 1;
        boolean number = f.type instanceof Scalar s && s.kind() != ScalarKind.STRING;
        boolean value = only && (f.type instanceof Scalar || f.type instanceof EnumRef);
        if (!(number || value) || f.required || f.defaultValue != null || f.form != null
            || f.keyedExtraOf != null || f.transform != null || c.transform != null || hand.listed("optional", c.id + ":" + f.path)) {
            return;
        }
        Window w = c.evidence(f.mappingKey);
        Map<String, String> absent = w == null ? Map.of() : WireRules.whenAbsent(w, f);
        if (absent.containsValue("omitted") || w == null || WireRules.rulesOf(w, f).stream().noneMatch(Rule::writesValue)) {
            // Omitting it differs on the wire, or it writes nothing at all: its shape says nothing about the wire
            return;
        }
        JsonElement sent = whenOmitted(w, f);
        if (sent == null) {
            f.required = true;
            return;
        }
        for (Window other : deciding(c, f)) {
            if (!WireRules.whenAbsent(other, f).isEmpty() && !sent.equals(whenOmitted(other, f))) {
                // An older version sends something else for it left out: nullable, and its Javadoc says what each sends
                return;
            }
        }
        f.defaultValue = sent;
        f.defaultNote = f.docsDefault == null ? "The docs give no default; this is what BDS sends when the field is omitted."
            : "The docs give the default " + render(f.docsDefault) + ", but BDS sends what this default sends when the field is omitted.";
    }

    /**
     * The value whose encoding is what BDS sends when the field is omitted, by every value rule; null if none is (or nothing
     * shows what BDS sends).
     */
    static JsonElement whenOmitted(Window w, Field f) {
        return valueFor(valueRules(w, f), WireRules.whenAbsent(w, f), f.type);
    }

    private static List<Rule> valueRules(Window w, Field f) {
        return WireRules.rulesOf(w, f).stream().filter(Rule::writesValue).toList();
    }

    /**
     * The value of a boolean, number, string or enum whose encoding by every rule is the literal on the rule's leaf
     * ({@code 1.5 (float)}); null if none is, or no literal is on a leaf of the rules.
     */
    static JsonElement valueFor(List<Rule> rules, Map<String, String> literals, Type t) {
        if (literals.isEmpty() || rules.isEmpty() || !(t instanceof Scalar || t instanceof EnumRef)) {
            return null;
        }
        List<JsonElement> candidates = new ArrayList<>();
        if (t instanceof EnumRef e) {
            e.type().values.forEach(v -> candidates.add(new JsonPrimitive(v)));
        } else if (((Scalar) t).kind() == ScalarKind.STRING) {
            for (String literal : literals.values()) {
                int unit = literal.lastIndexOf(" (");
                if (unit >= 0) {
                    candidates.add(new JsonPrimitive(literal.substring(0, unit)));
                }
            }
        } else if (((Scalar) t).kind() == ScalarKind.BOOL) {
            candidates.add(new JsonPrimitive(false));
            candidates.add(new JsonPrimitive(true));
        } else {
            // The value a leaf BDS sends when it is omitted comes from: the leaf itself, or back through a unit conversion
            for (Rule rule : rules) {
                String literal = literals.get(rule.wire);
                int unit = literal == null ? -1 : literal.lastIndexOf(" (");
                if (unit < 0) {
                    continue;
                }
                double v;
                try {
                    v = Double.parseDouble(literal.substring(0, unit));
                } catch (NumberFormatException e) {
                    continue;
                }
                if (rule instanceof Linear l) {
                    v = (v - l.offset) / l.scale;
                }
                if (((Scalar) t).kind() == ScalarKind.FLOAT) {
                    candidates.add(new JsonPrimitive(v));
                } else if (v == Math.rint(v)) {
                    candidates.add(new JsonPrimitive((long) v));
                }
            }
        }
        for (JsonElement candidate : candidates) {
            boolean compared = false;
            boolean same = true;
            for (Rule rule : rules) {
                String expected = literals.get(rule.wire);
                if (expected == null) {
                    continue;
                }
                String actual = rule.evaluate(candidate);
                compared = true;
                same &= actual != null && sameLiteral(expected, actual);
            }
            if (compared && same) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * What each bundled version sends for a nullable field left out, on the field's own value leaves: "Left out: Bedrock 26.30
     * sends nothing; Bedrock 26.40, 26.50 send the same as 1.5." Null where no capture shows it.
     */
    private String leftOut(Comp c, Field f) {
        Map<String, List<String>> versions = new LinkedHashMap<>();
        List<String> all = new ArrayList<>();
        for (Window w : c.windows) {
            String sent = w.sent() ? sentWhenLeftOut(w, f) : null;
            all.addAll(w.sent() ? model.builds(w) : List.of());
            if (sent != null && !model.builds(w).isEmpty()) {
                versions.computeIfAbsent(sent, k -> new ArrayList<>()).addAll(model.builds(w));
            }
        }
        if (versions.size() == 1 && versions.values().iterator().next().containsAll(all)) {
            return "Left out: every bundled version sends " + versions.keySet().iterator().next() + ".";
        }
        List<String> parts = new ArrayList<>();
        versions.forEach((sent, builds) -> parts.add(Docs.bundled(model, builds) + (builds.size() == 1 ? " sends " : " send ") + sent));
        return parts.isEmpty() ? null : "Left out: " + String.join("; ", parts) + ".";
    }

    /** What BDS of a window sends on a field's own value leaves when it is left out; null if no capture shows it. */
    private static String sentWhenLeftOut(Window w, Field f) {
        List<Rule> rules = valueRules(w, f);
        Map<String, String> absent = new TreeMap<>(WireRules.whenAbsent(w, f));
        absent.keySet().retainAll(rules.stream().map(r -> r.wire).toList());
        if (absent.isEmpty()) {
            return null;
        }
        if (absent.values().stream().allMatch("omitted"::equals)) {
            return "nothing";
        }
        JsonElement value = valueFor(rules, absent, f.type);
        return value != null ? "the same as " + render(value)
            : String.join(", ", absent.entrySet().stream().map(e -> "{@code " + e.getKey() + " = " + e.getValue() + "}").toList());
    }

    /**
     * The value forms flattened into fields of the component ({@code SelectionBox.enabled}), from what BDS sends:
     * <ul>
     *     <li>a form excludes ({@link Field#excludes}) every other field where add-on JSON has one value (no version sends
     *     the component), else the fields that write a leaf it writes; the wire carries the rest beside it, as set;</li>
     *     <li>a boolean or string form defaults to the value whose encoding is what the other forms send on its leaves (the
     *     object form's {@code enabled} 1 is {@code true}), or what the default of the field writing the leaf sends, where
     *     every version agrees; api.json {@code optional} keeps one nullable;</li>
     *     <li>an exclusive boolean form implies, for a field it shares a leaf with, the value whose encoding it sends there
     *     ({@code destructible_by_mining}'s {@code false} is seconds to destroy -1); where no version sends the component,
     *     it leaves the other fields at their defaults.</li>
     * </ul>
     */
    void forms(Comp c) {
        List<Window> sent = c.windows.stream().filter(Window::sent).toList();
        for (Field f : c.root.fields) {
            if (f.form == null || f.required) {
                continue;
            }
            for (Field g : c.root.fields) {
                if (g != f && (sent.isEmpty() || sent.stream().anyMatch(w -> sharesLeaf(w, f, g)))) {
                    f.excludes.add(g);
                }
            }
            if (sent.isEmpty()) {
                c.root.fields.stream().filter(g -> g.form == null).forEach(g -> g.impliedBy = f);
            }
            if (!(f.type instanceof Scalar s)) {
                continue;
            }
            if (!hand.listed("optional", c.id + ":" + f.path)) {
                f.defaultValue = agreed(sent, w -> formDefault(c, w, f));
            }
            if (s.kind() != ScalarKind.BOOL) {
                continue;
            }
            for (Field g : f.excludes) {
                if (g.form != null || g.defaultValue == null) {
                    continue;
                }
                for (boolean v : new boolean[] {false, true}) {
                    // Unset, the form is its default, and what that sends is g's default
                    if (f.defaultValue != null && f.defaultValue.getAsBoolean() == v) {
                        continue;
                    }
                    JsonElement value = agreed(sent, w -> implied(w, f, g, v));
                    if (value != null && !value.equals(g.defaultValue)) {
                        g.implied.put(v, value);
                        g.impliedBy = f;
                    }
                }
            }
        }
    }

    /** The one value every window gives, or null if one gives none or another. */
    private static JsonElement agreed(List<Window> windows, java.util.function.Function<Window, JsonElement> value) {
        JsonElement out = null;
        for (Window w : windows) {
            JsonElement v = value.apply(w);
            if (v == null || out != null && !out.equals(v)) {
                return null;
            }
            out = v;
        }
        return out;
    }

    /**
     * The form's value whose encoding is, on each of its leaves, the constant another form of the window sends there, else
     * what the default of the field writing the leaf sends; null if no value is.
     */
    private static JsonElement formDefault(Comp c, Window w, Field f) {
        Map<String, String> literals = new TreeMap<>();
        JsonObject forms = w.mapping().has("forms") ? w.mapping().getAsJsonObject("forms") : new JsonObject();
        forms.entrySet().stream().filter(e -> !e.getKey().equals(f.form)).flatMap(e -> Rule.all(e.getValue().getAsJsonObject()).stream())
            .filter(r -> r instanceof Constant k && r.nbt != null && !k.value.equals(Rule.NOT_SENT))
            .forEach(r -> literals.put(r.wire, ((Constant) r).value + " (" + r.nbt + ")"));
        for (Field g : c.root.fields) {
            for (Rule r : g == f || g.defaultValue == null ? List.<Rule>of() : valueRules(w, g)) {
                String literal = r.evaluate(g.defaultValue);
                if (literal != null) {
                    literals.putIfAbsent(r.wire, literal);
                }
            }
        }
        return valueFor(valueRules(w, f), literals, f.type);
    }

    /** The value of {@code g} whose encoding is, on the leaves it shares with boolean form {@code f}, what {@code f = v} sends. */
    private static JsonElement implied(Window w, Field f, Field g, boolean v) {
        Map<String, String> literals = new TreeMap<>();
        for (Rule r : valueRules(w, f)) {
            String literal = r.evaluate(new JsonPrimitive(v));
            if (literal != null) {
                literals.put(r.wire, literal);
            }
        }
        return valueFor(valueRules(w, g).stream().filter(r -> literals.containsKey(r.wire)).toList(), literals, g.type);
    }

    /** Whether a leaf field {@code f} (or a field of its objects) writes by value is one {@code g} (or its objects) writes too. */
    private static boolean sharesLeaf(Window w, Field f, Field g) {
        List<String> own = new ArrayList<>();
        List<String> other = new ArrayList<>();
        valueLeaves(w, f, own);
        valueLeaves(w, g, other);
        return own.stream().anyMatch(a -> other.stream().anyMatch(b -> a.equals(b) || entryOf(a, b) || entryOf(b, a)));
    }

    private static void valueLeaves(Window w, Field f, List<String> out) {
        valueRules(w, f).forEach(r -> out.add(r.wire));
        ObjType child = WireRules.objectOf(f.type);
        if (child != null) {
            child.fields.forEach(x -> valueLeaves(w, x, out));
        }
    }

    /** Whether a leaf is an entry of a map's leaf: {@code x.default} of {@code x{}}. */
    private static boolean entryOf(String leaf, String map) {
        return map.endsWith("{}") && leaf.startsWith(map.substring(0, map.length() - 2) + ".");
    }

    /** An object's documented default names its fields' values; they win over the fields' own defaults. */
    static void propagateDefaults(ObjType o) {
        for (Field f : o.fields) {
            ObjType child = WireRules.objectOf(f.type);
            if (child == null) {
                continue;
            }
            if (f.type instanceof ObjRef && f.docsDefault != null && f.docsDefault.isJsonObject()) {
                for (Field cf : child.fields) {
                    JsonElement value = f.docsDefault.getAsJsonObject().get(cf.json);
                    if (value != null) {
                        cf.docsDefault = value;
                    }
                }
            }
            propagateDefaults(child);
        }
    }

    static String render(JsonElement d) {
        return Docs.literal(d);
    }

    static boolean fits(Type t, JsonElement d) {
        return switch (t) {
            case Scalar s -> d.isJsonPrimitive() && switch (s.kind()) {
                case BOOL -> d.getAsJsonPrimitive().isBoolean();
                case INT, FLOAT -> d.getAsJsonPrimitive().isNumber();
                case STRING -> d.getAsJsonPrimitive().isString();
            };
            case EnumRef e -> d.isJsonPrimitive() && e.type().values.contains(d.getAsString());
            case Vec3 v -> d.isJsonArray() && d.getAsJsonArray().size() == 3 || d.isJsonObject();
            case ListOf l -> d.isJsonArray() && d.getAsJsonArray().asList().stream().allMatch(e -> fits(l.element(), e));
            case MapOf m -> d.isJsonObject() && d.getAsJsonObject().entrySet().stream().allMatch(e -> fits(m.value(), e.getValue()));
            case ObjRef r -> d.isJsonObject() && d.getAsJsonObject().keySet().stream().allMatch(k -> r.type().fields.stream().anyMatch(f -> k.equals(f.json)));
            case States s -> d.isJsonObject();
            case ApiModel.UnionRef u -> u.union().variants.stream().anyMatch(v -> fits(v.type, d));
            case ApiModel.ComponentRef r -> false;
            case ApiModel.MolangRef m -> d.isJsonPrimitive() && d.getAsJsonPrimitive().isString() || d.isJsonObject() && d.getAsJsonObject().has("expression");
        };
    }

    /** @return why the default contradicts BDS, or null if it is consistent (or nothing shows otherwise) */
    static String defaultMismatch(Window w, Field f, JsonElement d) {
        Map<String, String> absent = WireRules.whenAbsent(w, f);
        if (absent.isEmpty()) {
            return null;
        }
        if (f.type instanceof ObjRef r && d.isJsonObject()) {
            for (Field child : r.type().fields) {
                JsonElement v = d.getAsJsonObject().get(child.json);
                if (v == null) {
                    continue;
                }
                for (Rule rule : WireRules.rulesOf(w, child)) {
                    String leaf = rule.wire;
                    String expected = absent.get(leaf);
                    String actual = rule.evaluate(v);
                    if (expected != null && actual != null && !sameLiteral(expected, actual)) {
                        return "BDS sends " + leaf + " = " + expected + " when it is omitted";
                    }
                }
            }
            return null;
        }
        for (Rule rule : WireRules.rulesOf(w, f)) {
            String leaf = rule.wire;
            String expected = absent.get(leaf);
            if (expected == null || (expected.equals("omitted") && f.path != null && f.path.contains("[]"))) {
                continue;
            }
            String actual = rule.evaluate(d);
            if (actual == null) {
                continue;
            }
            if (!sameLiteral(expected, actual)) {
                return "BDS " + "sends " + leaf + " = " + (expected.equals("omitted") ? "nothing" : expected) + " when it is omitted";
            }
        }
        return null;
    }

    static boolean sameLiteral(String a, String b) {
        if (a.equals(b)) {
            return true;
        }
        int ia = a.lastIndexOf(" (");
        int ib = b.lastIndexOf(" (");
        if (ia < 0 || ib < 0 || !a.substring(ia).equals(b.substring(ib))) {
            return false;
        }
        try {
            return Double.parseDouble(a.substring(0, ia)) == Double.parseDouble(b.substring(0, ib));
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
