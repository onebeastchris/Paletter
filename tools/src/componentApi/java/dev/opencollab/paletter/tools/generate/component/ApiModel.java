package dev.opencollab.paletter.tools.generate.component;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The resolved model the sources are written from: components with their Java types, defaults, validation and wire rules.
 */
final class ApiModel {
    enum Kind {
        ITEM, BLOCK, TRAIT;

        String pkg() {
            return this == ITEM ? "dev.opencollab.paletter.item.component" : "dev.opencollab.paletter.block.component";
        }

        String iface() {
            return switch (this) {
                case ITEM -> "ItemComponent";
                case BLOCK -> "BlockComponent";
                case TRAIT -> "BlockTrait";
            };
        }
    }

    final List<Comp> components = new ArrayList<>();
    /** Components not generated, by reason (server only, rejected, ...): listed in the docs of the interfaces. */
    final Map<String, String> omitted = new LinkedHashMap<>();
    /** The docs page of every component of the model, by id (also the omitted ones). */
    final Map<String, String> pages = new LinkedHashMap<>();
    /** The docs pages that list the components, by kind ({@code item}, {@code block}, {@code trait}). */
    final Map<String, String> lists = new LinkedHashMap<>();
    /** The replacement of deprecated or rejected components, by component id (generated or not). */
    final Map<String, Replacements.Replacement> replacements = new LinkedHashMap<>();
    /**
     * What BDS sends around the components of every custom item and block ({@code envelope} of {@code mappings.json}), by
     * kind ({@code item}, {@code block}): protocol windows, oldest first, each {@code {protocols, leaves}}.
     */
    final Map<String, JsonArray> envelope = new LinkedHashMap<>();
    /** {@code molangVersions} of {@code mappings.json}: engine version -> molangVersion where it changes, oldest first; empty without. */
    JsonObject molangVersions = new JsonObject();
    /** Protocol and BDS version of every capture, oldest first (the bounds of the windows are protocols). */
    final TreeMap<Integer, String> captureVersions = new TreeMap<>();
    /** The sealed union types by name (api.json {@code unions}), shared by every field of the same shape. */
    final Map<String, UnionType> unions = new LinkedHashMap<>();
    /** Fields whose JSON key Bedrock renamed ({@link ApiHistory#renames}): their old accessor and setter delegate. */
    final List<ApiHistory.Renamed> renames = new ArrayList<>();
    /**
     * Components {@code api-history.json} records that left the model ({@link StandIns}): each is a
     * {@code @Deprecated(forRemoval = true)} class without fields of its own, which the encoder leaves out with a report
     * warning, until its entry is deleted deliberately (a major release).
     */
    final List<Comp> removedComponents = new ArrayList<>();

    /** @return the generated component with an id, or null */
    Comp component(String id) {
        return components.stream().filter(c -> c.id.equals(id)).findFirst().orElse(null);
    }

    /** @return the captured BDS builds of a window's protocols, oldest first */
    List<String> builds(Window w) {
        List<String> out = new ArrayList<>();
        windowProtocols.forEach((build, protocol) -> {
            if (w.mapping().getAsJsonArray("protocols").contains(new com.google.gson.JsonPrimitive(protocol))) {
                out.add(build);
            }
        });
        return out;
    }

    /** The first protocol of the window of every capture, by BDS version, oldest first (the bounds hand transforms check). */
    final Map<String, Integer> windowProtocols = new LinkedHashMap<>();
    /** The window protocol of every release capture, and of every preview capture with the preview's version name. */
    final Set<Integer> releaseProtocols = new TreeSet<>();
    final TreeMap<Integer, String> previewProtocols = new TreeMap<>();
    /** The bundled data version name of every capture's window protocol ({@code dataVersion} of the captures). */
    final TreeMap<Integer, String> dataVersions = new TreeMap<>();
    /** The oldest and the newest protocol a spec capture exists for (the window shapes are observed in between). */
    int oldestCaptured = Integer.MIN_VALUE;
    int newestCaptured = Integer.MAX_VALUE;
    /**
     * How BDS numbers custom blocks, the same in every spec capture ({@code mappings.json} captures): the first
     * {@code vanilla_block_data.block_id}, and the constant a block item's runtime id and its block id add up to. Null
     * without captures.
     */
    Integer firstCustomBlockId;
    Integer blockItemIdPlusBlockId;
    /** {@code mappings.json} {@code traitStates}: trait -> enabled_states value -> per protocol window the states it adds, or why none. */
    JsonObject traitStates = new JsonObject();


