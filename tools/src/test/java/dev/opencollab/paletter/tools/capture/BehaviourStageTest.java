package dev.opencollab.paletter.tools.capture;

import dev.opencollab.paletter.tools.pipeline.Update;
import dev.opencollab.paletter.tools.pipeline.UpdateOptions;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.opencollab.paletter.tools.acquire.BdsDistribution;
import dev.opencollab.paletter.tools.capture.behaviour.BehaviourDump;
import dev.opencollab.paletter.tools.capture.behaviour.BehaviourProbe;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What {@link BehaviourStage} compares and stages, without BDS: on the committed captures of the repository, in a verify-only
 * run (which writes nothing).
 */
class BehaviourStageTest {
    private static final Path ROOT = Path.of("..");
    /** A build with committed education, behaviour dump and probe captures. */
    private static final String BUILD = "1.26.63.1";

    private static Update update(String build) {
        Update update = new Update(ROOT, UpdateOptions.release().withVerifyOnly(true));
        update.begin(new BdsDistribution(build, false, "win", "https://example.invalid/bedrock-server-" + build + ".zip"));
        return update;
    }

    private static String education(String build) throws IOException {
        return Files.readString(ROOT.resolve("data/bds/" + build + "/education.json"));
    }

    @Test
    void aCaptureLikeTheCommittedOneIsNotStaged() throws IOException {
        Update update = update(BUILD);
        BehaviourStage stage = new BehaviourStage(update.context());
        String json = education(BUILD);
        // The build and protocol they were taken on are no difference
        String renamed = json.replace(BUILD, "9.9.9.9");
        assertFalse(stage.compareAndStage(BUILD, "Education capture", BehaviourStage.EDUCATION, "x",
            committed -> EducationProbe.sameContent(Files.readString(committed), renamed), renamed.getBytes(StandardCharsets.UTF_8)));
        assertEquals(java.util.List.of(), update.report().repoChanges);
        assertFalse(update.report().differs());
    }

    @Test
    void aChangedCaptureIsStagedAndReported() throws IOException {
        Update update = update(BUILD);
        BehaviourStage stage = new BehaviourStage(update.context());
        String changed = education(BUILD).replace("\"items\": [", "\"items\": [\n    \"minecraft:new_thing\",");
        assertTrue(stage.compareAndStage(BUILD, "Education capture", BehaviourStage.EDUCATION, "x",
            committed -> EducationProbe.sameContent(Files.readString(committed), changed), changed.getBytes(StandardCharsets.UTF_8)));
        assertEquals(java.util.List.of("would update `data/bds/" + BUILD + "/education.json` (education capture " + BUILD + ")"),
            update.report().repoChanges);
    }

    @Test
    void aBuildWithoutACaptureIsAddedWhateverTheEarlierOnesSay() throws IOException {
        Update update = update("1.26.99.1");
        BehaviourStage stage = new BehaviourStage(update.context());
        String json = education(BUILD);
        // Compared with the newest earlier build: the same identifiers, but this build has no file of its own yet
        assertTrue(stage.compareAndStage("1.26.99.1", "Education capture", BehaviourStage.EDUCATION, "x",
            committed -> EducationProbe.sameContent(Files.readString(committed), json), json.getBytes(StandardCharsets.UTF_8)));
        assertEquals(java.util.List.of("would add `data/bds/1.26.99.1/education.json` (education capture 1.26.99.1)"), update.report().repoChanges);
    }

    @Test
    void aFailedStepIsAFailure() {
        for (String name : java.util.List.of("Behaviour dump", "Behaviour probe", "Education capture")) {
            Update update = update(BUILD);
            new BehaviourStage(update.context()).step(name, () -> {
                throw new IOException("BDS exited");
            });
            assertTrue(update.report().failed(), name);
        }
    }

