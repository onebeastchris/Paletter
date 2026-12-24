package dev.opencollab.paletter.tools.model;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.opencollab.paletter.tools.generate.component.BdsErrata;
import dev.opencollab.paletter.tools.model.Model.Component;
import dev.opencollab.paletter.tools.model.Model.Field;
import dev.opencollab.paletter.tools.model.Model.JType;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code data/model/fixtures.json}: the hand-written inputs of the add-on generator (errata, content samples,
 * companions), with the generated {@code bds-feedback.json}. See the file's comments.
 */
public final class Fixtures {
    public final JsonObject json;
    /** The start of the docs text of a field only an erratum names. */
    static final String ERRATUM = "(erratum) ";

    public final String formatVersion;
    public final JsonObject filler;

    /** {@code bds-feedback.json} (generated from the last capture), or empty. */
    public final JsonObject feedback;

    /** What BDS's own schemas say ({@code data/bds/<build>/schema.json}); first in every merge. */
    private final Schema schema;

    /** {@code data/bds}, where the schema of a build is looked up. */
    private final Path bdsData;

    private Fixtures(JsonObject json, JsonObject feedback, Schema schema, Path bdsData) {
        this.json = json;
        this.feedback = feedback;
        this.schema = schema;
        this.bdsData = bdsData;
        this.formatVersion = json.get("formatVersion").getAsString();
        this.filler = json.getAsJsonObject("filler");
    }

