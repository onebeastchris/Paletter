package dev.opencollab.paletter.tools.capture;

import java.util.Set;
import dev.opencollab.paletter.tools.Json;
import dev.opencollab.paletter.tools.acquire.BuildTable;
import dev.opencollab.paletter.tools.pipeline.UpdateContext;
import dev.opencollab.paletter.tools.verify.Report;
import dev.opencollab.paletter.tools.verify.WireShapesStage;
import dev.opencollab.paletter.tools.acquire.BdsDistribution;
import dev.opencollab.paletter.tools.capture.client.Capture;
import dev.opencollab.paletter.tools.verify.CreativeOrderCheck;
import dev.opencollab.paletter.tools.Layout;
import dev.opencollab.paletter.tools.capture.addon.AddonGenerator;
import dev.opencollab.paletter.tools.capture.addon.AddonWriter;
import dev.opencollab.paletter.tools.model.infer.MappingInference;
import dev.opencollab.paletter.tools.model.infer.SpecDiff;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.opencollab.paletter.tools.generate.component.HandTransforms;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** The spec capture of the build (with the format sweep) and the mapping inference over all captures. */
public final class SpecStage {
    /** Seconds the spec add-on's server gets to start at least. */
    private static final int SPEC_TIMEOUT = 600;
    private final UpdateContext ctx;
    private final CaptureStage captures;

    public SpecStage(UpdateContext ctx, CaptureStage captures) {
        this.ctx = ctx;
        this.captures = captures;
    }

    /**
     * Reports captures of different add-ons. The values and acceptance only cover the variants both were given alike: in a
     * history check that would call two captures of different add-ons identical, so it fails. A recapture's captures are
     * of the new add-on by design, compared with the committed ones of the old: only information.
     *
     * @return whether the comparison goes on
     */
    public boolean variantsAlike(SpecDiff.Pairing pairing, String previousBuild) {
        if (ctx.against != null && ctx.captureOnly == null) {
            ctx.report.check(Report.Status.FAIL, "Spec capture variants", previousBuild + ": " + pairing.mismatch());
            return false;
        }
        ctx.report.check(Report.Status.INFO, "Spec capture variants", previousBuild + ": " + pairing.mismatch()
            + "; the comparison below covers the " + pairing.variants() + " variants alike only");
        return true;
    }

