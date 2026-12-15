package dev.opencollab.paletter.tools.generate.component;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BdsErrataTest {
    static final String MODEL = """
        {"components": [{"id": "block:minecraft:geo", "fields": [
          {"path": "rotation", "types": [{"type": "string"}]},
          {"path": "items", "types": [{"type": "array", "items": {"type": "object"}}, {"type": "object"}]},
          {"path": "faces", "types": [{"type": "string"}]},
          {"path": "allowed", "types": [{"type": "object"}], "defaultValue": ["up", "down"]},
          {"path": "stops", "types": [{"type": "object"}], "defaultValue": []}
        ]}]}""";
    static final JsonObject FEEDBACK = JsonParser.parseString("""
        {"block:minecraft:geo": {"rotation": ["object"], "items[]": ["object"], "faces": ["array"], "allowed": ["array"], "stops": ["array"]}}""").getAsJsonObject();

    @Test
    void theDocsTypeStaysMarkedRefusedSoBdsIsAskedAgain() {
        JsonObject model = JsonParser.parseString(MODEL).getAsJsonObject();
        BdsErrata.apply(model, FEEDBACK);
        assertEquals("[{\"type\":\"object\"},{\"type\":\"string\",\"label\":\"" + BdsErrata.REFUSED + "\"}]", types(model, 0));
        assertEquals("[{\"type\":\"object\"},{\"type\":\"array\",\"items\":{\"type\":\"object\"}}]", types(model, 1),
            "the docs had an object: the list stays, second");
    }

    @Test
    void expectedAnArrayPutsAListOfTheDocumentedElementsFirst() {
        JsonObject model = JsonParser.parseString(MODEL).getAsJsonObject();
        BdsErrata.apply(model, FEEDBACK);
        assertEquals("[{\"type\":\"array\",\"items\":{\"type\":\"string\"}},{\"type\":\"string\"}]", types(model, 2), "the docs' scalar");
        assertEquals("[{\"type\":\"array\",\"items\":{\"type\":\"string\"}},{\"type\":\"object\"}]", types(model, 3), "the default's elements");
        assertEquals("[{\"type\":\"array\",\"items\":{\"type\":\"any\"}},{\"type\":\"object\"}]", types(model, 4), "nothing says which");
    }

    private static String types(JsonObject model, int field) {
        return model.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonArray("fields").get(field).getAsJsonObject()
            .getAsJsonArray("types").toString();
    }
}