    /**
     * The fixtures with the newest committed schema (BDS's full enums, limits, fields and components), none if there is none, read
     * for the add-on's format version ({@code formatVersion}): the model of the inference and the component API is the one the
     * add-on varies, not a newer format of a newer build (1.26.70.26's format 1.26.70 replaces collision_box's origin and size
     * by min and max).
     */
    public static Fixtures read(Path model) throws IOException {
        Path bdsData = model.resolveSibling("bds");
        JsonObject json = JsonParser.parseString(Files.readString(model.resolve("fixtures.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        Schema schema = Schema.newest(bdsData, null);
        return new Fixtures(json, optional(model.resolve("bds-feedback.json")),
            json.has("formatVersion") ? schema.forFormat(json.get("formatVersion").getAsString()) : schema, bdsData);
    }

    /**
     * The schema of every build in {@code data/bds}, by BDS version, for the add-on's format version: a build without its own
     * has the previous build's ({@link Schema#newest}). The component API reads each version's limits from it.
     */
    public Map<String, Schema> schemas() throws IOException {
        Map<String, Schema> out = new java.util.TreeMap<>();
        if (Files.isDirectory(bdsData)) {
            try (java.util.stream.Stream<Path> builds = Files.list(bdsData)) {
                for (Path build : builds.filter(Files::isDirectory).toList()) {
                    String name = build.getFileName().toString();
                    out.put(name, Schema.newest(bdsData, name).forFormat(formatVersion));
                }
            }
        }
        return out;
    }

    /**
     * The fixtures with the newest committed schema that is not newer than the build (any if it is null),
     * none if there is none or it cannot be read.
     */
    public Fixtures withNewestSchema(String bdsVersion) {
        return new Fixtures(json, feedback, Schema.newest(bdsData, bdsVersion), bdsData);
    }

    /**
     * The fixtures with exactly this schema: the one an {@code update} run extracted from its own docs, which an add-on of that run
     * uses instead of any committed file.
     */
    public Fixtures withSchema(Schema schema) {
        return new Fixtures(json, feedback, schema, bdsData);
    }

    /** The same fixtures for an add-on of this format version: the schema's newest format at or below it counts. */
    public Fixtures forFormat(String formatVersion) {
        return new Fixtures(json, feedback, schema.forFormat(formatVersion), bdsData);
    }

    /**
     * The format of the file a component is written in when it is not the add-on's ({@link Schema#formatOf}), else null: a
     * component only newer formats have is written in the oldest one, so the rest of the add-on stays as it is.
     */
    public String componentFormat(String id) {
        return schema.formatOf(id);
    }

    /**
     * The same fixtures for variants written in a newer format: without what BDS said in the content log, which is about the
     * add-on's own format ({@code base_time_to_destroy} is "unknown" there and is the one required field in 1.26.70).
     */
    public Fixtures forNewerFormat(String formatVersion) {
        return new Fixtures(json, new JsonObject(), schema.forFormat(formatVersion), bdsData);
    }

    /** Whether BDS's schema has the field at the format of these fixtures. */
    public boolean schemaHas(String component, String path) {
        return schema.has(component, path);
    }

    /** The stable formats newer than the add-on's in which the component has other fields ({@link Schema#newerFormats}). */
    public List<String> newerFormats(String id) {
        return schema.newerFormats(id);
    }

    /** The component as the schema has it in a format, for the variants written in it ({@link Schema#componentAt}). */
    public Component componentAt(Component c, String format) {
        return schema.forFormat(format).componentAt(c);
    }

    /** BDS's schema these fixtures merge. */
    public Schema schema() {
        return schema;
    }

    /** The build of the schema these fixtures merge, or null. */
    public String schemaBuild() {
        return schema == Schema.NONE ? null : schema.build();
    }

    /** What the content log said that the schema contradicts (see {@link Schema#disputed}); the add-on tests both. */
    public List<String> disputed(String component, String path) {
        List<String> facts = new ArrayList<>();
        if (feedback.has(component) && feedback.getAsJsonObject(component).has(path)) {
            feedback.getAsJsonObject(component).getAsJsonArray(path).forEach(f -> facts.add(f.getAsString()));
        }
        return schema.disputed(component, path, facts);
    }

    private static JsonObject optional(Path file) throws IOException {
        return Files.exists(file) ? JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject() : new JsonObject();
    }

    /**
     * What BDS said about a field: the schema's limits, values and required first, then in the last capture: unknown, required,
     * array, object, range a b, max n, min n, minItems n, ... (what the schema states itself is not repeated from the capture).
     */
    public List<String> facts(String component, String path) {
        List<String> facts = new ArrayList<>();
        if (feedback.has(component) && feedback.getAsJsonObject(component).has(path)) {
            feedback.getAsJsonObject(component).getAsJsonArray(path).forEach(f -> facts.add(f.getAsString()));
        }
        return schema.facts(component, path, facts);
    }

    public boolean fact(String component, String path, String fact) {
        return facts(component, path).stream().anyMatch(f -> f.equals(fact) || f.startsWith(fact + " "));
    }

    /**
     * Groups of sibling fields of which an object may hold only one member (block descriptors: name or tags). A member is a
     * field or a list of fields that go together (collision_box's origin and size, or min and max: BDS rejects a box of both
     * forms), so setting one field of a member removes the fields of the other members.
     */
    public List<List<List<String>>> exclusive() {
        List<List<List<String>>> groups = new ArrayList<>();
        if (json.has("exclusive")) {
            json.getAsJsonArray("exclusive").forEach(g -> groups.add(g.getAsJsonArray().asList().stream()
                .map(m -> m.isJsonArray() ? m.getAsJsonArray().asList().stream().map(JsonElement::getAsString).toList() : List.of(m.getAsString()))
                .toList()));
        }
        return groups;
    }

    /**
     * Sibling values a field needs when it is set ("blocks_to_corner_with" needs corner_and_cardinal_direction); by
     * {@code <component>:<path>}, then by the field's name (the same key of every face of material_instances).
     */
    public JsonObject together(String component, String path) {
        JsonObject together = json.has("together") ? json.getAsJsonObject("together") : new JsonObject();
        for (String key : List.of(component + ":" + path, component + ":" + path.substring(path.lastIndexOf('.') + 1))) {
            if (together.has(key)) {
                return together.getAsJsonObject(key);
            }
        }
        return new JsonObject();
    }

    public List<JsonObject> errata() {
        List<JsonObject> errata = new ArrayList<>();
        json.getAsJsonArray("errata").forEach(e -> errata.add(e.getAsJsonObject()));
        return errata;
    }

    /** Companion components a component needs, as {@code minecraft:x -> value}. */
    public JsonObject requires(String component) {
        JsonObject requires = json.getAsJsonObject("requires");
        return requires.has(component) ? requires.getAsJsonObject(component) : new JsonObject();
    }

    /** Extra description entries (e.g. states) for the variants of a component. */
    public JsonObject context(String component) {
        JsonObject context = json.getAsJsonObject("context");
        return context.has(component) ? context.getAsJsonObject(component) : new JsonObject();
    }

    public String skip(String component, String path) {
        JsonObject skip = json.getAsJsonObject("skip");
        String key = path == null ? component : component + ":" + path;
        return skip.has(key) ? skip.get(key).getAsString() : null;
    }

    /** Whether no add-on sets the field: its component, the field or a field it is part of is in {@code skip}. */
    public boolean skipped(String component, String path) {
        if (skip(component, null) != null) {
            return true;
        }
        for (String p = path; ; ) {
            if (skip(component, p) != null) {
                return true;
            }
            int cut = Math.max(p.lastIndexOf('.'), Math.max(p.lastIndexOf("[]"), p.lastIndexOf("{}")));
            if (cut <= 0) {
                return false;
            }
            p = p.substring(0, cut);
        }
    }

    /** The custom blocks of {@code hashCollision}, chosen so their network hashes collide; empty without the table. */
    public List<String> hashCollision() {
        List<String> blocks = new ArrayList<>();
        if (json.has("hashCollision")) {
            json.getAsJsonObject("hashCollision").getAsJsonArray("blocks").forEach(b -> blocks.add(b.getAsString()));
        }
        return blocks;
    }

    /** Whether there is a {@code scriptComponents} table; without one the add-on has no script and no script variants. */
    public boolean hasScriptComponents() {
        return json.has("scriptComponents");
    }

    /** The script custom components of the spec add-on ({@code scriptComponents}): the module version, the components, the variants. */
    public JsonObject scriptComponents() {
        return json.getAsJsonObject("scriptComponents");
    }

    /** The variants that bind script custom components under a component (by id), in file order; empty for most. */
    public List<JsonObject> scriptVariants(String component) {
        List<JsonObject> out = new ArrayList<>();
        if (!hasScriptComponents()) {
            return out;
        }
        JsonObject variants = scriptComponents().getAsJsonObject("variants");
        if (variants.has(component)) {
            variants.getAsJsonArray(component).forEach(v -> out.add(v.getAsJsonObject()));
        }
        return out;
    }

    /**
     * Whole component maps of an item or block (by component id) that put the component next to another one writing the same wire
     * leaf ({@code minecraft:wearable} with {@code minecraft:max_stack_size}): what BDS keeps of the two. Inputs, not facts.
     */
    public List<JsonObject> combinations(String component) {
        JsonObject combinations = json.has("combinations") ? json.getAsJsonObject("combinations") : new JsonObject();
        return combinations.has(component) ? combinations.getAsJsonArray(component).asList().stream().map(JsonElement::getAsJsonObject).toList() : List.of();
    }

    /** Fields only set in their own variants, never in a base (a docs name BDS does not take would reject every variant). */
    public boolean probeOnly(String component, String path) {
        return json.has("probeOnly") && json.getAsJsonArray("probeOnly").contains(new com.google.gson.JsonPrimitive(component + ":" + path));
    }

    /** A sample value: by {@code <component>:<path>}, then by field name; null if none. */
    public JsonElement sample(String component, String path, String name) {
        JsonObject samples = json.getAsJsonObject("samples");
        if (samples.has(component + ":" + path)) {
            return samples.get(component + ":" + path);
        }
        return name != null && samples.has(name) ? samples.get(name) : null;
    }

    /** A second valid value of a reference field (by '<component>:<path>', then field name), or null. */
    public JsonElement alternative(String component, String path, String name) {
        JsonObject alternatives = json.has("alternatives") ? json.getAsJsonObject("alternatives") : new JsonObject();
        if (alternatives.has(component + ":" + path)) {
            return alternatives.get(component + ":" + path);
        }
        return name != null && alternatives.has(name) ? alternatives.get(name) : null;
    }

    /** Further values of a map's elements, each tried in a map of its own (by '<component>:<path>', then field name). */
    public List<JsonElement> mapValues(String component, String path, String name) {
        JsonObject values = json.has("mapValues") ? json.getAsJsonObject("mapValues") : new JsonObject();
        JsonElement list = values.has(component + ":" + path) ? values.get(component + ":" + path)
            : name != null && values.has(name) ? values.get(name) : null;
        return list == null ? List.of() : list.getAsJsonArray().asList();
    }

    /**
     * Further strings of a field that no enum lists (by '<component>:<path>'), each tried as a value of its own: names the
     * hand tables of {@code LookupCodecs} hold, which BDS's messages do not list. Probes, not facts: a name BDS rejects says so
     * in the content log, and only an accepted one is evidence.
     */
    public List<JsonElement> probeValues(String component, String path) {
        JsonObject values = json.has("probeValues") ? json.getAsJsonObject("probeValues") : new JsonObject();
        return values.has(component + ":" + path) ? values.getAsJsonArray(component + ":" + path).asList() : List.of();
    }

    /**
     * Names to put in a list of names (by '<component>:<path>'): the add-on writes the lists BDS orders by the hash of each name
     * ({@code uv_lock}) in several orders of them, so that the sent order is told from the written one. The names are inputs, not facts.
     */
    public List<String> listNames(String component, String path) {
        JsonObject values = json.has("listNames") ? json.getAsJsonObject("listNames") : new JsonObject();
        return values.has(component + ":" + path)
            ? values.getAsJsonArray(component + ":" + path).asList().stream().map(JsonElement::getAsString).toList() : List.of();
    }

    /**
     * Whether the booleans of the objects of a component are tried in every combination (the packed bits of
     * {@code material_instances} share one leaf: each bit alone and in pairs shows which bit is which).
     */
    public boolean boolCombinations(String component) {
        return json.has("boolCombinations") && json.getAsJsonArray("boolCombinations").contains(new com.google.gson.JsonPrimitive(component));
    }

    /**
     * Whether the add-on pins the values of the schema's enum at a path (never cuts one): every enum is, but those of
     * {@code unpinnedEnums}, which no table is built for (an open enum is a string in the API).
     */
    public boolean pinsEnum(String component, String path) {
        return !(json.has("unpinnedEnums") && json.getAsJsonObject("unpinnedEnums").has(component + ":" + path));
    }

    /** The values of the string enum BDS's schema lists at a path (empty without the schema in the model, or without an enum there). */
    public List<String> schemaEnum(String component, String path) {
        return schema.enumValues(component, path);
    }

    /** The JSON types the schema lists for the elements of the map at a path. */
    public List<String> schemaElementTypes(String component, String mapPath) {
        return schema.elementTypes(component, mapPath);
    }

    /** The members of the object alternative of the elements of the map at a path, as the schema has them. */
    public List<Schema.Member> schemaElementMembers(String component, String mapPath) {
        return schema.elementMembers(component, mapPath);
    }

    /**
     * Whole values of a component the format sweep tries at every format besides its base (by component id): inputs for the
     * components BDS rejects at the current format, whose docs give no usable base. BDS decides what any of them does.
     */
    public List<JsonElement> sweepValues(String component) {
        JsonObject values = json.has("sweepValues") ? json.getAsJsonObject("sweepValues") : new JsonObject();
        return values.has(component) ? values.getAsJsonArray(component).asList() : List.of();
    }

    /**
     * Block descriptors ({@code name}, {@code states}) to try in every field that is one: real vanilla blocks with state
     * values of each JSON type, so BDS's registry says which it takes and how it sends them.
     */
    public List<JsonObject> descriptorValues() {
        List<JsonObject> values = new ArrayList<>();
        if (json.has("descriptorValues")) {
            json.getAsJsonObject("descriptorValues").getAsJsonArray("values").forEach(d -> values.add(d.getAsJsonObject()));
        }
        return values;
    }

    public String mapKey(String component, String path, String name) {
        JsonObject keys = json.getAsJsonObject("mapKeys");
        if (keys.has(component + ":" + path)) {
            return keys.get(component + ":" + path).getAsString();
        }
        if (name != null && keys.has(name)) {
            return keys.get(name).getAsString();
        }
        return keys.get("default").getAsString();
    }

    /**
     * The model every tool works from (the add-on generator, the mapping inference and the component API generator): the docs
     * with the errata applied. First the hand written errata: an erratum's
     * types come first (they are what BDS takes), the documented ones stay after them, a field
     * an erratum makes a string gets the values its docs text lists ({@link DocValues}; the docs parser skips them where the
     * docs call the field a boolean), and a field only an erratum names gets its reason as docs text
     * ({@code (erratum) ...}). Then what BDS said ({@link BdsErrata}: the types its content log demands). Last and
     * first in precedence, BDS's own schema ({@link Schema#apply}): it decides the fields, types, required, values and limits of every
     * component it has. So the order of precedence is schema, feedback, errata, docs.
     */
    public Model apply(Model model) {
        Map<String, Component> components = new LinkedHashMap<>();
        model.components().forEach(c -> components.put(c.id(), c));
        for (JsonObject erratum : errata()) {
            String id = erratum.get("component").getAsString();
            Component c = components.get(id);
            if (c == null) {
                throw new IllegalStateException("Erratum for unknown component " + id);
            }
            List<JType> forms = new ArrayList<>(c.forms());
            List<Field> fields = new ArrayList<>(c.fields());
            if (erratum.has("forms")) {
                int before = forms.size();
                erratum.getAsJsonArray("forms").forEach(f -> {
                    JType type = parseType(f.getAsString());
                    if (forms.stream().noneMatch(form -> form.toString().equals(type.toString()))) {
                        forms.add(type);
                    }
                });
                if (forms.size() == before) {
                    throw new IllegalStateException("Erratum of " + id + " adds no form the docs lack: it is stale, remove it");
                }
            }
            if (erratum.has("path")) {
                String path = erratum.get("path").getAsString();
                List<JType> types = new ArrayList<>();
                erratum.getAsJsonArray("types").forEach(t -> types.add(parseType(t.getAsString())));
                Field existing = c.field(path);
                if (existing == null) {
                    if (!parentExists(path, fields)) {
                        throw new IllegalStateException("Erratum of " + id + " names " + path + ", whose parent is no field of the component: "
                            + "a mistyped path would add a new field instead of correcting one");
                    }
                    fields.add(new Field(path, types, null, false, List.of(), null, null, List.of(), ERRATUM + erratum.get("why").getAsString()));
                } else {
                    List<JType> merged = new ArrayList<>(types);
                    existing.types().stream().filter(t -> merged.stream().noneMatch(m -> m.toString().equals(t.toString()))).forEach(merged::add);
                    // the merge keeps every documented type, so it is longer only if the erratum names one the docs lack: the same
                    // types in another order are no change
                    if (merged.size() == existing.types().size()) {
                        throw new IllegalStateException("Erratum of " + id + " for " + path + " adds no type the docs lack: it is stale, remove it");
                    }
                    List<JsonElement> values = existing.enumValues();
                    if (values.isEmpty() && types.stream().anyMatch(t -> t.type().equals("string"))) {
                        values = DocValues.valuesIn(existing.doc());
                    }
                    fields.set(fields.indexOf(existing), new Field(path, merged, existing.defaultValue(), existing.required(), values,
                        existing.range(), existing.minFormatVersion(), existing.examples(), existing.doc()));
                }
            }
            components.put(id, new Component(c.id(), c.kind(), c.category(), c.name(), c.status(), c.doc(), c.page(), c.minFormatVersion(),
                c.experiments(), forms, fields, c.notes()));
        }
        Model errata = new Model(model.source(), model.commit(), model.license(), model.lists(), new ArrayList<>(components.values()), model.formatNotes());
        JsonObject json = Model.GSON.toJsonTree(errata).getAsJsonObject();
        BdsErrata.apply(json, feedback);
        return schema.apply(Model.GSON.fromJson(json, Model.class));
    }

    /**
     * The errata BDS's schema makes redundant, as {@code <component> <path or forms>}: without one of them {@link #apply} gives the
     * same component (its forms, and its fields in order with their types, default, required, values and limits; not the docs
     * text). Such an erratum duplicates the schema and is removed from fixtures.json. Without a schema there are none: the
     * stale check of {@link #apply} already refuses an erratum that changes nothing the docs say.
     */
    public List<String> redundantErrata(Model docs) {
        List<String> redundant = new ArrayList<>();
        if (schema == Schema.NONE) {
            return redundant;
        }
        Model with = apply(docs);
        JsonArray errata = json.getAsJsonArray("errata");
        for (int i = 0; i < errata.size(); i++) {
            JsonObject erratum = errata.get(i).getAsJsonObject();
            JsonObject without = json.deepCopy();
            without.getAsJsonArray("errata").remove(i);
            String id = erratum.get("component").getAsString();
            Model model = new Fixtures(without, feedback, schema, bdsData).apply(docs);
            if (same(with.component(id), model.component(id))) {
                redundant.add(id + " " + (erratum.has("path") ? erratum.get("path").getAsString() : "forms"));
            }
        }
        return redundant;
    }

    /** Whether two versions of a component say the same, but for the docs text. */
    private static boolean same(Component a, Component b) {
        if (!a.forms().toString().equals(b.forms().toString()) || a.fields().size() != b.fields().size()) {
            return false;
        }
        for (int i = 0; i < a.fields().size(); i++) {
            Field x = a.fields().get(i);
            Field y = b.fields().get(i);
            if (!x.path().equals(y.path()) || !x.types().toString().equals(y.types().toString()) || !java.util.Objects.equals(x.defaultValue(), y.defaultValue())
                || x.required() != y.required() || !x.enumValues().equals(y.enumValues()) || !java.util.Objects.equals(x.minFormatVersion(), y.minFormatVersion())
                || !java.util.Objects.equals(x.range() == null ? null : List.of(String.valueOf(x.range().min()), String.valueOf(x.range().max())),
                    y.range() == null ? null : List.of(String.valueOf(y.range().min()), String.valueOf(y.range().max())))) {
                return false;
            }
        }
        return true;
    }

    /** The sections of fixtures.json and api.json whose keys start with a component id ({@code item:minecraft:food:path}). */
    private static final List<String> FIXTURE_SECTIONS = List.of("requires", "context", "skip", "together", "samples", "alternatives",
        "mapValues", "mapKeys", "probeOnly", "probeValues", "sweepValues", "listNames", "boolCombinations", "unpinnedEnums", "combinations");
    private static final List<String> API_SECTIONS = List.of("rootLists", "forms", "types", "unions", "keyedExtras", "descriptors",
        "blockDescriptors", "retired", "fields", "typeNames", "standalone", "standalonePaths", "openEnums", "exclude", "handWritten", "classes",
        "optional", "noDefaults", "enums", "renamedFields", "removedFields", "newerFormatKeys", "shapeChanges");

    /**
     * The hand input entries that name no component of the model, as {@code <file> <section>: <key>}. A renamed or removed
     * docs page would otherwise leave its entries in fixtures.json and api.json unread, with the generated output changing
     * silently. Keys that do not start with a component id ({@code block}, a bare field name, {@code default}) are skipped.
     */
    public static List<String> orphans(JsonObject fixtures, JsonObject api, java.util.Set<String> componentIds) {
        List<String> orphans = new ArrayList<>();
        collectOrphans("fixtures.json", FIXTURE_SECTIONS, fixtures, componentIds, orphans);
        collectOrphans("api.json", API_SECTIONS, api, componentIds, orphans);
        return orphans;
    }

    private static void collectOrphans(String file, List<String> sections, JsonObject json, java.util.Set<String> ids, List<String> out) {
        for (String section : sections) {
            if (!json.has(section)) {
                continue;
            }
            List<String> keys = json.get(section).isJsonArray()
                ? json.getAsJsonArray(section).asList().stream().map(JsonElement::getAsString).toList()
                : List.copyOf(json.getAsJsonObject(section).keySet());
            for (String key : keys) {
                boolean component = key.startsWith("item:") || key.startsWith("block:");
                if (component && ids.stream().noneMatch(id -> key.equals(id) || key.startsWith(id + ":"))) {
                    out.add(file + " " + section + ": " + key);
                }
            }
        }
    }

    /** Whether the parent of a path is a field, or the path is top level or an element of a list ({@code [].origin}). */
    private static boolean parentExists(String path, List<Field> fields) {
        int cut = path.lastIndexOf('.');
        String parent = cut < 0 ? "" : path.substring(0, cut);
        if (parent.isEmpty() || parent.equals("[]")) {
            return true;
        }
        String field = parent.endsWith("[]") ? parent.substring(0, parent.length() - 2) : parent;
        return fields.stream().anyMatch(f -> f.path().equals(field));
    }

    /** {@code integer}, {@code array<object>}, {@code map<string>}, ... */
    public static JType parseType(String text) {
        int open = text.indexOf('<');
        if (open < 0) {
            return JType.of(text);
        }
        return new JType(text.substring(0, open), parseType(text.substring(open + 1, text.length() - 1)), null, null);
    }
}