    /**
     * The spec capture of this build (every documented component field, varied: the add-on is generated for the build's
     * format version) and the mapping inference over all captures. The capture is compared with the newest earlier one
     * value by value ({@link SpecDiff}): a changed value (an axis that is mirrored, a unit, an enum id, bit packing) with the
     * same keys and types is a DIFF as well as a changed shape. Verify-only runs write the capture into the work directory
     * and infer nothing.
     */
    public void specCapture(BdsDistribution distribution, Path work, Runs runs) throws Exception {
        // A history check captures into the work directory; keep() copies the capture when the build is kept
        boolean write = !ctx.verifyOnly && ctx.against == null && ctx.captureOnly == null;
        Path out = write ? ctx.bdsData.resolve(distribution.version()).resolve("spec") : work.resolve("spec");
        // The format sweep: what BDS accepts at older formats of the components it rejects now, on the same server
        boolean followUps = !ctx.verifyOnly && ctx.against == null;
        // The spec add-on world has no experiments; each of this build's current toggles is then captured on its own with the same
        // add-on (ExperimentOverlay). The load of the spec add-on takes longer than the other captures: at least SPEC_TIMEOUT seconds
        SpecCaptureOptions specOptions = new SpecCaptureOptions(
            ctx.options.bds().withVersion(distribution.version()).withPort(ctx.port + 10).withTimeout(Math.max(ctx.timeout, SPEC_TIMEOUT)),
            SpecCaptureOptions.Mode.SPEC, out, null, runs.experiments.current, runs.protocol, true, followUps);
        // A history check compares with the build it is checked against
        String previousBuild = ctx.against != null ? ctx.against : UpdateContext.baseline(distribution.version(), ctx.committedBuilds("spec/capture.json"));
        boolean own = distribution.version().equals(previousBuild);
        Path previous = previousBuild == null ? null : ctx.bdsData.resolve(previousBuild).resolve("spec");
        if (own && write) {
            // The capture replaces the committed one: keep that to compare with
            Path committed = work.resolve("spec-committed");
            BdsDistribution.deleteRecursively(committed);
            copyRecursively(previous, committed);
            previous = committed;
        }
        // The add-ons of an update leg are made from the schema of its own run: without one, the leg would capture a different
        // add-on than the other legs (the committed schema can be older or from an older reader), so it fails
        if (runs.schema == null) {
            throw new IOException("the run extracted no BDS schema, so its add-ons cannot be made from it; see the BDS schema row");
        }
        SpecCapture spec = new SpecCapture(ctx.root, specOptions, runs.schema);
        try {
            // Only the files whose bytes changed are repository changes: a capture identical to the committed one is none
            if ((write ? UpdateContext.track(ctx.report, ctx.root, List.of(out, out.resolveSibling("spec-format"), out.resolveSibling(ExperimentOverlay.DIRECTORY)), "spec capture", spec::run)
                : spec.run()) != 0) {
                ctx.report.check(Report.Status.FAIL, "Spec capture", "failed");
                return;
            }
        } catch (Exception e) {
            ctx.report.fail("Spec capture", e);
            return;
        }
        ctx.report.check(Report.Status.INFO, "Spec capture", "`" + (write ? ctx.root.relativize(out) : out) + "`");
        List<String> unattributed = spec.unattributedLines();
        if (!unattributed.isEmpty()) {
            // The capture is written and the data goes on: a human classifies the lines
            ctx.report.check(Report.Status.FAIL, "Spec capture content log", unattributed.size() + " content log line(s) name no variant of the add-on and are no known phrasing");
            ctx.report.evidence("Lines", unattributed.stream().map(line -> "- `" + line.replace("`", "'") + "`").toList());
            ctx.report.action("classify these lines in `SpecCapture.UNATTRIBUTED` or the variant matcher");
        }
        cutValues(out);
        experimentRuns(out);
        specChecks(out, spec.summary(), runs);
        SpecDiff.Pairing pairing = previous == null ? null : SpecDiff.pairing(previous, out);
        if (pairing != null && !pairing.same() && !variantsAlike(pairing, previousBuild)) {
            return;
        }
        if (previous != null) {
            List<SpecDiff.Change> changes = SpecDiff.compare(previous, out);
            String earlier = own ? "the committed capture of " + previousBuild : previousBuild;
            Map<String, List<SpecDiff.Change>> byComponent = new java.util.TreeMap<>();
            changes.forEach(change -> byComponent.computeIfAbsent(change.component(), k -> new ArrayList<>()).add(change));
            ctx.compared(changes.isEmpty(), "Spec capture values", changes.isEmpty() ? "same as " + earlier + " (" + pairing.variants() + " variants)"
                : fieldChanges(changes).size() + " field changes in " + byComponent.size() + " components since " + earlier);
            if (!changes.isEmpty()) {
                ctx.report.evidence("Fields", fieldTable(changes, newToggles(previous, out)));
                List<String> components = new ArrayList<>();
                JsonObject mappings = mappingComponents();
                byComponent.forEach((component, list) -> {
                    String transform = transformChanged(mappings, component, list);
                    // Only what the Fields table does not say: a plain new version is a row there already
                    String what = own ? "`" + component + "`: sent differently than in the committed capture of this build"
                        : transform != null ? "`" + component + "`: check the protocol of its hand transform `" + transform + "`" : null;
                    if (what != null) {
                        components.add("- " + what);
                    }
                    if (!own) {
                        ctx.report.wireChanges.add(what != null ? what.replace("`", "") : "New version of " + component + " detected");
                    }
                });
                if (!components.isEmpty()) {
                    ctx.report.evidence("Components", components);
                }
                ctx.report.action(own ? "re-capture this build" : "regenerate: `./gradlew :tools:inferMappings :tools:generateComponentApi`");
            }
            // What BDS accepts and logs: a variant both builds were given that one accepts and the other rejects, or
            // that logs other lines
            List<String> acceptance = SpecDiff.acceptance(previous, out);
            ctx.compared(acceptance.isEmpty(), "Spec capture acceptance", acceptance.isEmpty()
                ? "every variant accepted or rejected, with the same content log, as in " + earlier
                : acceptance.size() + " variants accepted, rejected or logged differently than in " + earlier);
            if (!acceptance.isEmpty()) {
                List<String> variants = new ArrayList<>();
                acceptance.stream().limit(200).forEach(line -> variants.add("- `" + line.replace("`", "'") + "`"));
                if (acceptance.size() > 200) {
                    variants.add("- ... " + (acceptance.size() - 200) + " more");
                }
                ctx.report.evidence("Variants", variants);
            }
        }
        if (write) {
            MappingInference inference = new MappingInference(ctx.root);
            Path model = ctx.root.resolve(Layout.MODEL);
            UpdateContext.track(ctx.report, ctx.root, List.of(model.resolve("mappings.json"),
                    model.resolve(dev.opencollab.paletter.tools.model.infer.MappingEvidence.FILE), model.resolve("coverage.md"), model.resolve("bds-feedback.json")),
                "inferred from the spec captures", () -> {
                    inference.run(false);
                    return null;
                });
            List<String> bits = inference.unexplainedBits();
            ctx.report.check(bits.isEmpty() ? Report.Status.PASS : Report.Status.DIFF, "Residual bits", bits.isEmpty()
                ? "every bit the captures set is explained by a field or the format sweep" : bits.size() + " leaves have bits nothing explains");
            if (!bits.isEmpty()) {
                ctx.report.action("explain them by a field or the format sweep", "Leaves", bits.stream().map(finding -> "- " + finding).toList());
            }
            List<String> linked = inference.linkedFields();
            ctx.report.check(linked.isEmpty() ? Report.Status.PASS : Report.Status.DIFF, "Linked fields", linked.isEmpty()
                ? "no field's evidence was decided by another field" : linked.size() + " fields need a capture that varies them with another field");
            if (!linked.isEmpty()) {
                ctx.report.action("capture again: the add-on generator links them from bds-feedback.json", "Fields", linked.stream().map(field -> "- " + field).toList());
            }
            buildGaps(ctx.report, BuildTable.gaps(ctx.root));
            ctx.report.check(Report.Status.INFO, "Component model", "mappings inferred; regenerate the component API and run :tools:test");
        } else {
            ctx.report.check(Report.Status.INFO, "Component model", "mappings not inferred (" + (ctx.captureOnly != null ? "capture only" : ctx.against != null ? "history check" : "verify only") + ")");
        }
    }

