package dev.opencollab.paletter.tools.model;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.opencollab.paletter.tools.Console;
import dev.opencollab.paletter.tools.model.Model.Component;
import dev.opencollab.paletter.tools.model.Model.Field;
import dev.opencollab.paletter.tools.model.Model.JType;
import dev.opencollab.paletter.tools.model.Model.Range;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * What BDS's own JSON schemas say about the item and block components ({@code data/bds/<build>/schema.json}, written by
 * {@link SchemaExtract}), merged into the model by {@link Fixtures#apply}. The schemas are what BDS validates against, so
 * they come first: before what BDS told the generator in its content log ({@code bds-feedback.json}), the hand-written
 * errata and the creator docs.
 *
 * <p>Only the newest stable format of each component counts. Components and fields of the {@code beta} schema alone are
 * not merged (the add-on has no experiment to ask for them).
 */
public final class Schema {
    public static final String FILE = "schema.json";

    /** No schema: every merge is the identity. */
    public static final Schema NONE = new Schema("", new JsonObject(), null);

    private final String build;
    private final JsonObject json;
    /** The format version of the add-on this schema serves (the newest schema format at or below it counts), or null for the newest. */
    private final String format;

    private Schema(String build, JsonObject json, String format) {
        this.build = build;
        this.json = json;
        this.format = format;
    }

    public static Schema read(Path file) throws IOException {
        return of(JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject());
    }

    /** The schema of an extract ({@link SchemaExtract#extract}). */
    public static Schema of(JsonObject json) {
        return new Schema(json.get("bdsVersion").getAsString(), json, null);
    }

    /**
     * The schema of the newest build in {@code bdsData} that has one and is not newer than {@code build} (any build if it is
     * null): a build without its own schema (or one whose docgen failed) uses the previous one. A schema file that cannot be
     * read is no schema, with a warning: the add-on is then made without one.
     */
    public static Schema newest(Path bdsData, String build) {
        if (!Files.isDirectory(bdsData)) {
            return NONE;
        }
        try (Stream<Path> builds = Files.list(bdsData)) {
            Path file = builds.filter(b -> Files.isRegularFile(b.resolve(FILE)))
                .filter(b -> build == null || compareVersions(b.getFileName().toString(), build) <= 0)
                .max((a, b) -> compareVersions(a.getFileName().toString(), b.getFileName().toString()))
                .map(b -> b.resolve(FILE)).orElse(null);
            return file == null ? NONE : read(file);
        } catch (IOException | RuntimeException e) {
            Console.warn("no BDS schema, a " + FILE + " in " + bdsData + " cannot be read: " + e);
            return NONE;
        }
    }

    /** This schema for an add-on of this format version. */
    public Schema forFormat(String formatVersion) {
        return this == NONE ? NONE : new Schema(build, json, formatVersion);
    }

    /** Components the extract could not read, and schema keywords it does not know: what to look at in the extract of a build. */
    public List<String> skipped() {
        return strings("skipped");
    }

    public List<String> unhandledKeywords() {
        return strings("unhandledKeywords");
    }

    private List<String> strings(String key) {
        return json.has(key) ? json.getAsJsonArray(key).asList().stream().map(JsonElement::getAsString).toList() : List.of();
    }

    /** Dotted versions number by number; a name that is not a version ({@code beta}) after all of them. */
    public static int compareVersions(String a, String b) {
        boolean x = a.matches("[0-9.]+");
        boolean y = b.matches("[0-9.]+");
        if (x != y) {
            return x ? -1 : 1;
        }
        if (!x) {
            return a.compareTo(b);
        }
        String[] p = a.split("[.]");
        String[] q = b.split("[.]");
        for (int i = 0; i < Math.max(p.length, q.length); i++) {
            int c = Integer.compare(i < p.length ? Integer.parseInt(p[i]) : 0, i < q.length ? Integer.parseInt(q[i]) : 0);
            if (c != 0) {
                return c;
            }
        }
        return 0;
    }

    /** The build the schema is of, or null for none. */
    public String build() {
        return build;
    }

    /** The marker of what this schema's facts are called in the model's docs text. */
    private String source() {
        return "(bds-schema " + build + ") ";
    }

    /** Whether the schema lists the component in any format, beta too (a model id: {@code block:minecraft:x}). */
    public boolean names(String id) {
        String kind = kind(id);
        return json.has(kind) && json.getAsJsonObject(kind).has(name(id));
    }

    /**
     * Whether the schema says the build does not have the component: it lists components of its kind, not this one, and did
     * not skip it. False without a schema: no schema says nothing.
     */
    public boolean lacks(String id) {
        String kind = kind(id);
        String skipped = " " + name(id) + ":";
        return json.has(kind) && !names(id)
            && skipped().stream().noneMatch(s -> s.startsWith(kind + " ") && s.contains(skipped));
    }

    private static String kind(String id) {
        return id.startsWith("block:trait:") ? "trait" : id.substring(0, id.indexOf(':'));
    }

    private static String name(String id) {
        return id.substring(id.startsWith("block:trait:") ? "block:trait:".length() : kind(id).length() + 1);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Lookup

    /** {@code item:minecraft:x}, {@code block:minecraft:x} and {@code block:trait:minecraft:x} are schema components; {@code block:states} is not. */
    JsonObject definition(String id) {
        String kind = kind(id);
        String name = name(id);
        if (!json.has(kind) || !json.getAsJsonObject(kind).has(name) || !json.getAsJsonObject("formats").has(kind)) {
            return null;
        }
        // The newest stable format that is not newer than the add-on's (all of them without one); beta is for experiments
        String chosen = null;
        for (JsonElement f : json.getAsJsonObject("formats").getAsJsonArray(kind)) {
            if (!f.getAsString().equals("beta") && (format == null || compareVersions(f.getAsString(), format) <= 0)) {
                chosen = f.getAsString();
            }
        }
        JsonObject standard = chosen == null ? null : in(kind, name, chosen);
        if (standard != null) {
            return standard;
        }
        // A component that exists only in formats newer than the add-on's is written in the oldest one that has it
        String own = formatOf(id);
        return own == null ? null : in(kind, name, own);
    }

    private JsonObject in(String kind, String name, String format) {
        for (JsonElement definition : json.getAsJsonObject(kind).getAsJsonArray(name)) {
            if (definition.getAsJsonObject().getAsJsonArray("formats").contains(new com.google.gson.JsonPrimitive(format))) {
                return definition.getAsJsonObject();
            }
        }
        return null;
    }

    /**
     * The stable formats newer than the add-on's in which the component has other fields than in the format before (the add-on's
     * own for the first), oldest first: {@code collision_box} has {@code min} and {@code max} for {@code origin} and {@code size}
     * from 1.26.70 on. Empty for a component written in a format of its own ({@link #formatOf}), and without a format of the add-on.
     */
    public List<String> newerFormats(String id) {
        String kind = kind(id);
        String name = name(id);
        JsonObject base = format == null || formatOf(id) != null ? null : definition(id);
        if (base == null) {
            return List.of();
        }
        List<String> newer = new ArrayList<>();
        for (JsonElement f : json.getAsJsonObject("formats").getAsJsonArray(kind)) {
            newer.add(f.getAsString());
        }
        newer.removeIf(f -> f.equals("beta") || compareVersions(f, format) <= 0);
        newer.sort(Schema::compareVersions);
        List<String> differing = new ArrayList<>();
        JsonObject before = base;
        for (String f : newer) {
            JsonObject at = in(kind, name, f);
            if (at != null && !at.getAsJsonObject("fields").keySet().equals(before.getAsJsonObject("fields").keySet())) {
                differing.add(f);
            }
            if (at != null) {
                before = at;
            }
        }
        return differing;
    }

    /**
     * The component as this schema's format has it ({@link #forFormat}): the component given with the facts of that format's
     * definition, and only the fields that definition has ({@code collision_box} with {@code min} and {@code max} but without
     * {@code origin} and {@code size}). Null if the schema has no definition of it.
     */
    public Component componentAt(Component c) {
        JsonObject definition = definition(c.id());
        if (definition == null) {
            return null;
        }
        Component merged = merge(c, definition);
        return new Component(merged.id(), merged.kind(), merged.category(), merged.name(), merged.status(), merged.doc(), merged.page(),
            merged.minFormatVersion(), merged.experiments(), merged.forms(),
            merged.fields().stream().filter(f -> key(definition, f.path()) != null).toList(), merged.notes());
    }

    /**
     * The format a component's file must be written in when it is not the add-on's: the oldest format of the schema that has the
     * component, for a component that none of the formats up to the add-on's has (a 1.26.70 or a beta one next to a 1.26.60 add-on).
     * Null for every other component, and without a format of the add-on: they use the add-on's own.
     */
    public String formatOf(String id) {
        String kind = kind(id);
        String name = name(id);
        if (format == null || !json.has(kind) || !json.getAsJsonObject(kind).has(name)) {
            return null;
        }
        String oldest = null;
        for (JsonElement definition : json.getAsJsonObject(kind).getAsJsonArray(name)) {
            for (JsonElement f : definition.getAsJsonObject().getAsJsonArray("formats")) {
                String candidate = f.getAsString();
                if (compareVersions(candidate, format) <= 0 && !candidate.equals("beta")) {
                    return null;
                }
                if (oldest == null || compareVersions(candidate, oldest) < 0) {
                    oldest = candidate;
                }
            }
        }
        return oldest;
    }

    /**
     * The key of a path in a definition's fields ({@code ""} is the component itself), or null. The model spells the members of
     * a map with free keys {@code *.x} (and one copy per documented key); the schema {@code {}.x}.
     */
    static String key(JsonObject definition, String path) {
        JsonObject fields = definition.getAsJsonObject("fields");
        int dot = path.indexOf('.');
        return path.isEmpty() || fields.has(path) ? path : dot > 0 && fields.has("{}" + path.substring(dot)) ? "{}" + path.substring(dot) : null;
    }

    private static JsonObject node(JsonObject definition, String path) {
        String key = key(definition, path);
        return key == null ? null : key.isEmpty() ? definition.getAsJsonObject("root") : definition.getAsJsonObject("fields").getAsJsonObject(key);
    }

    /**
     * The values of the string enum the schema lists at a path of a component: the field's own, else its list elements' ({@code a[]}).
     * Empty without a schema, a component or a path of it, or when there is no enum.
     */
    public List<String> enumValues(String component, String path) {
        JsonObject definition = definition(component);
        JsonObject node = definition == null ? null : node(definition, path);
        if (node == null) {
            return List.of();
        }
        if (!node.has("enum")) {
            String key = key(definition, path);
            JsonObject fields = definition.getAsJsonObject("fields");
            node = !path.isEmpty() && fields.has(key + "[]") ? fields.getAsJsonObject(key + "[]") : null;
            if (node == null || !node.has("enum")) {
                return List.of();
            }
        }
        return node.getAsJsonArray("enum").asList().stream().filter(v -> v.getAsJsonPrimitive().isString()).map(JsonElement::getAsString).toList();
    }

    /** Whether the schema has the field (a path of the component's definition at this format). */
    public boolean has(String component, String path) {
        JsonObject definition = definition(component);
        return definition != null && node(definition, path) != null;
    }

    /** A member of the object alternative of a map's element ({@link #element}): its name, JSON types and whether the schema requires it. */
    public record Member(String name, List<String> types, boolean required) {
    }

    /** The JSON types the schema lists for the elements of the map at a path ({@code bone_visibility{}}: string, object, number, boolean). */
    public List<String> elementTypes(String component, String mapPath) {
        JsonObject definition = definition(component);
        JsonObject node = definition == null ? null : node(definition, mapPath + "{}");
        return node == null || !node.has("types") ? List.of() : node.getAsJsonArray("types").asList().stream().map(JsonElement::getAsString).toList();
    }

    /** The members of the object alternative of the elements of the map at a path ({@code bone_visibility{}.expression}), in the schema's order. */
    public List<Member> elementMembers(String component, String mapPath) {
        JsonObject definition = definition(component);
        if (definition == null) {
            return List.of();
        }
        List<Member> members = new ArrayList<>();
        String prefix = mapPath + "{}.";
        JsonObject fields = definition.getAsJsonObject("fields");
        for (String path : fields.keySet()) {
            if (path.startsWith(prefix) && path.indexOf('.', prefix.length()) < 0) {
                JsonObject node = fields.getAsJsonObject(path);
                members.add(new Member(path.substring(prefix.length()), node.has("types")
                    ? node.getAsJsonArray("types").asList().stream().map(JsonElement::getAsString).toList() : List.of(), node.has("required")));
            }
        }
        return members;
    }

    /** The families of facts that say the same thing in different words: a schema fact of a family replaces the log's of it. */
    private static String family(String fact) {
        return switch (fact.split(" ")[0]) {
            case "range", "min", "max" -> "limits";
            case "step" -> "step";
            case "minItems", "maxItems" -> "items";
            case "values" -> "values";
            case "within" -> "within";
            default -> null;
        };
    }

    /**
     * The bounds of every box of a component (collision_box's 1.26.70 form: "The area covered by all boxes must be within
     * Vec3(0,0,0) to Vec3(16,24,16)"), as the fact {@code within 0,0,0 16,24,16}.
     */
    private static final Pattern WITHIN = Pattern.compile("must be within Vec3\\(([-\\d.,]+)\\) to Vec3\\(([-\\d.,]+)\\)");

    /** The schema's facts of a field, in the notation of {@code bds-feedback.json}: limits, list lengths, values, box bounds. */
    private static List<String> schemaFacts(JsonObject node) {
        List<String> facts = new ArrayList<>();
        Double min = bound(node, "minimum");
        Double max = bound(node, "maximum");
        if (min != null && max != null) {
            facts.add("range " + plain(min) + " " + plain(max));
        } else if (min != null) {
            facts.add("min " + plain(min));
        } else if (max != null) {
            facts.add("max " + plain(max));
        }
        for (String limit : List.of("minItems", "maxItems")) {
            if (node.has(limit)) {
                facts.add(limit + " " + node.get(limit).getAsInt());
            }
        }
        if (node.has("multipleOf")) {
            facts.add("step " + plain(node.get("multipleOf").getAsDouble()));
        }
        if (node.has("enum") && node.getAsJsonArray("enum").asList().stream().allMatch(v -> v.getAsJsonPrimitive().isString())) {
            facts.add("values " + String.join(", ", node.getAsJsonArray("enum").asList().stream().map(v -> "'" + v.getAsString() + "'").toList()));
        }
        Matcher within = node.has("runtimeConstraint") ? WITHIN.matcher(node.get("runtimeConstraint").getAsString()) : null;
        if (within != null && within.find()) {
            facts.add("within " + within.group(1) + " " + within.group(2));
        }
        return facts;
    }

    /**
     * What BDS says about a field: the schema's facts, then the content log's, except those of a family the schema covers
     * (the log's {@code range} next to the schema's {@code min} is the same kind of fact). The log's {@code required} stays: a field
     * is required when the schema or the log says so. Where the log disagrees with the schema, see {@link #disputed}.
     */
    public List<String> facts(String component, String path, List<String> feedback) {
        JsonObject definition = definition(component);
        JsonObject node = definition == null ? null : node(definition, path);
        if (node == null) {
            return feedback;
        }
        List<String> facts = schemaFacts(node);
        Set<String> covered = new LinkedHashSet<>(facts.stream().map(Schema::family).toList());
        feedback.stream().filter(f -> !covered.contains(family(f))).forEach(facts::add);
        return facts;
    }

    /**
     * Whether the schema states a fact of the content log itself, word for word in the notation of {@code bds-feedback.json}
     * (its {@code range 0 15}, {@code values 'a', 'b'}), or the fact is {@code required} and the schema requires the field.
     * Such a fact adds nothing: {@link #facts} gives the schema's, and the merged model is required where the schema says so.
     */
    public boolean states(String component, String path, String fact) {
        JsonObject definition = definition(component);
        JsonObject node = definition == null ? null : node(definition, path);
        return node != null && (fact.equals("required") ? node.has("required") : schemaFacts(node).contains(fact));
    }

    /**
     * The facts of the content log that contradict the schema (a different limit, a value the schema does not list). The
     * add-on keeps both: it tests the boundaries of the schema's and of the log's, so BDS decides.
     */
    public List<String> disputed(String component, String path, List<String> feedback) {
        JsonObject definition = definition(component);
        JsonObject node = definition == null ? null : node(definition, path);
        return node == null ? List.of() : feedback.stream().filter(f -> contradicts(f, node)).toList();
    }

    private static boolean contradicts(String fact, JsonObject node) {
        String[] parts = fact.split(" ");
        Double min = bound(node, "minimum");
        Double max = bound(node, "maximum");
        try {
            return switch (parts[0]) {
                case "range" -> (min != null && min != Double.parseDouble(parts[1])) || (max != null && max != Double.parseDouble(parts[2]));
                case "min" -> min != null && min != Double.parseDouble(parts[1]);
                case "max" -> max != null && max != Double.parseDouble(parts[1]);
                case "step" -> node.has("multipleOf") && node.get("multipleOf").getAsDouble() != Double.parseDouble(parts[1]);
                case "minItems", "maxItems" -> node.has(parts[0]) && node.get(parts[0]).getAsInt() != Integer.parseInt(parts[1]);
                case "values" -> node.has("enum")
                    && quoted(fact).stream().anyMatch(v -> !node.getAsJsonArray("enum").contains(new com.google.gson.JsonPrimitive(v)));
                default -> false;
            };
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static List<String> quoted(String fact) {
        List<String> values = new ArrayList<>();
        Matcher m = Pattern.compile("'([^']*)'").matcher(fact);
        while (m.find()) {
            values.add(m.group(1));
        }
        return values;
    }

    /** Every dispute between the schema and a {@code bds-feedback.json}, one line each. */
    public List<String> disputes(JsonObject feedback) {
        List<String> lines = new ArrayList<>();
        for (String component : feedback.keySet()) {
            if (component.equals(Model.GENERATED_KEY)) {
                continue;
            }
            for (String path : feedback.getAsJsonObject(component).keySet()) {
                List<String> facts = feedback.getAsJsonObject(component).getAsJsonArray(path).asList().stream().map(JsonElement::getAsString).toList();
                for (String fact : disputed(component, path, facts)) {
                    List<String> schema = schemaFacts(node(definition(component), path)).stream()
                        .filter(f -> family(fact).equals(family(f))).toList();
                    lines.add("| `" + component + "` | " + (path.isEmpty() ? "(whole component)" : "`" + path + "`") + " | `" + String.join("`, `", schema)
                        + "` | `" + fact + "` |");
                }
            }
        }
        return lines;
    }

    /**
     * A numeric bound, as the float it is in BDS ({@code 0.9}, not {@code 0.8999999761581421}): where the schema says float, or
     * where the number is exactly a float (the schema prints floats as doubles).
     */
    private static Double bound(JsonObject node, String key) {
        if (!node.has(key)) {
            return null;
        }
        double value = node.get(key).getAsDouble();
        boolean isFloat = node.has("underlyingType") && node.get("underlyingType").getAsString().equals("float");
        return isFloat || (double) (float) value == value ? Double.parseDouble(Float.toString((float) value)) : value;
    }

    private static String plain(double number) {
        return BigDecimal.valueOf(number).stripTrailingZeros().toPlainString();
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Merge

    /**
     * The model with the structure of the schema: its fields, types, forms, required, enum values and limits, and the components
     * only it knows (not the deprecated ones). A documented field, type or form that no stable format of the component has is
     * left out; one that only another format has stays ({@code min} and {@code max} of {@code collision_box}). What the schema does
     * not say stays as documented: components it does not have or calls deprecated, the free keys a map is documented with, format
     * versions, examples and text.
     */
    public Model apply(Model model) {
        if (this == NONE) {
            return model;
        }
        List<Component> components = new ArrayList<>();
        for (Component c : model.components()) {
            JsonObject definition = definition(c.id());
            components.add(definition == null ? c : merge(documented(c, definition), definition));
        }
        for (String kind : List.of("item", "block", "trait")) {
            if (!json.has(kind)) {
                continue;
            }
            for (String name : json.getAsJsonObject(kind).keySet()) {
                String id = (kind.equals("trait") ? "block:trait:" : kind + ":") + name;
                JsonObject definition = definition(id);
                if (model.component(id) == null && definition != null && !definition.getAsJsonObject("root").has("deprecated")) {
                    components.add(created(id, kind, name, definition));
                }
            }
        }
        return new Model(model.source(), model.commit(), model.license(), model.lists(), components, model.formatNotes());
    }

    private Component created(String id, String kind, String name, JsonObject definition) {
        JsonObject root = definition.getAsJsonObject("root");
        List<Field> fields = new ArrayList<>();
        addMissing(fields, definition);
        return new Component(id, kind.equals("trait") ? "block" : kind, kind.equals("trait") ? "trait" : "component", name, "active",
            source() + "BDS has this component in its schema; the creator docs do not list it.", null, null, experiments(root),
            types(root, "", definition.getAsJsonObject("fields")), fields, List.of());
    }

    private static final Pattern TOGGLE = Pattern.compile("'([a-z0-9_]+)' experimental toggle");

    /** The experiments a component's runtime constraint names ({@code upcoming_creator_features}), as the docs write them ("Upcoming Creator Features"). */
    private static List<String> experiments(JsonObject root) {
        if (!root.has("runtimeConstraint")) {
            return List.of();
        }
        Matcher m = TOGGLE.matcher(root.get("runtimeConstraint").getAsString());
        if (!m.find()) {
            return List.of();
        }
        List<String> words = new ArrayList<>();
        for (String word : m.group(1).split("_")) {
            words.add(Character.toUpperCase(word.charAt(0)) + word.substring(1));
        }
        return List.of(String.join(" ", words));
    }

    /** The definitions of a component in the stable formats; those of beta for a component that has no other. */
    private List<JsonObject> definitions(String id) {
        List<JsonObject> all = json.getAsJsonObject(kind(id)).getAsJsonArray(name(id)).asList().stream().map(JsonElement::getAsJsonObject).toList();
        List<JsonObject> stable = all.stream()
            .filter(d -> d.getAsJsonArray("formats").asList().stream().anyMatch(f -> !f.getAsString().equals("beta"))).toList();
        return stable.isEmpty() ? all : stable;
    }

    /** The documented component without the fields, types and forms that none of its stable formats has ({@link #apply}). */
    private Component documented(Component c, JsonObject definition) {
        if (definition.getAsJsonObject("root").has("deprecated")) {
            return c;
        }
        List<JsonObject> definitions = definitions(c.id());
        List<Field> fields = new ArrayList<>();
        for (Field f : c.fields()) {
            boolean freeKey = f.path().indexOf('.') < 0 && definitions.stream().anyMatch(d -> d.getAsJsonObject("fields").has("{}"));
            if (freeKey || f.doc().startsWith(Fixtures.ERRATUM) || definitions.stream().anyMatch(d -> key(d, f.path()) != null)) {
                fields.add(new Field(f.path(), taken(f.types(), definitions, f.path()), f.defaultValue(), f.required(), f.enumValues(), f.range(),
                    f.minFormatVersion(), f.examples(), f.doc()));
            }
        }
        return new Component(c.id(), c.kind(), c.category(), c.name(), c.status(), c.doc(), c.page(), c.minFormatVersion(), c.experiments(),
            taken(c.forms(), definitions, ""), fields, c.notes());
    }

    /** The types the schema lists at a path in any of the definitions, by kind; all of them where it lists none. */
    private static List<JType> taken(List<JType> types, List<JsonObject> definitions, String path) {
        Set<String> kinds = new LinkedHashSet<>();
        for (JsonObject definition : definitions) {
            JsonObject node = node(definition, path);
            if (node != null) {
                types(node, key(definition, path), definition.getAsJsonObject("fields")).forEach(t -> kinds.add(kindOf(t)));
            }
        }
        return kinds.isEmpty() ? types : types.stream().filter(t -> kinds.contains(kindOf(t))).toList();
    }

    private Component merge(Component c, JsonObject definition) {
        JsonObject fields = definition.getAsJsonObject("fields");
        List<Field> merged = new ArrayList<>();
        for (Field f : c.fields()) {
            String key = key(definition, f.path());
            merged.add(key == null ? f : merge(f, node(definition, f.path()), fields, key));
        }
        addMissing(merged, definition);
        // The forms the schema's root has and the docs lack (interact_button: a boolean or a string), after the documented ones;
        // none of a deprecated component
        List<JType> forms = new ArrayList<>(c.forms());
        JsonObject root = definition.getAsJsonObject("root");
        if (!root.has("deprecated")) {
            types(root, "", fields).stream().filter(t -> forms.stream().noneMatch(f -> kindOf(f).equals(kindOf(t)))).forEach(forms::add);
        }
        return new Component(c.id(), c.kind(), c.category(), c.name(), c.status(), c.doc(), c.page(), c.minFormatVersion(), c.experiments(),
            forms, merged, c.notes());
    }

    private Field merge(Field f, JsonObject node, JsonObject fields, String path) {
        List<JType> schemaTypes = types(node, path, fields);
        List<JType> types = new ArrayList<>(f.types());
        List<JType> added = schemaTypes.stream().filter(t -> types.stream().noneMatch(e -> kindOf(e).equals(kindOf(t)))).toList();
        // This format takes none of the types kept for another one: what it takes comes first
        boolean refused = !f.types().isEmpty() && !schemaTypes.isEmpty() && schemaTypes.stream().noneMatch(t -> kindOf(t).equals(kindOf(f.types().get(0))));
        types.addAll(refused ? 0 : types.size(), added);
        List<JsonElement> enums = enumValues(node, path, fields);
        Range range = node.has("minimum") || node.has("maximum")
            ? new Range(node.has("minimum") ? bound(node, "minimum") : f.range() == null ? null : f.range().min(),
                node.has("maximum") ? bound(node, "maximum") : f.range() == null ? null : f.range().max(), source() + "limits")
            : f.range();
        // Required when the schema or the log (a fact, read by the generator) says so
        return new Field(f.path(), types, defaultValue(f, node), node.has("required"), enums.isEmpty() ? f.enumValues() : enums, range,
            f.minFormatVersion(), f.examples(), f.doc());
    }

    /**
     * The documented default, or the schema's where that says otherwise ({@code max_stack_size}: 64, BDS 1). A default only the schema
     * has is not added: most are {@code ""}, which is "not set", and the add-on leaves a field with a default out of its base.
     */
    private static JsonElement defaultValue(Field f, JsonObject node) {
        JsonElement bds = node.get("default");
        boolean unset = bds == null || bds.isJsonPrimitive() && bds.getAsString().isEmpty();
        return f.defaultValue() == null || unset || bds.equals(f.defaultValue()) ? f.defaultValue() : bds;
    }

    /**
     * Adds the members the schema has and the model lacks, below a field the model has (or one just added). A member of the
     * component's own free keys ({@code {}.x}) is added below every free key the model spells ({@code *.x}, {@code up.x}). Not
     * the elements of lists and maps ({@code a[]}, {@code a{}}: the model keeps their enum values and element type on the list or
     * map itself), and not deprecated members.
     */
    private void addMissing(List<Field> into, JsonObject definition) {
        JsonObject fields = definition.getAsJsonObject("fields");
        Set<String> known = new LinkedHashSet<>(into.stream().map(Field::path).toList());
        List<String> freeKeys = fields.has("{}") ? known.stream().filter(p -> p.indexOf('.') < 0 && !fields.has(p)).toList() : List.of();
        for (String path : fields.keySet()) {
            JsonObject node = fields.getAsJsonObject(path);
            if (path.startsWith("{}.") && path.indexOf('.', 3) < 0 && !path.endsWith("[]") && !path.endsWith("{}") && !node.has("deprecated")) {
                for (String key : freeKeys) {
                    String member = key + path.substring(2);
                    if (known.add(member)) {
                        into.add(added(member, node, path, fields));
                    }
                }
                continue;
            }
            int dot = path.lastIndexOf('.');
            String parent = dot < 0 ? "" : path.substring(0, dot);
            // [] is the component's own list (the boxes of collision_box)
            boolean parentKnown = parent.isEmpty() || parent.equals("[]") || known.contains(parent) || (parent.endsWith("[]") && known.contains(parent.substring(0, parent.length() - 2)));
            if (known.contains(path) || path.endsWith("[]") || path.contains("{}") || node.has("deprecated") || !parentKnown) {
                continue;
            }
            into.add(added(path, node, path, fields));
            known.add(path);
        }
    }

    /** The field of a schema node the docs do not list. */
    private Field added(String path, JsonObject node, String schemaPath, JsonObject fields) {
        Range range = node.has("minimum") || node.has("maximum")
            ? new Range(bound(node, "minimum"), bound(node, "maximum"), source() + "limits") : null;
        return new Field(path, types(node, schemaPath, fields), node.has("default") ? node.get("default") : null, node.has("required"),
            enumValues(node, schemaPath, fields), range, null, List.of(), source() + "BDS accepts this key; the creator docs do not list it.");
    }

    private static List<JsonElement> enumValues(JsonObject node, String path, JsonObject fields) {
        if (node.has("enum")) {
            return node.getAsJsonArray("enum").asList();
        }
        JsonObject element = fields.has(path + "[]") ? fields.getAsJsonObject(path + "[]") : null;
        return element != null && element.has("enum") ? element.getAsJsonArray("enum").asList() : List.of();
    }

    /** The model types of a schema node: its JSON types, a list with its element type, an object with free keys as a map. */
    private static List<JType> types(JsonObject node, String path, JsonObject fields) {
        List<JType> types = new ArrayList<>();
        if (!node.has("types")) {
            return types;
        }
        String prefix = path.isEmpty() ? "" : path;
        for (JsonElement type : node.getAsJsonArray("types")) {
            switch (type.getAsString()) {
                case "array" -> types.add(isVec3(node, prefix + "[]", fields) ? JType.of("vec3") : new JType("array", element(prefix + "[]", fields), null, null));
                case "object" -> {
                    boolean members = fields.keySet().stream().anyMatch(k -> path.isEmpty() ? !k.startsWith("[") && !k.startsWith("{") : k.startsWith(path + "."));
                    types.add(fields.has(prefix + "{}") && !members ? new JType("map", element(prefix + "{}", fields), null, null) : JType.of("object"));
                }
                default -> types.add(JType.of(type.getAsString()));
            }
        }
        return types;
    }

    /** A list of exactly three numbers is the model's {@code vec3} ({@code [].origin} of {@code collision_box}). */
    private static boolean isVec3(JsonObject node, String elementPath, JsonObject fields) {
        return node.has("minItems") && node.has("maxItems") && node.get("minItems").getAsInt() == 3 && node.get("maxItems").getAsInt() == 3
            && fields.has(elementPath) && fields.getAsJsonObject(elementPath).has("types")
            && fields.getAsJsonObject(elementPath).getAsJsonArray("types").asList().stream().map(JsonElement::getAsString).toList().equals(List.of("number"));
    }

    private static JType element(String path, JsonObject fields) {
        if (!fields.has(path)) {
            return null;
        }
        List<JType> types = types(fields.getAsJsonObject(path), path, fields);
        return types.isEmpty() ? (fields.keySet().stream().anyMatch(k -> k.startsWith(path + ".")) ? JType.of("object") : null) : types.get(0);
    }

    /** What two types have to share to be the same alternative: an integer is a number, a map an object, a vector a list. */
    private static String kindOf(JType type) {
        return switch (type.type()) {
            case "integer", "number" -> "number";
            case "map" -> "object";
            case "vec3" -> "array";
            default -> type.type();
        };
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Reports

    /** What changed from one schema to the next (components and fields added, removed or with other facts, formats), one line each. */
    public static List<String> diff(Schema before, Schema after) {
        List<String> lines = new ArrayList<>();
        for (String kind : List.of("item", "block", "trait")) {
            JsonObject b = before.json.has(kind) ? before.json.getAsJsonObject(kind) : new JsonObject();
            JsonObject a = after.json.has(kind) ? after.json.getAsJsonObject(kind) : new JsonObject();
            JsonElement formatsBefore = before.json.has("formats") ? before.json.getAsJsonObject("formats").get(kind) : null;
            JsonElement formatsAfter = after.json.has("formats") ? after.json.getAsJsonObject("formats").get(kind) : null;
            if (formatsBefore != null && !formatsBefore.equals(formatsAfter)) {
                lines.add("~ " + kind + " formats " + formatsBefore + " -> " + formatsAfter);
            }
            Set<String> names = new LinkedHashSet<>(b.keySet());
            names.addAll(a.keySet());
            for (String name : names) {
                String id = kind.equals("trait") ? "block:trait:" + name : kind + ":" + name;
                JsonObject was = b.has(name) ? before.definition(id) : null;
                JsonObject is = a.has(name) ? after.definition(id) : null;
                if (was == null || is == null) {
                    if (was != is) {
                        lines.add((is == null ? "- " : "+ ") + kind + " " + name);
                    }
                    continue;
                }
                JsonObject wasFields = was.getAsJsonObject("fields");
                JsonObject isFields = is.getAsJsonObject("fields");
                for (String path : isFields.keySet()) {
                    if (!wasFields.has(path)) {
                        lines.add("+ " + kind + " " + name + " " + path);
                    } else if (!wasFields.get(path).equals(isFields.get(path))) {
                        lines.add("~ " + kind + " " + name + " " + path + ": " + wasFields.get(path) + " -> " + isFields.get(path));
                    }
                }
                wasFields.keySet().stream().filter(p -> !isFields.has(p)).forEach(p -> lines.add("- " + kind + " " + name + " " + p));
            }
        }
        return lines;
    }

    /**
     * The components of a kind ({@code item}, {@code block} or {@code trait}) with the field paths any of their definitions has, in
     * every format (beta too): what the inventory of a build lists.
     */
    public java.util.SortedMap<String, java.util.SortedSet<String>> componentFields(String kind) {
        java.util.SortedMap<String, java.util.SortedSet<String>> result = new java.util.TreeMap<>();
        if (json.has(kind)) {
            json.getAsJsonObject(kind).entrySet().forEach(component -> {
                java.util.SortedSet<String> fields = result.computeIfAbsent(component.getKey(), k -> new java.util.TreeSet<>());
                component.getValue().getAsJsonArray().forEach(definition ->
                    fields.addAll(definition.getAsJsonObject().getAsJsonObject("fields").keySet()));
            });
        }
        return result;
    }

    /** The formats of the newest stable schema per kind, e.g. {@code item ["1.26.30","beta"]}, for a report. */
    public List<String> formats() {
        return List.of("item", "block", "trait").stream().filter(json::has)
            .map(kind -> kind + " " + json.getAsJsonObject("formats").get(kind)).toList();
    }

    /** The number of components and fields of the newest stable formats, for a report row. */
    public String summary() {
        int components = 0;
        int fields = 0;
        for (String kind : List.of("item", "block", "trait")) {
            if (json.has(kind)) {
                for (String name : json.getAsJsonObject(kind).keySet()) {
                    JsonObject definition = definition(kind.equals("trait") ? "block:trait:" + name : kind + ":" + name);
                    if (definition != null) {
                        components++;
                        fields += definition.getAsJsonObject("fields").size();
                    }
                }
            }
        }
        return components + " components, " + fields + " fields";
    }
}