    static final class Comp {
        String id;
        String name;
        Kind kind;
        String className;
        String doc;
        String page;
        String status;
        String minFormat;
        List<String> experiments = List.of();
        /** The toggle of the class's {@code @BedrockExperiment} ({@link ComponentGenerator#experiment}), or null. */
        String experiment;
        /** The name before a {@code Block}/{@code Item} prefix kept names unique, which api.json type overrides use. */
        String baseName;
        ObjType root;
        /** Non-object value forms: JSON type -> field they set ({@code of(...)} factories). */
        final List<Shorthand> shorthands = new ArrayList<>();
        /** Object value forms that are one entry of a list field (api.json forms {@code listElementOf}): JSON type -> list field. */
        final Map<String, String> elementForms = new LinkedHashMap<>();
        /** Component level transform (the hand codec method of {@link HandTransforms} path ""), or null. */
        String transform;
        /** The windows as the API follows them ({@link Window#effective}). */
        final List<Window> windows = new ArrayList<>();
        /** The windows as mappings.json has them, with their experiment overlays: what the encoder writes. */
        final List<Window> wireWindows = new ArrayList<>();
        /** The window in which BDS accepts the component but sends nothing to clients, or null. */
        Window serverOnly;
        /** What replaces this component, or null. */
        Replacements.Replacement replacement;
        /** The window in which BDS rejects the component, from the first capture that does until the newest (null: it accepts it). */
        Window rejected;
        /** The bundled preview that alone has the component (every captured release rejects it), or null. */
        String sincePreview;
        /** The first bundled release with the component when older captured builds do not have it ({@code absent}), or null. */
        String bedrockSince;

        /** @return the newest window that sends the component (the API follows its shape), or null */
        Window latest() {
            for (int i = windows.size() - 1; i >= 0; i--) {
                if (windows.get(i).sent()) {
                    return windows.get(i);
                }
            }
            return null;
        }

        /**
         * The newest window that sends the component and has a result for a field (any status but {@code not-generated}):
         * what the API takes from the captures about the field (required, limits, the history's wire leaves). A capture
         * without the field's variants ({@link Windows#gaps}) does not decide it; the newest sending window if none has one.
         */
        Window evidence(String mappingKey) {
            for (int i = windows.size() - 1; i >= 0; i--) {
                Window w = windows.get(i);
                JsonObject field = mappingKey == null ? null : w.field(mappingKey);
                if (w.sent() && field != null && !Windows.NOT_GENERATED.equals(field.get("status").getAsString())) {
                    return w;
                }
            }
            return latest();
        }

        /** Enums declared in the component, by name. */
        final Map<String, EnumType> enums = new LinkedHashMap<>();
        /** Nested record types, by name (root excluded). */
        final Map<String, ObjType> types = new LinkedHashMap<>();
        /** Vec3 used: the component declares a nested Vec3 record. */
        boolean usesVec3;
        /** Not a component: a value type of the definition core (e.g. the menu category of the description). */
        boolean standalone;
        /** The object path of a standalone type in the definition ({@code menu_category}), null for a component. */
        String standalonePath;
        /** Scalar forms while building: JSON type -> api.json declaration (null: automatic). */
        final Map<String, JsonObject> pendingForms = new LinkedHashMap<>();
        final List<String> autoShorthandForms = new ArrayList<>();
        /** Every object type created, before merging the identical ones. */
        final List<ObjType> allTypes = new ArrayList<>();

        /** Left the model: a stand-in from {@code api-history.json} ({@link StandIns}), not generated from the model. */
        boolean removed;

        boolean deprecated() {
            return "deprecated".equals(status);
        }

        /** @return whether no window sends the component (BDS only accepts or rejects it): its encoder writes nothing */
        boolean neverSent() {
            return latest() == null;
        }
    }