    /**
     * What the spec add-on world shows beyond the mappings: its creative block ids resolve to palette states (custom blocks
     * with trait states), start game reports the requested toggles, every captured wire path is in the mappings or has a known
     * reason, and BDS's block ids and block map order are Paletter's. What BDS rejects or accepts is compared with the earlier
     * capture ({@link SpecDiff#acceptance}).
     */
    private void specChecks(Path capture, Capture.Summary summary, Runs runs) throws Exception {
        captures.hashCheck("spec add-on", summary);
        captures.appliedCheck(runs.experiments, "spec add-on world", List.of(), summary);
        new WireShapesStage(ctx).coverage(capture);
        if (runs.existing != null) {
            // The engine packs follow the main pack in the world's pack list (SpecCapture#freshWorld), one block each
            CreativeOrderCheck.Result order = CreativeOrderCheck.blockOrder(runs.protocol, ctx.resources,
                capture.resolve("custom_item_registry.nbt"), capture.resolve("custom_block_properties.nbt"),
                AddonWriter.enginePacks().stream().map(AddonWriter.EnginePack::identifier).toList());
            if (order.skipped() != null) {
                ctx.report.check(Report.Status.SKIP, "Block map order (spec add-on)", order.skipped());
            } else {
                // A history check numbers against the bundled data of its window; the capture's blocks are compared build to build
                ctx.notCompared(order.matches(), "Block map order (spec add-on)", order.matches()
                    ? "block ids and CreativeOrdering.BDS's block order are BDS's for " + order.customStacks() + " custom blocks"
                    : "BDS numbers or orders custom blocks differently: " + String.join("; ", order.differences()),
                    "the spec capture's block ids and order are compared with the earlier build's");
                if (!order.matches() && ctx.against == null) {
                    ctx.report.action("update BlockIdOrder and CreativeOrdering.BDS (BDS changed how it numbers or orders custom blocks; CreativeOrderCheckTest)");
                }
            }
        }
    }

