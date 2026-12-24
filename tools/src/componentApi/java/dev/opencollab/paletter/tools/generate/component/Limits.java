package dev.opencollab.paletter.tools.generate.component;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Comp;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Field;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ListOf;
import dev.opencollab.paletter.tools.generate.component.ApiModel.MapOf;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ObjType;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Scalar;
import dev.opencollab.paletter.tools.generate.component.ApiModel.ScalarKind;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Window;
import dev.opencollab.paletter.tools.generate.component.ApiModel.WindowLimit;
import dev.opencollab.paletter.tools.generate.component.ComponentGenerator.GenerationException;
import dev.opencollab.paletter.tools.model.Schema;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The limits BDS puts on the values of a field and between fields ({@code bds-feedback.json}), which the generated records
 * check: ranges, steps, orders of two numbers, values a field conflicts with, forms of an object that exclude each other.
 */
final class Limits {
    private static final Pattern RANGE = Pattern.compile("range (-?[\\d.]+) (-?[\\d.]+)");
    private static final Pattern MIN = Pattern.compile("min (-?[\\d.]+)");
    private static final Pattern MAX = Pattern.compile("max (-?[\\d.]+)");

    private final Hand hand;
    private final ApiModel model;

    Limits(Hand hand, ApiModel model) {
        this.hand = hand;
        this.model = model;
    }

    /** A field's limits in one bundled version, and who states each: the build whose BDS does, or {@code docs}. */
    private record Bounds(Double min, String minBy, Double max, String maxBy) {
    }

    /**
     * The limits of a number field, which the record's constructor checks: per bundled version, the docs' range with the
     * limits its BDS states over it (its schema; the content log, read from the newest release, for every version), of which
     * the builder takes the widest. A protocol window whose BDS takes less clamps a value outside when it is encoded, with a
     * report entry ({@link Field#windowLimits}). Also the values of an integer enum, and the step of its rule (numbers and
     * vectors). Only numbers have the others.
     *
     * @param docsRange the docs' range of the field, or null
     * @param observed  the field's (or value form's) mapping in the newest window, or null
     */
    void limits(Comp c, Field f, String feedbackPath, JsonObject docsRange, List<JsonElement> enumValues, JsonObject observed) {
        if (observed != null && observed.has("rules")) {
            for (JsonElement rule : observed.getAsJsonArray("rules")) {
                if (rule.getAsJsonObject().has("multipleOf")) {
                    f.multipleOf = rule.getAsJsonObject().get("multipleOf").getAsDouble();
                }
            }
        }
        if (!(f.type instanceof Scalar s && (s.kind() == ScalarKind.INT || s.kind() == ScalarKind.FLOAT))) {
            return;
        }
        Double docsMin = docsRange != null && docsRange.has("min") ? docsRange.get("min").getAsDouble() : null;
        Double docsMax = docsRange != null && docsRange.has("max") ? docsRange.get("max").getAsDouble() : null;
        Map<Window, List<String>> windows = new LinkedHashMap<>();
        Map<String, Bounds> byBuild = new LinkedHashMap<>();
        for (Window w : c.windows) {
            if (!w.absent() && !w.status().equals("rejected")) {
                windows.put(w, model.builds(w));
                model.builds(w).forEach(build -> byBuild.put(build, bounds(c, feedbackPath, build, docsMin, docsMax)));
            }
        }
        if (byBuild.isEmpty()) {
            // no capture accepts it: the schema the model was merged with and the content log
            byBuild.put(hand.bdsVersion(), bounds(c, feedbackPath, hand.bdsVersion(), docsMin, docsMax));
        }
        f.min = byBuild.values().stream().anyMatch(b -> b.min() == null) ? null : byBuild.values().stream().mapToDouble(Bounds::min).min().orElseThrow();
        f.max = byBuild.values().stream().anyMatch(b -> b.max() == null) ? null : byBuild.values().stream().mapToDouble(Bounds::max).max().orElseThrow();
        f.minSource = source(byBuild, Bounds::min, Bounds::minBy, f.min);
        f.maxSource = source(byBuild, Bounds::max, Bounds::maxBy, f.max);
        windows.forEach((w, builds) -> {
            // shortcut: the versions of one window share its encoder, which clamps to the narrowest of them; split windows by
            // limits when a build widens a range without a wire change
            Double min = builds.stream().map(b -> byBuild.get(b).min()).filter(Objects::nonNull).max(Double::compare).orElse(null);
            Double max = builds.stream().map(b -> byBuild.get(b).max()).filter(Objects::nonNull).min(Double::compare).orElse(null);
            if (w.sent() && !builds.isEmpty() && (!Objects.equals(min, f.min) || !Objects.equals(max, f.max))) {
                f.windowLimits.put(w.since(), new WindowLimit(min, max, Docs.bundled(model, builds)));
            }
        });
        if (!f.windowLimits.isEmpty() && (f.transform != null || c.transform != null)) {
            throw new GenerationException(c.id + " " + f.path + ": " + String.join(", ", f.windowLimits.values().stream().map(WindowLimit::versions).toList())
                + " take less than the builder checks, which its hand codec does not clamp; clamp it there (Codec.clamped)");
        }
        if (s.kind() == ScalarKind.INT && !enumValues.isEmpty()) {
            f.allowed = enumValues.stream().map(JsonElement::getAsDouble).toList();
        }
    }

