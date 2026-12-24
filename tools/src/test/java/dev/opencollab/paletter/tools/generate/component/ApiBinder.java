package dev.opencollab.paletter.tools.generate.component;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.opencollab.paletter.Molang;
import dev.opencollab.paletter.block.BlockProperty;
import dev.opencollab.paletter.block.CustomBlock;
import dev.opencollab.paletter.block.component.BlockComponent;
import dev.opencollab.paletter.block.component.BlockTrait;
import dev.opencollab.paletter.block.component.CollisionBox;
import dev.opencollab.paletter.block.component.ScriptHooks;
import dev.opencollab.paletter.internal.component.ComponentIndex;
import dev.opencollab.paletter.internal.component.HandCodecs;
import dev.opencollab.paletter.item.CustomItem;
import dev.opencollab.paletter.item.component.ItemComponent;
import dev.opencollab.paletter.item.component.UseOnHook;
import dev.opencollab.paletter.tools.model.Fixtures;
import org.cloudburstmc.math.vector.Vector3f;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Builds add-on JSON through the generated API, the way a consumer would: every JSON object through its record's builder
 * (setters found by the JSON key of {@link ComponentIndex#JSON_KEYS}), value forms through the {@code of} factories or the
 * form fields. Nothing here knows a component; what the API cannot express fails with {@link Unbindable}.
 * <p>
 * Where add-on JSON has several spellings of one value, the binder maps them to the one call the API offers; each mapping
 * is a claim the conformance test checks against what BDS sent for that spelling:
 * <ul>
 * <li>an object value form that is one entry of a list ({@code ComponentIndex.FORMS} {@code "object" -> "list[]"}) is the
 * {@code of(entry)} factory;</li>
 * <li>a descriptor field ({@code ComponentIndex.DESCRIPTORS}) given as an object is its {@code name}, and as an object
 * without one or as an empty list it is not set;</li>
 * <li>an empty list for an object is that object with nothing set;</li>
 * <li>the JSON constants {@code true} and {@code false} where a Molang expression (a string) is taken are the strings
 * {@code "true"} and {@code "false"}, and a number there is its text;</li>
 * <li>a Molang expression ({@code dev.opencollab.paletter.Molang}) is its string (a JSON constant in a map as its text, as
 * above), or the object {@code {expression, version}} with its version;</li>
 * <li>a vector object with some axes has the others from the field's default, or 0 for 1.26.63.1;</li>
 * <li>a descriptor that names nothing, for a required name, is the empty name;</li>
 * <li>{@code "always"} and {@code "never"} for a boolean are true and false (flammable {@code lava_flammable}).</li>
 * <li>script custom components (a key outside the {@code minecraft:} namespace, registered in the {@code scriptComponents} of
 * {@code fixtures.json}) are not bound one by one: the callbacks of all of them on a block are the {@link ScriptHooks} flags, and
 * {@code onUseOn} on an item is {@link UseOnHook}. The old form (a list of names) is not in the API.</li>
 * </ul>
 */
public final class ApiBinder {
    static final class Unbindable extends RuntimeException {
        Unbindable(String message) {
            super(message);
        }
    }

    private static final JsonObject SCRIPT_COMPONENTS = scriptComponents();

    /**
     * The protocol whose JSON reading of collision_box BDS 1.26.63.1 has: a vector object without some axes has them at 0
     * ({@code size {"x": 0.5}} is 0.5, 0, 0; {@code origin {}} is 0, 0, 0 and out of bounds), where every other captured build,
     * and 1.26.63.1 for selection_box and transformation, take the field's default for them.
     */
    private static final int MISSING_AXES_ZERO = 2225;

    /** Whether the vector object being bound has its missing axes at 0 ({@link #MISSING_AXES_ZERO}); set per definition. */
    private static boolean missingAxesZero;

    private ApiBinder() {
    }

    /** The item of a variant of a capture of {@code protocol}, read as that build reads the JSON. */
    static CustomItem item(JsonObject file, int protocol) {
        missingAxesZero = protocol == MISSING_AXES_ZERO;
        try {
            return item(file);
        } finally {
            missingAxesZero = false;
        }
    }

    /** The block of a variant of a capture of {@code protocol}, read as that build reads the JSON. */
    static CustomBlock block(JsonObject file, int protocol) {
        missingAxesZero = protocol == MISSING_AXES_ZERO;
        try {
            return block(file);
        } finally {
            missingAxesZero = false;
        }
    }

    private static JsonObject scriptComponents() {
        try {
            return Fixtures.read(ComponentConformanceTest.MODEL).scriptComponents();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static CustomItem item(JsonObject file) {
        JsonObject item = file.getAsJsonObject("minecraft:item");
        JsonObject description = item.getAsJsonObject("description");
        CustomItem.Builder builder = CustomItem.builder(description.get("identifier").getAsString());
        if (description.has("menu_category")) {
            builder.menuCategory((dev.opencollab.paletter.item.component.ItemMenuCategory) bind(dev.opencollab.paletter.item.component.ItemMenuCategory.class,
                description.get("menu_category")));
        }
        Set<String> callbacks = new HashSet<>();
        for (Map.Entry<String, JsonElement> e : item.getAsJsonObject("components").entrySet()) {
            if (scriptComponent("item", e, callbacks)) {
                continue;
            }
            Class<?> type = ComponentIndex.ITEM.get(e.getKey());
            if (type == null) {
                throw new Unbindable("no generated item component " + e.getKey());
            }
            builder.component((ItemComponent) bind(type, e.getValue()));
        }
        if (callbacks.contains("onUseOn")) {
            builder.component(UseOnHook.of(true));
        }
        return builder.build();
    }

    public static CustomBlock block(JsonObject file) {
        JsonObject block = file.getAsJsonObject("minecraft:block");
        JsonObject description = block.getAsJsonObject("description");
        CustomBlock.Builder builder = CustomBlock.builder(description.get("identifier").getAsString());
        for (Map.Entry<String, JsonElement> e : description.entrySet()) {
            switch (e.getKey()) {
                case "identifier" -> {
                }
                case "menu_category" -> builder.menuCategory((dev.opencollab.paletter.block.component.BlockMenuCategory) bind(
                    dev.opencollab.paletter.block.component.BlockMenuCategory.class, e.getValue()));
                case "states" -> e.getValue().getAsJsonObject().entrySet().forEach(s -> builder.property(property(s.getKey(), s.getValue())));
                case "traits" -> {
                    for (Map.Entry<String, JsonElement> t : e.getValue().getAsJsonObject().entrySet()) {
                        Class<?> type = ComponentIndex.TRAIT.get(t.getKey());
                        if (type == null) {
                            throw new Unbindable("no generated trait " + t.getKey());
                        }
                        builder.trait((BlockTrait) bind(type, t.getValue()));
                    }
                }
                default -> throw new Unbindable("description key " + e.getKey());
            }
        }
        if (block.has("components")) {
            builder.components(blockComponents(block.getAsJsonObject("components")));
        }
        if (block.has("permutations")) {
            for (JsonElement p : block.getAsJsonArray("permutations")) {
                JsonObject permutation = p.getAsJsonObject();
                for (String key : permutation.keySet()) {
                    if (!key.equals("condition") && !key.equals("components")) {
                        throw new Unbindable("permutation key " + key);
                    }
                }
                List<BlockComponent> components = permutation.has("components")
                    ? blockComponents(permutation.getAsJsonObject("components")) : List.of();
                builder.permutation(CustomBlock.Permutation.of(permutation.get("condition").getAsString(), components));
            }
        }
        return builder.build();
    }

    private static List<BlockComponent> blockComponents(JsonObject components) {
        List<BlockComponent> out = new ArrayList<>();
        Set<String> callbacks = new HashSet<>();
        boolean script = false;
        for (Map.Entry<String, JsonElement> e : components.entrySet()) {
            if (scriptComponent("block", e, callbacks)) {
                script = true;
                continue;
            }
            Class<?> type = ComponentIndex.BLOCK.get(e.getKey());
            if (type == null) {
                throw new Unbindable("no generated block component " + e.getKey());
            }
            out.add((BlockComponent) bind(type, e.getValue()));
        }
        if (script) {
            out.add(ScriptHooks.of(callbacks.contains("onPlayerInteract"), callbacks.contains("beforeOnPlayerPlace")));
        }
        return out;
    }

    /** Adds the callbacks of a script custom component to the set; false if the entry is no such component. */
    private static boolean scriptComponent(String kind, Map.Entry<String, JsonElement> entry, Set<String> callbacks) {
        if (entry.getKey().equals("minecraft:custom_components")) {
            throw new Unbindable("the old form of custom_components (a list of names) is not in the API: Paletter always writes the new form");
        }
        if (entry.getKey().startsWith("minecraft:")) {
            return false;
        }
        JsonObject registered = SCRIPT_COMPONENTS.getAsJsonObject(kind);
        if (!registered.has(entry.getKey())) {
            throw new Unbindable("script component " + entry.getKey() + " is not registered by the add-on script");
        }
        registered.getAsJsonArray(entry.getKey()).forEach(c -> callbacks.add(c.getAsString()));
        return true;
    }

    private static BlockProperty<?> property(String name, JsonElement values) {
        if (values.isJsonObject()) {
            JsonObject range = values.getAsJsonObject().getAsJsonObject("values");
            return BlockProperty.range(name, range.get("min").getAsInt(), range.get("max").getAsInt());
        }
        JsonArray array = values.getAsJsonArray();
        if (array.isEmpty()) {
            throw new Unbindable("empty state " + name);
        }
        JsonPrimitive first = array.get(0).getAsJsonPrimitive();
        if (first.isBoolean()) {
            return BlockProperty.bools(name, array.asList().stream().map(JsonElement::getAsBoolean).toList());
        }
        if (first.isNumber()) {
            return BlockProperty.ints(name, array.asList().stream().map(JsonElement::getAsInt).toList());
        }
        return BlockProperty.strings(name, array.asList().stream().map(JsonElement::getAsString).toList());
    }

    // ---- Records -------------------------------------------------------------------------------------------------------

    static Object bind(Class<?> type, JsonElement value) {
        try {
            Map<String, String> forms = ComponentIndex.FORMS.getOrDefault(type, Map.of());
            if (value.isJsonObject() && ComponentIndex.JSON_KEYS.containsKey(type) && !forms.containsKey("object")) {
                Object builder = type.getMethod("builder").invoke(null);
                Map<String, String> keys = ComponentIndex.JSON_KEYS.get(type);
                for (Map.Entry<String, JsonElement> e : value.getAsJsonObject().entrySet()) {
                    String java = keys.get(e.getKey());
                    if (java == null) {
                        throw new Unbindable(type.getSimpleName() + " has no field for the JSON key " + e.getKey());
                    }
                    try {
                        set(builder, java, e.getValue());
                    } catch (Unbindable u) {
                        // a field given as the list the type's root list form holds is that list (map_color color [r, g, b] is rgb)
                        String list = e.getValue().isJsonArray() ? forms.get(jsonType(e.getValue())) : null;
                        if (list == null || list.endsWith("[]")) {
                            throw u;
                        }
                        set(builder, list, e.getValue());
                    }
                }
                return builder.getClass().getMethod("build").invoke(builder);
            }
            // A value form: a form field, or a shorthand factory (an empty list is the list form of any element type)
            String form = jsonType(value);
            if (value.isJsonArray() && value.getAsJsonArray().isEmpty()) {
                form = forms.keySet().stream().filter(f -> f.startsWith("array<")).findFirst().orElse(form);
            }
            if (forms.containsKey(form) && !forms.get(form).endsWith("[]")) {
                Object builder = type.getMethod("builder").invoke(null);
                set(builder, forms.get(form), value);
                return builder.getClass().getMethod("build").invoke(builder);
            }
            for (Method m : type.getMethods()) {
                if (m.getName().equals("of") && m.getParameterCount() == 1 && java.lang.reflect.Modifier.isStatic(m.getModifiers())) {
                    Object arg = tryConvert(m.getGenericParameterTypes()[0], value);
                    if (arg != NO) {
                        return m.invoke(null, arg);
                    }
                }
            }
            if (type == Vector3f.class && value.isJsonArray()) {
                JsonArray a = value.getAsJsonArray();
                return Vector3f.from(a.get(0).getAsFloat(), a.get(1).getAsFloat(), a.get(2).getAsFloat());
            }
            throw new Unbindable(type.getSimpleName() + " has no form for " + form + " " + value);
        } catch (InvocationTargetException e) {
            throw new Unbindable(type.getSimpleName() + ": " + e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String jsonType(JsonElement value) {
        if (value.isJsonArray()) {
            // the element type when every element is a string or every one an integer
            List<JsonElement> elements = value.getAsJsonArray().asList();
            if (!elements.isEmpty() && elements.stream().allMatch(e -> e.isJsonPrimitive() && e.getAsJsonPrimitive().isString())) {
                return "array<string>";
            }
            if (!elements.isEmpty() && elements.stream().allMatch(e -> e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()
                && e.getAsDouble() == Math.rint(e.getAsDouble()))) {
                return "array<integer>";
            }
            return "array<object>";
        }
        if (value.isJsonObject()) {
            return "object";
        }
        JsonPrimitive p = value.getAsJsonPrimitive();
        if (p.isBoolean()) {
            return "boolean";
        }
        if (p.isString()) {
            return "string";
        }
        return p.getAsDouble() == Math.rint(p.getAsDouble()) ? "integer" : "number";
    }

    /** Sets a field through the builder: the setter of that name that takes the value (a union field has one per form, and one for the union). */
    private static void set(Object builder, String java, JsonElement value) throws ReflectiveOperationException {
        List<Method> candidates = new ArrayList<>();
        for (Method m : builder.getClass().getMethods()) {
            if (m.getParameterCount() == 1 && (m.getName().equals(java) || m.getName().startsWith(java) && m.getName().length() > java.length()
                && Character.isUpperCase(m.getName().charAt(java.length())))) {
                candidates.add(m);
            }
        }
        candidates.sort(Comparator.comparing((Method m) -> !m.getName().equals(java)).thenComparing(m -> m.getParameterTypes()[0].isArray()));
        // A descriptor: its name, or nothing
        Map<String, String> descriptors = ComponentIndex.DESCRIPTORS.getOrDefault(builder.getClass().getEnclosingClass(), Map.of());
        if (descriptors.containsKey(java) && (value.isJsonObject() || value.isJsonArray() && value.getAsJsonArray().isEmpty())) {
            JsonElement name = value.isJsonObject() ? value.getAsJsonObject().get("name") : null;
            value = name == null ? JsonNull.INSTANCE : name;
        }
        if (value.isJsonNull()) {
            // Nothing set: the union type if the field has one, else a string
            for (Method m : candidates) {
                if (m.getParameterTypes()[0].isSealed()) {
                    m.invoke(builder, (Object) null);
                    return;
                }
            }
            for (Method m : candidates) {
                if (m.getParameterTypes()[0] == String.class) {
                    try {
                        m.invoke(builder, (Object) null);
                    } catch (InvocationTargetException e) {
                        // a required name: a descriptor that names nothing is the empty name (shooter ammunition item {} and "")
                        m.invoke(builder, "");
                    }
                    return;
                }
            }
            throw new Unbindable("no setter " + java + " takes nothing");
        }
        // A vector object with some axes: a consumer takes the default vector and changes those axes (or 0, as 1.26.63.1 reads it)
        for (Method m : candidates) {
            Class<?> p = m.getParameterTypes()[0];
            if (p == Vector3f.class && value.isJsonObject()) {
                java.lang.reflect.Field current = builder.getClass().getDeclaredField(java);
                current.setAccessible(true);
                Object base = current.get(builder);
                if (base == null && builder instanceof CollisionBox.Entry.Builder) {
                    // the fields of a box have no default in the API: an unset one is the hand transform's, BDS's default
                    base = switch (java) {
                        case "max" -> HandCodecs.BOX_MAX;
                        case "min" -> HandCodecs.BOX_MIN;
                        case "origin" -> HandCodecs.BOX_ORIGIN;
                        default -> HandCodecs.BOX_SIZE;
                    };
                } else if (base == null) {
                    base = unsetValue(builder.getClass().getEnclosingClass(), java);
                }
                float[] xyz = new float[3];
                if (base instanceof Vector3f vector && !(missingAxesZero && builder.getClass().getName().contains("CollisionBox"))) {
                    xyz = vector.toArray();
                }
                JsonObject o = value.getAsJsonObject();
                String[] axes = {"x", "y", "z"};
                for (int i = 0; i < 3; i++) {
                    if (o.has(axes[i])) {
                        xyz[i] = o.get(axes[i]).getAsFloat();
                    }
                }
                m.invoke(builder, Vector3f.from(xyz[0], xyz[1], xyz[2]));
                return;
            }
        }
        for (Method m : candidates) {
            Object arg = tryConvert(m.getGenericParameterTypes()[0], value);
            if (arg != NO) {
                try {
                    m.invoke(builder, arg);
                } catch (InvocationTargetException e) {
                    throw new Unbindable(java + ": " + e.getCause());
                }
                return;
            }
        }
        throw new Unbindable("no setter " + java + " takes " + value);
    }

    /** What {@code build()} gives a field left unset (builder fields are null until then): null if nothing builds without the required fields. */
    private static Object unsetValue(Class<?> type, String field) throws ReflectiveOperationException {
        Object empty = type.getMethod("builder").invoke(null);
        try {
            return type.getMethod(field).invoke(empty.getClass().getMethod("build").invoke(empty));
        } catch (InvocationTargetException e) {
            return null;
        }
    }

    private static final Object NO = new Object();
    /** How deep the binding is in the forms of a union, where an open value class takes its documented values only. */
    private static final ThreadLocal<Integer> IN_UNION = ThreadLocal.withInitial(() -> 0);

    private static Object tryConvert(Type type, JsonElement value) {
        try {
            return convert(type, value);
        } catch (Unbindable | IllegalStateException | IllegalArgumentException | UnsupportedOperationException | ClassCastException e) {
            return NO;
        }
    }

    private static Object convert(Type type, JsonElement value) {
        Class<?> raw = type instanceof ParameterizedType p ? (Class<?>) p.getRawType() : (Class<?>) type;
        if (raw == boolean.class || raw == Boolean.class) {
            // a boolean BDS binds to the strings "always" and "never" (flammable lava_flammable, schema underlyingType boolean)
            if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() && List.of("always", "never").contains(value.getAsString())) {
                return value.getAsString().equals("always");
            }
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
                throw new Unbindable("not a boolean");
            }
            return value.getAsBoolean();
        }
        if (raw == int.class || raw == Integer.class) {
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber() || value.getAsDouble() != Math.rint(value.getAsDouble())) {
                throw new Unbindable("not an integer");
            }
            return value.getAsInt();
        }
        if (raw == float.class || raw == Float.class) {
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
                throw new Unbindable("not a number");
            }
            return value.getAsFloat();
        }
        if (raw == Molang.class) {
            // the string, or the object {expression, version}
            if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
                return Molang.of(value.getAsString());
            }
            if (!value.isJsonObject() || !value.getAsJsonObject().has("expression") || !value.getAsJsonObject().get("expression").isJsonPrimitive()) {
                throw new Unbindable("not a Molang expression");
            }
            JsonObject o = value.getAsJsonObject();
            if (!o.has("version")) {
                return Molang.of(o.get("expression").getAsString());
            }
            JsonElement version = o.get("version");
            if (!version.isJsonPrimitive() || !version.getAsJsonPrimitive().isNumber() || version.getAsDouble() != Math.rint(version.getAsDouble())) {
                throw new Unbindable("a Molang version that is no integer: " + version);
            }
            return Molang.of(o.get("expression").getAsString(), version.getAsInt());
        }
        if (raw == String.class) {
            // a Molang expression object where the API takes a plain string is its expression
            if (value.isJsonObject() && value.getAsJsonObject().has("expression") && value.getAsJsonObject().get("expression").isJsonPrimitive()) {
                return value.getAsJsonObject().get("expression").getAsString();
            }
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
                throw new Unbindable("not a string");
            }
            return value.getAsString();
        }
        if (raw == dev.opencollab.paletter.creative.CreativeCategory.class) {
            // api.json externalEnums: none is null
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
                throw new Unbindable("not a category");
            }
            if (value.getAsString().equals("none")) {
                return null;
            }
            try {
                return dev.opencollab.paletter.creative.CreativeCategory.fromBedrockName(value.getAsString());
            } catch (IllegalArgumentException e) {
                throw new Unbindable(e.getMessage());
            }
        }
        if (openValueClass(raw)) {
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
                throw new Unbindable("not an enum value");
            }
            try {
                Object constant = raw.getMethod("of", String.class).invoke(null, value.getAsString());
                // In a union, a documented value only: another string is a different form of the field. A plain field
                // takes any string, as the value class does (BDS takes and maps strings the docs do not list)
                if (IN_UNION.get() > 0 && !(boolean) raw.getMethod("isKnown").invoke(constant)) {
                    throw new Unbindable("not a documented value of " + raw.getSimpleName() + ": " + value);
                }
                return constant;
            } catch (InvocationTargetException e) {
                throw new Unbindable(String.valueOf(e.getCause()));
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
        if (raw == List.class) {
            if (!value.isJsonArray()) {
                throw new Unbindable("not a list");
            }
            Type element = ((ParameterizedType) type).getActualTypeArguments()[0];
            List<Object> out = new ArrayList<>();
            for (JsonElement e : value.getAsJsonArray()) {
                out.add(convert(element, e));
            }
            return out;
        }
        if (raw == Map.class) {
            if (!value.isJsonObject()) {
                throw new Unbindable("not a map");
            }
            Type v = ((ParameterizedType) type).getActualTypeArguments()[1];
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> e : value.getAsJsonObject().entrySet()) {
                JsonElement entry = e.getValue();
                if ((v == String.class || v == Molang.class) && entry.isJsonPrimitive() && !entry.getAsJsonPrimitive().isString()) {
                    entry = new JsonPrimitive(entry.getAsString()); // a Molang constant: a boolean or a number as its text
                }
                out.put(e.getKey(), v == Object.class ? stateValue(entry) : convert(v, entry));
            }
            return out;
        }
        if (raw.isInterface() && raw.isSealed()) {
            // A union: the first form that takes the JSON value
            for (Class<?> form : raw.getPermittedSubclasses()) {
                if (!form.isRecord()) {
                    continue; // the sentinel that keeps the union open (docs/architecture.md, "API evolution")
                }
                Type component = form.getRecordComponents()[0].getGenericType();
                IN_UNION.set(IN_UNION.get() + 1);
                try {
                    Object converted = convert(component, value);
                    return form.getDeclaredConstructors()[0].newInstance(converted);
                } catch (Unbindable | IllegalStateException | IllegalArgumentException | UnsupportedOperationException | ClassCastException
                         | ReflectiveOperationException e) {
                    // the next form
                } finally {
                    IN_UNION.set(IN_UNION.get() - 1);
                }
            }
            throw new Unbindable(raw.getSimpleName() + " has no form for " + value);
        }
        if (raw == Vector3f.class) {
            if (value.isJsonArray() && value.getAsJsonArray().size() == 3) {
                JsonArray a = value.getAsJsonArray();
                return Vector3f.from(a.get(0).getAsFloat(), a.get(1).getAsFloat(), a.get(2).getAsFloat());
            }
            if (!value.isJsonObject()) {
                throw new Unbindable("not a vector");
            }
            JsonObject o = value.getAsJsonObject();
            if (!o.has("x") || !o.has("y") || !o.has("z")) {
                throw new Unbindable("a vector object without all of x, y, z");
            }
            return Vector3f.from(o.get("x").getAsFloat(), o.get("y").getAsFloat(), o.get("z").getAsFloat());
        }
        if (raw.isRecord() || ComponentIndex.JSON_KEYS.containsKey(raw) || ComponentIndex.FORMS.containsKey(raw)) {
            return bind(raw, value.isJsonArray() && value.getAsJsonArray().isEmpty() ? new JsonObject() : value);
        }
        throw new Unbindable("unsupported parameter " + type);
    }

    /** A generated open value class of documented strings: {@code of(String)} and {@code isKnown()}. */
    static boolean openValueClass(Class<?> type) {
        try {
            return type.getMethod("of", String.class).getReturnType() == type && type.getMethod("isKnown") != null;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    private static Object stateValue(JsonElement value) {
        JsonPrimitive p = value.getAsJsonPrimitive();
        if (p.isBoolean()) {
            return p.getAsBoolean();
        }
        if (p.isNumber()) {
            return p.getAsInt();
        }
        return p.getAsString();
    }
}