    /**
     * What each toggle's experiment run changed: per toggle a short table of the components it gates and the wire values it
     * changes ({@link ExperimentReport}).
     */
    private void experimentRuns(Path spec) {
        try {
            Map<String, List<String>> tables = ExperimentReport.tables(spec);
            long changing = tables.values().stream().filter(table -> table.size() > 1).count();
            ctx.report.check(Report.Status.INFO, "Experiment runs", tables.isEmpty() ? "none (no current toggle)"
                : tables.size() + " toggles captured one by one, " + changing + " change the spec add-on: " + String.join(", ", tables.keySet()));
            tables.forEach((toggle, table) -> ctx.report.evidence("Experiment " + toggle, table));
        } catch (IOException | RuntimeException e) {
            ctx.report.check(Report.Status.FAIL, "Experiment runs", "not readable: " + e);
        }
    }

    /** Says which values of the add-on the generator cut at {@code MAX_VALUES} (the capture's {@code valuesCut}): no variant has them. */
    private void cutValues(Path capture) {
        try {
            JsonObject meta = JsonParser.parseString(Files.readString(capture.resolve("capture.json"), StandardCharsets.UTF_8)).getAsJsonObject();
            if (meta.has("valuesCut")) {
                List<String> cut = meta.getAsJsonArray("valuesCut").asList().stream().map(e -> "- " + e.getAsString()).toList();
                ctx.report.check(Report.Status.INFO, "Add-on values cut", cut.size() + " fields have more values than the add-on varies (AddonGenerator.MAX_VALUES)");
                ctx.report.evidence("Values the add-on does not vary", cut);
            }
        } catch (IOException | RuntimeException e) {
            ctx.report.check(Report.Status.SKIP, "Add-on values cut", "capture.json not readable: " + e);
        }
    }

    /** The {@code components} of the committed {@code mappings.json}, empty if there is none. */
    private JsonObject mappingComponents() {
        Path file = ctx.root.resolve(Layout.MODEL).resolve("mappings.json");
        try {
            return Files.exists(file) ? Json.object(file).getAsJsonObject("components") : new JsonObject();
        } catch (IOException | RuntimeException e) {
            return new JsonObject();
        }
    }

    /**
     * The hand transform of a component that the changes touch, or null: one of {@link HandTransforms} names it (for the
     * component or one field), and a change is in the wire data the component sends (the {@code wire} of its mapping windows)
     * and, for a field, in that field. A leaf the component only shares with others (an experiment flip of
     * {@code item_properties.allow_off_hand}) is no change of what the transform compiles.
     *
     * @param mappings the {@code components} of {@code mappings.json}
     */
    static String transformChanged(JsonObject mappings, String component, List<SpecDiff.Change> changes) {
        List<String> roots = new ArrayList<>();
        if (mappings.has(component)) {
            for (JsonElement window : mappings.getAsJsonObject(component).getAsJsonArray("windows")) {
                if (window.getAsJsonObject().has("wire")) {
                    window.getAsJsonObject().getAsJsonArray("wire").forEach(root -> roots.add(root.getAsString()));
                }
            }
        }
        for (Map.Entry<String, String> entry : HandTransforms.BY_PATH.entrySet()) {
            if (!entry.getKey().startsWith(component + ":")) {
                continue;
            }
            String field = entry.getKey().substring(component.length() + 1).replace("[]", "");
            for (SpecDiff.Change change : changes) {
                boolean inWire = roots.stream().anyMatch(root -> change.path().equals(root) || change.path().startsWith(root + ".")
                    || change.path().startsWith(root + "["));
                if (inWire && (field.isEmpty() || change.path().contains(field))) {
                    return entry.getValue();
                }
            }
        }
        return null;
    }

