package dev.opencollab.paletter.tools.capture;

import java.util.TreeSet;
import java.util.Objects;
import java.util.ArrayList;
import com.google.gson.JsonParser;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import dev.opencollab.paletter.tools.pipeline.UpdateContext;
import dev.opencollab.paletter.tools.verify.Report;
import com.google.gson.JsonObject;
import dev.opencollab.paletter.internal.data.VanillaData;
import dev.opencollab.paletter.tools.acquire.BuildNumber;
import dev.opencollab.paletter.tools.acquire.BdsDistribution;
import dev.opencollab.paletter.tools.acquire.BdsServer;
import dev.opencollab.paletter.tools.capture.bds.ScriptApiDump;
import dev.opencollab.paletter.tools.capture.bds.ScriptModules;
import dev.opencollab.paletter.tools.capture.behaviour.BehaviourDump;
import dev.opencollab.paletter.tools.capture.behaviour.BehaviourProbe;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The captures that were separate commands: the behaviour dump ({@code behaviour-dump}), the behaviour probe
 * ({@code behaviour-probe}) and the Education Edition capture ({@code education-capture}), on the server the other captures
 * ran on. They take six more starts of BDS (the dump two, the probe one, the education world three) and are staged like the
 * other captures, only when they differ from the committed ones of the build.
 * <p>
 * Their output is the input of {@code behaviour import} and of the constants generator, which the job that gathers a recapture
 * runs, so a step that fails is a FAIL, on a release and a preview alike.
 */
public final class BehaviourStage {
    static final String DUMP = BehaviourDump.FILE;
    static final String PROBE_DIRECTORY = "behaviour-probe";
    static final String PROBE_CAPTURE = PROBE_DIRECTORY + "/capture.json";
    static final String PROBE_LOG = PROBE_DIRECTORY + "/probe.log";
    static final String EDUCATION = "education.json";

    /** A step of the stage: its captures are compared and staged by the step itself. */
    interface Step {
        void run() throws Exception;
    }

    private final UpdateContext ctx;

    public BehaviourStage(UpdateContext ctx) {
        this.ctx = ctx;
    }

    /**
     * Runs the three captures on {@code server}, which stays extracted. The packs they installed are removed again: the spec
     * capture that follows reads every pack of the server as BDS's own.
     */
    public void behaviour(BdsDistribution distribution, Path server, Path work, Runs runs) {
        String build = distribution.version();
        try {
            step("Behaviour dump", () -> dump(build, server, work, runs));
            step("Behaviour probe", () -> probe(build, server, work));
            if (runs.protocol == null) {
                ctx.report.check(Report.Status.FAIL, "Education capture", "no network capture of this build");
            } else {
                step("Education capture", () -> education(build, server, work.resolve("education"), runs));
            }
        } finally {
            for (String pack : new String[] {BehaviourDump.PACK, BehaviourProbe.PACK}) {
                try {
                    BdsDistribution.deleteRecursively(server.resolve("behavior_packs").resolve(pack));
                } catch (IOException e) {
                    System.out.println("Could not remove the pack " + pack + ": " + e);
                }
            }
        }
    }

    void step(String name, Step step) {
        try {
            // BDS now and then hangs while it starts (each step starts it): once more before the step fails
            BdsServer.retryOnHang(() -> {
                step.run();
                return null;
            });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            failed(name, e);
        } catch (Exception e) {
            failed(name, e);
        }
    }

    private void failed(String name, Exception error) {
        ctx.report.fail(name, error);
        ctx.report.action("run `capture " + name.toLowerCase(Locale.ROOT).replace(" ", "-") + "` by hand for this build");
    }

    /** Whether a committed file says the same as what this run captured. */
    interface Comparison {
        boolean same(Path committed) throws IOException;
    }

    private void dump(String build, Path server, Path work, Runs runs) throws Exception {
        Path log = work.resolve("behaviour-dump.log");
        // This run's docgen output, else the committed file of the build; without either the run fails
        List<String> modules = runs.scriptModules != null ? runs.scriptModules : ScriptModules.versions(ctx.bdsData, build);
        BehaviourDump.run(ctx.root, build, ctx.preview, ScriptModules.betaVersion(modules), server, null, ctx.port, ctx.timeout, log);
        BehaviourDump.Rendered rendered = BehaviourDump.render(log);
        requireBuild(build, ctx.preview, rendered.version());
        JsonObject captured = BehaviourDump.read(rendered.gzip());
        java.util.Set<String> educationOnly = ScriptApiDump.educationOnly(log, BehaviourDump.MARKER);
        compareAndStage(build, "Behaviour dump", DUMP, rendered.summary(),
            committed -> BehaviourDump.sameData(BehaviourDump.read(committed), captured, educationOnly), rendered.gzip());
        String from = ctx.against != null ? ctx.against : UpdateContext.baseline(build, ctx.committedBuilds(DUMP));
        Path baseline = from == null ? null : ctx.bdsData.resolve(from).resolve(DUMP);
        if (baseline != null && !from.equals(build) && Files.exists(baseline) && BehaviourDump.predatesEducation(BehaviourDump.read(baseline), educationOnly)) {
            ctx.report.notCompared.add("Behaviour dump: the " + educationOnly.size() + " Education Edition items (" + from
                + "'s dump predates the Education Edition dump)");
        }
    }