    /**
     * @param window the protocol a capture window starts at
     * @param use what needs the name, for the failure
     * @return the data version of the capture of the window, e.g. {@code 26.60}
     */
    String dataVersion(int window, String use) {
        String name = dataVersions.get(window);
        if (name == null) {
            throw new ComponentGenerator.GenerationException("no data version for protocol " + window + " in the captures of mappings.json (dataVersion), so "
                + use + " cannot name it");
        }
        return name;
    }

    /** A protocol window: the mapping observed for [since, until). */
    record Window(int since, int until, JsonObject mapping) {
        /** @return what BDS did with the component in this window: sent, untestable, server-only, rejected */
        String status() {
            return mapping.get("status").getAsString();
        }

        /** @return whether the builds of this window do not have the component at all ({@code absent}) */
        boolean absent() {
            return status().equals(dev.opencollab.paletter.tools.model.MappingWindows.ABSENT);
        }

        /** @return whether the component reaches the wire in this window; else its palettes leave it out and report it */
        boolean sent() {
            return status().equals("sent") || status().equals("untestable");
        }

        boolean bounded() {
            return since != Integer.MIN_VALUE || until != Integer.MAX_VALUE;
        }

        Map<String, String> constants() {
            Map<String, String> out = new TreeMap<>();
            if (mapping.has("constants")) {
                mapping.getAsJsonObject("constants").entrySet().forEach(e -> out.put(e.getKey(), e.getValue().getAsString()));
            }
            return out;
        }

        JsonObject field(String path) {
            JsonObject fields = mapping.has("fields") ? mapping.getAsJsonObject("fields") : new JsonObject();
            return fields.has(path) ? fields.getAsJsonObject(path) : null;
        }

        JsonObject form(String type) {
            JsonObject forms = mapping.has("forms") ? mapping.getAsJsonObject("forms") : new JsonObject();
            return forms.has(type) ? forms.getAsJsonObject(type) : null;
        }

        /** @return the window's experiment overlays ({@code experiments} of mappings.json): toggle -> the window with it on, by toggle */
        Map<String, Window> experiments() {
            Map<String, Window> out = new TreeMap<>();
            if (mapping.has(dev.opencollab.paletter.tools.model.MappingWindows.EXPERIMENTS)) {
                mapping.getAsJsonObject(dev.opencollab.paletter.tools.model.MappingWindows.EXPERIMENTS).entrySet()
                    .forEach(e -> {
                        // an overlay is a result of its own: it stands for the window's protocols
                        JsonObject overlay = e.getValue().getAsJsonObject().deepCopy();
                        overlay.add("protocols", mapping.get("protocols"));
                        out.put(e.getKey(), new Window(since, until, overlay));
                    });
            }
            return out;
        }

        /**
         * The window as the API follows it: itself when BDS sends the component without experiments, else the first overlay that
         * does (a component only a toggle makes BDS take; without it BDS rejects it, sends nothing, or rejects even the control),
         * else, where BDS rejects it without experiments, the first overlay in which it takes it as server only, else itself.
         */
        Window effective() {
            String toggle = gatedBy();
            if (toggle != null) {
                return experiments().get(toggle);
            }
            if (status().equals("rejected") || status().equals("untestable")) {
                return experiments().values().stream().filter(w -> w.status().equals("server-only")).findFirst().orElse(this);
            }
            return this;
        }

        /** @return the toggle of the first overlay that sends the component when the window itself does not, else null */
        String gatedBy() {
            if (status().equals("sent")) {
                return null;
            }
            return experiments().entrySet().stream().filter(e -> e.getValue().status().equals("sent")).map(Map.Entry::getKey).findFirst().orElse(null);
        }
    }

    record Shorthand(String jsonType, Field field) {
    }