    private static void copyRecursively(Path source, Path target) throws IOException {
        try (Stream<Path> files = Files.walk(source)) {
            for (Path file : files.toList()) {
                Path copy = target.resolve(source.relativize(file).toString());
                if (Files.isDirectory(file)) {
                    Files.createDirectories(copy);
                } else {
                    Files.copy(file, copy, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    /** The check that every build sent the data of its data version: a build that did not needs a data version of its own. */
    public static void buildGaps(Report report, List<String> gaps) {
        report.check(gaps.isEmpty() ? Report.Status.PASS : Report.Status.DIFF, "Builds within a data version", gaps.isEmpty()
            ? "no build sent other data than the build chosen for its data version" : gaps.size() + " builds need a data version of their own");
        if (!gaps.isEmpty()) {
            report.action("import a data version for each build (decided by hand)", "Builds", gaps.stream().map(gap -> "- " + gap).toList());
        }
    }

    /** The changes by field and values: one entry per {@code [path, before, after]}, over every component and variant. */
    private static Map<List<String>, List<SpecDiff.Change>> fieldChanges(List<SpecDiff.Change> changes) {
        Map<List<String>, List<SpecDiff.Change>> fields = new java.util.LinkedHashMap<>();
        changes.forEach(change -> fields.computeIfAbsent(java.util.Arrays.asList(change.path(), change.before(), change.after()),
            k -> new ArrayList<>()).add(change));
        return fields;
    }

    /**
     * The Fields table: a row per changed field. A field that changed in several components names their number in the
     * Component cell (and the experiments that came with it); the Scope cell counts variants.
     */
    static List<String> fieldTable(List<SpecDiff.Change> changes, List<String> toggles) {
        List<String> table = new ArrayList<>(List.of("| Component | Field | Before | After | Scope | Experiment |", "|---|---|---|---|---|---|"));
        fieldChanges(changes).forEach((key, list) -> {
            Set<String> components = new java.util.TreeSet<>(list.stream().map(SpecDiff.Change::component).toList());
            String component = components.size() == 1 ? "`" + components.iterator().next() + "`" : components.size() + " components";
            String experiment = components.size() > 1 ? String.join(", ", toggles) : "";
            table.add("| " + component + " | `" + key.get(0) + "` | " + cell(key.get(1)) + " | " + cell(key.get(2)) + " | " + list.size() + " variants | " + experiment + " |");
        });
        return table;
    }

    private static String cell(String value) {
        return value == null ? "not sent" : "`" + value.replace("|", "\\|") + "`";
    }

    /** The experiments the later spec capture's world had on and the earlier one's had not. */
    private static List<String> newToggles(Path earlier, Path later) throws IOException {
        List<String> before = toggles(earlier);
        return toggles(later).stream().filter(toggle -> !before.contains(toggle)).toList();
    }

    private static List<String> toggles(Path capture) throws IOException {
        Path file = capture.resolve("capture.json");
        if (!Files.exists(file)) {
            return List.of();
        }
        JsonObject json = Json.object(file);
        return json.has("experiments") ? json.getAsJsonArray("experiments").asList().stream()
            .map(toggle -> toggle.getAsString().replace("=true", "")).filter(toggle -> !toggle.endsWith("=false")).toList() : List.of();
    }
}