    /**
     * A build's limits: what its BDS states wins over the docs' (a limit it does not state stays the docs': BDS refuses a
     * value past it some other way, or the conformance suite shows it accepted one).
     */
    private Bounds bounds(Comp c, String path, String build, Double min, Double max) {
        Schema schema = hand.schema(build);
        String minBy = "docs";
        String maxBy = "docs";
        for (String note : hand.notes(c, path, schema)) {
            String by = schema.states(c.id, path, note) ? build : hand.bdsVersion();
            Matcher range = RANGE.matcher(note);
            Matcher low = MIN.matcher(note);
            Matcher high = MAX.matcher(note);
            if (range.matches() || low.matches()) {
                min = Double.parseDouble((range.matches() ? range : low).group(1));
                minBy = by;
            }
            if (range.matches() || high.matches()) {
                max = Double.parseDouble(range.matches() ? range.group(2) : high.group(1));
                maxBy = by;
            }
        }
        return new Bounds(min, minBy, max, maxBy);
    }

    /** Who states a limit: {@code docs}, {@code every bundled version}, or the versions whose BDS does ("Bedrock 26.60"). */
    private String source(Map<String, Bounds> byBuild, Function<Bounds, Double> limit, Function<Bounds, String> by, Double value) {
        Set<String> bds = new LinkedHashSet<>();
        byBuild.values().stream().filter(b -> Objects.equals(value, limit.apply(b))).map(by).filter(s -> !s.equals("docs")).forEach(bds::add);
        return value == null ? null : bds.isEmpty() ? "docs" : bds.containsAll(byBuild.keySet()) ? "every bundled version"
            : Docs.bundled(model, List.copyOf(bds));
    }

    /**
     * The order BDS demands between two number fields of an object ({@code bds-feedback.json}: {@code order <low> <high>}
     * on the object's path, from "max value cannot be lower than min value"): the record's constructor checks it.
     */
    void orders(Comp c, ObjType o) {
        for (String note : hand.notes(c, c.standalone && !o.path.isEmpty() ? hand.standalonePrefix(c.id) + "." + o.path : o.path)) {
            Matcher order = Pattern.compile("order (\\S+) (\\S+)").matcher(note);
            if (!order.matches()) {
                continue;
            }
            Field low = o.fields.stream().filter(f -> order.group(1).equals(f.json)).findFirst().orElse(null);
            Field high = o.fields.stream().filter(f -> order.group(2).equals(f.json)).findFirst().orElse(null);
            if (low != null && high != null && number(low) && number(high)) {
                high.notBelow = low;
                high.notBelowSource = "BDS " + hand.bdsVersion();
            }
        }
    }

    static boolean number(Field f) {
        return f.type instanceof Scalar s && (s.kind() == ScalarKind.INT || s.kind() == ScalarKind.FLOAT);
    }

    /**
     * The value of another field BDS refuses a field with ({@code bds-feedback.json}: {@code conflicts <path> '<value>'} on
     * the field's path, from "Cannot use bone visibility feature with: minecraft:geometry.full_block"): the record's
     * constructor checks it. For a map or a list, which BDS takes empty beside that value, and a string field of the same
     * object.
     */
    void conflicts(Comp c, ObjType o) {
        for (Field f : o.fields) {
            if (f.path == null || !(f.type instanceof MapOf || f.type instanceof ListOf)) {
                continue;
            }
            for (String note : hand.notes(c, hand.feedbackPath(c, f.path))) {
                Matcher conflict = Pattern.compile("conflicts (\\S+) '(.*)'").matcher(note);
                if (!conflict.matches()) {
                    continue;
                }
                o.fields.stream().filter(other -> other != f && other.path != null && hand.feedbackPath(c, other.path).equals(conflict.group(1))
                    && other.type instanceof Scalar s && s.kind() == ScalarKind.STRING).findFirst().ifPresent(other -> {
                        f.conflictsWith = other;
                        f.conflictValue = conflict.group(2);
                        f.conflictSource = "BDS " + hand.bdsVersion();
                    });
            }
        }
    }

    private static final Pattern FORMS = Pattern.compile("constraint (\"[a-z_]+\"(?:/\"[a-z_]+\")*) cannot be combined with (\"[a-z_]+\"(?:/\"[a-z_]+\")*)");

    /**
     * The forms of an object BDS rejects together ({@code bds-feedback.json}: {@code constraint "origin"/"size" cannot be
     * combined with "min"/"max"} on the component, from the content log): the record's constructor allows one of them. Only
     * where the object has every field of both forms.
     */
    void forms(Comp c, ObjType o) {
        for (String note : hand.notes(c, c.standalone ? hand.standalonePrefix(c.id) : "")) {
            Matcher m = FORMS.matcher(note);
            if (!m.matches()) {
                continue;
            }
            List<List<Field>> forms = new ArrayList<>();
            for (String side : List.of(m.group(1), m.group(2))) {
                List<Field> form = new ArrayList<>();
                for (String name : side.replace("\"", "").split("/")) {
                    o.fields.stream().filter(f -> name.equals(f.json)).findFirst().ifPresent(form::add);
                }
                if (form.size() == side.split("/").length) {
                    forms.add(form);
                }
            }
            if (forms.size() == 2) {
                o.forms.addAll(forms);
                o.formsSource = "BDS " + hand.bdsVersion();
                forms.get(0).forEach(f -> f.otherForm = forms.get(1));
                forms.get(1).forEach(f -> f.otherForm = forms.get(0));
            }
        }
    }
}