    @Test
    void aProbeCaptureIsComparedWithoutItsBuild() throws IOException {
        String capture = Files.readString(ROOT.resolve("data/bds/" + BUILD + "/behaviour-probe/capture.json"));
        assertTrue(BehaviourProbe.sameCapture(capture, capture.replace("\"build\":\"", "\"build\":\"9")));
        assertFalse(BehaviourProbe.sameCapture(capture, capture.replace("\"friction\"", "\"friction_x\"")));
        // The method texts quote random sample counts: no difference, and no JSON in the rows of one that is
        String sampled = capture.replaceAll("\"method\": \"[^\"]*\"", "\"method\": \"other counts\"");
        assertTrue(BehaviourProbe.sameCapture(capture, sampled));
        assertEquals(java.util.List.of(), BehaviourStage.changes(JsonParser.parseString(capture), JsonParser.parseString(sampled), ""));
        String friction = capture.replaceFirst("\"key\": \"block:friction\",\\s*\"value\": [0-9.]+", "\"key\": \"block:friction\", \"value\": 0.5");
        assertEquals(java.util.List.of("| `defaults[block:friction].value` | `0.6` | `0.5` |"),
            BehaviourStage.changes(JsonParser.parseString(capture), JsonParser.parseString(friction), ""));
    }

    @Test
    void theBuildsAddOnsCaptureIsComparedWithoutItsBuild() throws IOException {
        JsonObject dump = BehaviourDump.read(ROOT.resolve("data/bds/" + BUILD + "/" + BehaviourDump.FILE));
        JsonObject other = dump.deepCopy();
        other.addProperty("bdsVersion", "9.9.9.9");
        other.addProperty("_generated", "elsewhere");
        assertTrue(BehaviourDump.sameContent(dump, other));
        other.add("unread", JsonParser.parseString("[\"X.y\"]"));
        assertFalse(BehaviourDump.sameContent(dump, other));
    }

    @Test
    void buildToBuildTheDumpIsComparedWithoutWhatChangesFromRunToRun() throws IOException {
        JsonObject committed = BehaviourDump.read(ROOT.resolve("data/bds/" + BUILD + "/" + BehaviourDump.FILE));
        JsonObject captured = committed.deepCopy();
        captured.addProperty("bdsVersion", "1.26.66.1");
        // The world the dump ran in: light levels and the like
        captured.add("world", JsonParser.parseString("{\"dependent\": {}}"));
        // A growing plant turns into a random age when placed: which state changes stays compared, not what it became
        com.google.gson.JsonArray first = captured.getAsJsonArray("changedOnPlacement").get(0).getAsJsonArray();
        first.set(2, JsonParser.parseString("{\"growing_plant_age\": 99}"));
        assertFalse(BehaviourDump.sameContent(committed, captured));
        assertTrue(BehaviourDump.sameData(committed, captured, java.util.Set.of()));

        // The items only the Education Edition dump lists, which the committed dump predates
        captured.getAsJsonObject("items").add("minecraft:element_1", captured.getAsJsonObject("items").get("minecraft:stick"));
        assertFalse(BehaviourDump.sameData(committed, captured, java.util.Set.of()));
        assertTrue(BehaviourDump.predatesEducation(committed, java.util.Set.of("minecraft:element_1")));
        assertTrue(BehaviourDump.sameData(committed, captured, java.util.Set.of("minecraft:element_1")));
        // A committed dump that has them is compared with them
        assertFalse(BehaviourDump.predatesEducation(captured, java.util.Set.of("minecraft:element_1")));

        // Anything else is a change: a state that no longer changes on placement, and what the dump reads
        JsonObject fewer = captured.deepCopy();
        fewer.getAsJsonArray("changedOnPlacement").remove(0);
        assertFalse(BehaviourDump.sameData(committed, fewer, java.util.Set.of("minecraft:element_1")));
        captured.add("unread", JsonParser.parseString("[\"X.y\"]"));
        assertFalse(BehaviourDump.sameData(committed, captured, java.util.Set.of("minecraft:element_1")));
    }

    @Test
    void aPreviewBuildIsTheBetaItReports() throws IOException {
        BehaviourStage.requireBuild("1.26.70.24", true, "1.26.70-beta24");
        BehaviourStage.requireBuild("1.26.63.1", false, "1.26.63.1");
        IOException wrong = org.junit.jupiter.api.Assertions.assertThrows(IOException.class,
            () -> BehaviourStage.requireBuild("1.26.70.24", true, "1.26.70-beta23"));
        assertTrue(wrong.getMessage().contains("1.26.70-beta23"), wrong.getMessage());
        org.junit.jupiter.api.Assertions.assertThrows(IOException.class, () -> BehaviourStage.requireBuild("1.26.63.1", false, "1.26.63.2"));
    }
}