    static final class ObjType {
        String name;
        String doc;
        /** Whether {@link #doc} is Javadoc this generator or {@code api.json} wrote, not docs text to escape. */
        boolean javadoc;
        /** JSON path of the object (prefix of its fields), e.g. {@code damage_chance} or {@code destroy_speeds[]}. */
        String path;
        final List<Field> fields = new ArrayList<>();
        /** A block descriptor ({name, states, tags}): gets constant factories. */
        boolean blockDescriptor;
        /** Shorthand of the object (a scalar alternative of the field that holds it): child it sets. */
        Field shorthand;
        String shorthandType;
        /**
         * Fields {@code api-history.json} records that left the model ({@link StandIns}): a
         * {@code @Deprecated(forRemoval = true)} accessor that returns the default and a setter that does nothing. Not
         * stored, compared or encoded.
         */
        final List<Field> removedFields = new ArrayList<>();
        /** A stand-in type rebuilt from {@code api-history.json}: the type left the model with the field that held it. */
        boolean removed;
        /**
         * Groups of fields BDS rejects together ({@code bds-feedback.json}: {@code constraint "origin"/"size" cannot be combined
         * with "min"/"max"}): two forms of the object, of which the constructor allows one. Empty for most.
         */
        final List<List<Field>> forms = new ArrayList<>();
        String formsSource;
    }

    sealed interface Type permits Scalar, EnumRef, ObjRef, Vec3, ListOf, MapOf, States, ComponentRef, UnionRef, MolangRef {
    }

    enum ScalarKind {
        BOOL("boolean", "Boolean"), INT("int", "Integer"), FLOAT("float", "Float"), STRING("String", "String");

        final String primitive;
        final String boxed;

        ScalarKind(String primitive, String boxed) {
            this.primitive = primitive;
            this.boxed = boxed;
        }
    }

    record Scalar(ScalarKind kind) implements Type {
    }

    record EnumRef(EnumType type) implements Type {
    }

    /**
     * @param type the record type (shared by every place with the same structure)
     * @param wire the object as it occurs here, whose fields carry this place's JSON paths and wire rules
     */
    record ObjRef(ObjType type, ObjType wire) implements Type {
        ObjRef(ObjType type) {
            this(type, type);
        }
    }

    /** A JSON {@code [x, y, z]} (or {@code {x, y, z}} object): the component's Vec3 record. */
    record Vec3() implements Type {
    }

    record ListOf(Type element) implements Type {
    }

    record MapOf(Type value) implements Type {
    }

    /** The record of another generated component of the same package (a component nested in another). */
    record ComponentRef(String className) implements Type {
    }

    /**
     * A field that takes one of several JSON forms: the sealed type of the union, shared by every field of the same shape.
     *
     * @param union the sealed type
     * @param object the object variant as it occurs at this field (its own JSON paths and rules), or null if there is none
     */
    record UnionRef(UnionType union, ObjRef object) implements Type {
    }

    /** One JSON form of a union: its record's name, the JSON type it stands for ({@code array<string>}) and its Java type. */
    static final class Variant {
        final String name;
        final String json;
        /** What the form means ("the names of the bones"), for the documentation; null: the JSON type says it. */
        final String doc;
        Type type;

        Variant(String name, String json, String doc, Type type) {
            this.name = name;
            this.json = json;
            this.doc = doc;
            this.type = type;
        }

        /** @return the factory of the form: its name, first letter lower case */
        String factory() {
            return Character.toLowerCase(name.charAt(0)) + name.substring(1);
        }
    }

    /**
     * A sealed interface with one record per JSON form (api.json {@code unions}). It is a file of its own in the package of
     * its components, or nested in {@link #owner} when a variant is a type of that component.
     */
    static final class UnionType {
        String name;
        Kind kind;
        /** The component that declares it (nested there), or null for a type of its own. */
        Comp owner;
        final List<Variant> variants = new ArrayList<>();
        /** Forms that get no builder overload of their own (api.json {@code noOverload}): a string that is no obvious value. */
        final Set<String> noOverload = new TreeSet<>();
        /** "item" or "block" when the list form is of identifiers: its factory takes the vanilla constants too. */
        String descriptor;
        /** Where it is used, for its documentation: component id and JSON path. */
        final List<String> users = new ArrayList<>();
    }

    /** Block descriptor states: state name to an int, string or boolean value. */
    record States() implements Type {
    }

    /**
     * A Molang expression with an optional version ({@code dev.opencollab.paletter.Molang}): add-on JSON's string, or its
     * {@code {expression, version}} object (api.json {@code types} {@code molang}).
     */
    record MolangRef() implements Type {
    }

