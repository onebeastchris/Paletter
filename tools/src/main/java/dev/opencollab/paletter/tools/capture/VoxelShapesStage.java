package dev.opencollab.paletter.tools.capture;

import java.util.Objects;
import java.io.IOException;
import dev.opencollab.paletter.tools.Json;
import com.google.gson.JsonObject;
import dev.opencollab.paletter.tools.acquire.BuildHistory;
import dev.opencollab.paletter.tools.pipeline.UpdateContext;
import dev.opencollab.paletter.tools.acquire.BdsDistribution;
import dev.opencollab.paletter.tools.capture.shape.ShapeProbe;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The voxel shapes of the build ({@link ShapeProbe}): captured, compared and staged. */
public final class VoxelShapesStage {
    private final UpdateContext ctx;

    public VoxelShapesStage(UpdateContext ctx) {
        this.ctx = ctx;
    }

    /**
     * Captures the voxel shapes ({@link ShapeProbe}): into {@code data/bds/<build>/voxel-shapes} when this run writes, else
     * into the work directory, and says whether they are the committed ones.
     */
    public void voxelShapes(BdsDistribution distribution, Path server, Path work, Runs runs) {
        Path target = ctx.buildDirectory.resolve(ShapeProbe.DIRECTORY);
        // A history check compares with the build it is checked against, apart from the version stamps
        Path committed = ctx.against != null ? ctx.bdsData.resolve(ctx.against).resolve(ShapeProbe.DIRECTORY) : target;
        Path captured = work.resolve(ShapeProbe.DIRECTORY);
        try {
            ShapeProbe.capture(captured, ctx.root, distribution.version(), server, work.resolve("voxel-shapes-run"), runs.reference, ctx.port, ctx.timeout);
            List<String> differing = new ArrayList<>();
            List<Path> files = BuildHistory.files(captured);
            for (Path file : files) {
                Path other = committed.resolve(file.getFileName());
                boolean same = Files.exists(other) && (ctx.against != null
                    ? BuildHistory.sameData(file, BuildHistory.formatVersion(captured), other, BuildHistory.formatVersion(committed))
                    : Arrays.equals(Files.readAllBytes(file), Files.readAllBytes(other)));
                if (!same) {
                    differing.add(file.getFileName().toString());
                }
            }
            if (ctx.against != null) {
                // Files the earlier build has and this one does not (the probe writes some only when they say something)
                BuildHistory.files(committed).stream().map(f -> f.getFileName().toString())
                    .filter(name -> !Files.exists(captured.resolve(name))).forEach(name -> differing.add(name + " (not captured now)"));
            }
            // Only a changed vanilla shape is a change; the add-on's own captures differing is no news
            ctx.compared(differing.isEmpty() || vanillaUnchanged(captured, committed), "Voxel shapes",
                differing.isEmpty() ? "same" : change(captured, committed, distribution.version()));
            if (ctx.against != null || ctx.captureOnly != null) {
                // Every file: a kept build's directory and a recapture leg's are written whole
                for (Path file : files) {
                    ctx.stageCopy(target.resolve(file.getFileName()), file, "voxel shape capture " + file.getFileName());
                }
            } else if (!differing.isEmpty()) {
                for (String file : differing) {
                    ctx.stageCopy(committed.resolve(file), captured.resolve(file), "voxel shape capture " + file);
                }
                runs.voxelShapesWritten = !ctx.verifyOnly;
            }
        } catch (Exception e) {
            ctx.report.fail("Voxel shapes", e);
        }
    }

    /** Whether both builds have the vanilla shapes and they are the same: the names and the distinct shapes. */
    static boolean vanillaUnchanged(Path captured, Path committed) throws IOException {
        Path before = committed.resolve("vanilla.json");
        Path now = captured.resolve("vanilla.json");
        if (!Files.exists(before) || !Files.exists(now)) {
            return false;
        }
        JsonObject a = Json.object(before);
        JsonObject b = Json.object(now);
        return a.getAsJsonObject("names").equals(b.getAsJsonObject("names")) && a.getAsJsonArray("shapes").equals(b.getAsJsonArray("shapes"));
    }

    /** What differs, in plain words: named vanilla shapes added, removed and changed, or that the build had no capture yet. */
    private static String change(Path captured, Path committed, String build) throws IOException {
        Path before = committed.resolve("vanilla.json");
        Path now = captured.resolve("vanilla.json");
        JsonObject b = Json.object(now);
        if (!Files.exists(before)) {
            return "not captured for " + build + " before; " + b.getAsJsonObject("names").size() + " named shapes captured now";
        }
        JsonObject a = Json.object(before);
        JsonObject namesA = a.getAsJsonObject("names");
        JsonObject namesB = b.getAsJsonObject("names");
        long added = namesB.keySet().stream().filter(name -> !namesA.has(name)).count();
        long removed = namesA.keySet().stream().filter(name -> !namesB.has(name)).count();
        long changed = namesA.keySet().stream().filter(name -> namesB.has(name) && !Objects.equals(namesA.get(name), namesB.get(name))).count();
        if (added + removed + changed == 0 && a.getAsJsonArray("shapes").equals(b.getAsJsonArray("shapes"))) {
            return "no vanilla shape changed; only the add-on's own captures differ";
        }
        return "vanilla shapes: " + added + " added, " + removed + " removed, " + changed + " changed (" + a.getAsJsonArray("shapes").size()
            + " → " + b.getAsJsonArray("shapes").size() + " distinct shapes)";
    }
}