    private void probe(String build, Path server, Path work) throws Exception {
        Path log = work.resolve("behaviour-probe.log");
        BehaviourProbe.run(ctx.root, build, ctx.preview, server, null, ctx.port, ctx.timeout, log);
        BehaviourProbe.Measured measured = BehaviourProbe.fromConsole(ctx.root, log);
        requireBuild(build, ctx.preview, measured.version());
        boolean changed = compareAndStage(build, "Behaviour probe", PROBE_CAPTURE, "measured",
            committed -> BehaviourProbe.sameCapture(Files.readString(committed), measured.capture()), measured.capture().getBytes(StandardCharsets.UTF_8),
            committed -> changes(JsonParser.parseString(Files.readString(committed)), JsonParser.parseString(measured.capture()), ""));
        // The log carries timestamps: it follows the capture, so an unchanged measurement is no change
        if (changed) {
            ctx.stage(ctx.buildDirectory.resolve(PROBE_LOG), measured.log().getBytes(StandardCharsets.UTF_8), "behaviour probe log " + build);
        } else {
            ctx.stageUnchanged(ctx.buildDirectory.resolve(PROBE_LOG), "behaviour probe log " + build);
        }
    }

    private void education(String build, Path server, Path out, Runs runs) throws Exception {
        Files.createDirectories(out);
        VanillaData reference = runs.reference != null ? runs.reference : EducationProbe.reference(ctx.root, null, runs.protocol);
        // The first start only creates the world: the protocol and the transport are the ones of the network capture
        EducationProbe.createWorld(server, ctx.port, out, ctx.timeout);
        EducationProbe.Result result = EducationProbe.compare(server, ctx.port, runs.protocol, reference, runs.netherNet, build, out, ctx.timeout);
        String json = EducationProbe.render(result, build, runs.protocol);
        compareAndStage(build, "Education capture", EDUCATION, result.items().size() + " items, " + result.blocks().size() + " blocks",
            committed -> EducationProbe.sameContent(Files.readString(committed), json), json.getBytes(StandardCharsets.UTF_8));
    }

    static void requireBuild(String build, boolean preview, String reported) throws IOException {
        if (!BuildNumber.parse(build).reported(preview).equals(reported)) {
            throw new IOException("the add-on ran on BDS " + reported + ", not " + build);
        }
    }

    /**
     * Compares the capture with the committed one of the build (or, for a build without one, the newest earlier build; in a
     * history check the build it is checked against) and stages it unless the build's own committed capture says the same.
     *
     * @param relative the file in {@code data/bds/<build>}
     * @return whether the capture was staged
     */
    boolean compareAndStage(String build, String name, String relative, String what, Comparison same, byte[] content) throws IOException {
        return compareAndStage(build, name, relative, what, same, content, null);
    }

    /** The values that differ, as rows of a {@code | Value | Before | After |} table. */
    interface Changes {
        List<String> rows(Path committed) throws IOException;
    }

    /** @param changes what differs, for the report; null to only say that it differs */
    boolean compareAndStage(String build, String name, String relative, String what, Comparison same, byte[] content,
                            Changes changes) throws IOException {
        String from = ctx.against != null ? ctx.against : UpdateContext.baseline(build, ctx.committedBuilds(relative));
        Path baseline = from == null ? null : ctx.bdsData.resolve(from).resolve(relative);
        Path own = ctx.buildDirectory.resolve(relative);
        boolean unchanged;
        if (baseline == null || !Files.exists(baseline)) {
            ctx.report.check(Report.Status.INFO, name, what + "; no committed capture to compare with");
            unchanged = false;
        } else {
            boolean alike = same.same(baseline);
            if (!alike && changes != null) {
                List<String> rows = changes.rows(baseline);
                ctx.compared(false, name, rows.size() + (rows.size() == 1 ? " value" : " values") + " changed since " + from);
                List<String> table = new ArrayList<>(List.of("| Value | " + from + " | " + build + " |", "|---|---|---|"));
                table.addAll(rows);
                ctx.report.evidence("Values", table);
            } else {
                ctx.compared(alike, name, what + "; " + (alike ? "same as" : "differs from") + " " + from);
            }
            unchanged = from.equals(build) ? alike : Files.exists(own) && same.same(own);
        }
        if (!unchanged) {
            ctx.stage(own, content, name.toLowerCase(Locale.ROOT) + " " + build);
        } else {
            ctx.stageUnchanged(own, name.toLowerCase(Locale.ROOT) + " " + build);
        }
        return !unchanged;
    }

    /**
     * The values of two probe captures that differ: {@code | `path` | before | after |}. The build stamp ({@code bds}) and the
     * {@code method} texts (they quote random sample counts) are no difference; list entries are named by their {@code key}.
     */
    static List<String> changes(JsonElement a, JsonElement b, String path) {
        List<String> rows = new ArrayList<>();
        if (a instanceof JsonObject x && b instanceof JsonObject y) {
            Set<String> keys = new TreeSet<>(x.keySet());
            keys.addAll(y.keySet());
            for (String key : keys) {
                if (key.equals("method") || (path.isEmpty() && key.equals("bds"))) {
                    continue;
                }
                rows.addAll(changes(x.get(key), y.get(key), path.isEmpty() ? key : path + "." + key));
            }
        } else if (a instanceof JsonArray x && b instanceof JsonArray y && x.size() == y.size()) {
            for (int i = 0; i < x.size(); i++) {
                String name = x.get(i) instanceof JsonObject o && o.has("key") ? o.get("key").getAsString() : String.valueOf(i);
                rows.addAll(changes(x.get(i), y.get(i), path + "[" + name + "]"));
            }
        } else if (!Objects.equals(a, b)) {
            rows.add("| `" + path + "` | " + (a == null ? "" : "`" + a + "`") + " | " + (b == null ? "" : "`" + b + "`") + " |");
        }
        return rows;
    }
}
