package dev.opencollab.paletter.tools.generate.component;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.opencollab.paletter.tools.generate.component.BehaviourKeys.Key;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The names of the behaviour keys an add-on component sets follow its path ({@link BehaviourKeys#derivedName}). */
class BehaviourKeysTest {
    private static final Path ROOT = Path.of(System.getProperty("paletter.root", ".."));

    @Test
    void derivedNames() {
        assertEquals("friction", BehaviourKeys.derivedName("minecraft:friction"));
        assertEquals("max_stack_size", BehaviourKeys.derivedName("minecraft:max_stack_size.value"));
        assertEquals("map_color", BehaviourKeys.derivedName("minecraft:map_color.color"));
        assertEquals("map_color_tint_method", BehaviourKeys.derivedName("minecraft:map_color.tint_method"));
        assertEquals("max_durability", BehaviourKeys.derivedName("minecraft:durability.max_durability"));
        assertEquals("explosion_resistance", BehaviourKeys.derivedName("minecraft:destructible_by_explosion.explosion_resistance"));
        assertEquals("food_nutrition", BehaviourKeys.derivedName("minecraft:food.nutrition"));
    }

    @Test
    void addonValuesOfScriptApiNames() {
        assertEquals("push_pull", BehaviourKeys.addonValue("PushPull"));
        assertEquals("push", BehaviourKeys.addonValue("Push"));
        assertEquals("red_stone_wire", BehaviourKeys.addonValue("RedStoneWire"));
        assertEquals("push_pull", BehaviourKeys.addonValue("push_pull"), "an add-on value stays");
    }

    /** A key typed {@code <Component>.<ValueClass>} names a value class of its owner's component package. */
    @Test
    void everyValueClassTypeExists() throws ReflectiveOperationException {
        for (Key key : BehaviourKeys.KEYS) {
            if (key.type().contains(".")) {
                String pkg = key.owner() == BehaviourKeys.Owner.BLOCK ? "dev.opencollab.paletter.block.component" : "dev.opencollab.paletter.item.component";
                Class<?> type = Class.forName(pkg + "." + key.type().replace('.', '$'));
                assertEquals(type, type.getMethod("of", String.class).getReturnType(), key.name());
            }
        }
    }

    @Test
    void everyKeyAnAddonComponentSetsHasTheDerivedNameOrAnException() throws IOException {
        Map<String, Set<String>> fields = componentFields();
        Set<String> exceptions = new HashSet<>();
        for (Key key : BehaviourKeys.KEYS) {
            String id = key.owner().name().toLowerCase(Locale.ROOT) + ":" + key.name();
            String path = key.addonPath();
            if (path == null) {
                continue;
            }
            assertTrue(key.addon() == null || !(key.wire() instanceof BehaviourKeys.Leaf), id + ": the path comes from the wire already");
            int dot = path.indexOf('.');
            String component = key.owner().name().toLowerCase(Locale.ROOT) + ":" + (dot < 0 ? path : path.substring(0, dot));
            assertTrue(fields.containsKey(component), id + ": no component " + component + " in data/model/components.json");
            assertTrue(dot < 0 || fields.get(component).contains(path.substring(dot + 1)), id + ": " + component + " has no field " + path);
            String derived = BehaviourKeys.derivedName(path);
            if (BehaviourKeys.NAME_EXCEPTIONS.containsKey(id)) {
                exceptions.add(id);
                assertNotEquals(derived, key.name(), id + " needs no exception");
            } else {
                assertEquals(derived, key.name(), id + " (" + path + ")");
            }
        }
        assertEquals(BehaviourKeys.NAME_EXCEPTIONS.keySet(), exceptions, "exceptions of keys without an add-on path");
    }

    /** The fields of each component of the model, by id ({@code block:minecraft:map_color}). */
    private static Map<String, Set<String>> componentFields() throws IOException {
        JsonObject model = JsonParser.parseString(Files.readString(ROOT.resolve("data/model/components.json"))).getAsJsonObject();
        Map<String, Set<String>> fields = new HashMap<>();
        for (JsonElement element : model.getAsJsonArray("components")) {
            JsonObject component = element.getAsJsonObject();
            Set<String> names = new HashSet<>();
            for (JsonElement field : component.getAsJsonArray("fields")) {
                names.add(field.getAsJsonObject().get("path").getAsString());
            }
            fields.put(component.get("id").getAsString(), names);
        }
        return fields;
    }
}