    static final class EnumType {
        String name;
        final List<String> values = new ArrayList<>();
        final List<String> constants = new ArrayList<>();
        /**
         * Values {@code api-history.json} records a constant for that the docs no longer list, and those constants: kept
         * {@code @Deprecated} so that callers compile, left out of the known values.
         */
        final List<String> removedValues = new ArrayList<>();
        final List<String> removedConstants = new ArrayList<>();
        /** The hand-written enum the field takes instead of a generated value class (api.json externalEnums), or null. */
        String external;
        /** The method that returns the add-on string: {@code value} of a generated value class, else the external enum's. */
        String accessor = "value";
    }

    static final class Field {
        String path;
        String json;
        String java;
        Type type;
        boolean required;
        /** The default the builder applies, as JSON; null if the field is nullable without one. */
        JsonElement defaultValue;
        JsonElement docsDefault;
        String defaultNote;
        Double min;
        Double max;
        /** Where each limit comes from: {@code docs}, {@code every bundled version} or the versions whose BDS states it. */
        String minSource;
        String maxSource;
        /**
         * The limits of the protocol windows whose BDS takes less than {@link #min}/{@link #max} (the widest of every bundled
         * version, which the builder checks), by window start: their encoders send a value outside as its bound, with a
         * report entry ({@code Codec.clamped}). Empty for most.
         */
        final Map<Integer, WindowLimit> windowLimits = new TreeMap<>();
        /** The number field of the same object this one must not be below (BDS: "max value cannot be lower than min value"). */
        Field notBelow;
        String notBelowSource;
        /**
         * The string field of the same object whose value {@link #conflictValue} BDS refuses this map or list with, unless it
         * is empty ("Cannot use bone visibility feature with: minecraft:geometry.full_block").
         */
        Field conflictsWith;
        String conflictValue;
        String conflictSource;
        /** The fields of the other form of the object ({@link ObjType#forms}) this one excludes, or null. */
        List<Field> otherForm;
        List<Double> allowed;
        /** The step BDS takes the values in (an inferred rule's {@code multipleOf}: it refused the others); null if none. */
        Double multipleOf;
        String doc = "";
        /** Whether {@link #doc} is Javadoc this generator or {@code api.json} wrote, not docs text to escape. */
        boolean javadoc;
        String minFormat;
        /** The bundled preview that alone has the field (every captured release rejects it), or null. */
        String sincePreview;
        boolean deprecated;
        String transform;
        /** "item" or "block": overloads taking vanilla constants. */
        String descriptor;
        /** The documented values of an open enum (api.json openEnums): the field is a string, the values are only documented. */
        List<String> documentedValues;
        /** Synthetic field from a value form (no JSON key of its own), with that form's mapping. */
        String form;
        /** The keys of a keyed extra map that have a field of their own, which the record refuses as keys of the map. */
        List<String> reservedKeys = List.of();
        /** A map of the keys the fixed field {@code keyedExtraOf} does not name (api.json keyedExtras); same wire rules. */
        Field keyedExtraOf;
        /** Paths of the mapping fields whose rules apply to this field (its own path, or a form). */
        String mappingKey;
        /** The documented value that null stands for, written in its place (api.json externalEnums nullAs), or null. */
        String nullAs;
        /**
         * The fields a value form cannot be set with ({@link Defaults#forms}): every other field where add-on JSON has one value
         * (server only), else those writing a wire leaf the form writes ({@code destructible_by_mining}'s {@code false} is
         * seconds to destroy -1). {@code build()} refuses the form with any of them; empty for most.
         */
        final List<Field> excludes = new ArrayList<>();
        /**
         * The exclusive boolean form that decides this field's value ({@link #implied}), or, where nothing is sent, leaves it
         * at its default; null for most.
         */
        Field impliedBy;
        /** This field's value by value of {@link #impliedBy}, where it is not the default: what BDS sends then. */
        final Map<Boolean, JsonElement> implied = new TreeMap<>();
        /** What each bundled version sends for this nullable field left out ({@link Defaults}), or null if no capture shows it. */
        String leftOut;

        boolean nullable() {
            return !required && defaultValue == null;
        }
    }

    /** A field's limits in a protocol window whose BDS takes less than the builder; {@code versions} names the window's versions. */
    record WindowLimit(Double min, Double max, String versions) {
    }
}
